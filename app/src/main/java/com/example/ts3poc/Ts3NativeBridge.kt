package com.example.ts3poc

import android.os.Handler
import android.os.Looper

interface Ts3EventListener {
    fun onStatusChanged(status: String)
    fun onConnected()
    fun onDisconnected()
    fun onConnectionError(error: String)
    fun onChannelsUpdated(channels: List<Ts3Channel>)
    fun onClientsUpdated(clients: List<String>)
    fun onSpeakerChanged(speakerName: String)
    fun onChatReceived(message: String)
}

object Ts3NativeBridge {
    init {
        System.loadLibrary("ts3poc")
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    var listener: Ts3EventListener? = null
    var audioOutputListener: ((ShortArray) -> Unit)? = null

    @Volatile
    private var connected = false

    @Volatile
    var isTalking = false
        private set

    fun initEngine() {
        nativeInit(this)
    }

    fun connect(profile: ServerProfile): Boolean {
        return nativeConnect(
            profile.host,
            profile.port.toLong(),
            profile.nickname,
            profile.serverPassword,
            profile.defaultChannel
        )
    }

    fun disconnect() {
        nativeDisconnect()
        connected = false
    }

    fun isConnected(): Boolean = connected

    fun setClientTalking(talking: Boolean) {
        isTalking = talking
        nativeSetTalking(talking)
    }

    fun setTxGain(gainMultiplier: Float) = nativeSetTxGain(gainMultiplier)
    fun setRxBoost(boostMultiplier: Float) = nativeSetRxBoost(boostMultiplier)
    fun pushMicPcm(pcm: ShortArray) = nativePushMicPcm(pcm)

    fun joinChannel(channelId: Long, password: String): Boolean {
        nativeJoinChannel(channelId, password)
        return true
    }

    fun sendTextMessage(message: String) = nativeSendTextMessage(message)

    // --- Dipanggil balik oleh Rust JNI ---
    @Suppress("unused")
    fun onStatusChanged(status: String) {
        mainHandler.post { listener?.onStatusChanged(status) }
    }

    @Suppress("unused")
    fun onConnected() {
        connected = true
        mainHandler.post { listener?.onConnected() }
    }

    @Suppress("unused")
    fun onDisconnected() {
        connected = false
        isTalking = false
        mainHandler.post { listener?.onDisconnected() }
    }

    @Suppress("unused")
    fun onConnectionError(error: String) {
        connected = false
        mainHandler.post { listener?.onConnectionError(error) }
    }

    @Suppress("unused")
    fun onChannelsUpdated(raw: String) {
        val list = raw.lines().filter { it.isNotBlank() }.mapNotNull { line ->
            val parts = line.split("|")
            if (parts.size >= 3) {
                Ts3Channel(
                    channelId = parts[0].toLongOrNull() ?: 0L,
                    name = parts[1],
                    hasPassword = parts[2] == "1",
                    userCount = 0
                )
            } else null
        }
        mainHandler.post { listener?.onChannelsUpdated(list) }
    }

    @Suppress("unused")
    fun onClientsUpdated(raw: String) {
        val users = raw.lines().filter { it.isNotBlank() }.map { line ->
            line.substringBefore("|")
        }
        mainHandler.post { listener?.onClientsUpdated(users) }
    }

    @Suppress("unused")
    fun onSpeakerChanged(speaker: String) {
        mainHandler.post { listener?.onSpeakerChanged(speaker) }
    }

    @Suppress("unused")
    fun onChatReceived(msg: String) {
        mainHandler.post { listener?.onChatReceived(msg) }
    }

    @Suppress("unused")
    fun onAudioSamplesReceived(samples: ShortArray) {
        audioOutputListener?.invoke(samples)
    }

    // --- Native Rust JNI Methods ---
    private external fun nativeInit(callback: Any)
    private external fun nativeConnect(host: String, port: Long, nickname: String, serverPass: String, defaultChannel: String): Boolean
    private external fun nativeDisconnect()
    private external fun nativeSetTalking(talking: Boolean)
    private external fun nativeSetTxGain(gain: Float)
    private external fun nativeSetRxBoost(boost: Float)
    private external fun nativePushMicPcm(pcm: ShortArray)
    private external fun nativeJoinChannel(channelId: Long, password: String)
    private external fun nativeSendTextMessage(message: String)
}
