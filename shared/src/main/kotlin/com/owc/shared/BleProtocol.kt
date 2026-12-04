package com.owc.shared

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.zip.CRC32
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

object BleProtocol {
    const val SERVICE_UUID = "a7e30001-4c9a-4f1e-9b22-0c5a1e8f0001"
    const val CHAR_WRITE_UUID = "a7e30001-4c9a-4f1e-9b22-0c5a1e8f0002"
    const val CHAR_NOTIFY_UUID = "a7e30001-4c9a-4f1e-9b22-0c5a1e8f0003"
    const val CCCD_UUID = "00002902-0000-1000-8000-00805f9b34fb"
    const val OK_PREFIX = "OK:"
    const val ERR_PREFIX = "ERR:"

    const val BEGIN: Byte = 0x01
    const val DATA: Byte = 0x02
    const val COMMIT: Byte = 0x03
    const val TEST_REMINDER: Byte = 0x04
    const val MAX_PAYLOAD_SIZE = 256 * 1024

    internal const val GZIP: Byte = 1
    internal const val BEGIN_SIZE = 10
    internal const val DATA_HEADER_SIZE = 3
    internal const val MAX_SEQUENCE = 0xffff

    fun encodeFrames(
        jsonUtf8: ByteArray,
        compress: Boolean,
        maxChunkPayload: Int = 180,
    ): List<ByteArray> {
        require(jsonUtf8.size <= MAX_PAYLOAD_SIZE) { "Payload too large" }
        require(maxChunkPayload > 0) { "Invalid chunk size" }
        val payload = if (compress) {
            val output = ByteArrayOutputStream()
            GZIPOutputStream(output).use { it.write(jsonUtf8) }
            output.toByteArray()
        } else {
            jsonUtf8
        }
        require(payload.size <= MAX_PAYLOAD_SIZE) { "Encoded payload too large" }
        val chunks = if (payload.isEmpty()) 0 else (payload.size - 1) / maxChunkPayload + 1
        require(chunks <= MAX_SEQUENCE + 1) { "Too many data packets" }
        return buildList(chunks + 2) {
            add(ByteBuffer.allocate(BEGIN_SIZE).put(BEGIN).put(if (compress) GZIP else 0.toByte())
                .putInt(payload.size).putInt(crc32(jsonUtf8)).array())
            for (seq in 0 until chunks) {
                val offset = seq * maxChunkPayload
                val size = minOf(maxChunkPayload, payload.size - offset)
                add(ByteBuffer.allocate(DATA_HEADER_SIZE + size).put(DATA).putShort(seq.toShort())
                    .put(payload, offset, size).array())
            }
            add(byteArrayOf(COMMIT))
        }
    }
}

sealed interface AssemblyEvent {
    data object AckRequired : AssemblyEvent
    data class Complete(val jsonUtf8: ByteArray) : AssemblyEvent
    data object TestReminder : AssemblyEvent
    data class Error(val msg: String) : AssemblyEvent
    data object Continue : AssemblyEvent
}

class FrameAssembler {
    private var payload: ByteArray? = null
    private var offset = 0
    private var nextSeq = 0
    private var compressed = false
    private var expectedCrc = 0

    fun reset() {
        payload = null
        offset = 0
        nextSeq = 0
        compressed = false
        expectedCrc = 0
    }

    fun onPacket(bytes: ByteArray): AssemblyEvent = when (bytes.firstOrNull()) {
        BleProtocol.BEGIN -> begin(bytes)
        BleProtocol.DATA -> append(bytes)
        BleProtocol.COMMIT -> if (bytes.size == 1) commit() else fail("Invalid COMMIT packet")
        BleProtocol.TEST_REMINDER -> if (bytes.size == 1) AssemblyEvent.TestReminder
            else fail("Invalid TEST_REMINDER packet")
        else -> fail("Unknown packet type")
    }

    private fun begin(bytes: ByteArray): AssemblyEvent {
        if (bytes.size != BleProtocol.BEGIN_SIZE) return fail("Invalid BEGIN packet")
        val flags = bytes[1]
        if (flags != 0.toByte() && flags != BleProtocol.GZIP) return fail("Unsupported flags")
        val header = ByteBuffer.wrap(bytes, 2, bytes.size - 2)
        val size = header.int
        if (size !in 0..BleProtocol.MAX_PAYLOAD_SIZE) return fail("Invalid payload size")
        reset()
        payload = ByteArray(size)
        compressed = flags == BleProtocol.GZIP
        expectedCrc = header.int
        return AssemblyEvent.AckRequired
    }

    private fun append(bytes: ByteArray): AssemblyEvent {
        val buffer = payload ?: return fail("Missing BEGIN packet")
        val start = BleProtocol.DATA_HEADER_SIZE
        if (bytes.size <= start) return fail("Invalid DATA packet")
        val seq = ByteBuffer.wrap(bytes, 1, 2).short.toInt() and BleProtocol.MAX_SEQUENCE
        if (seq != nextSeq) return fail("Unexpected sequence")
        val size = bytes.size - start
        if (size > buffer.size - offset) return fail("Payload exceeds declared length")
        bytes.copyInto(buffer, offset, start)
        offset += size
        nextSeq++
        return AssemblyEvent.Continue
    }

    private fun commit(): AssemblyEvent {
        val buffer = payload ?: return fail("Missing BEGIN packet")
        if (offset != buffer.size) return fail("Incomplete payload")
        val json = if (compressed) inflate(buffer) ?: return fail("Invalid or oversized gzip payload") else buffer
        if (crc32(json) != expectedCrc) return fail("CRC mismatch")
        reset()
        return AssemblyEvent.Complete(json)
    }

    private fun fail(message: String): AssemblyEvent.Error {
        reset()
        return AssemblyEvent.Error(message)
    }

    private fun inflate(bytes: ByteArray): ByteArray? {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        try {
            GZIPInputStream(bytes.inputStream()).use { input ->
                while (true) {
                    val size = input.read(buffer)
                    if (size < 0) break
                    if (size > BleProtocol.MAX_PAYLOAD_SIZE - output.size()) return null
                    output.write(buffer, 0, size)
                }
            }
        } catch (_: IOException) {
            return null
        }
        return output.toByteArray()
    }
}

private fun crc32(bytes: ByteArray): Int = CRC32().apply { update(bytes) }.value.toInt()
