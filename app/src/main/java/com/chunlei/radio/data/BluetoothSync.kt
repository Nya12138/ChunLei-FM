package com.chunlei.radio.data

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothServerSocket
import android.bluetooth.BluetoothSocket
import java.io.EOFException
import java.io.InputStream
import java.util.UUID
import kotlin.concurrent.thread

/**
 * 蓝牙同步：设备之间通过 RFCOMM 直传「备份 JSON」（收藏 / 隐藏 / 自定义电台 / 主题 / 首页芯片 / 预设 / 线路等全部设置）。
 *
 * 流程：接收方点「等待接收」（开 ServerSocket）→ 发送方选已配对设备点「发送」→
 * 协议：4 字节大端长度 + UTF-8 JSON。
 * 两台设备需先在系统里配对（同一 SPP UUID 才能建链）。
 */
object BluetoothSync {

    private val SVC_UUID: UUID = UUID.fromString("6f1b2c3d-4e5f-4a6b-8c7d-9e0f1a2b3c4d")
    private const val SVC_NAME = "ChunLeiRadioSync"

    @Suppress("DEPRECATION")
    fun adapter(): BluetoothAdapter? = try {
        BluetoothAdapter.getDefaultAdapter()
    } catch (e: Throwable) {
        null
    }

    /** 已配对设备（需 BLUETOOTH_CONNECT 权限，无权限返回空） */
    @SuppressLint("MissingPermission")
    fun bonded(): List<BluetoothDevice> = try {
        adapter()?.bondedDevices?.toList()?.sortedBy { it.name ?: "" } ?: emptyList()
    } catch (e: Throwable) {
        emptyList()
    }

    @SuppressLint("MissingPermission")
    fun deviceName(d: BluetoothDevice): String = try {
        d.name ?: d.address ?: "未知设备"
    } catch (e: Throwable) {
        d.address ?: "未知设备"
    }

    /** 发送：连接目标设备并把 payload 写过去 */
    @SuppressLint("MissingPermission")
    fun send(device: BluetoothDevice, payload: String, onResult: (Boolean, String) -> Unit) {
        thread(name = "bt-send") {
            var sock: BluetoothSocket? = null
            try {
                sock = device.createRfcommSocketToServiceRecord(SVC_UUID)
                sock.connect()
                val out = sock.outputStream
                val bytes = payload.toByteArray(Charsets.UTF_8)
                out.write(
                    byteArrayOf(
                        (bytes.size ushr 24).toByte(),
                        (bytes.size ushr 16).toByte(),
                        (bytes.size ushr 8).toByte(),
                        bytes.size.toByte(),
                    )
                )
                out.write(bytes)
                out.flush()
                runCatching { sock.close() }
                onResult(true, "已发送 ${bytes.size / 1024}KB")
            } catch (e: Throwable) {
                runCatching { sock?.close() }
                onResult(false, e.message ?: "发送失败（对方未在等待，或未配对）")
            }
        }
    }

    private var server: BluetoothServerSocket? = null

    /** 开始等待接收（阻塞在后台线程）；stopReceive 可中断 */
    @SuppressLint("MissingPermission")
    fun startReceive(onPayload: (String) -> Unit, onError: (String) -> Unit) {
        stopReceive()
        thread(name = "bt-recv") {
            var sock: BluetoothSocket? = null
            try {
                val ad = adapter()
                if (ad == null) {
                    onError("本机没有蓝牙适配器")
                    return@thread
                }
                val srv = ad.listenUsingRfcommWithServiceRecord(SVC_NAME, SVC_UUID)
                server = srv
                sock = srv.accept()
                val ins: InputStream = sock.inputStream
                val len = ByteArray(4)
                readFully(ins, len)
                val size = ((len[0].toInt() and 0xFF) shl 24) or
                    ((len[1].toInt() and 0xFF) shl 16) or
                    ((len[2].toInt() and 0xFF) shl 8) or
                    (len[3].toInt() and 0xFF)
                if (size <= 0 || size > 32 * 1024 * 1024) throw IllegalStateException("数据包异常（$size 字节）")
                val buf = ByteArray(size)
                readFully(ins, buf)
                val text = String(buf, Charsets.UTF_8)
                runCatching { sock.close() }
                runCatching { srv.close() }
                server = null
                onPayload(text)
            } catch (e: Throwable) {
                runCatching { sock?.close() }
                runCatching { server?.close() }
                server = null
                onError(e.message ?: "接收失败")
            }
        }
    }

    private fun readFully(ins: InputStream, buf: ByteArray) {
        var off = 0
        while (off < buf.size) {
            val n = ins.read(buf, off, buf.size - off)
            if (n < 0) throw EOFException("连接已关闭")
            off += n
        }
    }

    fun stopReceive() {
        runCatching { server?.close() }
        server = null
    }
}
