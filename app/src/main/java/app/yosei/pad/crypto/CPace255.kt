package app.yosei.pad.crypto

import java.security.MessageDigest

/**
 * Exact IETF CPace255 PAKE implementation matching Yosei Mac's 6-digit code pairing exchange:
 * - DSI = "CPace255"
 * - CI  = "MacWorkspace/2"
 * - sid = Noise XX handshakeHash (32 bytes) || attemptByte (1 byte: 0, 1, 2)
 * - Z_pad = zero_bytes(max(0, 128 - len(lv(DSI)) - len(lv(PRS)) - 1))
 * - Generator input = lv(DSI) || lv(PRS) || Z_pad || lv(CI) || lv(sid)
 * - ISK = SHA-512(lv("CPace255_ISK") || lv(sid) || lv(K) || lv(viewerY) || lv("viewer") || lv(hostY) || lv("host"))
 * - Confirmation tags = HMAC-SHA256(ISK, "MacWorkspace pairing host" / "MacWorkspace pairing viewer")
 */
class CPace255Viewer(
    code: String,
    handshakeHash: ByteArray,
    attempt: Int = 0,
    channelId: ByteArray = DEFAULT_CHANNEL_ID
) {
    val sid: ByteArray = ByteArray(handshakeHash.size + 1).also {
        System.arraycopy(handshakeHash, 0, it, 0, handshakeHash.size)
        it[handshakeHash.size] = (attempt and 0xff).toByte()
    }

    private val ephemPrivate: ByteArray = Curve25519.generatePrivateKey()
    val viewerShareY: ByteArray

    init {
        val g = computeGenerator(
            prs = code.toByteArray(Charsets.UTF_8),
            ci = channelId,
            sid = sid
        )
        viewerShareY = Curve25519.scalarMult(ephemPrivate, g)
    }

    fun finish(hostShareY: ByteArray): ByteArray {
        require(hostShareY.size == 32) { "Malformed host pairing share" }
        val k = Curve25519.scalarMult(ephemPrivate, hostShareY)
        require(!Curve25519.isAllZero(k)) { "All-zero CPace shared secret" }

        val md = sha512TL.get()!!
        md.reset()
        md.update(LV_DSI_ISK)
        updateLv(md, sid)
        updateLv(md, k)
        updateLv(md, viewerShareY)
        md.update(LV_VIEWER)
        updateLv(md, hostShareY)
        md.update(LV_HOST)
        return md.digest()
    }

    companion object {
        private const val DSI_STR = "CPace255"
        private const val SHA512_BLOCK_BYTES = 128

        private val DEFAULT_CHANNEL_ID = "MacWorkspace/2".toByteArray(Charsets.UTF_8)
        private val HOST_TAG_LABEL = "MacWorkspace pairing host".toByteArray(Charsets.UTF_8)
        private val VIEWER_TAG_LABEL = "MacWorkspace pairing viewer".toByteArray(Charsets.UTF_8)
        private val LV_DSI = lv(DSI_STR.toByteArray(Charsets.UTF_8))
        private val LV_DSI_ISK = lv((DSI_STR + "_ISK").toByteArray(Charsets.UTF_8))
        private val LV_VIEWER = lv("viewer".toByteArray(Charsets.UTF_8))
        private val LV_HOST = lv("host".toByteArray(Charsets.UTF_8))
        private val ZERO_PAD_128 = ByteArray(SHA512_BLOCK_BYTES)

        private val sha512TL = ThreadLocal.withInitial { MessageDigest.getInstance("SHA-512") }

        fun expectedHostTag(isk: ByteArray): ByteArray =
            NoiseXXInitiator.hmacSha256(isk, HOST_TAG_LABEL)

        fun viewerTag(isk: ByteArray): ByteArray =
            NoiseXXInitiator.hmacSha256(isk, VIEWER_TAG_LABEL)

        fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean {
            if (a.size != b.size) return false
            var diff = 0
            for (i in a.indices) diff = diff or (a[i].toInt() xor b[i].toInt())
            return diff == 0
        }

        internal fun computeGenerator(prs: ByteArray, ci: ByteArray, sid: ByteArray): ByteArray {
            val prsLvLen = leb128Size(prs.size) + prs.size
            val padLen = maxOf(0, SHA512_BLOCK_BYTES - LV_DSI.size - prsLvLen - 1)

            val md = sha512TL.get()!!
            md.reset()
            md.update(LV_DSI)
            updateLv(md, prs)
            if (padLen > 0) md.update(ZERO_PAD_128, 0, padLen)
            updateLv(md, ci)
            updateLv(md, sid)

            val digest = md.digest()
            val uniform32 = ByteArray(32)
            System.arraycopy(digest, 0, uniform32, 0, 32)
            return Curve25519.elligator2(uniform32)
        }

        /** Unsigned LEB128 length-prefixed byte string (draft-irtf-cfrg-cpace). */
        internal fun lv(data: ByteArray): ByteArray {
            val prefixLen = leb128Size(data.size)
            val out = ByteArray(prefixLen + data.size)
            var idx = 0
            var n = data.size
            while (true) {
                var b = n and 0x7f
                n = n ushr 7
                if (n != 0) b = b or 0x80
                out[idx++] = b.toByte()
                if (n == 0) break
            }
            System.arraycopy(data, 0, out, idx, data.size)
            return out
        }

        private fun leb128Size(size: Int): Int {
            var n = size ushr 7
            var len = 1
            while (n != 0) {
                len++
                n = n ushr 7
            }
            return len
        }

        private fun updateLv(md: MessageDigest, data: ByteArray) {
            var n = data.size
            while (true) {
                var b = n and 0x7f
                n = n ushr 7
                if (n != 0) b = b or 0x80
                md.update(b.toByte())
                if (n == 0) break
            }
            md.update(data)
        }
    }
}
