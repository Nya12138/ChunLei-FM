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
import com.chunlei.radio.data.GeoLoc
import com.chunlei.radio.data.RadioDb
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.resume

/**
 * 定位：优先系统定位（LocationManager，无需 Google 服务），失败时退回 IP 定位。
 * 经纬度 → 省市用内置离线匹配（见 RadioDb.match）。
 */
class GeoLocator(context: Context, private val db: RadioDb) {
    private val app = context.applicationContext

    fun hasLocationPermission(): Boolean {
        val fine = ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(app, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        return fine || coarse
    }

    /** 系统定位；无权限或无结果返回 null */
    @SuppressLint("MissingPermission")
    suspend fun locateGps(timeoutMs: Long = 9000): GeoLoc? {
        if (!hasLocationPermission()) return null
        val lm = app.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null

        // 1) 近 10 分钟内的缓存位置：秒出结果
        val now = System.currentTimeMillis()
        val cached = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .filter { p -> runCatching { lm.isProviderEnabled(p) }.getOrDefault(false) }
            .mapNotNull { p -> runCatching { lm.getLastKnownLocation(p) }.getOrNull() }
            .filter { now - it.time in 0..(10 * 60 * 1000L) }
            .minByOrNull { it.accuracy }
        if (cached != null) fromLocation(cached)?.let { return it }

        // 2) 请求单次定位：网络优先（室内可用、省电），再试 GPS
        val providers = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .filter { p -> runCatching { lm.isProviderEnabled(p) }.getOrDefault(false) }
        for (p in providers) {
            val loc = withTimeoutOrNull(timeoutMs) { singleLocation(lm, p) } ?: continue
            fromLocation(loc)?.let { return it }
        }
        return null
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

    private fun fromLocation(loc: Location): GeoLoc? = db.match(loc.latitude, loc.longitude)

    /** IP 定位兜底（无需权限，需要网络） */
    suspend fun locateByIp(): GeoLoc? = withContext(Dispatchers.IO) {
        // 1) ip.useragentinfo.com
        try {
            val o = JSONObject(httpGet("https://ip.useragentinfo.com/json", null))
            val prov = db.normProvName(o.optString("province"))
            if (prov != null) {
                return@withContext GeoLoc(prov, db.normCityName(prov, o.optString("city")), null, null, "ip")
            }
        } catch (_: Exception) {
        }
        // 2) api.vore.top
        try {
            val i = JSONObject(httpGet("https://api.vore.top/api/IPdata", null)).optJSONObject("ipdata")
            if (i != null) {
                val prov = db.normProvName(i.optString("info1"))
                if (prov != null) {
                    return@withContext GeoLoc(prov, db.normCityName(prov, i.optString("info2")), null, null, "ip")
                }
            }
        } catch (_: Exception) {
        }
        // 3) whois.pconline.com.cn（GBK 编码）
        try {
            val o = JSONObject(httpGet("https://whois.pconline.com.cn/ipJson.jsp?json=true", charset("GBK")))
            val prov = db.normProvName(o.optString("pro"))
            if (prov != null) {
                return@withContext GeoLoc(prov, db.normCityName(prov, o.optString("city")), null, null, "ip")
            }
        } catch (_: Exception) {
        }
        null
    }

    private fun httpGet(url: String, cs: java.nio.charset.Charset?): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 5000
            readTimeout = 5000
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
