package com.chunlei.radio.data

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import com.chunlei.radio.player.WavHeader
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream

/** 录音文件探测结果（无 meta 或 meta 缺失时的兜底） */
data class AudioProbe(val durationMs: Long, val sampleRate: Int, val channels: Int)

/**
 * 录音元数据的同名侧车文件（`台名_时间戳.meta.json`）与音频探测：
 *  - 记录台名 / 录制时间 / 格式 / 采样率 / 声道 / 码率 / 时长 / 大小 / 节目段；
 *  - 原子写（写临时文件后改名）；读失败或旧录音（无侧车文件）由上层按文件名 + 文件头 / 媒体探测兜底；
 *  - 删除录音时同时删除音频与侧车文件。
 */
object RecordingStore {
    private const val META_SUFFIX = ".meta.json"
    private const val META_VERSION = 1

    private fun metaFileOf(audioFile: File): File =
        File(audioFile.parentFile, RecordingMeta.baseNameOf(audioFile.name) + META_SUFFIX)

    fun write(audioFile: File, item: RecordingItem): Boolean {
        val meta = metaFileOf(audioFile)
        val dir = meta.parentFile ?: return false
        if (!dir.exists() && !dir.mkdirs()) return false
        val tmp = File(dir, meta.name + ".tmp")
        return runCatching {
            val o = JSONObject().apply {
                put("v", META_VERSION)
                put("stationName", item.stationName)
                put("createdAtMs", item.createdAtMs)
                put("format", item.format)
                put("sampleRate", item.sampleRate)
                put("channels", item.channels)
                put("bitrateKbps", item.bitrateKbps)
                put("durationMs", item.durationMs)
                put("sizeBytes", item.sizeBytes)
                put("segments", JSONArray().apply {
                    for (s in item.segments) {
                        put(JSONObject().apply {
                            put("name", s.name)
                            put("timeText", s.timeText)
                            put("startMs", s.startMs)
                            put("endMs", s.endMs)
                        })
                    }
                })
            }
            // 只 flush 不做 fsync：元数据总量很小，避免在主线程（停止录制/收尾）做同步刷盘卡顿
            FileOutputStream(tmp).use { fos ->
                fos.write(o.toString().toByteArray(Charsets.UTF_8))
                fos.flush()
            }
            // 优先直接改名覆盖（Linux/Android 为原子替换）；个别环境不允许覆盖时退回「删旧再改名」
            tmp.renameTo(meta) || run {
                if (meta.exists()) meta.delete()
                tmp.renameTo(meta)
            }
        }.getOrDefault(false).also { ok -> if (!ok) runCatching { tmp.delete() } }
    }

