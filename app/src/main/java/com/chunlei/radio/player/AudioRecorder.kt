package com.chunlei.radio.player

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.os.StatFs
import com.chunlei.radio.data.RecConfig
import com.chunlei.radio.data.RecFormat
import com.chunlei.radio.data.RecordingMeta
import java.io.File
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 电台录制：把「当前电台正在播出的声音」（音效链处理之后、写入 AudioTrack 之前的 PCM 旁路）按用户设置落盘。
 *  - 采集点：[AudioTapProcessor] 主旁路（与 [AudioSpectrum.feed] 同处）调用 [feed]；转码/写盘在独立写线程，
 *    音频线程只做内存拷贝 + 非阻塞入队，不阻塞播放；
 *  - 输出配置 [RecConfig]：WAV（16-bit PCM 无损，头每 ~1 秒回填，异常退出可按实际长度恢复）或 M4A（AAC-LC，经 MediaCodec + MediaMuxer）；
 *    采样率可跟随音频流或固定 44.1k / 48k（不同时用 [PcmResampler] 流式重采样）；声道可选立体声 / 单声道（[PcmChannels] 转换）；
 *  - 生命周期：用户停止、切到别的电台、停止播放、服务销毁、ViewModel 销毁都会收尾；
 *    音频源格式（采样率/声道）变化、存储空间不足、达到最长时长、写盘失败时自动结束并保留可恢复内容；
 *    没录到任何音频（如刚起播就停止）则丢弃空文件并在回调里说明；
 *  - 结束事件经 [onFinished]（统一投递到主线程）通知上层：写元数据、刷新列表与提示。
 */
object AudioRecorder {
    /** 开始录制成功的结果：输出文件路径 + 本次会话 ID（与收尾回调 Finished.sessionId 对应） */
    data class Started(val path: String, val sessionId: Long)

    /** 录制结束事件；auto=true 表示非用户主动停止（格式变化 / 存储不足 / 写入失败 / 达到最长时长） */
    data class Finished(
        val sessionId: Long,
        val path: String,
        val stationName: String,
        val createdAtMs: Long,
        val durationMs: Long,
        val sizeBytes: Long,
        val hasAudio: Boolean,
        val auto: Boolean,
        val note: String,
        val format: String,
        val sampleRate: Int,
        val channels: Int,
        val bitrateKbps: Int,
    )

    /** 录制会话结束回调（主线程） */
    @Volatile
    var onFinished: ((Finished) -> Unit)? = null

    private const val QUEUE_CAPACITY = 256
    private const val MIN_BUF = 8192
    private const val MAX_POOLED_BUF = 64 * 1024
    private const val HEADER_FLUSH_MS = 1000L
    private const val POLL_WAIT_MS = 40L

    private val lock = Any()
    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * 已停止/收尾中、但写线程尚未完成最终收尾与回调的会话（sessionId → 输出路径）：
     * 用于让扫描/列表在该窗口内继续排除它（stop() 会立刻清空 session，否则 currentPath() 变空会造成半成品被列表提前展示或误删）。
     * 以会话 ID 为键（而不是路径），避免同名路径被新会话复用后旧回调误删新会话的占用标记。
     * 在 dispatch 投递后（文件已关闭）立刻移除。
     */
    private val finishingSessions: MutableMap<Long, String> = java.util.concurrent.ConcurrentHashMap()

    /** 录制会话自增 ID（用于区分同名路径的先后会话，防止旧收尾回调清掉新会话状态） */
    private val sessionSeq = java.util.concurrent.atomic.AtomicLong(0L)

    /** 当前录制会话（主线程 start/stop / 写线程收尾 与 音频线程 feed 共享）；@Volatile 保证可见性 */
    @Volatile
    private var session: Session? = null

    /** 音频线程入口的快速开关（stop 时立即置 false → 之后到达的 PCM 一律不进队） */
    @Volatile
    private var accepting = false

    /** 上次 start 失败原因（供上层提示） */
    @Volatile
    var lastError: String? = null
        private set

    fun isRecording(): Boolean = session != null

    /** 当前已录时长（ms，按已写目标格式 PCM 字节数与采样率/声道换算；写线程处理每块后更新） */
    fun elapsedMs(): Long = session?.elapsedMs() ?: 0L

    /** 当前已写目标格式 PCM 数据字节数（不含 WAV 头；M4A 为喂入编码器的 PCM 字节数） */
    fun bytesWritten(): Long = session?.dataBytes ?: 0L

