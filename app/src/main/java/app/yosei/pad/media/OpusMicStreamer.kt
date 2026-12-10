package app.yosei.pad.media

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaRecorder
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Captures 48 kHz mono audio from the Android Pad microphone, encodes it to Opus
 * via Android MediaCodec ("audio/opus"), and delivers packets for Yosei Mac's
 * YoseiMicrophone.driver (TCP 0x04 / UDP 0x56 0x04).
 *
 * Lifecycle invariant:
 * - `audioRecord.stop()` unblocks `read()`, then worker threads are joined BEFORE `release()`.
 * - Negative `AudioRecord.read()` error codes terminate the capture loop instead of busy-spinning.
 */
class OpusMicStreamer(
    private val onEncodedMicPacket: (ptsMicros: Long, opusBytes: ByteArray) -> Unit
) {
    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active.asStateFlow()

    private val _level = MutableStateFlow(0f)
    val level: StateFlow<Float> = _level.asStateFlow()

    private val lock = Any()
    private var recordThread: Thread? = null
    private var drainThread: Thread? = null
    @Volatile private var running = false
    private var audioRecord: AudioRecord? = null
    private var encoder: MediaCodec? = null

    @SuppressLint("MissingPermission")
    fun start(): Boolean = synchronized(lock) {
        if (running) return@synchronized true
        var createdRec: AudioRecord? = null
        var createdEnc: MediaCodec? = null
        try {
            val sampleRate = SAMPLE_RATE
            val channels = CHANNELS
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(3840)

            val rec = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
            createdRec = rec
            if (rec.state != AudioRecord.STATE_INITIALIZED) {
                rec.release()
                createdRec = null
                return@synchronized false
            }

            val enc = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
            createdEnc = enc
            val fmt = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_OPUS, sampleRate, channels).apply {
                setInteger(MediaFormat.KEY_BIT_RATE, 48_000)
                setInteger(MediaFormat.KEY_COMPLEXITY, 5)
            }
            enc.configure(fmt, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            enc.start()
            rec.startRecording()

            audioRecord = rec
            encoder = enc
            createdRec = null
            createdEnc = null
            running = true
            _active.value = true

            // Capture loop (20ms = 960 samples = 1920 bytes)
            val frameBytes = 1920
            recordThread = Thread({
                val pcm = ByteArray(frameBytes)
                var ptsMicros = 0L
                var lastEmittedLevel = -1f
                while (running) {
                    val read = try {
                        rec.read(pcm, 0, pcm.size)
                    } catch (_: Exception) {
                        break
                    }
                    if (read < 0) {
                        Log.w(TAG, "AudioRecord.read returned error=$read; stopping mic capture")
                        running = false
                        _active.value = false
                        _level.value = 0f
                        break
                    }
                    if (read == 0) continue

                    // Compute live mic meter level (0..1) and coalesce sub-1.5% jitter to avoid unnecessary UI churn
                    var peak = 0
                    var i = 0
                    while (i + 1 < read) {
                        val s = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xff))
                        val abs = if (s < 0) -s else s
                        if (abs > peak) peak = abs
                        i += 2
                    }
                    val newLevel = (peak / 32768f).coerceIn(0f, 1f)
                    if (kotlin.math.abs(newLevel - lastEmittedLevel) >= 0.015f || (newLevel == 0f && lastEmittedLevel != 0f)) {
                        lastEmittedLevel = newLevel
                        _level.value = newLevel
                    }

                    try {
                        val inIdx = enc.dequeueInputBuffer(10_000L)
                        if (inIdx >= 0) {
                            val buf = enc.getInputBuffer(inIdx) ?: continue
                            buf.clear()
                            val n = minOf(read, buf.capacity())
                            buf.put(pcm, 0, n)
                            enc.queueInputBuffer(inIdx, 0, n, ptsMicros, 0)
                            ptsMicros += computePcmDurationMicros(n, sampleRate, channels)
                        }
                    } catch (_: Exception) {
                        break
                    }
                }
            }, "YoseiMicRecord").apply {
                isDaemon = true
                start()
            }

            drainThread = Thread({
                val info = MediaCodec.BufferInfo()
                while (running) {
                    try {
                        val outIdx = enc.dequeueOutputBuffer(info, 15_000L)
                        if (outIdx >= 0) {
                            val outBuf = enc.getOutputBuffer(outIdx)
                            val isConfig = (info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                            if (outBuf != null && info.size > 0 && !isConfig) {
                                val data = ByteArray(info.size)
                                outBuf.position(info.offset)
                                outBuf.get(data)
                                onEncodedMicPacket(info.presentationTimeUs, data)
                            }
                            enc.releaseOutputBuffer(outIdx, false)
                        }
                    } catch (_: Exception) {
                        break
                    }
                }
            }, "YoseiMicDrain").apply {
                isDaemon = true
                start()
            }

            Log.i(TAG, "OpusMicStreamer started (48kHz mono)")
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to start OpusMicStreamer: ${e.message}")
            try { createdRec?.stop() } catch (_: Exception) {}
            try { createdRec?.release() } catch (_: Exception) {}
            try { createdEnc?.stop() } catch (_: Exception) {}
            try { createdEnc?.release() } catch (_: Exception) {}
            stopLocked()
            false
        }
    }

    fun stop() = synchronized(lock) {
        stopLocked()
    }

    private fun stopLocked() {
        running = false
        _active.value = false
        _level.value = 0f
        // Stop AudioRecord first to unblock any blocking read() on recordThread
        try {
            audioRecord?.stop()
        } catch (_: Exception) {
        }
        val recT = recordThread
        val drnT = drainThread
        recordThread = null
        drainThread = null
        // Join worker threads BEFORE releasing AudioRecord / MediaCodec to prevent native races
        if (recT != null && recT !== Thread.currentThread()) {
            try {
                recT.join(300L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        if (drnT != null && drnT !== Thread.currentThread()) {
            try {
                drnT.join(300L)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        try {
            audioRecord?.release()
        } catch (_: Exception) {
        }
        audioRecord = null
        try {
            encoder?.stop()
        } catch (_: Exception) {
        }
        try {
            encoder?.release()
        } catch (_: Exception) {
        }
        encoder = null
    }

    companion object {
        private const val TAG = "OpusMicStreamer"
        const val SAMPLE_RATE = 48_000
        const val CHANNELS = 1

        internal fun computePcmDurationMicros(
            byteCount: Int,
            sampleRate: Int = SAMPLE_RATE,
            channels: Int = CHANNELS
        ): Long {
            if (byteCount <= 0 || sampleRate <= 0 || channels <= 0) return 0L
            val bytesPerSample = 2L * channels
            val frames = byteCount.toLong() / bytesPerSample
            return (frames * 1_000_000L) / sampleRate.toLong()
        }
    }
}
