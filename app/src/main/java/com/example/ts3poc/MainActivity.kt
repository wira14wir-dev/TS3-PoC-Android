package com.example.ts3poc

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.media.AudioManager
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity() {

    private lateinit var storage: ServerStorage
    private lateinit var audioManager: AudioManager
    private var activeServer: ServerProfile? = null
    private var isTransmitting = false

    private lateinit var txtHeaderStatus: TextView
    private lateinit var txtHeaderServer: TextView
    private lateinit var txtMainConnTitle: TextView
    private lateinit var txtActiveSpeaker: TextView
    private lateinit var txtBottomServerName: TextView
    private lateinit var txtCurrentChannel: TextView
    private lateinit var btnPttMain: Button

    private val pocPttReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                "android.intent.action.PTT.down", "com.android.ptt.key.down" -> startTransmit()
                "android.intent.action.PTT.up", "com.android.ptt.key.up" -> stopTransmit()
            }
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        storage = ServerStorage(this)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        audioManager.isSpeakerphoneOn = true

        checkAudioPermission()
        bindViews()
        loadInitialServer()
    }

    private fun checkAudioPermission() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 101)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun bindViews() {
        txtHeaderStatus = findViewById(R.id.txtHeaderStatus)
        txtHeaderServer = findViewById(R.id.txtHeaderServer)
        txtMainConnTitle = findViewById(R.id.txtMainConnTitle)
        txtActiveSpeaker = findViewById(R.id.txtActiveSpeaker)
        txtBottomServerName = findViewById(R.id.txtBottomServerName)
        txtCurrentChannel = findViewById(R.id.txtCurrentChannel)
        btnPttMain = findViewById(R.id.btnPttMain)

        val btnPower = findViewById<ImageButton>(R.id.btnPowerConnect)
        val btnSelectServer = findViewById<Button>(R.id.btnSelectServerMain)
        val seekQuickRx = findViewById<SeekBar>(R.id.seekQuickRx)
        val txtRxPercent = findViewById<TextView>(R.id.txtRxPercent)

        val savedRx = storage.getRxGain()
        seekQuickRx.progress = savedRx
        txtRxPercent.text = "$savedRx%"
        Ts3NativeBridge.setTxGain(storage.getTxGain() / 100f)

        btnSelectServer.setOnClickListener {
            ServerDialogHelper.showServerListDialog(this, storage) { selected ->
                activeServer = selected
                updateServerLabels()
            }
        }

        btnPower.setOnClickListener {
            if (Ts3NativeBridge.isConnected()) {
                Ts3NativeBridge.disconnect()
                updateConnectionUI(false)
            } else {
                val server = activeServer
                if (server == null) {
                    Toast.makeText(this, "Pilih server terlebih dahulu!", Toast.LENGTH_SHORT).show()
                } else if (Ts3NativeBridge.connect(server)) {
                    updateConnectionUI(true)
                }
            }
        }

        seekQuickRx.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                txtRxPercent.text = "$progress%"
                storage.setRxGain(progress)
                val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_VOICE_CALL)
                val vol = ((progress.coerceAtMost(100) / 100f) * maxVol).toInt()
                audioManager.setStreamVolume(AudioManager.STREAM_VOICE_CALL, vol, 0)
                Ts3NativeBridge.setRxBoost(progress / 100f)
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) {}
            override fun onStopTrackingTouch(seekBar: SeekBar?) {}
        })

        btnPttMain.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> { startTransmit(); true }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { stopTransmit(); true }
                else -> false
            }
        }

        val layoutBeranda = findViewById<LinearLayout>(R.id.layoutBeranda)
        val layoutPesan = findViewById<LinearLayout>(R.id.layoutPesan)

        findViewById<Button>(R.id.tabBeranda).setOnClickListener {
            layoutBeranda.visibility = View.VISIBLE
            layoutPesan.visibility = View.GONE
        }

        findViewById<Button>(R.id.tabChannel).setOnClickListener {
            val channels = listOf(
                Ts3Channel(1, "Lobby Utama", false, 5),
                Ts3Channel(2, "Ruang Koordinasi (Terkunci)", true, 3),
                Ts3Channel(3, "Channel Lapangan", false, 8)
            )
            val names = channels.map { if (it.hasPassword) "🔒 ${it.name}" else it.name }.toTypedArray()
            AlertDialog.Builder(this)
                .setTitle("Pilih Channel TS3")
                .setItems(names) { _, which ->
                    ChannelSwitchHelper.onChannelClicked(this, channels[which]) { newChannel ->
                        txtCurrentChannel.text = newChannel
                    }
                }.show()
        }

        findViewById<Button>(R.id.tabPengguna).setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Pengguna Online")
                .setItems(arrayOf("• ${activeServer?.nickname ?: "Anda"} (Aktif)"), null)
                .setPositiveButton("Tutup", null)
                .show()
        }

        findViewById<Button>(R.id.tabPesan).setOnClickListener {
            layoutBeranda.visibility = View.GONE
            layoutPesan.visibility = View.VISIBLE
        }

        findViewById<Button>(R.id.btnSendChat).setOnClickListener {
            val edtMsg = findViewById<EditText>(R.id.edtChatMessage)
            val txtHistory = findViewById<TextView>(R.id.txtChatHistory)
            val text = edtMsg.text.toString().trim()
            if (text.isNotEmpty()) {
                Ts3NativeBridge.sendTextMessage(text)
                val sender = activeServer?.nickname ?: "Saya"
                txtHistory.append("\n[$sender]: $text")
                edtMsg.text.clear()
            }
        }

        findViewById<Button>(R.id.tabPengaturan).setOnClickListener {
            showAudioAndServerSettingsDialog()
        }
    }

    private fun showAudioAndServerSettingsDialog() {
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 12)
        }

        val lblTx = TextView(this).apply {
            text = "Pengaturan Audio TX / Mic Gain (${storage.getTxGain()}%)"
        }
        val seekTx = SeekBar(this).apply {
            max = 200
            progress = storage.getTxGain()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, f: Boolean) {
                    lblTx.text = "Pengaturan Audio TX / Mic Gain ($p%)"
                    storage.setTxGain(p)
                    Ts3NativeBridge.setTxGain(p / 100f)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }

        val lblRx = TextView(this).apply {
            text = "Pengaturan Audio RX / Speaker (${storage.getRxGain()}%)"
            setPadding(0, 24, 0, 0)
        }
        val seekRx = SeekBar(this).apply {
            max = 150
            progress = storage.getRxGain()
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, p: Int, f: Boolean) {
                    lblRx.text = "Pengaturan Audio RX / Speaker ($p%)"
                    storage.setRxGain(p)
                    Ts3NativeBridge.setRxBoost(p / 100f)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }

        layout.addView(lblTx)
        layout.addView(seekTx)
        layout.addView(lblRx)
        layout.addView(seekRx)

        AlertDialog.Builder(this)
            .setTitle("Pengaturan Audio TX/RX & Server")
            .setView(layout)
            .setPositiveButton("Kelola Daftar Server") { _, _ ->
                ServerDialogHelper.showServerListDialog(this, storage) { selected ->
                    activeServer = selected
                    updateServerLabels()
                }
            }
            .setNegativeButton("Selesai", null)
            .show()
    }

    private fun loadInitialServer() {
        val savedId = storage.getSelectedServerId()
        activeServer = storage.getServers().find { it.id == savedId } ?: storage.getServers().firstOrNull()
        updateServerLabels()
    }

    private fun updateServerLabels() {
        val name = activeServer?.name ?: "Pilih server"
        txtHeaderServer.text = name
        txtBottomServerName.text = name
    }

    private fun updateConnectionUI(connected: Boolean) {
        if (connected) {
            txtHeaderStatus.text = "● Online"
            txtHeaderStatus.setTextColor(Color.parseColor("#4ADE80"))
            txtMainConnTitle.text = "● TERHUBUNG"
            txtMainConnTitle.setTextColor(Color.parseColor("#4ADE80"))
            txtActiveSpeaker.text = activeServer?.nickname ?: "STANDBY"
            txtCurrentChannel.text = activeServer?.defaultChannel?.ifEmpty { "Lobby Utama" } ?: "Lobby Utama"
            btnPttMain.text = "TEKAN PTT"
        } else {
            txtHeaderStatus.text = "● Offline"
            txtHeaderStatus.setTextColor(Color.parseColor("#94A3B8"))
            txtMainConnTitle.text = "● BELUM TERHUBUNG"
            txtMainConnTitle.setTextColor(Color.parseColor("#94A3B8"))
            txtActiveSpeaker.text = "—"
            txtCurrentChannel.text = "—"
            btnPttMain.text = "BELUM TERHUBUNG"
        }
    }

    private fun startTransmit() {
        if (!Ts3NativeBridge.isConnected() || isTransmitting) return
        isTransmitting = true
        btnPttMain.text = "TX AKTIF..."
        btnPttMain.setBackgroundColor(Color.parseColor("#DC2626"))
        txtActiveSpeaker.text = "🎙️ ${activeServer?.nickname} (TX)"
        Ts3NativeBridge.setClientTalking(true)
    }

    private fun stopTransmit() {
        if (!isTransmitting) return
        isTransmitting = false
        btnPttMain.text = "TEKAN PTT"
        btnPttMain.setBackgroundColor(Color.parseColor("#1E3A8A"))
        txtActiveSpeaker.text = activeServer?.nickname ?: "STANDBY"
        Ts3NativeBridge.setClientTalking(false)
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == 260 || keyCode == KeyEvent.KEYCODE_F1 || keyCode == KeyEvent.KEYCODE_HEADSETHOOK) {
            if (event?.repeatCount == 0) startTransmit()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (keyCode == 260 || keyCode == KeyEvent.KEYCODE_F1 || keyCode == KeyEvent.KEYCODE_HEADSETHOOK) {
            stopTransmit()
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onResume() {
        super.onResume()
        val filter = IntentFilter().apply {
            addAction("android.intent.action.PTT.down")
            addAction("android.intent.action.PTT.up")
            addAction("com.android.ptt.key.down")
            addAction("com.android.ptt.key.up")
        }
        ContextCompat.registerReceiver(this, pocPttReceiver, filter, ContextCompat.RECEIVER_EXPORTED)
    }

    override fun onPause() {
        super.onPause()
        unregisterReceiver(pocPttReceiver)
    }
}