    /** 当前输出文件绝对路径（未在录制时为空） */
    fun currentPath(): String = session?.file?.absolutePath ?: ""

    /** 指定路径是否仍被录制占用（正在录制或已停止但写线程正在收尾） */
    fun isPathBusy(path: String): Boolean =
        path.isNotBlank() && (session?.file?.absolutePath == path || finishingSessions.containsValue(path))

    /** 是否有已停止、尚在收尾等待回调的录制会话 */
    fun hasPendingFinish(): Boolean = finishingSessions.isNotEmpty()

    /** 当前录制会话 ID（未录制时返回 0）；启动后立即读取用于绑定节目分段与收尾回调 */
    fun currentSessionId(): Long = session?.id ?: 0L

    /** 当前会话的输出配置（未录制时返回空/0，供上层写临时元数据用） */
    fun currentFormat(): String = session?.formatNow() ?: ""

    fun currentSampleRate(): Int = session?.outRateNow() ?: 0

    fun currentChannels(): Int = session?.outChannelsNow() ?: 0

    fun currentBitrateKbps(): Int = session?.bitrateKbpsNow() ?: 0

    /** 录音目录所在分区的可用字节数 */
    fun freeBytes(ctx: Context): Long = runCatching {
        val dir = File(ctx.applicationContext.filesDir, RecordingMeta.DIR)
        if (!dir.exists()) dir.mkdirs()
        StatFs(dir.absolutePath).availableBytes
    }.getOrDefault(Long.MAX_VALUE)

    /** 开始录制当前电台；返回 Started(path, sessionId)，失败返回 null（原因见 [lastError]） */
    fun start(ctx: Context, stationName: String, config: RecConfig): Started? {
        synchronized(lock) {
            session?.let { return Started(it.file.absolutePath, it.id) } // 已在录制：幂等返回现有会话
            lastError = null
            val dir = File(ctx.applicationContext.filesDir, RecordingMeta.DIR)
            if (!dir.exists() && !dir.mkdirs()) {
                lastError = "无法创建录制目录"
                return null
            }
            val fmt = RecFormat.of(config.format)
            val now = System.currentTimeMillis()
            var file = File(dir, RecordingMeta.fileName(stationName, now, fmt))
            var seq = 2
            while (file.exists()) {
                if (seq > 99) {
                    lastError = "同名录音过多"
                    return null
                }
                file = File(dir, RecordingMeta.fileName(stationName, now, fmt, seq))
                seq++
            }
            val sid = sessionSeq.incrementAndGet()
            val s = Session(file, stationName, now, config, sid, onFinished) { ended ->
                // 写线程正常/异常结束：若它仍是当前会话则清空会话状态（用户 stop 已提前置空则不覆盖新状态）
                synchronized(lock) {
                    if (session === ended) {
                        session = null
                        accepting = false
                    }
                }
            }
            if (!s.startThread()) {
                lastError = "无法启动录音线程"
                s.abortSink()
                runCatching { file.delete() }
                return null
            }
            session = s
            accepting = true
            return Started(file.absolutePath, sid)
        }
    }

    /** 音频线程调用（仅主播放器 PCM 旁路）：活跃时把 PCM 拷贝入队，由写线程转码并落盘 */
    fun feed(data: ByteArray, size: Int, channels: Int, sampleRate: Int, encoding: Int) {
        if (!accepting || size <= 0) return
        val n = size.coerceAtMost(data.size)
        if (n <= 0) return
        val s = session ?: return
        s.offer(data, n, channels, sampleRate, encoding)
    }

    /** 停止录制并异步收尾（写完队列、回填 WAV 头 / 写 M4A moov、关闭文件）；结果经 [onFinished] 回调 */
    fun stop() {
        val s = synchronized(lock) {
            accepting = false
            val cur = session
            if (cur != null) finishingSessions[cur.id] = cur.file.absolutePath // 先在锁内置「收尾中」，避免清空 session 后的极小窗口被扫描当作普通文件
            session = null
            cur
        } ?: return
        s.requestStop()
    }

    private fun markFinishing(id: Long, path: String) {
        finishingSessions[id] = path
    }

    private fun clearFinishing(id: Long) {
        finishingSessions.remove(id)
    }

