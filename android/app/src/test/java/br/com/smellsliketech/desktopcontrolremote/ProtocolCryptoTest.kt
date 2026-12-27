package br.com.smellsliketech.desktopcontrolremote

import br.com.smellsliketech.desktopcontrolremote.protocol.ControlMessage
import br.com.smellsliketech.desktopcontrolremote.protocol.EncryptedChannel
import br.com.smellsliketech.desktopcontrolremote.protocol.FrameCodec
import br.com.smellsliketech.desktopcontrolremote.protocol.PasswordPolicy
import br.com.smellsliketech.desktopcontrolremote.protocol.ProtocolConstants
import br.com.smellsliketech.desktopcontrolremote.protocol.SessionCrypto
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

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
