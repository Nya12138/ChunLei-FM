package com.chunlei.radio.player

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File

/**
 * AAC-LC → M4A 封装写入器（MediaCodec 编码 + MediaMuxer 封装），供录制设置里选择「M4A（AAC 压缩）」时使用。
 *  - 输入：16-bit 小端交错 PCM（采样率/声道由构造参数决定，调用方已按录制设置完成重采样与声道转换）；
 *  - [write] 把 PCM 喂进编码器并排空已产出的 AAC 帧；[flush] 只排空当前可取的输出；[finish] 发送 EOS、排空到结束、
 *    stop 写出 moov 后释放；[abort] 直接释放（丢弃未收尾文件）；
 *  - 整个流程都在录制写线程上同步执行；任何一步失败都会置 failed 并返回 false，由 [AudioRecorder] 删掉半成品并提示；
 *  - 注意：MP4/M4A 的 moov 在收尾时写入，进程被强杀会留下无法播放的文件（WAV 则可以按实际长度恢复）。
 */
class M4aWriter(
    private val file: File,
    private val sampleRate: Int,
    private val channels: Int,
    bitrateBps: Int,
) {
    private var encoder: MediaCodec? = null
    private var muxer: MediaMuxer? = null
    private var frameInfo: MediaCodec.BufferInfo? = null
    private var trackIndex = -1
    private var muxerStarted = false
    private var failed = false
    private var released = false
    private var warned: String? = null
    private val byteRate: Int = sampleRate * channels * 2
    private val bitrate: Int = bitrateBps.coerceIn(32_000, 320_000)

    /** 已喂入编码器的 PCM 字节数（用于输入 PTS 与时长换算） */
    var pcmBytesFed: Long = 0L
        private set

    /** 取走一次性的收尾告警（例如 EOS 排空超时：文件仍可播但末尾可能缺帧），无则返回 null */
    fun takeWarning(): String? {
        val w = warned
        warned = null
        return w
    }

    fun open(): Boolean {
        if (released) return false
        return runCatching {
            val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, sampleRate, channels).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16384)
            }
            val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            encoder = enc // 先挂上，后续任一步抛异常时 abort() 才能释放编码器（避免泄漏）
            enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            enc.start()
            val mux = MediaMuxer(file.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            muxer = mux
            frameInfo = MediaCodec.BufferInfo()
            true
        }.getOrElse {
            abort()
            false
        }
    }

    /** 喂入一块 16-bit 小端交错 PCM（整帧）；失败后写入均返回 false */
    fun write(pcm: ByteArray): Boolean {
        if (failed || released) return false
        val enc = encoder ?: return false
        return runCatching {
            var offset = 0
            var spins = 0
            while (offset < pcm.size) {
                drainBlocking(false)
                val inIdx = enc.dequeueInputBuffer(10_000L)
                if (inIdx < 0) {
                    if (++spins > 200) error("编码器输入缓冲持续不可用")
                    continue
                }
                spins = 0
                val ibuf = enc.getInputBuffer(inIdx) ?: error("编码器输入缓冲不可用")
                ibuf.clear()
                // 输入必须整帧对齐（每帧 channels*2 字节），否则该缓冲若容量非帧整数倍会把一个 PCM 帧拆到两个缓冲导致后续错位
                val frameBytes = channels * 2
                val rawTake = minOf(ibuf.remaining(), pcm.size - offset)
                val take = rawTake - (rawTake % frameBytes)
                if (take <= 0) error("编码器输入缓冲不可用")
                ibuf.put(pcm, offset, take)
                val ptsUs = pcmBytesFed * 1_000_000L / byteRate
                enc.queueInputBuffer(inIdx, 0, take, ptsUs, 0)
                pcmBytesFed += take
                offset += take
            }
            drainBlocking(false)
            true
        }.getOrElse {
            failed = true
            false
        }
    }

    /** 排空当前能立刻取到的编码输出（不等待） */
    fun flush(): Boolean {
        if (failed || released) return false
        return runCatching {
            drainBlocking(false)
            true
        }.getOrElse {
            failed = true
            false
        }
    }

    /**
     * 送 EOS → 排空剩余输出 → 写 moov（muxer.stop）→ 释放。
     * 返回 true 表示已成功写出可播放的 M4A（moov 写入成功且编码器无失败）；EOS 排空超时/取不到输入缓冲等尾部问题
     * 不再判为整段失败，而是写入一次性告警（[takeWarning]），由上层保留已收尾的文件并提示。
     */
    fun finish(): Boolean {
        if (released) return false
        var moovOk = false
        runCatching {
            val enc = encoder
            if (enc != null && !failed) {
                var queued = false
                var spins = 0
                while (!queued && spins < 300) {
                    drainBlocking(false)
                    val inIdx = enc.dequeueInputBuffer(10_000L)
                    if (inIdx >= 0) {
                        enc.queueInputBuffer(
                            inIdx, 0, 0, pcmBytesFed * 1_000_000L / byteRate,
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                        )
                        queued = true
                    } else {
                        spins++
                    }
                }
                if (!queued) warned = warned ?: "编码器收尾超时，末尾部分音频可能未写入"
                else if (!drainBlocking(true)) warned = warned ?: "尾部编码未完全写出，末尾部分音频可能缺失"
            } else if (failed) {
                warned = warned ?: "AAC 编码失败"
            }
            val mux = muxer
            if (mux != null && muxerStarted) {
                moovOk = runCatching { mux.stop(); true }.getOrDefault(false)
                if (!moovOk) warned = warned ?: "写入 M4A 索引失败"
            } else {
                warned = warned ?: "M4A 未生成有效音频轨"
            }
        }.onFailure {
            warned = warned ?: ("M4A 收尾失败：" + (it.message ?: it.javaClass.simpleName))
        }
        releaseAll()
        return moovOk && !failed
    }

    /** 失败/放弃：直接释放编码器与封装器（不写 moov；由调用方删除半成品文件） */
    fun abort() {
        releaseAll()
    }

    fun fileSize(): Long = runCatching { file.length() }.getOrDefault(0L)

    private fun releaseAll() {
        if (released) return
        released = true
        runCatching { encoder?.stop() }
        runCatching { encoder?.release() }
        encoder = null
        // 未 stop 的 muxer 直接 release 会丢弃未收尾数据（不抛出）
        runCatching { muxer?.release() }
        muxer = null
    }

    /**
     * 排空编码器输出：INFO_OUTPUT_FORMAT_CHANGED 时建轨并启动 muxer；
     * waitForEos=true 时阻塞等待到 EOS（或多次超时后放弃）；否则取完即返回。
     */
    /** 返回 true 表示已观察到 EOS 输出帧；waitForEos=false 时仅取当前可取帧（返回值无意义） */
    @Suppress("DEPRECATION")
    private fun drainBlocking(waitForEos: Boolean): Boolean {
        val enc = encoder ?: return false
        val mux = muxer ?: return false
        val info = frameInfo ?: MediaCodec.BufferInfo().also { frameInfo = it }
        var tryAgain = 0
        while (true) {
            val outIdx = enc.dequeueOutputBuffer(info, if (waitForEos) 10_000L else 0L)
            when {
                outIdx == MediaCodec.INFO_TRY_AGAIN_LATER -> {
                    if (!waitForEos) return false
                    if (++tryAgain > 400) return false // 最多再等 ~4 秒，避免个别设备不回调 EOS 时卡死收尾
                }
                outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    if (!muxerStarted) {
                        trackIndex = mux.addTrack(enc.outputFormat)
                        mux.start()
                        muxerStarted = true
                    }
                }
                outIdx == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> Unit // 旧版 API，忽略
                outIdx >= 0 -> {
                    tryAgain = 0
                    val buf = enc.getOutputBuffer(outIdx)
                    val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    if (buf != null && info.size > 0 && !isConfig && muxerStarted) {
                        buf.position(info.offset)
                        buf.limit(info.offset + info.size)
                        mux.writeSampleData(trackIndex, buf, info)
                    }
                    enc.releaseOutputBuffer(outIdx, false)
                    if ((info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return true
                }
                else -> return false
            }
        }
    }
}