    /**
     * 投递结束事件到主线程：投递时先捕获当前监听者（即使随后单例上的监听被清空/替换也不会丢本次回调）；
     * 到主线程执行时文件已关闭收尾完成，先解除本会话的「收尾中」占用，再调用监听（这样监听里触发的列表刷新扫描
     * 能立刻看到新录音），按 sessionId 移除不会误删同名新会话的占用。
     */
    private fun dispatch(f: Finished, listener: ((Finished) -> Unit)?) {
        val posted = runCatching {
            mainHandler.post {
                finishingSessions.remove(f.sessionId)
                runCatching { listener?.invoke(f) }
            }
            true
        }.getOrDefault(false)
        // 主线程 Looper 已退出/投递失败：立即解除占用，避免 isPathBusy 永久 true
        if (!posted) clearFinishing(f.sessionId)
    }

    /** 输出落盘抽象：WAV 与 M4A 两种容器共用写线程流程 */
    private interface PcmSink {
        fun open(): Boolean
        fun write(pcm: ByteArray): Boolean
        fun flush(): Boolean
        fun finish(): Boolean
        fun abort()
        val dataBytes: Long
        /** 取走一次性的收尾告警（如 M4A 末尾未完全写出），无则 null */
        fun takeWarning(): String? = null
    }

    private class WavSink(
        private val wav: WavFile,
        private val sampleRate: Int,
        private val channels: Int,
    ) : PcmSink {
        override fun open(): Boolean {
            if (!wav.open()) return false
            if (!wav.flushHeader(sampleRate, channels)) { // 先写一份 data=0 的有效头
                wav.close()
                return false
            }
            return true
        }

        override fun write(pcm: ByteArray): Boolean = wav.writePcm16(pcm)

        override fun flush(): Boolean = wav.flushHeader(sampleRate, channels)

        override fun finish(): Boolean {
            val ok = wav.flushHeader(sampleRate, channels)
            wav.close()
            return ok
        }

        override fun abort() = wav.close()

        override val dataBytes: Long get() = wav.dataBytes
    }

    private class M4aSink(private val writer: M4aWriter) : PcmSink {
        override fun open(): Boolean = writer.open()

        override fun write(pcm: ByteArray): Boolean = writer.write(pcm)

        override fun flush(): Boolean = writer.flush()

        override fun finish(): Boolean = writer.finish()

        override fun abort() = writer.abort()

        override val dataBytes: Long get() = writer.pcmBytesFed

        override fun takeWarning(): String? = writer.takeWarning()
    }

    private class Chunk(val buf: ByteArray, val size: Int, val channels: Int, val sampleRate: Int, val encoding: Int)

