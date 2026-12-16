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
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.*
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : AppCompatActivity(), Ts3EventListener {

    private lateinit var storage: ServerStorage
    private lateinit var audioManager: AudioManager
    private var activeServer: ServerProfile? = null
    private var isTransmitting = false

    private var liveChannels: List<Ts3Channel> = emptyList()
    private var liveUsers: List<String> = emptyList()

    private lateinit var txtHeaderStatus: TextView
    private lateinit var txtHeaderServer: TextView
    private lateinit var txtMainConnTitle: TextView
    private lateinit var txtActiveSpeaker: TextView
    private lateinit var txtRecentLog: TextView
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

        Ts3NativeBridge.listener = this
        Ts3NativeBridge.initEngine()

        checkPermissions()
        bindViews()
        loadInitialServer()
    }

    private fun checkPermissions() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.RECORD_AUDIO)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), 101)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun bindViews() {
        txtHeaderStatus = findViewById(R.id.txtHeaderStatus)
        txtHeaderServer = findViewById(R.id.txtHeaderServer)
        txtMainConnTitle = findViewById(R.id.txtMainConnTitle)
        txtActiveSpeaker = findViewById(R.id.txtActiveSpeaker)
        txtRecentLog = findViewById(R.id.txtRecentLog)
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
        Ts3NativeBridge.setRxBoost(savedRx / 100f)

        btnSelectServer.setOnClickListener {
            ServerDialogHelper.showServerListDialog(this, storage) { selected ->
                activeServer = selected
                updateServerLabels()
            }
        }

        btnPower.setOnClickListener {
            if (Ts3NativeBridge.isConnected()) {
                Ts3NativeBridge.disconnect()
                stopService(Intent(this, Ts3RadioService::class.java))
                updateConnectionUI(false)
            } else {
                val server = activeServer
                if (server == null) {
                    Toast.makeText(this, "Pilih atau tambah server terlebih dahulu!", Toast.LENGTH_SHORT).show()
                } else {
                    txtMainConnTitle.text = "● MENGHUBUNGKAN..."
                    txtMainConnTitle.setTextColor(Color.parseColor("#FACC15"))
                    val serviceIntent = Intent(this, Ts3RadioService::class.java)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        startForegroundService(serviceIntent)
                    } else {
                        startService(serviceIntent)
                    }
                    Ts3NativeBridge.connect(server)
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
            if (liveChannels.isEmpty()) {
                Toast.makeText(this, "Hubungkan ke server TS3 untuk memuat daftar channel", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val names = liveChannels.map { if (it.hasPassword) "🔒 ${it.name}" else it.name }.toTypedArray()
            AlertDialog.Builder(this)
                .setTitle("Pilih Channel TS3 (${liveChannels.size})")
                .setItems(names) { _, which ->
                    ChannelSwitchHelper.onChannelClicked(this, liveChannels[which]) { newChannel ->
                        txtCurrentChannel.text = newChannel
                    }
                }.show()
        }

        findViewById<Button>(R.id.tabPengguna).setOnClickListener {
            val users = if (liveUsers.isEmpty()) arrayOf("• Belum ada data pengguna") else liveUsers.map { "• $it" }.toTypedArray()
            AlertDialog.Builder(this)
                .setTitle("Pengguna Online (${liveUsers.size})")
                .setItems(users, null)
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
            if (text.isNotEmpty() && Ts3NativeBridge.isConnected()) {
                Ts3NativeBridge.sendTextMessage(text)
                val sender = activeServer?.nickname ?: "Saya"
                txtHistory.append("
[$sender]: $text")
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
            txtRecentLog.text = "Terhubung ke ${activeServer?.host}:${activeServer?.port}
Loudspeaker & Background Audio Aktif"
            btnPttMain.text = "TEKAN PTT"
        } else {
            txtHeaderStatus.text = "● Offline"
            txtHeaderStatus.setTextColor(Color.parseColor("#94A3B8"))
            txtMainConnTitle.text = "● BELUM TERHUBUNG"
            txtMainConnTitle.setTextColor(Color.parseColor("#94A3B8"))
            txtActiveSpeaker.text = "—"
            txtCurrentChannel.text = "—"
            txtRecentLog.text = "Belum terhubung"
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

    // --- Callback Real-Time dari Engine TS3 ---
    override fun onStatusChanged(status: String) {
        txtRecentLog.text = status
    }

    override fun onConnected() {
        updateConnectionUI(true)
        Toast.makeText(this, "Berhasil terhubung ke Server TS3!", Toast.LENGTH_SHORT).show()
    }

    override fun onDisconnected() {
        updateConnectionUI(false)
        stopService(Intent(this, Ts3RadioService::class.java))
    }

    override fun onConnectionError(error: String) {
        updateConnectionUI(false)
        stopService(Intent(this, Ts3RadioService::class.java))
        txtRecentLog.text = error
        Toast.makeText(this, error, Toast.LENGTH_LONG).show()
    }

    override fun onChannelsUpdated(channels: List<Ts3Channel>) {
        liveChannels = channels
        if (channels.isNotEmpty() && txtCurrentChannel.text == "Lobby Utama") {
            txtCurrentChannel.text = channels.first().name
        }
    }

    override fun onClientsUpdated(clients: List<String>) {
        liveUsers = clients
    }

    override fun onSpeakerChanged(speakerName: String) {
        if (!isTransmitting) {
            txtActiveSpeaker.text = "🔊 $speakerName (RX)"
            txtRecentLog.text = "Menerima modulasi dari: $speakerName"
        }
    }

    override fun onChatReceived(message: String) {
        findViewById<TextView>(R.id.txtChatHistory).append("
$message")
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
