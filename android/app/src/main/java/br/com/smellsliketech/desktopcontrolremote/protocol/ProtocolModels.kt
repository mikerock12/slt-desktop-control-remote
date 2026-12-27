package br.com.smellsliketech.desktopcontrolremote.protocol

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.nio.ByteBuffer
import java.nio.ByteOrder

object ProtocolConstants {
    const val PROTOCOL_VERSION = 1
    const val APP_ID = "slt-desktop-control-remote"
    const val DEFAULT_PORT = 59420
    const val MAX_FRAME_BYTES = 16 * 1024 * 1024
    const val MSG_TYPE_VIDEO_FRAME: Byte = 0x01
    const val MSG_TYPE_JSON_CONTROL: Byte = 0x02
    const val VIDEO_FLAG_TEXT_FOCUSED: Int = 0x01
    const val VIDEO_FLAG_CURSOR_VISIBLE: Int = 0x02
    const val VIDEO_HEADER_SIZE = 15

    @OptIn(ExperimentalSerializationApi::class)
    val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        explicitNulls = false
    }
}

@Serializable
data class QrConnectionPayload(
    val v: Int,
    val app: String,
    val name: String,
    val host: String,
    val hosts: List<String> = emptyList(),
    val port: Int,
    val sid: String,
    val fp: String
) {
    fun candidateHosts(): List<String> = buildList {
        if (host.isNotBlank()) add(host.trim())
        hosts.forEach { h ->
            val clean = h.trim()
            if (clean.isNotBlank() && !contains(clean)) add(clean)
        }
    }
}

@Serializable
data class MonitorDescriptor(
    val id: Int,
    val name: String,
    val x: Int,
    val y: Int,
    val width: Int,
    val height: Int,
    val primary: Boolean = false
)

@Serializable
data class HelloServerMessage(
    val type: String,
    val v: Int = 1,
    val sid: String = "",
    val pcName: String = "",
    val hostPubKey: String = "",
    val nonceS: String = "",
    val salt: String = "",
    val iterations: Int = 100_000,
    val monitors: List<MonitorDescriptor> = emptyList(),
    val activeMonitor: Int = 0,
    val code: String? = null,
    val message: String? = null,
    val retryAfterSec: Int? = null
)

@Serializable
data class HelloClientMessage(
    val type: String = "hello_client",
    val clientPubKey: String,
    val nonceC: String,
    val authProof: String,
    val deviceName: String
)

@Serializable
data class AuthResponseMessage(
    val type: String,
    val serverProof: String? = null,
    val screenWidth: Int = 1920,
    val screenHeight: Int = 1080,
    val code: String? = null,
    val message: String? = null,
    val remainingAttempts: Int? = null,
    val retryAfterSec: Int? = null
)

@Serializable
data class ControlMessage(
    val t: String,
    val x: Double? = null,
    val y: Double? = null,
    val b: Int? = null,
    val c: Int? = null,
    val dx: Int? = null,
    val dy: Int? = null,
    val s: String? = null,
    val k: String? = null,
    val ctrl: Boolean? = null,
    val alt: Boolean? = null,
    val shift: Boolean? = null,
    val win: Boolean? = null,
    val keys: List<String>? = null,
    val quality: Int? = null,
    val fps: Int? = null,
    val scale: Double? = null,
    val monitor: Int? = null,
    val editable: Boolean? = null,
    val reason: String? = null,
    val ts: Long? = null,
    val active: Int? = null,
    val list: List<MonitorDescriptor>? = null
)

data class VideoFramePacket(
    val screenWidth: Int,
    val screenHeight: Int,
    val imageWidth: Int,
    val imageHeight: Int,
    val cursorXNorm: Int,
    val cursorYNorm: Int,
    val textFocused: Boolean,
    val cursorVisible: Boolean,
    val monitorId: Int,
    val jpegBytes: ByteArray
)

object FrameCodec {
    fun parseQrPayload(raw: String): QrConnectionPayload? {
        return try {
            val payload = ProtocolConstants.json.decodeFromString<QrConnectionPayload>(raw.trim())
            if (payload.v != ProtocolConstants.PROTOCOL_VERSION) return null
            if (payload.app != ProtocolConstants.APP_ID) return null
            if (payload.host.isBlank() || payload.port !in 1..65535) return null
            if (payload.sid.isBlank() || payload.fp.length != 64) return null
            payload
        } catch (_: Exception) {
            null
        }
    }

    fun writeFrame(out: DataOutputStream, payload: ByteArray) {
        require(payload.size <= ProtocolConstants.MAX_FRAME_BYTES) { "Frame too large" }
        out.writeInt(payload.size)
        out.write(payload)
        out.flush()
    }

    fun readFrame(input: DataInputStream): ByteArray? {
        val length = try {
            input.readInt()
        } catch (_: EOFException) {
            return null
        }
        if (length <= 0 || length > ProtocolConstants.MAX_FRAME_BYTES) {
            throw IllegalStateException("Invalid frame length: $length")
        }
        val data = ByteArray(length)
        input.readFully(data)
        return data
    }

    fun encodeJsonControl(msg: ControlMessage): ByteArray {
        val jsonBytes = ProtocolConstants.json.encodeToString(msg).toByteArray(Charsets.UTF_8)
        val buf = ByteArray(1 + jsonBytes.size)
        buf[0] = ProtocolConstants.MSG_TYPE_JSON_CONTROL
        System.arraycopy(jsonBytes, 0, buf, 1, jsonBytes.size)
        return buf
    }

    fun decodeVideoFrame(plaintext: ByteArray): VideoFramePacket? {
        if (plaintext.size <= ProtocolConstants.VIDEO_HEADER_SIZE) return null
        if (plaintext[0] != ProtocolConstants.MSG_TYPE_VIDEO_FRAME) return null

        val bb = ByteBuffer.wrap(plaintext, 1, ProtocolConstants.VIDEO_HEADER_SIZE - 1)
            .order(ByteOrder.BIG_ENDIAN)
        val sw = bb.short.toInt() and 0xFFFF
        val sh = bb.short.toInt() and 0xFFFF
        val iw = bb.short.toInt() and 0xFFFF
        val ih = bb.short.toInt() and 0xFFFF
        val cx = bb.short.toInt()
        val cy = bb.short.toInt()
        val flags = bb.get().toInt() and 0xFF
        val monitorId = bb.get().toInt() and 0xFF

        val jpegLen = plaintext.size - ProtocolConstants.VIDEO_HEADER_SIZE
        val jpeg = ByteArray(jpegLen)
        System.arraycopy(plaintext, ProtocolConstants.VIDEO_HEADER_SIZE, jpeg, 0, jpegLen)

        return VideoFramePacket(
            screenWidth = sw,
            screenHeight = sh,
            imageWidth = iw,
            imageHeight = ih,
            cursorXNorm = cx,
            cursorYNorm = cy,
            textFocused = (flags and ProtocolConstants.VIDEO_FLAG_TEXT_FOCUSED) != 0,
            cursorVisible = (flags and ProtocolConstants.VIDEO_FLAG_CURSOR_VISIBLE) != 0,
            monitorId = monitorId,
            jpegBytes = jpeg
        )
    }
}