    /** 读取侧车元数据；无文件或解析失败返回 null（上层兜底） */
    fun read(audioFile: File): RecordingItem? {
        val meta = metaFileOf(audioFile)
        if (!meta.isFile) return null
        return runCatching {
            val o = JSONObject(meta.readText(Charsets.UTF_8))
            val segs = ArrayList<RecSegment>()
            val arr = o.optJSONArray("segments")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val s = arr.optJSONObject(i) ?: continue
                    val nm = s.optString("name").trim()
                    if (nm.isEmpty()) continue
                    segs.add(
                        RecSegment(
                            name = nm,
                            timeText = s.optString("timeText").trim(),
                            startMs = s.optLong("startMs", 0L).coerceAtLeast(0L),
                            endMs = s.optLong("endMs", -1L),
                        )
                    )
                }
            }
            RecordingItem(
                id = audioFile.name,
                path = audioFile.absolutePath,
                stationName = o.optString("stationName").trim().ifEmpty { RecordingMeta.titleOf(audioFile.name) },
                createdAtMs = o.optLong("createdAtMs", -1L).takeIf { it > 0L }
                    ?: RecordingMeta.timestampOf(audioFile.name) ?: audioFile.lastModified(),
                durationMs = o.optLong("durationMs", -1L),
                sizeBytes = audioFile.length(),
                format = RecordingMeta.formatOf(audioFile.name),
                sampleRate = o.optInt("sampleRate", 0),
                channels = o.optInt("channels", 0),
                bitrateKbps = o.optInt("bitrateKbps", 0),
                segments = segs,
            )
        }.getOrNull()
    }

    /** 删除录音：先删音频，成功后再删侧车元数据（音频删失败时保留台名/时间/节目段信息便于重试） */
    fun delete(item: RecordingItem): Boolean {
        val f = File(item.path)
        if (!f.isFile) {
            removeMeta(f) // 音频已不在：顺手清理孤儿侧车
            return false
        }
        val ok = runCatching { f.delete() }.getOrDefault(false)
        if (ok) removeMeta(f)
        return ok
    }

    /**
     * 清理孤儿侧车元数据（对应音频文件已不存在）与过期未完成的 `.tmp` 临时文件（>60s），返回清理数量。
     * 只删除这些派生文件，不碰任何音频文件。
     */
    fun cleanupOrphans(dir: File, nowMs: Long): Int {
        val files = dir.listFiles() ?: return 0
        var n = 0
        for (f in files) {
            if (!f.isFile) continue
            val name = f.name
            if (name.endsWith(META_SUFFIX)) {
                val base = name.dropLast(META_SUFFIX.length)
                val hasAudio = File(dir, base + RecFormat.EXT_WAV).isFile || File(dir, base + RecFormat.EXT_M4A).isFile
                if (!hasAudio && runCatching { f.delete() }.getOrDefault(false)) n++
            } else if (name.endsWith(META_SUFFIX + ".tmp") && nowMs - f.lastModified() > 60_000L) {
                if (runCatching { f.delete() }.getOrDefault(false)) n++
            }
        }
        return n
    }

    /** 只清理侧车元数据（没有录到音频、未留下文件时调用） */
    fun removeMeta(audioFile: File) {
        runCatching { val m = metaFileOf(audioFile); if (m.isFile) m.delete() }
    }

    /**
     * 探测音频时长/采样率/声道：
     *  - WAV：读 44 字节头（WavHeader.info；时长对未回填头/截断文件按实际长度兜底）；
     *  - M4A：MediaMetadataRetriever 取时长 + MediaExtractor 取轨道采样率/声道；损坏文件返回 null。
     */
    fun probe(audioFile: File, format: String): AudioProbe? = runCatching {
        if (format == RecFormat.M4A) probeM4a(audioFile) else probeWav(audioFile)
    }.getOrNull()

    private fun probeWav(f: File): AudioProbe? {
        if (!f.isFile || f.length() < WavHeader.SIZE) return null
        val head = ByteArray(WavHeader.SIZE)
        f.inputStream().use { ins ->
            var n = 0
            while (n < head.size) {
                val r = ins.read(head, n, head.size - n)
                if (r < 0) break
                n += r
            }
            if (n < head.size) return null
        }
        val info = WavHeader.info(head, f.length()) ?: return null
        return AudioProbe(info.durationMs, info.sampleRate, info.channels)
    }

    /**
     * M4A 探测：媒体提取器能打开且存在音频轨才算「结构有效」（无 moov 的损坏文件没有可用音频轨 → 返回 null）；
     * 时长优先 MediaMetadataRetriever，其次提取器轨道的 KEY_DURATION（部分机型 MMR 取不到时长时兜底）；
     * 两者都为 0 时仍返回 AudioProbe(0, sr, ch)（由扫描层用 meta.durationMs 兜底，仍为 0 则归入损坏文件）。
     */
    private fun probeM4a(f: File): AudioProbe? {
        if (!f.isFile) return null
        var sr = 0
        var ch = 0
        var durUs = 0L
        var hasAudioTrack = false
        runCatching {
            val ex = MediaExtractor()
            try {
                ex.setDataSource(f.absolutePath)
                for (i in 0 until ex.trackCount) {
                    val mf = ex.getTrackFormat(i)
                    val mime = mf.getString(MediaFormat.KEY_MIME) ?: continue
                    if (mime.startsWith("audio/")) {
                        hasAudioTrack = true
                        if (mf.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sr = runCatching { mf.getInteger(MediaFormat.KEY_SAMPLE_RATE) }.getOrDefault(0)
                        }
                        if (mf.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            ch = runCatching { mf.getInteger(MediaFormat.KEY_CHANNEL_COUNT) }.getOrDefault(0)
                        }
                        if (mf.containsKey(MediaFormat.KEY_DURATION)) {
                            durUs = runCatching { mf.getLong(MediaFormat.KEY_DURATION) }.getOrDefault(0L)
                        }
                        break
                    }
                }
            } finally {
                runCatching { ex.release() }
            }
        }
        if (!hasAudioTrack) return null
        val mmr = MediaMetadataRetriever()
        var dur = runCatching {
            mmr.setDataSource(f.absolutePath)
            mmr.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.trim()?.toLongOrNull() ?: 0L
        }.getOrDefault(0L)
        runCatching { mmr.release() }
        if (dur <= 0L && durUs > 0L) dur = durUs / 1000L
        return AudioProbe(dur, sr, ch)
    }
}
