package com.frogstudio.hardware

import android.hardware.usb.UsbConstants
import android.hardware.usb.UsbDevice
import android.hardware.usb.UsbDeviceConnection
import android.hardware.usb.UsbEndpoint
import android.hardware.usb.UsbInterface
import android.hardware.usb.UsbManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets

data class CalibrationInfo(
    val serial: String,
    val wavelengthsNm: DoubleArray,
    val scaleFactor: Double,
    val detectorLimit: Int,
    val detectorLimitSource: String
)

data class SpectrumFrame(
    val integrationMs: Double,
    val averages: Int,
    val wavelengthsNm: DoubleArray,
    val counts: DoubleArray,
    val peakDetectorCounts: Int,
    val nearSaturation: Boolean
)

class Usb2000PlusDriver(
    private val usbManager: UsbManager,
    private val ioTimeoutMs: Long = 2_000L
) {
    companion object {
        const val VENDOR_ID = 0x2457
        const val PRODUCT_ID = 0x101E
        const val PIXEL_COUNT = 2048
        const val FRAME_BYTES = 4097
        const val SYNC_BYTE: Byte = 0x69

        private const val CMD_INIT: Byte = 0x01
        private const val CMD_SET_INTEGRATION_US: Byte = 0x02
        private const val CMD_READ_EEPROM: Byte = 0x05
        private const val CMD_REQUEST_SPECTRA: Byte = 0x09
    }

    private val ioMutex = Mutex()
    private var session: Session? = null

    private data class Session(
        val device: UsbDevice,
        val connection: UsbDeviceConnection,
        val iface: UsbInterface,
        val outEp1: UsbEndpoint,
        val inEp1: UsbEndpoint,
        val inEp2: UsbEndpoint,
        val calibration: CalibrationInfo
    )

    val isConnected: Boolean get() = session != null
    val calibration: CalibrationInfo? get() = session?.calibration

    fun findDevice(): UsbDevice? =
        usbManager.deviceList.values.firstOrNull {
            it.vendorId == VENDOR_ID && it.productId == PRODUCT_ID
        }

    suspend fun connectAndCalibrate(device: UsbDevice): CalibrationInfo = ioMutex.withLock {
        require(device.vendorId == VENDOR_ID && device.productId == PRODUCT_ID) {
            "Expected USB2000+ (2457:101E)"
        }
        closeLocked()

        val connection = usbManager.openDevice(device)
            ?: throw IOException("Failed to open USB2000+ (check permission).")
        val endpoints = resolveEndpoints(device) ?: run {
            connection.close()
            throw IOException("USB2000+ bulk endpoints (OUT 1, IN 1, IN 2) not found.")
        }
        if (!connection.claimInterface(endpoints.iface, true)) {
            connection.close()
            throw IOException("Failed to claim USB2000+ interface.")
        }

        try {
            val cal = withTimeout(ioTimeoutMs + 3_000L) {
                writeCommandLocked(connection, endpoints.outEp1, byteArrayOf(CMD_INIT))
                delay(100L)
                val serial = readEepromSlotText(connection, endpoints, 0)
                    .ifBlank { device.serialNumber.orEmpty() }
                val coeffs = DoubleArray(4) { idx ->
                    val raw = readEepromSlotText(connection, endpoints, idx + 1)
                    raw.toDoubleOrNull() ?: throw IOException("Invalid EEPROM slot ${idx + 1}: $raw")
                }
                val wavelengths = DoubleArray(PIXEL_COUNT) { k ->
                    val kd = k.toDouble()
                    ((coeffs[3] * kd + coeffs[2]) * kd + coeffs[1]) * kd + coeffs[0]
                }
                if (wavelengths.any { !it.isFinite() || it <= 0.0 } ||
                    (1 until wavelengths.size).any { wavelengths[it] <= wavelengths[it - 1] }
                ) {
                    throw IOException("Wavelength calibration is not strictly increasing.")
                }
                val slot17 = readEepromSlotRaw(connection, endpoints, 17)
                val sat = ByteBuffer.wrap(slot17).order(ByteOrder.LITTLE_ENDIAN).getShort(6).toInt() and 0xFFFF
                CalibrationInfo(
                    serial = serial,
                    wavelengthsNm = wavelengths,
                    scaleFactor = if (sat > 0) 65_535.0 / sat else 1.0,
                    detectorLimit = if (sat > 0) sat else 65_535,
                    detectorLimitSource = if (sat > 0) "EEPROM slot 17" else "16-bit full scale"
                )
            }
            val active = Session(device, connection, endpoints.iface, endpoints.outEp1, endpoints.inEp1, endpoints.inEp2, cal)
            acquireLocked(active, 20.0, 1)
            session = active
            cal
        } catch (t: Throwable) {
            runCatching { connection.releaseInterface(endpoints.iface) }
            runCatching { connection.close() }
            session = null
            throw IOException(t.message ?: "USB2000+ connect failed", t)
        }
    }

    suspend fun acquire(integrationMs: Double, averages: Int): SpectrumFrame = ioMutex.withLock {
        val active = session ?: throw IOException("USB2000+ not connected.")
        try {
            acquireLocked(active, integrationMs, averages)
        } catch (t: Throwable) {
            closeLocked()
            throw t
        }
    }

    suspend fun close() = ioMutex.withLock { closeLocked() }

    private suspend fun acquireLocked(active: Session, integrationMs: Double, averages: Int): SpectrumFrame {
        val us = (integrationMs * 1_000.0).toLong().coerceIn(1_000L, 60_000_000L)
        val cmd = ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN).apply {
            put(CMD_SET_INTEGRATION_US)
            putInt(us.toInt())
        }.array()
        val frameTimeoutMs = (integrationMs.toLong() + 3_500L).coerceAtLeast(ioTimeoutMs)
        val averaged = DoubleArray(PIXEL_COUNT)
        var peakDetector = 0

        withTimeout(frameTimeoutMs * averages + ioTimeoutMs) {
            writeCommandLocked(active.connection, active.outEp1, cmd)
            repeat(averages) {
                writeCommandLocked(active.connection, active.outEp1, byteArrayOf(CMD_REQUEST_SPECTRA))
                val frame = readBulkExactLocked(active.connection, active.inEp2, FRAME_BYTES, frameTimeoutMs)
                if (frame[FRAME_BYTES - 1] != SYNC_BYTE) {
                    throw IOException("Invalid USB2000+ frame: missing sync byte 0x69.")
                }
                val buf = ByteBuffer.wrap(frame, 0, PIXEL_COUNT * 2).order(ByteOrder.LITTLE_ENDIAN)
                val invAvg = active.calibration.scaleFactor / averages.toDouble()
                for (k in 0 until PIXEL_COUNT) {
                    val count = buf.short.toInt() and 0xFFFF
                    if (count > peakDetector) peakDetector = count
                    averaged[k] += count * invAvg
                }
            }
        }
        val cal = active.calibration
        return SpectrumFrame(
            integrationMs = integrationMs,
            averages = averages,
            wavelengthsNm = cal.wavelengthsNm,
            counts = averaged,
            peakDetectorCounts = peakDetector,
            nearSaturation = peakDetector >= 0.95 * cal.detectorLimit
        )
    }

    private suspend fun readEepromSlotText(conn: UsbDeviceConnection, eps: ResolvedEndpoints, slot: Int): String {
        val raw = readEepromSlotRaw(conn, eps, slot)
        val slice = raw.copyOfRange(2, raw.size)
        val nullIdx = slice.indexOf(0.toByte()).let { if (it < 0) slice.size else it }
        return String(slice, 0, nullIdx, StandardCharsets.US_ASCII).trim()
    }

    private suspend fun readEepromSlotRaw(conn: UsbDeviceConnection, eps: ResolvedEndpoints, slot: Int): ByteArray {
        writeCommandLocked(conn, eps.outEp1, byteArrayOf(CMD_READ_EEPROM, slot.toByte()))
        val resp = readBulkExactLocked(conn, eps.inEp1, 17, ioTimeoutMs)
        if (resp[0] != CMD_READ_EEPROM || (resp[1].toInt() and 0xFF) != slot) {
            throw IOException("Unexpected EEPROM response for slot $slot.")
        }
        return resp
    }

    private fun writeCommandLocked(conn: UsbDeviceConnection, outEp: UsbEndpoint, bytes: ByteArray) {
        val written = conn.bulkTransfer(outEp, bytes, bytes.size, ioTimeoutMs.toInt())
        if (written != bytes.size) throw IOException("Incomplete USB write: $written/${bytes.size}")
    }

    private fun readBulkExactLocked(conn: UsbDeviceConnection, ep: UsbEndpoint, expected: Int, timeoutMs: Long): ByteArray {
        val buf = ByteArray(expected)
        var offset = 0
        val deadline = System.currentTimeMillis() + timeoutMs
        while (offset < expected) {
            val rem = (deadline - System.currentTimeMillis()).toInt()
            if (rem <= 0) throw IOException("USB2000+ read timed out ($offset/$expected).")
            val read = conn.bulkTransfer(ep, buf, offset, expected - offset, rem)
            if (read <= 0) throw IOException("USB2000+ bulk read failed ($read).")
            offset += read
        }
        return buf
    }

    private fun resolveEndpoints(device: UsbDevice): ResolvedEndpoints? {
        for (i in 0 until device.interfaceCount) {
            val iface = device.getInterface(i)
            var out1: UsbEndpoint? = null
            var in1: UsbEndpoint? = null
            var in2: UsbEndpoint? = null
            for (e in 0 until iface.endpointCount) {
                val ep = iface.getEndpoint(e)
                if (ep.type != UsbConstants.USB_ENDPOINT_XFER_BULK) continue
                when {
                    ep.direction == UsbConstants.USB_DIR_OUT && ep.endpointNumber == 1 -> out1 = ep
                    ep.direction == UsbConstants.USB_DIR_IN && ep.endpointNumber == 1 -> in1 = ep
                    ep.direction == UsbConstants.USB_DIR_IN && ep.endpointNumber == 2 -> in2 = ep
                }
            }
            if (out1 != null && in1 != null && in2 != null) return ResolvedEndpoints(iface, out1, in1, in2)
        }
        return null
    }

    private fun closeLocked() {
        val active = session ?: return
        session = null
        runCatching { active.connection.releaseInterface(active.iface) }
        runCatching { active.connection.close() }
    }

    private data class ResolvedEndpoints(
        val iface: UsbInterface,
        val outEp1: UsbEndpoint,
        val inEp1: UsbEndpoint,
        val inEp2: UsbEndpoint
    )
}
