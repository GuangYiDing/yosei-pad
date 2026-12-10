package app.yosei.pad.crypto

import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Noise_XX_25519_AESGCM_SHA256 initiator + post-handshake AES-256-GCM transport ciphers
 * matching Yosei Mac's Noise.swift wire protocol (prologue = "MacWorkspace/2").
 *
 * Performance: Reuses Cipher, SecretKeySpec, and 12-byte nonce buffer per NoiseCipher
 * instance to eliminate per-frame JCA provider lookups and AES key re-expansion.
 */
class NoiseCipher(key: ByteArray) {
    private val keySpec = SecretKeySpec(key, "AES")
    private var cipher: Cipher = Cipher.getInstance(TRANSFORMATION)
    private val nonce = ByteArray(12)
    private var nonceCounter: Long = 0L

    @Synchronized
    fun encrypt(plaintext: ByteArray, ad: ByteArray = EMPTY_BYTES): ByteArray {
        val n = nonceCounter
        putBigEndianLong(nonce, 4, n)
        cipher.init(Cipher.ENCRYPT_MODE, keySpec, GCMParameterSpec(128, nonce))
        if (ad.isNotEmpty()) cipher.updateAAD(ad)
        val ct = cipher.doFinal(plaintext)
        nonceCounter = n + 1L
        return ct
    }

    @Synchronized
    fun decrypt(ciphertext: ByteArray, ad: ByteArray = EMPTY_BYTES): ByteArray {
        val n = nonceCounter
        putBigEndianLong(nonce, 4, n)
        return try {
            cipher.init(Cipher.DECRYPT_MODE, keySpec, GCMParameterSpec(128, nonce))
            if (ad.isNotEmpty()) cipher.updateAAD(ad)
            val pt = cipher.doFinal(ciphertext)
            nonceCounter = n + 1L
            pt
        } catch (e: Exception) {
            cipher = Cipher.getInstance(TRANSFORMATION)
            throw e
        }
    }

    companion object {
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private val EMPTY_BYTES = ByteArray(0)

        private fun putBigEndianLong(dst: ByteArray, offset: Int, v: Long) {
            dst[offset] = (v ushr 56).toByte()
            dst[offset + 1] = (v ushr 48).toByte()
            dst[offset + 2] = (v ushr 40).toByte()
            dst[offset + 3] = (v ushr 32).toByte()
            dst[offset + 4] = (v ushr 24).toByte()
            dst[offset + 5] = (v ushr 16).toByte()
            dst[offset + 6] = (v ushr 8).toByte()
            dst[offset + 7] = v.toByte()
        }

        internal fun aesGcm(
            mode: Int,
            key: ByteArray,
            n: Long,
            ad: ByteArray,
            input: ByteArray
        ): ByteArray {
            val nonce = ByteArray(12)
            putBigEndianLong(nonce, 4, n)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(128, nonce))
            if (ad.isNotEmpty()) cipher.updateAAD(ad)
            return cipher.doFinal(input)
        }
    }
}

data class NoiseSplitResult(
    val sendCipher: NoiseCipher,
    val recvCipher: NoiseCipher,
    val handshakeHash: ByteArray,
    val datagramSecret: ByteArray,
    val remoteStaticKey: ByteArray
)

