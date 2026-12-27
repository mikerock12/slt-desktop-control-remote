package br.com.smellsliketech.desktopcontrolremote.protocol

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class DerivedSessionKeys(
    val clientToServerKey: ByteArray,
    val serverToClientKey: ByteArray
)

object SessionCrypto {
    const val KEY_SIZE_BYTES = 32
    const val NONCE_SIZE_BYTES = 12
    const val TAG_SIZE_BITS = 128

    private val C2S_INFO = "slt-dcr-c2s-v1".toByteArray(Charsets.UTF_8)
    private val S2C_INFO = "slt-dcr-s2c-v1".toByteArray(Charsets.UTF_8)
    private val CLIENT_AUTH_LABEL = "client-auth-v1".toByteArray(Charsets.UTF_8)
    private val SERVER_AUTH_LABEL = "server-auth-v1".toByteArray(Charsets.UTF_8)

    val C2S_NONCE_PREFIX = byteArrayOf('C'.code.toByte(), '2'.code.toByte(), 'S'.code.toByte(), 0)
    val S2C_NONCE_PREFIX = byteArrayOf('S'.code.toByte(), '2'.code.toByte(), 'C'.code.toByte(), 0)

    private val secureRandom = SecureRandom()

    fun randomBytes(count: Int): ByteArray = ByteArray(count).also { secureRandom.nextBytes(it) }

    fun generateEphemeralP256KeyPair(): KeyPair {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"), secureRandom)
        return kpg.generateKeyPair()
    }

    fun computeFingerprintHex(publicKeySpki: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(publicKeySpki)
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun deriveRawSharedSecret(localKeyPair: KeyPair, peerPublicKeySpki: ByteArray): ByteArray {
        val kf = KeyFactory.getInstance("EC")
        val peerPub = kf.generatePublic(X509EncodedKeySpec(peerPublicKeySpki))
        val ka = KeyAgreement.getInstance("ECDH")
        ka.init(localKeyPair.private)
        ka.doPhase(peerPub, true)
        val raw = ka.generateSecret()
        return normalize32Bytes(raw)
    }

    private fun normalize32Bytes(raw: ByteArray): ByteArray {
        if (raw.size == 32) return raw
        if (raw.size > 32) return raw.copyOfRange(raw.size - 32, raw.size)
        val padded = ByteArray(32)
        System.arraycopy(raw, 0, padded, 32 - raw.size, raw.size)
        return padded
    }

    fun derivePasswordKey(password: String, salt: ByteArray, iterations: Int): ByteArray {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, KEY_SIZE_BYTES * 8)
        return try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    fun buildTranscript(
        sessionId: String,
        nonceS: ByteArray,
        nonceC: ByteArray,
        hostPubKeySpki: ByteArray,
        clientPubKeySpki: ByteArray
    ): ByteArray {
        val sidBytes = sessionId.toByteArray(Charsets.UTF_8)
        val out = ByteArray(sidBytes.size + nonceS.size + nonceC.size + hostPubKeySpki.size + clientPubKeySpki.size)
        var pos = 0
        System.arraycopy(sidBytes, 0, out, pos, sidBytes.size); pos += sidBytes.size
        System.arraycopy(nonceS, 0, out, pos, nonceS.size); pos += nonceS.size
        System.arraycopy(nonceC, 0, out, pos, nonceC.size); pos += nonceC.size
        System.arraycopy(hostPubKeySpki, 0, out, pos, hostPubKeySpki.size); pos += hostPubKeySpki.size
        System.arraycopy(clientPubKeySpki, 0, out, pos, clientPubKeySpki.size)
        return out
    }

    fun computeClientProof(passwordKey: ByteArray, transcript: ByteArray): ByteArray =
        hmacSha256(passwordKey, CLIENT_AUTH_LABEL + transcript)

    fun computeServerProof(passwordKey: ByteArray, transcript: ByteArray): ByteArray =
        hmacSha256(passwordKey, SERVER_AUTH_LABEL + transcript)

    fun deriveSessionKeys(rawSharedSecret: ByteArray, nonceS: ByteArray, nonceC: ByteArray): DerivedSessionKeys {
        val salt = nonceS + nonceC
        val prk = hmacSha256(salt, rawSharedSecret)
        return try {
            val c2s = hmacSha256(prk, C2S_INFO + byteArrayOf(0x01))
            val s2c = hmacSha256(prk, S2C_INFO + byteArrayOf(0x01))
            DerivedSessionKeys(c2s, s2c)
        } finally {
            prk.fill(0)
        }
    }

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)

    private fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }
}

class EncryptedChannel(
    txKey: ByteArray,
    private val txPrefix: ByteArray,
    rxKey: ByteArray,
    private val rxPrefix: ByteArray
) {
    private val txKeySpec = SecretKeySpec(txKey, "AES")
    private val rxKeySpec = SecretKeySpec(rxKey, "AES")
    private val txLock = Any()
    private val rxLock = Any()
    private var txCounter: Long = 0
    private var rxExpectedCounter: Long = 1

    fun encrypt(plaintext: ByteArray): ByteArray = synchronized(txLock) {
        txCounter += 1
        val counter = txCounter
        val nonce = buildNonce(txPrefix, counter)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, txKeySpec, GCMParameterSpec(SessionCrypto.TAG_SIZE_BITS, nonce))
        val encryptedWithTag = cipher.doFinal(plaintext)

        val out = ByteArray(8 + encryptedWithTag.size)
        ByteBuffer.wrap(out, 0, 8).order(ByteOrder.BIG_ENDIAN).putLong(counter)
        System.arraycopy(encryptedWithTag, 0, out, 8, encryptedWithTag.size)
        out
    }

    fun decrypt(frame: ByteArray): ByteArray = synchronized(rxLock) {
        require(frame.size >= 8 + 16) { "Encrypted frame too short." }
        val counter = ByteBuffer.wrap(frame, 0, 8).order(ByteOrder.BIG_ENDIAN).long
        check(counter == rxExpectedCounter) { "Unexpected frame counter $counter (expected $rxExpectedCounter)." }

        val nonce = buildNonce(rxPrefix, counter)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, rxKeySpec, GCMParameterSpec(SessionCrypto.TAG_SIZE_BITS, nonce))
        val plaintext = cipher.doFinal(frame, 8, frame.size - 8)
        rxExpectedCounter += 1
        plaintext
    }

    private fun buildNonce(prefix: ByteArray, counter: Long): ByteArray {
        val nonce = ByteArray(SessionCrypto.NONCE_SIZE_BYTES)
        System.arraycopy(prefix, 0, nonce, 0, 4)
        ByteBuffer.wrap(nonce, 4, 8).order(ByteOrder.BIG_ENDIAN).putLong(counter)
        return nonce
    }
}
