package com.chunlei.radio.player

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** WAV 头构造/解析 + PCM 采样格式转换 + WavFile 文件读写纯逻辑单测（无 Android / Media3 依赖） */
class RecordingFormatTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private fun u16(b: ByteArray, off: Int): Int =
        (b[off].toInt() and 0xFF) or ((b[off + 1].toInt() and 0xFF) shl 8)

    private fun u32(b: ByteArray, off: Int): Long =
        (b[off].toLong() and 0xFF) or
            ((b[off + 1].toLong() and 0xFF) shl 8) or
            ((b[off + 2].toLong() and 0xFF) shl 16) or
            ((b[off + 3].toLong() and 0xFF) shl 24)

    private fun i16(b: ByteArray, off: Int): Int {
        val lo = b[off].toInt() and 0xFF
        val hi = b[off + 1].toInt()
        return ((hi shl 8) or lo).toShort().toInt()
    }

    @Test
    fun wavHeaderMatchesStandard44ByteLayout() {
        val h = WavHeader.build(44100, 2, 1_000_000L)
        assertEquals(44, h.size)
        assertEquals("RIFF", String(h, 0, 4, Charsets.US_ASCII))
        assertEquals(36L + 1_000_000L, u32(h, 4))
        assertEquals("WAVE", String(h, 8, 4, Charsets.US_ASCII))
        assertEquals("fmt ", String(h, 12, 4, Charsets.US_ASCII))
        assertEquals(16L, u32(h, 16))
        assertEquals(1, u16(h, 20)) // PCM
        assertEquals(2, u16(h, 22)) // channels
        assertEquals(44100L, u32(h, 24))
        assertEquals((44100 * 2 * 2).toLong(), u32(h, 28)) // byteRate
        assertEquals(4, u16(h, 32)) // blockAlign
        assertEquals(16, u16(h, 34)) // bits per sample
        assertEquals("data", String(h, 36, 4, Charsets.US_ASCII))
        assertEquals(1_000_000L, u32(h, 40))
    }

    @Test
    fun wavHeaderMono8kAndZeroDataAndClampHugeSize() {
        val mono = WavHeader.build(8000, 1, 0L)
        assertEquals(1, u16(mono, 22))
        assertEquals(8000L, u32(mono, 24))
        assertEquals(16000L, u32(mono, 28))
        assertEquals(2, u16(mono, 32))
        assertEquals(0L, u32(mono, 40))
        assertEquals(36L, u32(mono, 4))
        // 超长数据被夹到 RIFF 32 位长度上限内；异常采样率/声道被兜底
        val huge = WavHeader.build(0, 0, Long.MAX_VALUE)
        assertEquals(0xFFFFFFFFL - 36L, u32(huge, 40))
        assertEquals(0xFFFFFFFFL, u32(huge, 4))
        assertEquals(8000L, u32(huge, 24))
        assertEquals(1, u16(huge, 22))
    }

    @Test
    fun durationFromDeclaredHeaderSize() {
        assertEquals(1000L, WavHeader.durationMs(WavHeader.build(44100, 2, 176_400L), 44L + 176_400L))
        assertEquals(1000L, WavHeader.durationMs(WavHeader.build(8000, 1, 16_000L), 44L + 16_000L))
        assertEquals(10_000L, WavHeader.durationMs(WavHeader.build(48000, 2, 1_920_000L), 44L + 1_920_000L))
    }

    @Test
    fun durationFallsBackToActualFileSizeWhenDeclaredZeroOrTruncated() {
        // 声明长度为 0（异常退出没来得及回填）→ 按实际文件长度
        val zeroDecl = WavHeader.build(44100, 2, 0L)
        assertEquals(1000L, WavHeader.durationMs(zeroDecl, 44L + 176_400L))
        assertEquals(0L, WavHeader.durationMs(zeroDecl, 44L))
        // 声明长度大于实际文件（写到一半被杀）→ 按实际字节数
        val big = WavHeader.build(44100, 2, 1_000_000L)
        assertEquals(5000L, WavHeader.durationMs(big, 44L + 882_000L))
    }

    @Test
    fun durationRejectsNonWavAndShortInput() {
        assertEquals(0L, WavHeader.durationMs(ByteArray(0), 100L))
        assertEquals(0L, WavHeader.durationMs(ByteArray(43), 100L))
        assertEquals(0L, WavHeader.durationMs(ByteArray(44), 100L))
        val badFmt = WavHeader.build(44100, 2, 176_400L).also { it[12] = 'x'.code.toByte() }
        assertEquals(0L, WavHeader.durationMs(badFmt, 44L + 176_400L))
        val badData = WavHeader.build(44100, 2, 176_400L).also { it[36] = 'x'.code.toByte() }
        assertEquals(0L, WavHeader.durationMs(badData, 44L + 176_400L))
    }

    @Test
    fun pcm16PassThroughAlignsAndHonoursSize() {
        val src = byteArrayOf(1, 2, 3, 4, 5, 6, 7, 8)
        assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5, 6), PcmConvert.toPcm16(src, 6, PcmConvert.ENC_PCM_16BIT))
        // 非偶数长度：尾部半样本被截掉
        assertArrayEquals(byteArrayOf(1, 2, 3, 4), PcmConvert.toPcm16(src, 5, PcmConvert.ENC_PCM_16BIT))
        // size 大于源数组：按源数组长度
        assertEquals(8, PcmConvert.toPcm16(src, 32, PcmConvert.ENC_PCM_16BIT)!!.size)
        assertEquals(0, PcmConvert.toPcm16(src, 1, PcmConvert.ENC_PCM_16BIT)!!.size)
    }

    @Test
    fun pcm8BitExpandsToSigned16Bit() {
        // 0x80=128→0 · 0x7F=127→-256 · 0x00=-32768 · 0x81=129→+256
        val src = byteArrayOf(0x80.toByte(), 0x7F, 0x00, 0x81.toByte())
        val out = PcmConvert.toPcm16(src, src.size, PcmConvert.ENC_PCM_8BIT)!!
        assertEquals(8, out.size)
        assertEquals(0, i16(out, 0))
        assertEquals(-256, i16(out, 2))
        assertEquals(-32768, i16(out, 4))
        assertEquals(256, i16(out, 6))
    }

    @Test
    fun floatPcmConvertsClampsNanAndTruncatesPartialTail() {
        val floats = floatArrayOf(0.5f, -1f, 2f, Float.NaN, -0f)
        val buf = ByteBuffer.allocate(floats.size * 4 + 3).order(ByteOrder.LITTLE_ENDIAN)
        for (f in floats) buf.putFloat(f)
        buf.put(byteArrayOf(9, 9, 9)) // 非整帧尾部
        val src = buf.array()
        val out = PcmConvert.toPcm16(src, src.size, PcmConvert.ENC_PCM_FLOAT)!!
        assertEquals(floats.size * 2, out.size)
        assertEquals(16384, i16(out, 0)) // 0.5 * 32767 = 16383.5 → 四舍五入
        assertEquals(-32767, i16(out, 2))
        assertEquals(32767, i16(out, 4)) // 2.0 被夹到 1.0
        assertEquals(0, i16(out, 6)) // NaN → 静音
        assertEquals(0, i16(out, 8)) // -0.0 → 0
    }

    @Test
    fun unsupportedEncodingsAreRejected() {
        assertTrue(PcmConvert.isSupported(PcmConvert.ENC_PCM_16BIT))
        assertTrue(PcmConvert.isSupported(PcmConvert.ENC_PCM_8BIT))
        assertTrue(PcmConvert.isSupported(PcmConvert.ENC_PCM_FLOAT))
        assertTrue(!PcmConvert.isSupported(0))
        assertTrue(!PcmConvert.isSupported(21)) // 24-bit
        assertTrue(!PcmConvert.isSupported(22)) // 32-bit
        assertNull(PcmConvert.toPcm16(ByteArray(8), 8, 21))
        // 与 Media3 C.ENCODING_PCM_* 常量口径一致
        assertEquals(2, PcmConvert.ENC_PCM_16BIT)
        assertEquals(3, PcmConvert.ENC_PCM_8BIT)
        assertEquals(4, PcmConvert.ENC_PCM_FLOAT)
    }

    @Test
    fun wavFileWritesHeaderAndAppendsChunksWithFinalFlush() {
        val f = File(tmp.root, "rec_20261225-103000.wav")
        val sink = WavFile(f)
        assertTrue(sink.open())
        assertEquals(44L, f.length())
        // 首块前先回填头（此刻 dataBytes=0），再写两块 PCM
        assertTrue(sink.flushHeader(44100, 2))
        val chunk = ByteArray(88_200) { ((it % 251) - 125).toByte() } // 0.5s 44.1k 立体声 16-bit
        assertTrue(sink.writePcm16(chunk))
        assertTrue(sink.writePcm16(chunk))
        assertEquals(176_400L, sink.dataBytes)
        assertEquals(44L + 176_400L, sink.fileSize())
        assertTrue(sink.flushHeader(44100, 2))
        sink.close()

        val all = f.readBytes()
        assertEquals(44 + 176_400, all.size)
        val head = all.copyOfRange(0, 44)
        assertEquals("RIFF", String(head, 0, 4, Charsets.US_ASCII))
        assertEquals(36L + 176_400L, u32(head, 4))
        assertEquals("data", String(head, 36, 4, Charsets.US_ASCII))
        assertEquals(176_400L, u32(head, 40))
        assertArrayEquals(chunk, all.copyOfRange(44, 44 + 88_200))
        assertArrayEquals(chunk, all.copyOfRange(44 + 88_200, 44 + 176_400))
        // 解析器算出的时长与数据量一致（2 × 0.5s = 1s）
        assertEquals(1000L, WavHeader.durationMs(head, all.size.toLong()))
        // 关闭后不可再写入
        assertFalse(sink.writePcm16(chunk))
    }

    @Test
    fun wavFileCrashBeforeFinalFlushStillRecoverableByActualFileSize() {
        val f = File(tmp.root, "crash.wav")
        val sink = WavFile(f)
        assertTrue(sink.open())
        assertTrue(sink.flushHeader(44100, 2)) // 头的 data 长度仍是 0
        assertTrue(sink.writePcm16(ByteArray(176_400))) // 写了 1 秒但未回填头就被「杀掉」
        sink.close()

        val all = f.readBytes()
        val head = all.copyOfRange(0, 44)
        assertEquals(0L, u32(head, 40))
        assertEquals(44 + 176_400, all.size)
        // 解析器按实际文件长度兜底出 1 秒
        assertEquals(1000L, WavHeader.durationMs(head, all.size.toLong()))
    }

    @Test
    fun wavFileReopenTruncatesOldContentAndEmptyWriteIsNoOp() {
        val f = File(tmp.root, "reuse.wav")
        f.writeBytes(ByteArray(100_000) { 7 })
        val sink = WavFile(f)
        assertTrue(sink.open())
        assertEquals(44L, f.length()) // 旧内容被清空，只剩占位头
        assertTrue(sink.writePcm16(ByteArray(0)))
        assertEquals(0L, sink.dataBytes)
        // 未 flush 头时 dataSize=0；写入后再 flush 应更新
        val chunk = ByteArray(4_000) { 1 }
        assertTrue(sink.writePcm16(chunk))
        assertTrue(sink.flushHeader(8000, 1))
        sink.close()
        val all = f.readBytes()
        val head = all.copyOfRange(0, 44)
        assertEquals(4_000L, u32(head, 40))
        assertEquals(250L, WavHeader.durationMs(head, all.size.toLong())) // 4000B / 16000B/s = 0.25s
    }

    @Test
    fun wavInfoParsesRateChannelsAndDuration() {
        val h = WavHeader.build(48000, 1, 96_000L)
        val info = WavHeader.info(h, 44L + 96_000L)!!
        assertEquals(48000, info.sampleRate)
        assertEquals(1, info.channels)
        assertEquals(1000L, info.durationMs) // 96000B ÷ (48000×2B/s) = 1s
        val zero = WavHeader.info(WavHeader.build(44100, 2, 0L), 44L)!!
        assertEquals(44100, zero.sampleRate)
        assertEquals(2, zero.channels)
        assertEquals(0L, zero.durationMs)
        assertNull(WavHeader.info(ByteArray(44), 44L))
        assertNull(WavHeader.info(ByteArray(10), 10L))
        // 非法声道数（0）被拒绝
        val badCh = WavHeader.build(44100, 2, 0L).also { it[22] = 0 }
        assertNull(WavHeader.info(badCh, 44L))
    }

    private fun bytesOf(vararg v: Int): ByteArray {
        val b = ByteArray(v.size * 2)
        var p = 0
        for (x in v) {
            b[p++] = (x and 0xFF).toByte()
            b[p++] = ((x shr 8) and 0xFF).toByte()
        }
        return b
    }

    @Test
    fun pcmChannelsConvertBetweenMonoAndStereo() {
        // mono → stereo：左右复制
        val mono = bytesOf(1000, -2000)
        val ste = PcmChannels.convert(mono, 1, 2)
        assertEquals(8, ste.size)
        assertEquals(1000, i16(ste, 0)); assertEquals(1000, i16(ste, 2))
        assertEquals(-2000, i16(ste, 4)); assertEquals(-2000, i16(ste, 6))
        // stereo → mono：取均值并四舍五入（1 与 2 → 1.5 → 2；-1000 与 -3000 → -2000）
        val stereo = bytesOf(1, 2, -1000, -3000)
        val mo = PcmChannels.convert(stereo, 2, 1)
        assertEquals(4, mo.size)
        assertEquals(2, i16(mo, 0))
        assertEquals(-2000, i16(mo, 2))
        // 声道一致时零拷贝返回原数组
        val same = PcmChannels.convert(stereo, 2, 2)
        assertTrue(same === stereo)
        // 多声道：→ 立体声取前两路；→ 单声道取平均
        val quad = bytesOf(10, 20, 30, 40, 100, 200, 300, 400)
        val q2 = PcmChannels.convert(quad, 4, 2)
        assertEquals(10, i16(q2, 0)); assertEquals(20, i16(q2, 2))
        assertEquals(100, i16(q2, 4)); assertEquals(200, i16(q2, 6))
        val q1 = PcmChannels.convert(quad, 4, 1)
        assertEquals(25, i16(q1, 0)); assertEquals(250, i16(q1, 2))
    }

    private fun sinePcm(frames: Int, rate: Int, freq: Double, amp: Double): ByteArray {
        val out = ByteArray(frames * 2)
        var p = 0
        for (i in 0 until frames) {
            val v = (amp * 32767.0 * kotlin.math.sin(2.0 * Math.PI * freq * i / rate)).toInt()
                .coerceIn(-32768, 32767)
            out[p++] = (v and 0xFF).toByte()
            out[p++] = ((v shr 8) and 0xFF).toByte()
        }
        return out
    }

    @Test
    fun resampler48kTo44k1PreservesLengthAndTone() {
        val frames = 48000 // 1 秒
        val input = sinePcm(frames, 48000, 1000.0, 0.5)
        val rs = PcmResampler(48000, 44100, 1)
        val out = rs.process(input) + rs.flush()
        val outFrames = out.size / 2
        assertEquals(44100, outFrames) // 时长不变
        // 跳过首尾边缘（补零预振铃/尾窗），验 RMS 与 1kHz 正弦相关性
        val from = 64
        val to = outFrames - 64
        var eOut = 0.0
        var corr = 0.0
        var eRef = 0.0
        for (i in from until to) {
            val y = i16(out, i * 2) / 32768.0
            val ref = 0.5 * kotlin.math.sin(2.0 * Math.PI * 1000.0 * i / 44100.0)
            eOut += y * y
            eRef += ref * ref
            corr += y * ref
        }
        val n = (to - from).toDouble()
        val rms = kotlin.math.sqrt(eOut / n)
        assertEquals(0.5 / kotlin.math.sqrt(2.0), rms, 0.02)
        val coeff = corr / kotlin.math.sqrt(eOut * eRef)
        assertTrue("1kHz tone should be preserved, corr=$coeff", coeff > 0.98)
    }

    @Test
    fun resamplerUpsampleStereoKeepsChannelsAndIsChunkInvariant() {
        val frames = 4410 // 0.1s @44.1k
        val input = ByteArray(frames * 4)
        var p = 0
        for (i in 0 until frames) {
            val l = (0.4 * 32767.0 * kotlin.math.sin(2.0 * Math.PI * 440.0 * i / 44100.0)).toInt()
            val r = 3000 // 右声道恒定直流，验证声道独立且直流增益为 1
            input[p++] = (l and 0xFF).toByte()
            input[p++] = ((l shr 8) and 0xFF).toByte()
            input[p++] = (r and 0xFF).toByte()
            input[p++] = ((r shr 8) and 0xFF).toByte()
        }
        // 一次性喂入
        val whole = PcmResampler(44100, 48000, 2)
        val outWhole = whole.process(input) + whole.flush()
        assertEquals(4800 * 4, outWhole.size) // 0.1s @48k 立体声

        // 分块喂入（不规则块大小）→ 与一次性结果逐字节一致
        val chunked = PcmResampler(44100, 48000, 2)
        var outChunked = ByteArray(0)
        var off = 0
        val sizes = intArrayOf(1, 7, 333, 900, 2047)
        var si = 0
        while (off < input.size) {
            val take = minOf(sizes[si % sizes.size] * 4, input.size - off)
            si++
            outChunked += chunked.process(input.copyOfRange(off, off + take))
            off += take
        }
        outChunked += chunked.flush()
        assertArrayEquals(outWhole, outChunked)

        // 稳态区检查：右声道应≈3000（直流不被重采样衰减/漂移）；左声道 440Hz RMS≈0.4/√2
        var eL = 0.0
        var maxDr = 0
        var cnt = 0
        for (i in 40 until 4760) {
            val l = i16(outWhole, i * 4) / 32768.0
            val r = i16(outWhole, i * 4 + 2)
            eL += l * l
            val dr = kotlin.math.abs(r - 3000)
            if (dr > maxDr) maxDr = dr
            cnt++
        }
        val rmsL = kotlin.math.sqrt(eL / cnt)
        assertEquals(0.4 / kotlin.math.sqrt(2.0), rmsL, 0.02)
        assertTrue("right channel DC should stay ~3000, max deviation=$maxDr", maxDr <= 12)
    }

    @Test
    fun resamplerFlushHandlesEmptyAndShortInput() {
        val empty = PcmResampler(48000, 44100, 2)
        assertEquals(0, empty.flush().size)
        // 64 帧 8k 单声道直流 → 上采样到 16k：总输出 round(64×2)=128 帧；中间帧平滑保持≈1000
        val frames = 64
        val input = bytesOf(*IntArray(frames) { 1000 })
        val rs = PcmResampler(8000, 16000, 1)
        val out = rs.process(input) + rs.flush()
        assertEquals(128, out.size / 2)
        for (i in 30..100) {
            assertTrue("frame $i ≈ 1000 but was ${i16(out, i * 2)}", kotlin.math.abs(i16(out, i * 2) - 1000) <= 20)
        }
        // flush 后不再接受数据
        assertEquals(0, rs.process(bytesOf(1, 2)).size)
        assertEquals(0, rs.flush().size)
    }

    @Test
    fun encodingConstantsMatchMedia3Values() {
        // 与 Media3 C.ENCODING_PCM_* 对齐，防止旁路输入格式常量漂移（悬浮依赖可 JVM 访问的常量类）
        assertEquals(androidx.media3.common.C.ENCODING_PCM_16BIT, PcmConvert.ENC_PCM_16BIT)
        assertEquals(androidx.media3.common.C.ENCODING_PCM_8BIT, PcmConvert.ENC_PCM_8BIT)
        assertEquals(androidx.media3.common.C.ENCODING_PCM_FLOAT, PcmConvert.ENC_PCM_FLOAT)
    }

    @Test
    fun pcmConvertHandlesNegativeOrTinySizesAndPartialFrames() {
        val src = ByteArray(10) { (it + 1).toByte() }
        assertEquals(0, PcmConvert.toPcm16(src, -5, PcmConvert.ENC_PCM_16BIT)!!.size)
        assertEquals(0, PcmConvert.toPcm16(src, -1, PcmConvert.ENC_PCM_FLOAT)!!.size)
        assertEquals(0, PcmConvert.toPcm16(src, 0, PcmConvert.ENC_PCM_8BIT)!!.size)
        // float：7 字节 = 1 整帧(4B)+3 字节尾 → 只转换 1 个样本（2 字节）
        assertEquals(2, PcmConvert.toPcm16(src, 7, PcmConvert.ENC_PCM_FLOAT)!!.size)
        // 8-bit：每个字节一个样本
        assertEquals(20, PcmConvert.toPcm16(src, 10, PcmConvert.ENC_PCM_8BIT)!!.size)
        // PcmChannels 非整帧尾部丢弃
        val partialStereo = bytesOf(1000, 3000) + byteArrayOf(9) // 5 字节 = 1 帧 + 1 字节残片
        val mono = PcmChannels.convert(partialStereo, 2, 1)
        assertEquals(2, mono.size)
        assertEquals(2000, i16(mono, 0))
    }

    @Test
    fun wavInfoRejectsNon16BitMismatchedHeaderFields() {
        val good = WavHeader.build(44100, 2, 176_400L)
        assertTrue(WavHeader.info(good, 44L + 176_400L) != null)
        // bitsPerSample = 24
        val bits24 = good.copyOf().also { it[34] = 24 }
        assertNull(WavHeader.info(bits24, 44L + 176_400L))
        // audioFormat = 3 (float)
        val fl = good.copyOf().also { it[20] = 3 }
        assertNull(WavHeader.info(fl, 44L + 176_400L))
        // byteRate 与采样率×blockAlign 不一致
        val badRate = good.copyOf().also { it[28] = (it[28] + 1).toByte() }
        assertNull(WavHeader.info(badRate, 44L + 176_400L))
        // fmt 长度不是 16
        val badFmtLen = good.copyOf().also { it[16] = 18 }
        assertNull(WavHeader.info(badFmtLen, 44L + 176_400L))
        // 采样率上界
        val tooHigh = WavHeader.build(44100, 2, 0L).also {
            val sr = 400_000
            it[24] = (sr and 0xFF).toByte()
            it[25] = ((sr shr 8) and 0xFF).toByte()
            it[26] = ((sr shr 16) and 0xFF).toByte()
            it[27] = ((sr shr 24) and 0xFF).toByte()
        }
        assertNull(WavHeader.info(tooHigh, 44L))
    }

    @Test
    fun resamplerRejectsInvalidParameters() {
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { PcmResampler(0, 44100, 1) }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { PcmResampler(44100, 0, 1) }
        org.junit.Assert.assertThrows(IllegalArgumentException::class.java) { PcmResampler(44100, 48000, 3) }
    }

    @Test
    fun resamplerDownsampleIsChunkInvariantAndKeepsDuration() {
        val frames = 4800 // 0.1s @48k
        val input = sinePcm(frames, 48000, 440.0, 0.4)
        val whole = PcmResampler(48000, 44100, 1)
        val outWhole = whole.process(input) + whole.flush()
        assertEquals(4410 * 2, outWhole.size) // round(4800 × 44100 / 48000) = 4410 帧

        // 分块喂入（走 compact 丢弃旧帧的路径）→ 与一次性结果逐字节一致
        val chunked = PcmResampler(48000, 44100, 1)
        var outChunked = ByteArray(0)
        val sizes = intArrayOf(1, 13, 250, 777, 1024)
        var off = 0
        var si = 0
        while (off < input.size) {
            val take = minOf(sizes[si % sizes.size] * 2, input.size - off)
            si++
            outChunked += chunked.process(input.copyOfRange(off, off + take))
            off += take
        }
        outChunked += chunked.flush()
        assertArrayEquals(outWhole, outChunked)
    }

    @Test
    fun riffTwoHourLimitFitsFor48kStereoToo() {
        // 2 小时 48k 立体声 16-bit = 1.382GB；96k 立体声 = 2.765GB，均小于 RIFF 32 位长度上限
        val maxMs = 2L * 60 * 60 * 1000
        assertTrue(96_000L * 2 * 2 * (maxMs / 1000L) < 0xFFFFFFFFL - 36L)
    }
}