class NoiseXXInitiator(
    private val localStaticPrivate: ByteArray,
    prologue: ByteArray = DEFAULT_PROLOGUE
) {
    private val localStaticPublic: ByteArray = Curve25519.publicKey(localStaticPrivate)
    private val localEphemeralPrivate: ByteArray = Curve25519.generatePrivateKey()
    private val localEphemeralPublic: ByteArray = Curve25519.publicKey(localEphemeralPrivate)

    private var h: ByteArray
    private var ck: ByteArray
    private var k: ByteArray? = null
    private var n: Long = 0L

    private var remoteEphemeralPublic: ByteArray? = null
    private var remoteStaticPublic: ByteArray? = null

    init {
        h = PROTOCOL_NAME_PADDED.copyOf()
        ck = PROTOCOL_NAME_PADDED.copyOf()
        mixHash(prologue)
    }

    fun writeMessage1(payload: ByteArray = EMPTY_BYTES): ByteArray {
        mixHash(localEphemeralPublic)
        val encPayload = encryptAndHash(payload)
        if (encPayload.isEmpty()) return localEphemeralPublic.copyOf()
        val out = ByteArray(localEphemeralPublic.size + encPayload.size)
        System.arraycopy(localEphemeralPublic, 0, out, 0, localEphemeralPublic.size)
        System.arraycopy(encPayload, 0, out, localEphemeralPublic.size, encPayload.size)
        return out
    }

    fun readMessage2(message: ByteArray): Pair<ByteArray, ByteArray> {
        require(message.size >= 32 + 48 + 16) { "Noise msg2 too short: ${message.size}" }
        val re = message.copyOfRange(0, 32)
        remoteEphemeralPublic = re
        mixHash(re)
        val ee = Curve25519.scalarMult(localEphemeralPrivate, re)
        require(!Curve25519.isAllZero(ee)) { "All-zero DH(e, re)" }
        mixKey(ee)

        val encRs = message.copyOfRange(32, 32 + 48)
        val rs = decryptAndHash(encRs)
        require(rs.size == 32) { "Invalid remote static key length: ${rs.size}" }
        remoteStaticPublic = rs
        val es = Curve25519.scalarMult(localEphemeralPrivate, rs)
        require(!Curve25519.isAllZero(es)) { "All-zero DH(e, rs)" }
        mixKey(es)

        val encPayload = message.copyOfRange(32 + 48, message.size)
        val payload = decryptAndHash(encPayload)
        return rs to payload
    }

    fun writeMessage3(payload: ByteArray): Pair<ByteArray, NoiseSplitResult> {
        val re = requireNotNull(remoteEphemeralPublic) { "readMessage2 must be called first" }
        val rs = requireNotNull(remoteStaticPublic) { "readMessage2 must be called first" }

        val encS = encryptAndHash(localStaticPublic)
        val se = Curve25519.scalarMult(localStaticPrivate, re)
        require(!Curve25519.isAllZero(se)) { "All-zero DH(s, re)" }
        mixKey(se)

        val encPayload = encryptAndHash(payload)
        val msg3 = ByteArray(encS.size + encPayload.size)
        System.arraycopy(encS, 0, msg3, 0, encS.size)
        System.arraycopy(encPayload, 0, msg3, encS.size, encPayload.size)

        val (c1Key, c2Key) = hkdf2(ck, EMPTY_BYTES)
        val datagramSecret = hmacSha256(ck, DATAGRAM_SECRET_INFO)

        val split = NoiseSplitResult(
            sendCipher = NoiseCipher(c1Key),
            recvCipher = NoiseCipher(c2Key),
            handshakeHash = h.copyOf(),
            datagramSecret = datagramSecret,
            remoteStaticKey = rs.copyOf()
        )
        return msg3 to split
    }

    private fun mixHash(data: ByteArray) {
        val md = sha256TL.get()!!
        md.reset()
        md.update(h)
        md.update(data)
        h = md.digest()
    }

    private fun mixKey(ikm: ByteArray) {
        val (newCk, newK) = hkdf2(ck, ikm)
        ck = newCk
        k = newK
        n = 0L
    }

    private fun encryptAndHash(plaintext: ByteArray): ByteArray {
        val key = k
        if (key == null) {
            mixHash(plaintext)
            return plaintext
        }
        val ct = NoiseCipher.aesGcm(Cipher.ENCRYPT_MODE, key, n, h, plaintext)
        n++
        mixHash(ct)
        return ct
    }

    private fun decryptAndHash(ciphertext: ByteArray): ByteArray {
        val key = k
        if (key == null) {
            mixHash(ciphertext)
            return ciphertext
        }
        val pt = NoiseCipher.aesGcm(Cipher.DECRYPT_MODE, key, n, h, ciphertext)
        n++
        mixHash(ciphertext)
        return pt
    }

    companion object {
        private val EMPTY_BYTES = ByteArray(0)
        private val DEFAULT_PROLOGUE = "MacWorkspace/2".toByteArray(Charsets.UTF_8)
        private val DATAGRAM_SECRET_INFO = "MacWorkspace/2 datagrams".toByteArray(Charsets.UTF_8)
        private val PROTOCOL_NAME_PADDED = ByteArray(32).also {
            val proto = "Noise_XX_25519_AESGCM_SHA256".toByteArray(Charsets.US_ASCII)
            System.arraycopy(proto, 0, it, 0, proto.size)
        }
        private val sha256TL = ThreadLocal.withInitial { MessageDigest.getInstance("SHA-256") }
        private val hmacTL = ThreadLocal.withInitial { Mac.getInstance("HmacSHA256") }

        fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
            val mac = hmacTL.get()!!
            mac.init(SecretKeySpec(key, "HmacSHA256"))
            return mac.doFinal(data)
        }

        private fun hkdf2(ck: ByteArray, ikm: ByteArray): Pair<ByteArray, ByteArray> {
            val mac = hmacTL.get()!!
            mac.init(SecretKeySpec(ck, "HmacSHA256"))
            val temp = mac.doFinal(ikm)
            val tempSpec = SecretKeySpec(temp, "HmacSHA256")
            mac.init(tempSpec)
            mac.update(0x01.toByte())
            val out1 = mac.doFinal()
            mac.init(tempSpec)
            mac.update(out1)
            mac.update(0x02.toByte())
            val out2 = mac.doFinal()
            return out1 to out2
        }
    }
}
