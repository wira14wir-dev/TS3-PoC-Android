package com.example.ts3poc

import android.content.Context
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken

class ServerStorage(context: Context) {
    private val prefs = context.getSharedPreferences("ts3_poc_prefs", Context.MODE_PRIVATE)
    private val gson = Gson()

    fun getServers(): MutableList<ServerProfile> {
        val json = prefs.getString("server_list", null) ?: return mutableListOf()
        val type = object : TypeToken<MutableList<ServerProfile>>() {}.type
        return gson.fromJson(json, type)
    }

    fun saveServers(list: List<ServerProfile>) {
        prefs.edit().putString("server_list", gson.toJson(list)).apply()
    }

    fun addOrUpdateServer(profile: ServerProfile) {
        val list = getServers()
        val index = list.indexOfFirst { it.id == profile.id }
        if (index >= 0) list[index] = profile else list.add(profile)
        saveServers(list)
    }

    fun deleteServer(id: String) {
        val list = getServers().filter { it.id != id }
        saveServers(list)
    }

    fun getSelectedServerId(): String? = prefs.getString("selected_server_id", null)
    fun setSelectedServerId(id: String) = prefs.edit().putString("selected_server_id", id).apply()

    fun getTxGain(): Int = prefs.getInt("tx_gain", 100)
    fun setTxGain(value: Int) = prefs.edit().putInt("tx_gain", value).apply()

    fun getRxGain(): Int = prefs.getInt("rx_gain", 70)
    fun setRxGain(value: Int) = prefs.edit().putInt("rx_gain", value).apply()
}
