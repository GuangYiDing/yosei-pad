package app.yosei.pad.media

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.util.Log
import app.yosei.pad.protocol.YoseiWire
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Decodes Yosei Mac's 48kHz stereo 10ms Opus audio packets using Android's built-in
 * MediaCodec ("audio/opus") and plays them via low-latency AudioTrack.
 *
 * Lifecycle invariant:
 * - `drainThread` is always joined BEFORE `MediaCodec.stop()/release()` and `AudioTrack.stop()/release()`.
 * - Local `AudioTrack`/`MediaCodec` instances are always released if `start()` fails midway.
 */
class OpusAudioPlayer {
    @Volatile var muted: Boolean = false

    private val lock = Any()
    private var codec: MediaCodec? = null
    private var audioTrack: AudioTrack? = null
    private var drainThread: Thread? = null
    @Volatile private var running = false
    @Volatile private var packetsQueued = 0L
    @Volatile private var pcmBuffersPlayed = 0L

    fun start() {
        synchronized(lock) {
            if (running || muted) return
            var createdTrack: AudioTrack? = null
            var createdCodec: MediaCodec? = null
            try {
                val sampleRate = 48_000
                val channels = 2

                val minBuf = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_STEREO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(3840)

                val track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
                    .build()
                createdTrack = track
                track.play()

                // Standard 19-byte RFC 7845 OpusHead CSD-0 (48kHz stereo, pre-skip=312)
                val opusHead = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN).apply {
                    put("OpusHead".toByteArray(Charsets.US_ASCII))
                    put(1) // version
                    put(channels.toByte())
                    putShort(312) // pre-skip
                    putInt(sampleRate)
                    putShort(0) // output gain
                    put(0) // channel mapping family
                    flip()
                }
                val preSkipNs = ByteBuffer.allocate(8).order(ByteOrder.nativeOrder()).apply {
                    putLong(6_500_000L) // 312 samples @ 48kHz
                    flip()
                }
                val seekPreRollNs = ByteBuffer.allocate(8).order(ByteOrder.nativeOrder()).apply {
                    putLong(80_000_000L) // 80ms
                    flip()
                }

                val format = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, sampleRate, channels).apply {
                    setByteBuffer("csd-0", opusHead)
                    setByteBuffer("csd-1", preSkipNs)
                    setByteBuffer("csd-2", seekPreRollNs)
                }

                val c = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
                createdCodec = c
                c.configure(format, null, null, 0)
                c.start()

                audioTrack = track
                codec = c
                createdTrack = null
                createdCodec = null
                running = true
                startDrainLoop(c, track)
                Log.i(TAG, "OpusAudioPlayer started (48kHz stereo)")
            } catch (e: Exception) {
                Log.e(TAG, "Failed to start OpusAudioPlayer", e)
                try { createdCodec?.stop() } catch (_: Exception) {}
                try { createdCodec?.release() } catch (_: Exception) {}
                try { createdTrack?.stop() } catch (_: Exception) {}
                try { createdTrack?.release() } catch (_: Exception) {}
                stopLocked()
            }
        }
    }

    fun onAudioPacket(packet: YoseiWire.DecodedAudioPacket) {
        if (muted) return
        if (!running) start()
        synchronized(lock) {
            if (!running || muted) return
            val c = codec ?: return
            try {
                val idx = c.dequeueInputBuffer(5_000L)
                if (idx >= 0) {
                    val buf = c.getInputBuffer(idx) ?: return
                    buf.clear()
                    if (packet.opusData.size <= buf.capacity()) {
                        buf.put(packet.opusData)
                        c.queueInputBuffer(idx, 0, packet.opusData.size, packet.ptsMicros, 0)
                        val count = ++packetsQueued
                        if (count == 1L) {
                            Log.i(TAG, "First Opus audio packet queued (${packet.opusData.size}B)")
                        }
                    } else {
                        c.queueInputBuffer(idx, 0, 0, packet.ptsMicros, 0)
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Audio enqueue error: ${e.message}")
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            stopLocked()
        }
    }

    private fun startDrainLoop(c: MediaCodec, track: AudioTrack) {
        val thread = Thread({
            val info = MediaCodec.BufferInfo()
            while (running) {
                try {
                    val outIdx = c.dequeueOutputBuffer(info, 15_000L)
                    if (outIdx >= 0) {
                        val outBuf = c.getOutputBuffer(outIdx)
                        if (outBuf != null && info.size > 0 && !muted) {
                            outBuf.position(info.offset)
                            outBuf.limit(info.offset + info.size)
                            track.write(outBuf, info.size, AudioTrack.WRITE_NON_BLOCKING)
                            val played = ++pcmBuffersPlayed
                            if (played == 1L) {
                                Log.i(TAG, "First Opus PCM audio buffer played (${info.size}B)")
                            }
                        }
                        c.releaseOutputBuffer(outIdx, false)
                    }
                } catch (_: IllegalStateException) {
                    break
                } catch (e: Exception) {
                    if (running) Log.w(TAG, "Audio drain error: ${e.message}")
                    break
                }
            }
        }, "YoseiOpusDrain")
        thread.isDaemon = true
        thread.start()
        drainThread = thread
    }

    private fun stopLocked() {
        running = false
        packetsQueued = 0L
        pcmBuffersPlayed = 0L
        val thread = drainThread
        drainThread = null
        // Join drain thread BEFORE releasing MediaCodec / AudioTrack to prevent native use-after-release
        if (thread != null && thread !== Thread.currentThread()) {
            try {
                thread.join(300L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        val c = codec
        codec = null
        val t = audioTrack
        audioTrack = null
        try {
            c?.stop()
        } catch (_: Exception) {
        }
        try {
            c?.release()
        } catch (_: Exception) {
        }
        try {
            t?.stop()
        } catch (_: Exception) {
        }
        try {
            t?.release()
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val TAG = "OpusAudioPlayer"
    }
}
