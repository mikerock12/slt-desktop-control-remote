package br.com.smellsliketech.desktopcontrolremote

import br.com.smellsliketech.desktopcontrolremote.protocol.AuthResponseMessage
import br.com.smellsliketech.desktopcontrolremote.protocol.ControlMessage
import br.com.smellsliketech.desktopcontrolremote.protocol.EncryptedChannel
import br.com.smellsliketech.desktopcontrolremote.protocol.FrameCodec
import br.com.smellsliketech.desktopcontrolremote.protocol.HelloClientMessage
import br.com.smellsliketech.desktopcontrolremote.protocol.HelloServerMessage
import br.com.smellsliketech.desktopcontrolremote.protocol.PasswordPolicy
import br.com.smellsliketech.desktopcontrolremote.protocol.ProtocolConstants
import br.com.smellsliketech.desktopcontrolremote.protocol.SessionCrypto
import kotlinx.serialization.encodeToString
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.Socket
import java.util.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProtocolCryptoTest {
    @Test
    fun passwordPolicy_matchesExact12CharRules() {
        assertTrue(PasswordPolicy.validate("Slt@2026#Ok9").isValid)
        assertFalse(PasswordPolicy.validate("Short1!a").isValid)
        assertFalse(PasswordPolicy.validate("TooLong1!aaaa").isValid)
        assertFalse(PasswordPolicy.validate("lowercase1!2").isValid)
        assertFalse(PasswordPolicy.validate("UPPERCASE1!2").isValid)
        assertFalse(PasswordPolicy.validate("NoNumbers!!A").isValid)
        assertFalse(PasswordPolicy.validate("NoSpecial12A").isValid)
        assertFalse(PasswordPolicy.validate("Has Space1!A").isValid)
    }

    @Test
    fun ecdhAndAesGcm_roundTripAndRejectReplay() {
        val hostKp = SessionCrypto.generateEphemeralP256KeyPair()
        val clientKp = SessionCrypto.generateEphemeralP256KeyPair()

        val sHost = SessionCrypto.deriveRawSharedSecret(hostKp, clientKp.public.encoded)
        val sClient = SessionCrypto.deriveRawSharedSecret(clientKp, hostKp.public.encoded)
        assertEquals(32, sHost.size)
        assertArrayEquals(sHost, sClient)

        val nonceS = SessionCrypto.randomBytes(32)
        val nonceC = SessionCrypto.randomBytes(32)
        val keysA = SessionCrypto.deriveSessionKeys(sHost, nonceS, nonceC)
        val keysB = SessionCrypto.deriveSessionKeys(sClient, nonceS, nonceC)

        assertArrayEquals(keysA.clientToServerKey, keysB.clientToServerKey)
        assertArrayEquals(keysA.serverToClientKey, keysB.serverToClientKey)

        val clientChan = EncryptedChannel(
            txKey = keysB.clientToServerKey,
            txPrefix = SessionCrypto.C2S_NONCE_PREFIX,
            rxKey = keysB.serverToClientKey,
            rxPrefix = SessionCrypto.S2C_NONCE_PREFIX
        )
        val serverChan = EncryptedChannel(
            txKey = keysA.serverToClientKey,
            txPrefix = SessionCrypto.S2C_NONCE_PREFIX,
            rxKey = keysA.clientToServerKey,
            rxPrefix = SessionCrypto.C2S_NONCE_PREFIX
        )

        val plain = FrameCodec.encodeJsonControl(ControlMessage(t = "txt", s = "Ação çãé 123"))
        val encrypted = clientChan.encrypt(plain)
        val decrypted = serverChan.decrypt(encrypted)
        assertArrayEquals(plain, decrypted)

        var replayFailed = false
        try {
            serverChan.decrypt(encrypted)
        } catch (_: Exception) {
            replayFailed = true
        }
        assertTrue("Replay attack must be rejected", replayFailed)
    }

    @Test
    fun qrPayload_validatesFormatAndRejectsInvalid() {
        val fp = "a".repeat(64)
        val validJson = """{"v":1,"app":"${ProtocolConstants.APP_ID}","name":"MEU-PC","host":"192.168.1.10","hosts":["192.168.1.10","10.0.0.5"],"port":59420,"sid":"0123456789abcdef","fp":"$fp"}"""
        val parsed = FrameCodec.parseQrPayload(validJson)
        assertNotNull(parsed)
        assertEquals("MEU-PC", parsed!!.name)
        assertEquals(listOf("192.168.1.10", "10.0.0.5"), parsed.candidateHosts())

        assertNull(FrameCodec.parseQrPayload("""{"v":1,"app":"wrong-app","name":"PC","host":"1.2.3.4","port":59420,"sid":"abc","fp":"$fp"}"""))
        assertNull(FrameCodec.parseQrPayload("not-json"))
    }

    @Test
    fun crossPlatformGoldenVector_matchesCSharpAndReferenceExactly() {
        val salt = ByteArray(16) { it.toByte() }
        val ns = ByteArray(32) { it.toByte() }
        val nc = ByteArray(32) { (it + 32).toByte() }
        val shared = ByteArray(32) { (it + 100).toByte() }

        val pwKey = SessionCrypto.derivePasswordKey("Slt@2026#Ok9", salt, 100_000)
        assertEquals("04b075ae82872080939b8fdc45a36b840d5398627d071014d072739f2392f37b", pwKey.toHex())

        val keys = SessionCrypto.deriveSessionKeys(shared, ns, nc)
        assertEquals("91d451cccf20b640eaa07232ab2504fe1e81ff0c6e54e76bbde204f3b77b356b", keys.clientToServerKey.toHex())
        assertEquals("437ebb1d2fa0083a6477493658cc2fc234eb6788f40ea10d500f9c5d11f29346", keys.serverToClientKey.toHex())

        val tr = SessionCrypto.buildTranscript("deadbeef00112233", ns, nc, "HOSTPUB".toByteArray(), "CLIPUB".toByteArray())
        assertEquals("0bccaed05b4d21d97c56f5fddc7fec1b4e9af2f45de4af8e73aea6ac658038a9", SessionCrypto.computeClientProof(pwKey, tr).toHex())
        assertEquals("0f0a4736bc3c1721f5dfd50b6bfd2b61a5cbd3edc1344dbafc347af76b30c88f", SessionCrypto.computeServerProof(pwKey, tr).toHex())
    }

    @Test
    fun helloClientSerialization_alwaysIncludesTypeAndControlOmitsNulls() {
        val helloJson = ProtocolConstants.json.encodeToString(
            HelloClientMessage(
                clientPubKey = "PUB",
                nonceC = "NONCE",
                authProof = "PROOF",
                deviceName = "POCO X7 Pro"
            )
        )
        assertTrue("hello_client JSON must include explicit type field: $helloJson", helloJson.contains("\"type\":\"hello_client\""))
        assertTrue(helloJson.contains("\"deviceName\":\"POCO X7 Pro\""))

        val ctrlJson = ProtocolConstants.json.encodeToString(ControlMessage(t = "mc", b = 0, c = 1, x = 0.5, y = 0.5))
        assertTrue(ctrlJson.contains("\"t\":\"mc\""))
        assertFalse("ControlMessage must omit null fields: $ctrlJson", ctrlJson.contains("null"))
    }

    @Test
    fun liveCrossRuntimeInterop_whenHostEnvProvided() {
        val portStr = System.getenv("SLT_LIVE_PORT") ?: return
        val password = System.getenv("SLT_LIVE_PWD") ?: return
        val expectedFp = System.getenv("SLT_LIVE_FP") ?: return
        val port = portStr.toInt()

        Socket("127.0.0.1", port).use { sock ->
            sock.soTimeout = 10_000
            val input = DataInputStream(BufferedInputStream(sock.getInputStream()))
            val output = DataOutputStream(BufferedOutputStream(sock.getOutputStream()))

            val helloBytes = FrameCodec.readFrame(input)!!
            val hello = ProtocolConstants.json.decodeFromString<HelloServerMessage>(helloBytes.decodeToString())
            assertEquals("hello_server", hello.type)

            val b64Dec = Base64.getDecoder()
            val b64Enc = Base64.getEncoder()
            val hostPub = b64Dec.decode(hello.hostPubKey)
            assertEquals(expectedFp.lowercase(), SessionCrypto.computeFingerprintHex(hostPub))

            val nonceS = b64Dec.decode(hello.nonceS)
            val salt = b64Dec.decode(hello.salt)
            val clientKp = SessionCrypto.generateEphemeralP256KeyPair()
            val clientPub = clientKp.public.encoded
            val nonceC = SessionCrypto.randomBytes(32)

            val pwKey = SessionCrypto.derivePasswordKey(password, salt, hello.iterations)
            val transcript = SessionCrypto.buildTranscript(hello.sid, nonceS, nonceC, hostPub, clientPub)
            val clientProof = SessionCrypto.computeClientProof(pwKey, transcript)

            val hc = HelloClientMessage(
                clientPubKey = b64Enc.encodeToString(clientPub),
                nonceC = b64Enc.encodeToString(nonceC),
                authProof = b64Enc.encodeToString(clientProof),
                deviceName = "LiveKotlinInterop"
            )
            FrameCodec.writeFrame(output, ProtocolConstants.json.encodeToString(hc).toByteArray(Charsets.UTF_8))

            val respBytes = FrameCodec.readFrame(input)!!
            val resp = ProtocolConstants.json.decodeFromString<AuthResponseMessage>(respBytes.decodeToString())
            assertEquals("Expected auth_ok from C# host, got: ${resp.type} ${resp.message}", "auth_ok", resp.type)

            val expectedServerProof = SessionCrypto.computeServerProof(pwKey, transcript)
            assertTrue(SessionCrypto.constantTimeEquals(expectedServerProof, b64Dec.decode(resp.serverProof!!)))

            val rawShared = SessionCrypto.deriveRawSharedSecret(clientKp, hostPub)
            val keys = SessionCrypto.deriveSessionKeys(rawShared, nonceS, nonceC)
            val chan = EncryptedChannel(keys.clientToServerKey, SessionCrypto.C2S_NONCE_PREFIX, keys.serverToClientKey, SessionCrypto.S2C_NONCE_PREFIX)

            // Send encrypted ping and verify decrypted video frame + pong from real C# host!
            FrameCodec.writeFrame(output, chan.encrypt(FrameCodec.encodeJsonControl(ControlMessage(t = "ping", ts = 98765L))))

            var gotVideo = false
            var gotPong = false
            val deadline = System.currentTimeMillis() + 8_000
            while ((!gotVideo || !gotPong) && System.currentTimeMillis() < deadline) {
                val enc = FrameCodec.readFrame(input)!!
                val plain = chan.decrypt(enc)
                if (plain[0] == ProtocolConstants.MSG_TYPE_VIDEO_FRAME) {
                    val pkt = FrameCodec.decodeVideoFrame(plain)
                    assertNotNull(pkt)
                    assertTrue(pkt!!.jpegBytes.size > 2)
                    gotVideo = true
                } else if (plain[0] == ProtocolConstants.MSG_TYPE_JSON_CONTROL) {
                    val ctrl = ProtocolConstants.json.decodeFromString<ControlMessage>(String(plain, 1, plain.size - 1, Charsets.UTF_8))
                    if (ctrl.t == "pong" && ctrl.ts == 98765L) gotPong = true
                }
            }
            assertTrue("Must receive encrypted video frame from C# host", gotVideo)
            assertTrue("Must receive encrypted pong from C# host", gotPong)
        }
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
