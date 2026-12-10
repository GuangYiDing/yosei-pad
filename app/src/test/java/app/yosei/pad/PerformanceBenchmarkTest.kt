package app.yosei.pad

import app.yosei.pad.crypto.CPace255Viewer
import app.yosei.pad.crypto.Curve25519
import app.yosei.pad.crypto.DatagramCipher
import app.yosei.pad.crypto.NoiseCipher
import app.yosei.pad.input.AppShortcuts
import app.yosei.pad.media.HevcVideoDecoder
import app.yosei.pad.protocol.VideoFrameReassembler
import app.yosei.pad.protocol.YoseiUdpTransport
import app.yosei.pad.protocol.YoseiWire
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class PerformanceBenchmarkTest {

    private fun measureUs(warmup: Int, iters: Int, block: () -> Unit): Double {
        repeat(warmup) { block() }
        val t0 = System.nanoTime()
        repeat(iters) { block() }
        val elapsedNs = System.nanoTime() - t0
        return elapsedNs.toDouble() / iters / 1000.0
    }

    @Test
    fun benchmark_all_hot_paths() {
        // 1. Curve25519 X25519 scalarMult (steady-state JIT)
        val priv = Curve25519.generatePrivateKey()
        val pub = Curve25519.publicKey(priv)
        var sink = 0
        val x25519Us = measureUs(warmup = 300, iters = 1000) {
            sink = sink xor Curve25519.scalarMult(priv, pub)[0].toInt()
        }

        // 2. Curve25519 Elligator2
        val uniform = ByteArray(32) { (it * 17 + 3).toByte() }
        val elligatorUs = measureUs(warmup = 500, iters = 2000) {
            sink = sink xor Curve25519.elligator2(uniform)[0].toInt()
        }

        // 3. CPace255 full viewer setup + finish
        val hash = ByteArray(32) { (it + 1).toByte() }
        val g = CPace255Viewer.computeGenerator("123456".toByteArray(), "MacWorkspace/2".toByteArray(), hash + byteArrayOf(1))
        val hostY = Curve25519.scalarMult(priv, g)
        val cpaceUs = measureUs(warmup = 100, iters = 300) {
            val v = CPace255Viewer("123456", hash, attempt = 1)
            sink = sink xor v.finish(hostY)[0].toInt()
        }

        // 4. DatagramCipher seal+open (allocating API) & sealInto+openInto (zero-alloc transport path)
        val secret = ByteArray(32) { (it * 13 + 5).toByte() }
        val salt = byteArrayOf(0x01, 0x02, 0x03, 0x04)
        val client = DatagramCipher(secret, salt, isInitiator = true)
        val host = DatagramCipher(secret, salt, isInitiator = false)
        val chunk1200 = ByteArray(1200) { it.toByte() }
        val datagramUs = measureUs(warmup = 1000, iters = 5000) {
            val sealed = client.seal(chunk1200)
            val opened = host.open(sealed)!!
            sink = sink xor opened[0].toInt()
        }
        val wireBuf = ByteArray(2048)
        val plainBuf = ByteArray(2048)
        val datagramZeroAllocUs = measureUs(warmup = 1000, iters = 5000) {
            val wLen = client.sealInto(chunk1200, 0, chunk1200.size, wireBuf)
            val pLen = host.openInto(wireBuf, wLen, plainBuf)
            sink = sink xor pLen
        }

        // 5. NoiseCipher encrypt + decrypt (1200-byte TCP frame)
        val nEnc = NoiseCipher(secret)
        val nDec = NoiseCipher(secret)
        val noiseUs = measureUs(warmup = 1000, iters = 5000) {
            val ct = nEnc.encrypt(chunk1200)
            val pt = nDec.decrypt(ct)
            sink = sink xor pt[0].toInt()
        }

        // 6. VideoFrameReassembler (32 chunks x 1200 bytes = 38.4KB HEVC frame)
        val chunkCount = 32
        val chunks = Array(chunkCount) { idx ->
            ByteBuffer.allocate(27 + 1200).order(ByteOrder.BIG_ENDIAN).apply {
                put(YoseiUdpTransport.MAGIC_V)
                put(YoseiUdpTransport.SUB_VIDEO_CHUNK)
                putInt(0)
                putShort(idx.toShort())
                putShort(chunkCount.toShort())
                put(if (idx == 0) 0x01.toByte() else 0x00.toByte())
                putLong(123456L)
                putLong(123450L)
                put(chunk1200)
            }.array()
        }
        val reassembler = VideoFrameReassembler()
        var frameId = 1
        val reassembleUs = measureUs(warmup = 500, iters = 3000) {
            val fid = frameId++
            for (c in chunks) {
                c[2] = (fid ushr 24).toByte()
                c[3] = (fid ushr 16).toByte()
                c[4] = (fid ushr 8).toByte()
                c[5] = fid.toByte()
                val r = reassembler.onChunk(c, c.size, fid.toLong() * 16_000L)
                if (r is VideoFrameReassembler.Result.Complete) {
                    sink = sink xor r.frame.hvccData.size
                }
            }
        }

        // 7. HevcVideoDecoder hvccToAnnexB & direct ByteBuffer write (64KB frame with 8 NALs)
        val hvccFrame = ByteBuffer.allocate(8 * (4 + 8192)).order(ByteOrder.BIG_ENDIAN).apply {
            val nal = ByteArray(8192) { (it and 0xff).toByte() }
            repeat(8) {
                putInt(nal.size)
                put(nal)
            }
        }.array()
        val hvccUs = measureUs(warmup = 500, iters = 3000) {
            val out = HevcVideoDecoder.hvccToAnnexB(hvccFrame)
            sink = sink xor out.size
        }
        val directBuf = ByteBuffer.allocateDirect(hvccFrame.size + 64)
        val hvccDirectUs = measureUs(warmup = 500, iters = 3000) {
            directBuf.clear()
            val n = HevcVideoDecoder.writeHvccToAnnexBBuffer(hvccFrame, directBuf)
            sink = sink xor n
        }

        // 8. YoseiWire high-frequency pointer encode (fast zero-JSONObject path)
        val inputFastUs = measureUs(warmup = 2000, iters = 20000) {
            val b = YoseiWire.encodePointerJsonBytes("move", 0.5123, 0.7891, mods = 0L)
            sink = sink xor b.size
        }

        // 9. AppShortcuts.forBundle lookup
        val shortcutsUs = measureUs(warmup = 5000, iters = 100000) {
            val (_, list) = AppShortcuts.forBundle("com.microsoft.VSCode")
            sink = sink xor list.size
        }

        println("===== YOSEI PAD BENCHMARK RESULTS (sink=$sink) =====")
        println(String.format("1. Curve25519.scalarMult:         %10.3f us/op", x25519Us))
        println(String.format("2. Curve25519.elligator2:         %10.3f us/op", elligatorUs))
        println(String.format("3. CPace255 full handshake:       %10.3f us/op", cpaceUs))
        println(String.format("4a. DatagramCipher seal+open:     %10.3f us/op", datagramUs))
        println(String.format("4b. DatagramCipher zero-alloc:    %10.3f us/op", datagramZeroAllocUs))
        println(String.format("5. NoiseCipher enc+dec:           %10.3f us/op", noiseUs))
        println(String.format("6. VideoFrameReassembler(32ch):   %10.3f us/op", reassembleUs))
        println(String.format("7a. HevcVideoDecoder hvcc->B:     %10.3f us/op", hvccUs))
        println(String.format("7b. HevcVideoDecoder direct buf:  %10.3f us/op", hvccDirectUs))
        println(String.format("8. YoseiWire pointer fast enc:    %10.3f us/op", inputFastUs))
        println(String.format("9. AppShortcuts.forBundle:        %10.3f us/op", shortcutsUs))
        println("====================================================")
        assertTrue(x25519Us > 0.0)
    }
}
