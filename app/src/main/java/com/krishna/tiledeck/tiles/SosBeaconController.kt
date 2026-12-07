package com.krishna.tiledeck.tiles

import android.content.ComponentName
import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.TileService
import com.krishna.tiledeck.data.TilePrefs
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.PI
import kotlin.math.sin

/**
 * Continuous SOS Emergency Beacon (Alarm Siren + Morse S-O-S Flashlight Flicker).
 * Runs non-stop until toggled OFF by tapping the SOS tile or Stop button again.
 */
object SosBeaconController {

    private val running = AtomicBoolean(false)
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var prevAlarmVol: Int = -1
    @Volatile private var torchThread: Thread? = null
    @Volatile private var audioThread: Thread? = null

    fun isRunning(): Boolean = running.get()

    fun toggle(context: Context, dryRun: Boolean): TileExecutionResult {
        val next = !running.get()
        if (dryRun) {
            return TileExecutionResult(next, if (next) "SOS ACTIVE" else "Off", true, "OK (SOS Siren + Morse Flash)")
        }
        return if (next) {
            start(context)
            TileExecutionResult(true, "SOS ACTIVE", true, "SOS Siren & Flicker ON")
        } else {
            stop(context)
            TileExecutionResult(false, "Off", true, "SOS Stopped")
        }
    }

    fun start(context: Context) {
        if (!running.compareAndSet(false, true)) return
        val app = context.applicationContext
        TilePrefs.setTileActive(app, "sos_strobe", true)
        TilePrefs.setSubtitle(app, "sos_strobe", "SOS ACTIVE")
        refreshTile(app)

        // Boost alarm volume safely so siren is audible even in Silent/Vibrate mode
        runCatching {
            val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            prevAlarmVol = am.getStreamVolume(AudioManager.STREAM_ALARM)
            val max = am.getStreamMaxVolume(AudioManager.STREAM_ALARM)
            am.setStreamVolume(AudioManager.STREAM_ALARM, (max * 0.9f).toInt().coerceAtLeast(1), 0)
        }

        // 1. Continuous Morse S-O-S (... --- ...) LED flashlight flicker loop
        torchThread = Thread {
            val cm = app.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            val camId = cm?.cameraIdList?.firstOrNull { id ->
                runCatching { cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true }.getOrDefault(false)
            }
            // Morse S-O-S: 3 short (150ms), 3 long (420ms), 3 short (150ms)
            val patternOnMs = longArrayOf(150, 150, 150, 420, 420, 420, 150, 150, 150)
            val patternGapMs = longArrayOf(120, 120, 260, 140, 140, 260, 120, 120, 620)
            try {
                while (running.get() && camId != null && cm != null) {
                    for (i in patternOnMs.indices) {
                        if (!running.get()) break
                        runCatching { cm.setTorchMode(camId, true) }
                        sleepQuiet(patternOnMs[i])
                        runCatching { cm.setTorchMode(camId, false) }
                        if (!running.get()) break
                        sleepQuiet(patternGapMs[i])
                    }
                }
            } finally {
                if (camId != null && cm != null) {
                    runCatching { cm.setTorchMode(camId, false) }
                }
            }
        }.apply { isDaemon = true; start() }

        // 2. Continuous loud alternating emergency siren via AudioTrack (USAGE_ALARM)
        audioThread = Thread {
            val sampleRate = 22050
            val cycleSamples = sampleRate // 1.0s siren cycle (0.5s high + 0.5s low)
            val pcm = ShortArray(cycleSamples)
            val half = cycleSamples / 2
            for (i in 0 until cycleSamples) {
                val freq = if (i < half) 1380.0 else 920.0
                val v = sin(2.0 * PI * freq * i / sampleRate)
                pcm[i] = (v * 30000.0).toInt().toShort()
            }
            var track: AudioTrack? = null
            try {
                val minBuf = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(pcm.size * 2)

                track = AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ALARM)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(minBuf)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()

                track.play()
                while (running.get()) {
                    track.write(pcm, 0, pcm.size)
                }
            } catch (_: Throwable) {
            } finally {
                runCatching {
                    track?.pause()
                    track?.flush()
                    track?.stop()
                    track?.release()
                }
            }
        }.apply { isDaemon = true; start() }
    }

    fun stop(context: Context) {
        running.set(false)
        val app = context.applicationContext
        runCatching { torchThread?.interrupt() }
        runCatching { audioThread?.interrupt() }
        torchThread = null
        audioThread = null

        // Guarantee torch is turned off immediately
        runCatching {
            val cm = app.getSystemService(Context.CAMERA_SERVICE) as CameraManager
            val camId = cm.cameraIdList.firstOrNull { id ->
                cm.getCameraCharacteristics(id).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            }
            if (camId != null) cm.setTorchMode(camId, false)
        }

        // Restore previous alarm volume
        val saved = prevAlarmVol
        if (saved >= 0) {
            runCatching {
                val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
                am.setStreamVolume(AudioManager.STREAM_ALARM, saved, 0)
            }
            prevAlarmVol = -1
        }

        TilePrefs.setTileActive(app, "sos_strobe", false)
        TilePrefs.setSubtitle(app, "sos_strobe", "Off")
        refreshTile(app)
    }

    private fun sleepQuiet(ms: Long) {
        try {
            Thread.sleep(ms)
        } catch (_: InterruptedException) {
        }
    }

    private fun refreshTile(context: Context) {
        mainHandler.post {
            runCatching {
                val cn = ComponentName(context.packageName, "${context.packageName}.tiles.SosStrobeTileService")
                TileService.requestListeningState(context, cn)
            }
        }
    }
}
