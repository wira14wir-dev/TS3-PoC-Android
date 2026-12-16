package com.example.ts3poc

import android.app.AlertDialog
import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.Toast

data class Ts3Channel(
    val channelId: Long,
    val name: String,
    val hasPassword: Boolean,
    val userCount: Int
)

object ChannelSwitchHelper {

    fun onChannelClicked(context: Context, channel: Ts3Channel, onSwitchSuccess: (String) -> Unit) {
        if (!channel.hasPassword) {
            Ts3NativeBridge.joinChannel(channel.channelId, "")
            onSwitchSuccess(channel.name)
        } else {
            val inputPassword = EditText(context).apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                hint = "Masukkan password channel"
            }

            AlertDialog.Builder(context)
                .setTitle("Channel Terkunci 🔒")
                .setMessage("Masukkan password untuk masuk ke channel \"${channel.name}\":")
                .setView(inputPassword)
                .setPositiveButton("Masuk") { _, _ ->
                    val password = inputPassword.text.toString()
                    val result = Ts3NativeBridge.joinChannel(channel.channelId, password)
                    if (result) {
                        onSwitchSuccess(channel.name)
                    } else {
                        Toast.makeText(context, "Password channel salah!", Toast.LENGTH_SHORT).show()
                    }
                }
                .setNegativeButton("Batal", null)
                .show()
        }
    }
}
