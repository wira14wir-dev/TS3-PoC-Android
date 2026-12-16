package com.example.ts3poc

import java.util.UUID

data class ServerProfile(
    val id: String = UUID.randomUUID().toString(),
    var name: String,
    var host: String,
    var port: Int = 9987,
    var nickname: String,
    var serverPassword: String = "",
    var defaultChannel: String = ""
)
