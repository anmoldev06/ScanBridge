package com.scanbridge.app.scanner

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.media.SoundPool
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import java.io.File
import java.io.FileOutputStream
import kotlin.math.PI
import kotlin.math.sin

class FeedbackManager(private val context: Context) {

    private var soundPool: SoundPool? = null
    private var soundId: Int = 0
    private var isSoundLoaded: Boolean = false
    private var beepWavFile: File? = null
    private var toneGenerator: ToneGenerator? = null

    init {
        try {
            beepWavFile = createBeepWavFile(context)
            initSoundPool()
        } catch (e: Exception) { }

        try {
            toneGenerator = ToneGenerator(AudioManager.STREAM_NOTIFICATION, 100)
        } catch (e: Exception) { }
    }

    private fun initSoundPool() {
        try {
            val file = beepWavFile ?: return
            val attributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build()

            val pool = SoundPool.Builder()
                .setMaxStreams(3)
                .setAudioAttributes(attributes)
                .build()

            pool.setOnLoadCompleteListener { _, sampleId, status ->
                if (status == 0) {
                    soundId = sampleId
                    isSoundLoaded = true
                }
            }

            soundId = pool.load(file.absolutePath, 1)
            soundPool = pool
        } catch (e: Exception) {
            soundPool = null
        }
    }

    /**
     * Synthesize authentic 2800 Hz physical scanner gun sound (Zebra/Symbol/Honeywell)
     * and save as a standard RIFF/WAV file for SoundPool & MediaPlayer.
     */
    private fun createBeepWavFile(context: Context): File {
        val file = File(context.cacheDir, "scanbridge_beep.wav")
        if (file.exists() && file.length() > 200) return file

        val sampleRate = 44100
        val durationSeconds = 0.085 // 85 ms
        val numSamples = (durationSeconds * sampleRate).toInt()
        val frequency = 2800.0 // Iconic 2.8 kHz sharp barcode scanner gun beep

        val pcmData = ByteArray(numSamples * 2)
        val rampSamples = (sampleRate * 0.005).toInt() // 5ms attack/decay to prevent speaker pop

        for (i in 0 until numSamples) {
            val t = i.toDouble() / sampleRate
            val rawSine = sin(2.0 * PI * frequency * t)
            val attack = if (i < rampSamples) i.toDouble() / rampSamples else 1.0
            val decay = if (i > numSamples - rampSamples) (numSamples - i).toDouble() / rampSamples else 1.0
            val sample = (rawSine * attack * decay * 32767 * 0.98).toInt()
            val s = sample.coerceIn(-32768, 32767).toShort()
            pcmData[i * 2] = (s.toInt() and 0xFF).toByte()
            pcmData[i * 2 + 1] = ((s.toInt() shr 8) and 0xFF).toByte()
        }

        val totalAudioLen = pcmData.size
        val totalDataLen = totalAudioLen + 36
        val byteRate = sampleRate * 1 * 2

        val header = ByteArray(44)
        header[0] = 'R'.code.toByte(); header[1] = 'I'.code.toByte(); header[2] = 'F'.code.toByte(); header[3] = 'F'.code.toByte()
        header[4] = (totalDataLen and 0xff).toByte()
        header[5] = ((totalDataLen shr 8) and 0xff).toByte()
        header[6] = ((totalDataLen shr 16) and 0xff).toByte()
        header[7] = ((totalDataLen shr 24) and 0xff).toByte()
        header[8] = 'W'.code.toByte(); header[9] = 'A'.code.toByte(); header[10] = 'V'.code.toByte(); header[11] = 'E'.code.toByte()
        header[12] = 'f'.code.toByte(); header[13] = 'm'.code.toByte(); header[14] = 't'.code.toByte(); header[15] = ' '.code.toByte()
        header[16] = 16; header[17] = 0; header[18] = 0; header[19] = 0
        header[20] = 1; header[21] = 0 // PCM
        header[22] = 1; header[23] = 0 // Mono
        header[24] = (sampleRate and 0xff).toByte()
        header[25] = ((sampleRate shr 8) and 0xff).toByte()
        header[26] = ((sampleRate shr 16) and 0xff).toByte()
        header[27] = ((sampleRate shr 24) and 0xff).toByte()
        header[28] = (byteRate and 0xff).toByte()
        header[29] = ((byteRate shr 8) and 0xff).toByte()
        header[30] = ((byteRate shr 16) and 0xff).toByte()
        header[31] = ((byteRate shr 24) and 0xff).toByte()
        header[32] = 2; header[33] = 0 // Block align
        header[34] = 16; header[35] = 0 // Bits per sample
        header[36] = 'd'.code.toByte(); header[37] = 'a'.code.toByte(); header[38] = 't'.code.toByte(); header[39] = 'a'.code.toByte()
        header[40] = (totalAudioLen and 0xff).toByte()
        header[41] = ((totalAudioLen shr 8) and 0xff).toByte()
        header[42] = ((totalAudioLen shr 16) and 0xff).toByte()
        header[43] = ((totalAudioLen shr 24) and 0xff).toByte()

        FileOutputStream(file).use { fos ->
            fos.write(header)
            fos.write(pcmData)
        }
        return file
    }

    fun playBeep() {
        // Ensure media volume isn't 0
        try {
            val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            val curVol = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
            if (curVol == 0) {
                // If media volume is 0, give it a sensible default (e.g. 60%) so beep is audible
                val maxVol = audioManager?.getStreamMaxVolume(AudioManager.STREAM_MUSIC) ?: 15
                audioManager?.setStreamVolume(AudioManager.STREAM_MUSIC, (maxVol * 0.6).toInt(), 0)
            }
        } catch (e: Exception) { }

        // 1. Primary: SoundPool (Fast, zero-latency)
        try {
            val pool = soundPool
            if (pool != null && isSoundLoaded && soundId != 0) {
                val streamId = pool.play(soundId, 1.0f, 1.0f, 1, 0, 1.0f)
                if (streamId != 0) return
            }
        } catch (e: Exception) { }

        // 2. Fallback: MediaPlayer on USAGE_MEDIA
        try {
            val file = beepWavFile
            if (file != null && file.exists()) {
                val mp = MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    setDataSource(file.absolutePath)
                    prepare()
                    setOnCompletionListener { it.release() }
                    start()
                }
                return
            }
        } catch (e: Exception) { }

        // 3. Fallback: ToneGenerator
        try {
            toneGenerator?.startTone(ToneGenerator.TONE_PROP_BEEP, 80)
        } catch (e: Exception) { }
    }

    fun vibrate() {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vibratorManager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                val vibrator = vibratorManager?.defaultVibrator
                vibrator?.vibrate(VibrationEffect.createOneShot(55, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                val vibrator = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    vibrator?.vibrate(VibrationEffect.createOneShot(55, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    vibrator?.vibrate(55)
                }
            }
        } catch (e: Exception) { }
    }

    fun release() {
        try {
            soundPool?.release()
            soundPool = null
            toneGenerator?.release()
            toneGenerator = null
        } catch (e: Exception) { }
    }
}
