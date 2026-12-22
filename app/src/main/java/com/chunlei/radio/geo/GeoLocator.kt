package com.chunlei.radio.geo

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import androidx.core.content.ContextCompat
import androidx.core.location.LocationManagerCompat
import com.chunlei.radio.data.CnGeo
import com.chunlei.radio.data.GeoLoc
import com.chunlei.radio.data.RadioDb
import com.chunlei.radio.data.WorldGeo
import com.chunlei.radio.data.WorldLoc
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.resume

/**
 * 定位：优先系统定位（LocationManager，无需 Google 服务），失败时退回 IP 定位。
 * 经纬度 → 省市：省优先用 CnGeo 真实省界多边形判定（比 bbox 矩形准），市用内置电台库城市点最近匹配；
 * system 定位结果携带精度（acc，米）与时间戳（at）。
 */
class GeoLocator(context: Context, private val db: RadioDb) {
    private val app = context.applicationContext

    private companion object {
        const val CACHE_MAX_AGE_MS = 2L * 60 * 1000          // 缓存位置只认 2 分钟内
        const val CACHE_MAX_ACCURACY_M = 200f                // 且精度 ≤200m，避免用旧/粗位置
        const val GOOD_ACCURACY_M = 100f                     // 网络定位够准就直接用，不再等 GPS
        const val NETWORK_TIMEOUT_MS = 4000L
        val MUNICIPALITIES = setOf("beijing", "tianjin", "shanghai", "chongqing")
    }

    fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    private fun providerEnabled(lm: LocationManager, provider: String): Boolean =
        runCatching { lm.isProviderEnabled(provider) }.getOrDefault(false)

    /** 系统定位；无权限或无结果返回 null。精度优先：网络定位够准（≤100m）直接采用，否则再取 GPS 择优 */
    @SuppressLint("MissingPermission")
    suspend fun locateGps(timeoutMs: Long = 9000): GeoLoc? {
        if (!hasLocationPermission()) return null
        val lm = app.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null

        // 1) 近 2 分钟、精度 ≤200m 的缓存位置：秒出（不把旧/粗位置当结果）
        val now = System.currentTimeMillis()
        val cached = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .filter { p -> providerEnabled(lm, p) }
            .mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }
            .filter { it.hasAccuracy() && it.accuracy <= CACHE_MAX_ACCURACY_M && now - it.time in 0..CACHE_MAX_AGE_MS }
            .minByOrNull { it.accuracy }
        if (cached != null) fromLocation(cached)?.let { return it }

