package com.frogstudio.hardware

import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbManager
import com.hoho.android.usbserial.driver.UsbSerialDriver
import com.hoho.android.usbserial.driver.UsbSerialPort
import com.hoho.android.usbserial.driver.UsbSerialProber
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException
import java.nio.charset.StandardCharsets
import kotlin.math.abs

data class MoveResult(
    val positionNm: Long,
    val targetNm: Long,
    val attempts: Int,
    val retries: Int
)

class SmarActMcsClient(
    private val usbManager: UsbManager
) {
    companion object {
        const val BAUD_RATE = 115200
        const val ENVELOPE_NM = 12_000_000L
        const val MAX_MOVE_NM = 2_000_000L
        const val TOLERANCE_NM = 100L
        const val STABILITY_NM = 20L
        private val POS_REGEX = Regex("^:P0,(-?\\d+)$")
        private val ACK_REGEX = Regex("^:E(?:0|-1),0$")
    }

    private val mutex = Mutex()
    private var port: UsbSerialPort? = null
    private val readBuf = ByteArray(256)
    private var partial = StringBuilder()

    val isConnected: Boolean get() = port != null

    fun findSerialDrivers(): List<UsbSerialDriver> =
        UsbSerialProber.getDefaultProber().findAllDrivers(usbManager)

    fun findFirstDevice(): UsbDevice? =
        findSerialDrivers().firstOrNull()?.device

    suspend fun connect(driver: UsbSerialDriver): Long = mutex.withLock {
        closeLocked()
        val conn = usbManager.openDevice(driver.device)
            ?: throw IOException("Failed to open serial USB device (check permission).")
        val serialPort = driver.ports.firstOrNull()
            ?: throw IOException("No serial ports on selected USB adapter.")
        serialPort.open(conn)
        serialPort.setParameters(BAUD_RATE, 8, UsbSerialPort.STOPBITS_1, UsbSerialPort.PARITY_NONE)
        port = serialPort
        partial.clear()
        try {
            readPositionLocked()
        } catch (t: Throwable) {
            closeLocked()
            throw t
        }
    }

    suspend fun readPositionNm(): Long = mutex.withLock { readPositionLocked() }

    suspend fun moveDirectNm(
        targetNm: Long,
        onRetry: (() -> Unit)? = null,
        isStopped: () -> Boolean = { false }
    ): MoveResult = mutex.withLock {
        var retries = 0
        for (attempt in 1..10) {
            if (isStopped()) throw IOException("Scan stopped before move.")
            val from = checkedPositionLocked()
            if (abs(targetNm) > ENVELOPE_NM || abs(targetNm - from) > MAX_MOVE_NM) {
                throw IOException("Target exceeds +/-12 mm envelope or 2 mm move limit.")
            }
            if (targetNm != from) {
                writeLineLocked(":MPA0,$targetNm,1\n")
                if (attempt > 1) {
                    retries++
                    onRetry?.invoke()
                }
                val ack = readLineLocked(180L)
                if (ack != null && !ACK_REGEX.matches(ack)) {
                    throw IOException("Unexpected MCS move reply: $ack")
                }
            }
            val settled = settleLocked(targetNm, 10_000L)
            if (settled != null) {
                return@withLock MoveResult(settled, targetNm, attempt, retries)
            }
        }
        throw IOException("Stage did not settle at $targetNm nm after 10 attempts.")
    }

    suspend fun close() = mutex.withLock { closeLocked() }

    private fun checkedPositionLocked(): Long {
        val p = readPositionLocked()
        if (abs(p) > ENVELOPE_NM) {
            throw IOException("Stage outside +/-12 mm envelope: $p nm")
        }
        return p
    }

    private suspend fun settleLocked(targetNm: Long?, timeoutMs: Long): Long? {
        val deadline = System.currentTimeMillis() + timeoutMs
        val recent = ArrayDeque<Long>(3)
        while (System.currentTimeMillis() < deadline) {
            val p = checkedPositionLocked()
            if (targetNm == null || abs(p - targetNm) <= TOLERANCE_NM) {
                recent.addLast(p)
                if (recent.size > 3) recent.removeFirst()
                if (recent.size == 3 && (recent.max() - recent.min()) <= STABILITY_NM) {
                    return p
                }
            } else {
                recent.clear()
            }
            delay(100L)
        }
        return null
    }

    private fun readPositionLocked(): Long {
        writeLineLocked(":GP0\n")
        val line = readLineLocked(700L)
            ?: throw IOException("Timed out waiting for MCS :P0 reply.")
        val m = POS_REGEX.matchEntire(line)
            ?: throw IOException("Invalid MCS reply: '$line'")
        return m.groupValues[1].toLong()
    }

    private fun writeLineLocked(cmd: String) {
        val p = port ?: throw IOException("SmarAct stage not connected.")
        val bytes = cmd.toByteArray(StandardCharsets.US_ASCII)
        p.write(bytes, 700)
    }

    private fun readLineLocked(timeoutMs: Long): String? {
        val p = port ?: throw IOException("SmarAct stage not connected.")
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val nl = partial.indexOf('\n')
            if (nl >= 0) {
                val line = partial.substring(0, nl).trim()
                partial.delete(0, nl + 1)
                return line
            }
            val rem = (deadline - System.currentTimeMillis()).toInt().coerceAtLeast(10)
            val n = p.read(readBuf, rem)
            if (n > 0) {
                partial.append(String(readBuf, 0, n, StandardCharsets.US_ASCII))
            }
        }
        return null
    }

    private fun closeLocked() {
        val p = port ?: return
        port = null
        runCatching { p.close() }
    }
}
