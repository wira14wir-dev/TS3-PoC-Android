package com.example.ts3poc

import android.app.*
import android.content.Context
import android.content.Intent
import android.media.*
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat

class Ts3RadioService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null
    private var audioTrack: AudioTrack? = null
    private var audioRecord: AudioRecord? = null
    @Volatile private var isRunning = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        startForeground(1001, buildNotification("TS3 PoC Radio Siaga (Loudspeaker Aktif)"))

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "TS3PoC::RadioWakeLock").apply {
            acquire()
        }

        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        am.mode = AudioManager.MODE_IN_COMMUNICATION
        am.isSpeakerphoneOn = true

        startAudioLoops()
    }

    private fun startAudioLoops() {
        isRunning = true

        // 1. Setup AudioTrack (RX Loudspeaker 48kHz Mono PCM 16-bit)
        val sampleRate = 48000
        val outBufSize = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        audioTrack = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(outBufSize * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build().apply {
                play()
            }

        Ts3NativeBridge.audioOutputListener = { pcm ->
            if (isRunning) {
                audioTrack?.write(pcm, 0, pcm.size)
            }
        }

        // 2. Thread Perekam Mikrofon (TX 48kHz Mono 20ms frame = 960 samples)
        Thread {
            val inBufSize = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            try {
                audioRecord = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    inBufSize * 2
                )
                audioRecord?.startRecording()
                val frameBuf = ShortArray(960)
                while (isRunning) {
                    val read = audioRecord?.read(frameBuf, 0, frameBuf.size) ?: 0
                    if (read == frameBuf.size && Ts3NativeBridge.isTalking) {
                        Ts3NativeBridge.pushMicPcm(frameBuf)
                    }
                }
            } catch (_: SecurityException) {
            }
        }.start()
    }

    override fun onDestroy() {
        isRunning = false
        Ts3NativeBridge.audioOutputListener = null
        try {
            audioRecord?.stop()
            audioRecord?.release()
            audioTrack?.stop()
            audioTrack?.release()
        } catch (_: Exception) {}
        if (wakeLock?.isHeld == true) {
            wakeLock?.release()
        }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                "ts3_poc_channel",
                "TS3 PoC Radio Service",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        return NotificationCompat.Builder(this, "ts3_poc_channel")
            .setContentTitle("TS3 PoC Radio")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setOngoing(true)
            .build()
    }
}
