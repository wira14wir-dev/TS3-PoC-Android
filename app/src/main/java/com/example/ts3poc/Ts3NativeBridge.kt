package com.example.ts3poc

object Ts3NativeBridge {
    private var connected = false
    private var currentChannel = "Lobby Utama"

    fun connect(profile: ServerProfile): Boolean {
        connected = true
        currentChannel = profile.defaultChannel.ifEmpty { "Lobby Utama" }
        return true
    }

    fun disconnect() {
        connected = false
    }

    fun isConnected(): Boolean = connected

    fun setClientTalking(talking: Boolean) {}

    fun setTxGain(gainMultiplier: Float) {}

    fun setRxBoost(boostMultiplier: Float) {}

    fun joinChannel(channelId: Long, password: String): Boolean {
        return true
    }

    fun sendTextMessage(message: String) {}
}