        // 2) 单次定位：网络优先（室内快）；不够准则继续请求 GPS 并按精度择优
        val net = if (providerEnabled(lm, LocationManager.NETWORK_PROVIDER)) {
            withTimeoutOrNull(minOf(timeoutMs, NETWORK_TIMEOUT_MS)) { singleLocation(lm, LocationManager.NETWORK_PROVIDER) }
        } else null
        if (net != null && net.hasAccuracy() && net.accuracy <= GOOD_ACCURACY_M) fromLocation(net)?.let { return it }
        val gps = if (providerEnabled(lm, LocationManager.GPS_PROVIDER)) {
            withTimeoutOrNull(timeoutMs) { singleLocation(lm, LocationManager.GPS_PROVIDER) }
        } else null
        val best = listOfNotNull(net, gps).minByOrNull { if (it.hasAccuracy()) it.accuracy else Float.MAX_VALUE } ?: return null
        return fromLocation(best)
    }

    @SuppressLint("MissingPermission")
    private suspend fun singleLocation(lm: LocationManager, provider: String): Location? = suspendCancellableCoroutine { cont ->
        val cts = CancellationSignal()
        cont.invokeOnCancellation { cts.cancel() }
        try {
            LocationManagerCompat.getCurrentLocation(lm, provider, cts, ContextCompat.getMainExecutor(app)) { loc ->
                if (cont.isActive) cont.resume(loc)
            }
        } catch (_: Exception) {
            if (cont.isActive) cont.resume(null)
        }
    }

    /**
     * 经纬度 → 省市：省用 CnGeo 真实省界多边形、市用 CnGeo 地级市边界点入判定。
     * 边界/中心点数据为 GCJ-02，先把 WGS-84 的 GPS 坐标换算对齐；**只认省界多边形结果**——海外/港澳台等
     * 不在 31 省多边形内的坐标直接返回 null（交给 IP / 全球位置兜底），不再走 bbox 兜底以免误判成邻近省份。
     * 直辖市（京津沪渝）city 统一为空串（与本地台口径一致），边界未命中也不回退到区县名。
     */
    private suspend fun fromLocation(loc: Location): GeoLoc? {
        val (gLat, gLon) = runCatching { CnGeo.wgs84ToGcj02(loc.latitude, loc.longitude) }.getOrNull() ?: (loc.latitude to loc.longitude)
        val prov = runCatching { CnGeo.provByRing(gLat, gLon) }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null
        CnGeo.awaitCityPolys(1500)
        val base = db.match(loc.latitude, loc.longitude, prov)
            ?: GeoLoc(prov = prov, city = "", lat = loc.latitude, lon = loc.longitude, src = "gps")
        val city = if (prov in MUNICIPALITIES) {
            CnGeo.cityByPoly(prov, gLat, gLon) ?: ""
        } else {
            // 优先地级市边界点入；边界简化/未加载时退回最近城市中心点
            CnGeo.cityByPoly(prov, gLat, gLon)
                ?: CnGeo.nearestPrefectureCity(prov, gLat, gLon).ifBlank { base.city }
        }
        return base.copy(
            city = city,
            acc = if (loc.hasAccuracy()) loc.accuracy else null,
            at = if (loc.time > 0) loc.time else System.currentTimeMillis(),
        )
    }

    /** IP 定位兜底（无需权限，需要网络）：三家接口并行查询并交叉校验；多数一致的省份优先、同省优先带城市的；仅视为「网络位置」 */
    suspend fun locateByIp(): GeoLoc? = withContext(Dispatchers.IO) {
        coroutineScope {
            val a = async {
                runCatching {
                    val o = JSONObject(httpGet("https://ip.useragentinfo.com/json", null))
                    ipResult(o.optString("province"), o.optString("city"))
                }.getOrNull()
            }
            val b = async {
                runCatching {
                    val i = JSONObject(httpGet("https://api.vore.top/api/IPdata", null)).optJSONObject("ipdata")
                    if (i == null) null else ipResult(i.optString("info1"), i.optString("info2"))
                }.getOrNull()
            }
            val c = async {
                runCatching {
                    val o = JSONObject(httpGet("https://whois.pconline.com.cn/ipJson.jsp?json=true", charset("GBK")))
                    ipResult(o.optString("pro"), o.optString("city"))
                }.getOrNull()
            }
            val results = listOfNotNull(a.await(), b.await(), c.await())
            if (results.isEmpty()) return@coroutineScope null
            val counts = results.groupingBy { it.prov }.eachCount()
            val bestProv = counts.maxByOrNull { it.value }?.key ?: results.first().prov
            val maxCount = counts[bestProv] ?: 1
            if (results.size >= 2 && maxCount <= 1) {
                // 三家各不相同（平票）：省份也不确定，仅保留首个省份、不猜城市
                GeoLoc(prov = bestProv, city = "", lat = null, lon = null, src = "ip", acc = null, at = System.currentTimeMillis())
            } else {
                val same = results.filter { it.prov == bestProv }
                same.firstOrNull { it.city.isNotBlank() } ?: same.first()
            }
        }
    }

    private fun ipResult(provRaw: String?, cityRaw: String?): GeoLoc? {
        val prov = db.normProvName(provRaw) ?: return null
        return GeoLoc(prov, ipCityName(prov, cityRaw), null, null, "ip", null, System.currentTimeMillis())
    }

    /** IP 返回的县级市/区县名用 CnGeo 地区表归到地级市（与电台库城市口径一致）；匹配不到回退空 */
    private fun ipCityName(prov: String, raw: String?): String {
        val direct = db.normCityName(prov, raw)
        if (direct.isNotBlank()) return direct
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return ""
        val area = runCatching { CnGeo.areaOf(s) }.getOrNull() ?: return ""
        return if (area.second == prov) area.first else ""
    }

    /**
     * 海外/全球位置兜底（GeoNames 最近城市 + ipwho.is 经纬度）：
     * 国内定位流程已经覆盖中国省市；当 IP 在海外时用它识别所在国家 / 城市，供「全球」页就近听台。
     */
    suspend fun locateWorldByIp(worldGeo: WorldGeo, timeoutMs: Int = 6000): WorldLoc? = withContext(Dispatchers.IO) {
        try {
            val o = JSONObject(httpGet("https://ipwho.is/", null, timeoutMs))
            if (!o.optBoolean("success", true)) return@withContext null
            val cc = o.optString("country_code").trim().uppercase()
            if (cc.length != 2) return@withContext null
            val lat = o.optDouble("latitude", Double.NaN).takeIf { !it.isNaN() }
            val lon = o.optDouble("longitude", Double.NaN).takeIf { !it.isNaN() }
            if (lat != null && lon != null) {
                worldGeo.locate(lat, lon)?.let { return@withContext it.copy(src = "ip") }
            }
            WorldLoc(
                countryCode = cc,
                countryName = worldGeo.label(cc),
                city = o.optString("city"),
                lat = lat, lon = lon, distanceKm = null, src = "ip",
            )
        } catch (_: Exception) {
            null
        }
    }

    private fun httpGet(url: String, cs: java.nio.charset.Charset?, timeoutMs: Int = 5000): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = timeoutMs
            readTimeout = timeoutMs
            requestMethod = "GET"
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android 14) ChunleiRadio/1.0")
        }
        try {
            if (conn.responseCode !in 200..299) throw IllegalStateException("http ${conn.responseCode}")
            val bytes = conn.inputStream.use { it.readBytes() }
            return String(bytes, cs ?: Charsets.UTF_8)
        } finally {
            runCatching { conn.disconnect() }
        }
    }
}
