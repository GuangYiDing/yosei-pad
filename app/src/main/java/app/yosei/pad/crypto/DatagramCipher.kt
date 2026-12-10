package app.yosei.pad.crypto

import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Yosei UDP datagram AEAD cipher matching Yosei/Datagrams.swift:
 * - Keys derived via HKDF-SHA256(ikm = datagramSecret, salt = saltBytes, info = "MacWorkspace/2 datagram keys", 64 bytes)
 * - Header (9 bytes): [0x57 ('W')][BE uint64 counter]
 * - Nonce  (12 bytes): [0x00, 0x00, 0x00, 0x00][BE uint64 counter]
 * - Wire packet: header(9) || AES-256-GCM ciphertext || tag(16), with AAD = header(9)
 * - Includes 64-packet anti-replay window.
 *
 * Performance: Reuses Cipher instances, SecretKeySpecs (preserving AES key schedule),
 * and scratch nonce buffers per direction, and supports zero-allocation sealInto/openInto.
 */
class DatagramCipher(
    datagramSecret: ByteArray,
    salt: ByteArray = ByteArray(0),
    isInitiator: Boolean = true
) {
    private val sendLock = Any()
    private val recvLock = Any()
    private val sendKeySpec: SecretKeySpec
    private val recvKeySpec: SecretKeySpec
    private var sendCipher: Cipher = Cipher.getInstance(TRANSFORMATION)
    private var recvCipher: Cipher = Cipher.getInstance(TRANSFORMATION)
    private val sendNonce = ByteArray(12)
    private val recvNonce = ByteArray(12)
    private var sendCounter: Long = 0L

    // Sliding 64-bit replay window for received counters
    private var maxRecvCounter: Long = -1L
    private var replayBitmap: Long = 0L

    init {
        val okm = hkdfSha256(
            ikm = datagramSecret,
            salt = salt,
            info = INFO_BYTES,
            length = 64
        )
        // Mac host initializes DatagramCipher with isViewer=false -> sendKey=k0, receiveKey=k1.
        // Android viewer (isInitiator=true) therefore sends with k1 and receives with k0.
        if (isInitiator) {
            sendKeySpec = SecretKeySpec(okm, 32, 32, "AES")
            recvKeySpec = SecretKeySpec(okm, 0, 32, "AES")
        } else {
            sendKeySpec = SecretKeySpec(okm, 0, 32, "AES")
            recvKeySpec = SecretKeySpec(okm, 32, 32, "AES")
        }
    }

    fun seal(plaintext: ByteArray): ByteArray {
        val out = ByteArray(HEADER_SIZE + plaintext.size + TAG_SIZE)
        val written = sealInto(plaintext, 0, plaintext.size, out)
        return if (written == out.size) out else out.copyOf(written)
    }

    /**
     * Encrypts [plaintext] directly into [out] without intermediate buffer copies.
     * [out] must have length >= HEADER_SIZE + plainLength + TAG_SIZE.
     * Returns total wire datagram length written into [out].
     */
    fun sealInto(plaintext: ByteArray, plainOffset: Int, plainLength: Int, out: ByteArray): Int = synchronized(sendLock) {
        val counter = sendCounter++
        out[0] = MAGIC_W
        putBigEndianLong(out, 1, counter)
        putBigEndianLong(sendNonce, 4, counter)

        sendCipher.init(Cipher.ENCRYPT_MODE, sendKeySpec, GCMParameterSpec(128, sendNonce))
        sendCipher.updateAAD(out, 0, HEADER_SIZE)
        val ctLen = sendCipher.doFinal(plaintext, plainOffset, plainLength, out, HEADER_SIZE)
        HEADER_SIZE + ctLen
    }

    fun open(datagram: ByteArray, length: Int = datagram.size): ByteArray? = synchronized(recvLock) {
        if (length < HEADER_SIZE + TAG_SIZE) return@synchronized null
        if (datagram[0] != MAGIC_W) return@synchronized null

        val counter = getBigEndianLong(datagram, 1)
        if (counter < 0L) return@synchronized null
        if (!checkReplayCandidate(counter)) return@synchronized null

        putBigEndianLong(recvNonce, 4, counter)
        val pt = ByteArray(length - HEADER_SIZE - TAG_SIZE)
        try {
            recvCipher.init(Cipher.DECRYPT_MODE, recvKeySpec, GCMParameterSpec(128, recvNonce))
            recvCipher.updateAAD(datagram, 0, HEADER_SIZE)
            val written = recvCipher.doFinal(datagram, HEADER_SIZE, length - HEADER_SIZE, pt, 0)
            acceptReplayCounter(counter)
            if (written == pt.size) pt else pt.copyOf(written)
        } catch (_: Exception) {
            // Reset Cipher instance if provider left it in a dirty state after auth failure
            recvCipher = Cipher.getInstance(TRANSFORMATION)
            null
        }
    }

    /**
     * Zero-allocation decrypt into caller-owned [out] buffer.
     * [out] must have length >= length - HEADER_SIZE - TAG_SIZE.
     * Returns plaintext length (>= 0) on success, or -1 if invalid / replayed / auth failed.
     */
    fun openInto(datagram: ByteArray, length: Int, out: ByteArray): Int = synchronized(recvLock) {
        if (length < HEADER_SIZE + TAG_SIZE) return@synchronized -1
        if (datagram[0] != MAGIC_W) return@synchronized -1
        val expectedPtLen = length - HEADER_SIZE - TAG_SIZE
        if (out.size < expectedPtLen) return@synchronized -1

        val counter = getBigEndianLong(datagram, 1)
        if (counter < 0L) return@synchronized -1
        if (!checkReplayCandidate(counter)) return@synchronized -1

        putBigEndianLong(recvNonce, 4, counter)
        try {
            recvCipher.init(Cipher.DECRYPT_MODE, recvKeySpec, GCMParameterSpec(128, recvNonce))
            recvCipher.updateAAD(datagram, 0, HEADER_SIZE)
            val written = recvCipher.doFinal(datagram, HEADER_SIZE, length - HEADER_SIZE, out, 0)
            acceptReplayCounter(counter)
            written
        } catch (_: Exception) {
            recvCipher = Cipher.getInstance(TRANSFORMATION)
            -1
        }
    }

    private fun checkReplayCandidate(counter: Long): Boolean {
        if (maxRecvCounter < 0L || counter > maxRecvCounter) return true
        val diff = maxRecvCounter - counter
        if (diff >= 64L) return false
        return ((replayBitmap ushr diff.toInt()) and 1L) == 0L
    }

    private fun acceptReplayCounter(counter: Long) {
        if (maxRecvCounter < 0L) {
            maxRecvCounter = counter
            replayBitmap = 1L
        } else if (counter > maxRecvCounter) {
            val diff = counter - maxRecvCounter
            replayBitmap = if (diff >= 64L) 1L else (replayBitmap shl diff.toInt()) or 1L
            maxRecvCounter = counter
        } else {
            val diff = (maxRecvCounter - counter).toInt()
            replayBitmap = replayBitmap or (1L shl diff)
        }
    }

    companion object {
        const val MAGIC_W: Byte = 0x57 // 'W'
        const val HEADER_SIZE = 9
        const val TAG_SIZE = 16
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private val INFO_BYTES = "MacWorkspace/2 datagram keys".toByteArray(Charsets.UTF_8)
        private val ZERO_SALT_32 = ByteArray(32)
        private val hmacTL = ThreadLocal.withInitial { Mac.getInstance("HmacSHA256") }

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

        private fun getBigEndianLong(src: ByteArray, offset: Int): Long =
            ((src[offset].toLong() and 0xffL) shl 56) or
                ((src[offset + 1].toLong() and 0xffL) shl 48) or
                ((src[offset + 2].toLong() and 0xffL) shl 40) or
                ((src[offset + 3].toLong() and 0xffL) shl 32) or
                ((src[offset + 4].toLong() and 0xffL) shl 24) or
                ((src[offset + 5].toLong() and 0xffL) shl 16) or
                ((src[offset + 6].toLong() and 0xffL) shl 8) or
                (src[offset + 7].toLong() and 0xffL)

        fun hkdfSha256(ikm: ByteArray, salt: ByteArray, info: ByteArray, length: Int): ByteArray {
            val actualSalt = if (salt.isEmpty()) ZERO_SALT_32 else salt
            val mac = hmacTL.get()!!
            mac.init(SecretKeySpec(actualSalt, "HmacSHA256"))
            val prk = mac.doFinal(ikm)
            val prkSpec = SecretKeySpec(prk, "HmacSHA256")

            val out = ByteArray(length)
            var t: ByteArray? = null
            var offset = 0
            var blockIndex = 1
            while (offset < length) {
                mac.init(prkSpec)
                if (t != null) mac.update(t)
                mac.update(info)
                mac.update(blockIndex.toByte())
                val block = mac.doFinal()
                t = block
                val copyLen = minOf(block.size, length - offset)
                System.arraycopy(block, 0, out, offset, copyLen)
                offset += copyLen
                blockIndex++
            }
            return out
        }
    }
}