    private class Session(
        val file: File,
        val stationName: String,
        val createdAtMs: Long,
        val config: RecConfig,
        val id: Long,
        /** 启动时绑定的收尾监听：始终投递给发起本次录制的 ViewModel 实例（即使随后单例监听被新实例替换） */
        private val finishListener: ((Finished) -> Unit)?,
        private val onEnded: (Session) -> Unit,
    ) {
        @Volatile
        var stopRequested = false

        @Volatile
        var dataBytes = 0L

        /** 音频源（解码旁路）的采样率/声道：中途变化则自动结束（不混入不同来源的流） */
        @Volatile
        private var srcSampleRate = 0

        @Volatile
        private var srcChannels = 0

        /** 目标输出采样率/声道（录制设置决定；首块数据后确定） */
        @Volatile
        private var outSampleRate = 0

        @Volatile
        private var outChannels = 0

        @Volatile
        private var dropped = false

        private val started = AtomicBoolean(false)
        private val queue = ArrayBlockingQueue<Chunk>(QUEUE_CAPACITY)
        private val pool = ConcurrentLinkedQueue<ByteArray>()
        private var sink: PcmSink? = null
        private var resampler: PcmResampler? = null

        fun outRateNow(): Int = outSampleRate

        fun outChannelsNow(): Int = outChannels

        private val format: String = RecFormat.of(config.format)

        fun formatNow(): String = format

        fun bitrateKbpsNow(): Int = if (format == RecFormat.M4A) config.aacBitrateKbps else 0

        fun startThread(): Boolean {
            if (!started.compareAndSet(false, true)) return false
            return runCatching {
                val t = Thread({ runLoop() }, "chunlei-rec")
                t.isDaemon = true
                t.start()
                true
            }.getOrDefault(false)
        }

        fun abortSink() {
            runCatching { sink?.abort() }
            sink = null
        }

        fun elapsedMs(): Long {
            val sr = outSampleRate
            val ch = outChannels
            if (sr <= 0 || ch <= 0) return 0L
            return dataBytes * 1000L / (sr.toLong() * ch * 2L)
        }

        /** 音频线程入口：只做内存拷贝 + 非阻塞入队（绝不阻塞音频线程） */
        fun offer(data: ByteArray, size: Int, ch: Int, sr: Int, enc: Int) {
            if (stopRequested) return
            var buf = pool.poll()
            if (buf == null || buf.size < size) {
                if (buf != null && buf.size <= MAX_POOLED_BUF) pool.offer(buf)
                buf = ByteArray(maxOf(size, MIN_BUF))
            }
            System.arraycopy(data, 0, buf, 0, size)
            val c = Chunk(buf, size, ch, sr, enc)
            if (!queue.offer(c)) {
                dropped = true
                recycle(buf)
            }
        }

        private fun recycle(buf: ByteArray) {
            if (buf.size <= MAX_POOLED_BUF && pool.size < QUEUE_CAPACITY) pool.offer(buf)
        }

        fun requestStop() {
            stopRequested = true
        }

        private fun openSink(dstRate: Int, dstCh: Int): PcmSink? {
            return if (format == RecFormat.M4A) {
                val w = M4aSink(M4aWriter(file, dstRate, dstCh, config.aacBitrateKbps * 1000))
                if (w.open()) w else null
            } else {
                val w = WavSink(WavFile(file), dstRate, dstCh)
                if (w.open()) w else null
            }
        }

        private fun runLoop() {
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
            val isM4a = format == RecFormat.M4A
            var fmtSet = false
            var autoNote = ""
            var failure = ""
            var finishWarn = ""
            var lastFlush = 0L
            var finishedOk = false
            try {
                while (true) {
                    val c = queue.poll(POLL_WAIT_MS, TimeUnit.MILLISECONDS)
                    if (c == null) {
                        if (stopRequested) break
                        continue
                    }
                    if (!fmtSet) {
                        if (!PcmConvert.isSupported(c.encoding)) {
                            failure = "音频编码不受支持"
                            recycle(c.buf)
                            break
                        }
                        val sSrc = c.sampleRate.coerceAtLeast(8000)
                        val cSrc = c.channels.coerceAtLeast(1)
                        val sDstRaw = if (config.sampleRate > 0) config.sampleRate else sSrc
                        // 「跟随原流」遇到 >48k 的源（如 96k）：M4A/AAC-LC 不支持，自动改采 48k（经重采样器转换）
                        val sDst = if (isM4a && sDstRaw > 48000) 48000 else sDstRaw
                        val cDst = config.channels.coerceIn(1, 2)
                        if (sDst !in 8000..96000) {
                            failure = "采样率不受支持（$sDstRaw Hz）"
                            recycle(c.buf)
                            break
                        }
                        val opened = openSink(sDst, cDst)
                        if (opened == null) {
                            failure = if (isM4a) "无法创建 M4A 录音文件" else "无法创建录音文件"
                            recycle(c.buf)
                            break
                        }
                        sink = opened
                        resampler = if (sSrc != sDst) PcmResampler(sSrc, sDst, cDst) else null
                        srcSampleRate = sSrc
                        srcChannels = cSrc
                        outSampleRate = sDst
                        outChannels = cDst
                        fmtSet = true
                        lastFlush = System.currentTimeMillis()
                    } else {
                        // 中途换到不同采样率/声道的源流：立即自动收尾（已录内容保留），不混入不同来源的流
                        if (c.sampleRate.coerceAtLeast(8000) != srcSampleRate || c.channels.coerceAtLeast(1) != srcChannels) {
                            autoNote = "音频格式变化"
                            recycle(c.buf)
                            break
                        }
                        if (!PcmConvert.isSupported(c.encoding)) {
                            autoNote = "音频编码变化"
                            recycle(c.buf)
                            break
                        }
                    }
                    var pcm = PcmConvert.toPcm16(c.buf, c.size, c.encoding)
                    recycle(c.buf)
                    if (pcm != null && pcm.isNotEmpty()) {
                        if (srcChannels != outChannels) pcm = PcmChannels.convert(pcm, srcChannels, outChannels)
                        val rs = resampler
                        if (rs != null) pcm = rs.process(pcm)
                        if (pcm.isNotEmpty()) {
                            val s = sink
                            if (s == null || !s.write(pcm)) {
                                failure = "写入录音文件失败"
                                break
                            }
                            dataBytes = s.dataBytes
                        }
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastFlush >= HEADER_FLUSH_MS) {
                        val s = sink
                        if (s != null && !s.flush()) {
                            failure = "写入录音文件失败"
                            break
                        }
                        lastFlush = now
                        if (elapsedMs() >= RecordingMeta.MAX_DURATION_MS) {
                            autoNote = "已达单段最长 2 小时"
                            break
                        }
                        if (freeBytesOnDevice() < RecordingMeta.LOW_FREE_BYTES) {
                            autoNote = "存储空间不足"
                            break
                        }
                    }
                }
            } catch (t: Throwable) {
                failure = "写入失败：" + (t.message ?: t.javaClass.simpleName)
            }

            // 收尾：先冲掉重采样器尾音 → 回填/写 moov 收尾 → 关闭文件。
            // 整段用 try/finally 兜底：收尾中任何异常都不得跳过 onEnded（否则会话状态会残留导致无法再录音）
            val s = sink
            try {
                if (fmtSet && failure.isEmpty() && s != null) {
                    val tail = resampler?.flush()
                    if (tail != null && tail.isNotEmpty()) {
                        if (!s.write(tail)) failure = "写入录音文件失败" else dataBytes = s.dataBytes
                    }
                }
                if (fmtSet && s != null && dataBytes > 0L) {
                    if (failure.isEmpty()) {
                        if (s.finish()) {
                            finishedOk = true
                            s.takeWarning()?.let { finishWarn = it }
                        } else {
                            failure = "写入录音文件失败"
                            finishWarn = s.takeWarning().orEmpty()
                        }
                    } else {
                        s.abort()
                    }
                } else {
                    s?.abort()
                }
            } catch (t: Throwable) {
                if (failure.isEmpty()) failure = "写入失败：" + (t.message ?: t.javaClass.simpleName)
                runCatching { s?.abort() }
            } finally {
                sink = null
                val totalSize = runCatching { file.length() }.getOrDefault(0L)
                val dur = if (fmtSet) elapsedMs() else 0L
                // WAV：只要写过数据即使收尾失败也可按已回填头/实际长度恢复；M4A：必须写成功 moov 才能播放
                val hadAudio = if (isM4a) dataBytes > 0L && finishedOk else dataBytes > 0L
                // 先标记路径仍在收尾（自动结束路径没有走 stop()），直到主线程回调执行完才移出「收尾中」集合
                markFinishing(id, file.absolutePath)
                var ended = false
                try {
                    onEnded(this)
                    ended = true
                    if (!hadAudio) runCatching { file.delete() } // 没录到可播放音频：不留空壳/坏文件
                    val note = buildString {
                        if (failure.isNotEmpty()) append(failure)
                        if (dropped) {
                            if (isNotEmpty()) append("；")
                            append("缓冲不足，部分音频丢失")
                        }
                        if (autoNote.isNotEmpty()) {
                            if (isNotEmpty()) append("；")
                            append(autoNote)
                        }
                        if (finishWarn.isNotEmpty()) {
                            if (isNotEmpty()) append("；")
                            append(finishWarn)
                        }
                    }
                    dispatch(
                        Finished(
                            sessionId = id,
                            path = file.absolutePath,
                            stationName = stationName,
                            createdAtMs = createdAtMs,
                            durationMs = dur,
                            sizeBytes = if (hadAudio) totalSize else 0L,
                            hasAudio = hadAudio,
                            auto = autoNote.isNotEmpty() || failure.isNotEmpty(),
                            note = note,
                            format = format,
                            sampleRate = outSampleRate,
                            channels = outChannels,
                            bitrateKbps = if (isM4a) config.aacBitrateKbps else 0,
                        ),
                        finishListener,
                    )
                } catch (t: Throwable) {
                    // 极端异常兜底：解除「收尾中」占用并复位会话，避免 isPathBusy 永久为 true / 会话残留
                    clearFinishing(id)
                    if (!ended) runCatching { onEnded(this) }
                }
            }
        }

        private fun freeBytesOnDevice(): Long = runCatching {
            StatFs(file.parentFile?.absolutePath ?: file.absolutePath).availableBytes
        }.getOrDefault(Long.MAX_VALUE)
    }
}
