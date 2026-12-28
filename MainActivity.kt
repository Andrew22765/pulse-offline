package com.pulseoffline.app

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.media.MediaRecorder
import android.util.Base64
import android.widget.Toast
import java.io.File
import android.net.wifi.p2p.WifiP2pConfig
import android.net.wifi.p2p.WifiP2pDevice
import android.net.wifi.p2p.WifiP2pDeviceList
import android.net.wifi.p2p.WifiP2pInfo
import android.net.wifi.p2p.WifiP2pManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.activity.ComponentActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.PrintWriter
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.util.concurrent.Executors

class MainActivity : ComponentActivity() {
    private lateinit var manager: WifiP2pManager
    private lateinit var channel: WifiP2pManager.Channel
    private var receiver: BroadcastReceiver? = null
    private var registered = false
    private val peers = mutableListOf<WifiP2pDevice>()
    private val io = Executors.newCachedThreadPool()
    private lateinit var username: EditText
    private lateinit var userSearch: EditText
    private lateinit var localDb: LocalUsersDb
    private var recorder: MediaRecorder? = null
    private var recordingFile: File? = null
    private var recording = false
    @Volatile private var pendingMessage: String? = null
    @Volatile private var socket: Socket? = null
    @Volatile private var writer: PrintWriter? = null
    @Volatile private var server: ServerSocket? = null
    private lateinit var status: TextView
    private lateinit var peerList: LinearLayout
    private lateinit var messages: LinearLayout
    private lateinit var input: EditText
    private lateinit var scanButton: Button
    private lateinit var connectButton: Button
    private var selectedPeer: WifiP2pDevice? = null

    private val permissionRequest = 77
    private fun requiredPermissions(): Array<String> = if (Build.VERSION.SDK_INT >= 33)
        arrayOf(Manifest.permission.NEARBY_WIFI_DEVICES)
    else arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        manager = getSystemService(Context.WIFI_P2P_SERVICE) as WifiP2pManager
        channel = manager.initialize(this, Looper.getMainLooper(), null)
        localDb = LocalUsersDb(this)
        buildUi()
        if (requiredPermissions().any { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }) {
            ActivityCompat.requestPermissions(this, requiredPermissions(), permissionRequest)
        } else startDiscovery()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(20, 18, 20, 12); setBackgroundColor(0xFF10141D.toInt()) }
        val header = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val logo = TextView(this).apply { text = "P"; textSize = 24f; gravity = Gravity.CENTER; setTextColor(-1); setBackgroundColor(0xFFE53958.toInt()); width = 48; height = 48 }
        val titleBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(12, 0, 0, 0) }
        titleBox.addView(TextView(this).apply { text = "PULSE OFFLINE"; textSize = 20f; setTextColor(-1); setTypeface(null, 1) })
        titleBox.addView(TextView(this).apply { text = "Личная связь без интернета"; textSize = 12f; setTextColor(0xFF9AA6B5.toInt()) })
        header.addView(logo); header.addView(titleBox); root.addView(header)
        val profileRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, 12, 0, 4) }
        username = EditText(this).apply { hint = "Твой username"; setSingleLine(true); setTextColor(-1); setHintTextColor(0xFF8995A5.toInt()); setBackgroundColor(0xFF202A38.toInt()); setPadding(12, 8, 12, 8); setText(getPreferences(MODE_PRIVATE).getString("username", "user${(1000..9999).random()}")) }
        val saveProfile = Button(this).apply { text = "Сохранить"; setOnClickListener { val u = username.text.toString().trim().removePrefix("@"); if (u.matches(Regex("[A-Za-z0-9_]{3,24}"))) { getPreferences(MODE_PRIVATE).edit().putString("username", u).apply(); Toast.makeText(this@MainActivity, "Username сохранён", Toast.LENGTH_SHORT).show(); writer?.println("PULSE|USER|$u") } else Toast.makeText(this@MainActivity, "3–24 символа: латиница, цифры, _", Toast.LENGTH_LONG).show() } }
        profileRow.addView(username, LinearLayout.LayoutParams(0, -2, 1f)); profileRow.addView(saveProfile); root.addView(profileRow)
        userSearch = EditText(this).apply { hint = "Поиск username в офлайн-базе"; setSingleLine(true); setTextColor(-1); setHintTextColor(0xFF8995A5.toInt()); setBackgroundColor(0xFF202A38.toInt()); setPadding(12, 8, 12, 8) }
        val searchRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; addView(userSearch, LinearLayout.LayoutParams(0, -2, 1f)); addView(Button(this@MainActivity).apply { text = "Найти"; setOnClickListener { searchLocalUsers() } }) }
        root.addView(searchRow)
        status = TextView(this).apply { text = "● Не подключено · Wi-Fi Direct"; textSize = 13f; setTextColor(0xFFFFA7B4.toInt()); setPadding(0, 18, 0, 12) }
        root.addView(status)
        root.addView(TextView(this).apply { text = "УСТРОЙСТВА РЯДОМ"; textSize = 11f; setTextColor(0xFF9AA6B5.toInt()); setPadding(0, 8, 0, 8) })
        peerList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(peerList)
        scanButton = Button(this).apply { text = "Найти устройства"; setOnClickListener { startDiscovery() } }
        connectButton = Button(this).apply { text = "Подключиться"; isEnabled = false; setOnClickListener { selectedPeer?.let { connectTo(it) } } }
        root.addView(scanButton); root.addView(connectButton)
        root.addView(TextView(this).apply { text = "ПЕРЕПИСКА"; textSize = 11f; setTextColor(0xFF9AA6B5.toInt()); setPadding(0, 14, 0, 8) })
        val scroll = ScrollView(this).apply { isFillViewport = true; setBackgroundColor(0xFF171E29.toInt()) }
        messages = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(10, 10, 10, 10) }
        scroll.addView(messages)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val composer = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; setPadding(0, 10, 0, 0) }
        input = EditText(this).apply { hint = "Сообщение..."; setTextColor(-1); setHintTextColor(0xFF8995A5.toInt()); setSingleLine(true); setBackgroundColor(0xFF202A38.toInt()); setPadding(14, 8, 14, 8) }
        val send = Button(this).apply { text = "➤"; setOnClickListener { sendMessage() } }
        composer.addView(input, LinearLayout.LayoutParams(0, -2, 1f)); composer.addView(send)
        root.addView(composer)
        val toolsRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER }
        toolsRow.addView(Button(this).apply { text = "😀"; setOnClickListener { input.append(" 😀") } })
        toolsRow.addView(Button(this).apply { text = "❤️"; setOnClickListener { input.append(" ❤️") } })
        toolsRow.addView(Button(this).apply { text = "🎉"; setOnClickListener { input.append(" 🎉") } })
        toolsRow.addView(Button(this).apply { text = "🎙 Голос"; setOnClickListener { if (!recording) startVoiceRecording() else stopVoiceRecording() } })
        toolsRow.addView(Button(this).apply { text = "☎"; setOnClickListener { sendControl("CALL_AUDIO") } })
        toolsRow.addView(Button(this).apply { text = "▣"; setOnClickListener { sendControl("CALL_VIDEO") } })
        root.addView(toolsRow)
        setContentView(root)
    }

    private fun searchLocalUsers() {
        val q = userSearch.text.toString().trim().removePrefix("@")
        if (q.isBlank()) { Toast.makeText(this, "Введи username", Toast.LENGTH_SHORT).show(); return }
        val found = localDb.find(q)
        Toast.makeText(this, if (found.isEmpty()) "В локальной базе нет @$q. Друг должен хотя бы раз подключиться рядом." else found.joinToString { "@${it.first}" }, Toast.LENGTH_LONG).show()
    }

    private fun startVoiceRecording() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 78); return
        }
        try {
            recordingFile = File(cacheDir, "voice_${System.currentTimeMillis()}.m4a")
            recorder = createRecorder()
            recorder?.apply { setAudioSource(MediaRecorder.AudioSource.MIC); setOutputFormat(MediaRecorder.OutputFormat.MPEG_4); setAudioEncoder(MediaRecorder.AudioEncoder.AAC); setOutputFile(recordingFile!!.absolutePath); prepare(); start() }
            recording = true; Toast.makeText(this, "Запись идёт. Нажми «Голос» ещё раз для отправки", Toast.LENGTH_LONG).show()
        } catch (e: Exception) { recording = false; Toast.makeText(this, "Не удалось начать запись: ${e.message}", Toast.LENGTH_LONG).show(); releaseRecorder() }
    }

    @Suppress("DEPRECATION")
    private fun createRecorder(): MediaRecorder = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()

    private fun stopVoiceRecording() {
        try { recorder?.stop() } catch (_: Exception) { }
        releaseRecorder(); recording = false
        val file = recordingFile ?: return
        if (!file.exists() || file.length() == 0L) { Toast.makeText(this, "Запись пустая", Toast.LENGTH_SHORT).show(); return }
        io.execute {
            try { val encoded = Base64.encodeToString(file.readBytes(), Base64.NO_WRAP); val out = writer ?: throw IllegalStateException("Нет соединения")
                out.println("PULSE|VOICE|$encoded"); if (out.checkError()) throw IllegalStateException("send failed")
                addMessage("🎙 Голосовое сообщение (${file.length() / 1024} КБ)", true)
            } catch (_: Exception) { runOnUiThread { status.text = "Не удалось отправить голосовое. Проверь соединение." } }
            finally { file.delete() }
        }
    }

    private fun releaseRecorder() { try { recorder?.release() } catch (_: Exception) {}; recorder = null }

    private fun sendControl(type: String) {
        val out = writer
        if (out == null || socket?.isConnected != true) { status.text = "Сначала подключитесь к другу"; return }
        out.println("PULSE|$type|${getPreferences(MODE_PRIVATE).getString("username", "user")}")
        addMessage(if (type == "CALL_AUDIO") "☎ Запрос аудиозвонка отправлен" else "▣ Запрос видеозвонка отправлен", true)
        Toast.makeText(this, "Сигнал вызова отправлен. Передача аудио/видео будет добавлена отдельным WebRTC-модулем.", Toast.LENGTH_LONG).show()
    }

    private fun addMessage(text: String, mine: Boolean) = runOnUiThread {
        val bubble = TextView(this).apply {
            this.text = text; textSize = 15f; setTextColor(-1); setPadding(14, 10, 14, 10)
            setBackgroundColor(if (mine) 0xFF9E2944.toInt() else 0xFF293647.toInt())
        }
        val row = LinearLayout(this).apply { gravity = if (mine) Gravity.END else Gravity.START; setPadding(0, 4, 0, 4); addView(bubble, LinearLayout.LayoutParams(-2, -2).apply { width = (resources.displayMetrics.widthPixels * .78f).toInt() }) }
        messages.addView(row)
    }

    private fun hasPermission() = requiredPermissions().all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }

    private fun startDiscovery() {
        if (!hasPermission()) { ActivityCompat.requestPermissions(this, requiredPermissions(), permissionRequest); return }
        status.text = "● Ищем устройства поблизости..."
        manager.discoverPeers(channel, object : WifiP2pManager.ActionListener {
            override fun onSuccess() { runOnUiThread { status.text = "● Поиск запущен · включите Wi-Fi на обоих телефонах" } }
            override fun onFailure(reason: Int) { runOnUiThread { status.text = "Не удалось начать поиск (код $reason). Проверьте Wi-Fi." } }
        })
    }

    private fun connectTo(device: WifiP2pDevice) {
        status.text = "Подключаемся к ${device.deviceName}..."
        val config = WifiP2pConfig().apply { deviceAddress = device.deviceAddress }
        manager.connect(channel, config, object : WifiP2pManager.ActionListener {
            override fun onSuccess() { runOnUiThread { status.text = "Запрос отправлен. Ожидаем соединение..." } }
            override fun onFailure(reason: Int) { runOnUiThread { status.text = "Ошибка подключения: $reason" } }
        })
    }

    private fun onPeersChanged(list: WifiP2pDeviceList) {
        peers.clear(); peers.addAll(list.deviceList)
        runOnUiThread {
            peerList.removeAllViews(); selectedPeer = null; connectButton.isEnabled = false
            if (peers.isEmpty()) peerList.addView(TextView(this).apply { text = "Пока никого не видно. Нажмите «Найти устройства»."; setTextColor(0xFFB7C0CC.toInt()) })
            peers.forEach { device ->
                val b = Button(this).apply { text = "${device.deviceName.ifBlank { "Android" }}  ·  ${device.statusLabel()}"; setOnClickListener { selectedPeer = device; connectButton.isEnabled = true; status.text = "Выбрано: ${device.deviceName}" } }
                peerList.addView(b)
            }
        }
    }

    private fun WifiP2pDevice.statusLabel() = when (status) {
        WifiP2pDevice.AVAILABLE -> "доступен"
        WifiP2pDevice.INVITED -> "приглашён"
        WifiP2pDevice.CONNECTED -> "подключён"
        WifiP2pDevice.FAILED -> "ошибка"
        else -> "неизвестно"
    }

    private fun onConnectionInfo(info: WifiP2pInfo) {
        if (!info.groupFormed) return
        runOnUiThread { status.text = "● Wi-Fi Direct подключён · защищённая локальная связь" }
        if (info.isGroupOwner) startServer() else connectClient(info)
    }

    private fun startServer() {
        io.execute {
            try {
                if (server == null || server?.isClosed == true) server = ServerSocket(8988)
                val s = server!!.accept()
                attachSocket(s)
            } catch (_: Exception) { runOnUiThread { status.text = "Не удалось открыть локальный канал. Переподключитесь." } }
        }
    }

    private fun connectClient(info: WifiP2pInfo) {
        io.execute {
            var connected: Socket? = null
            repeat(12) {
                if (connected != null) return@repeat
                try { connected = Socket().apply { connect(InetSocketAddress(info.groupOwnerAddress, 8988), 2500) } }
                catch (_: Exception) { Thread.sleep(700) }
            }
            if (connected != null) attachSocket(connected!!)
            else runOnUiThread { status.text = "Группа создана, но канал не открылся. Нажмите подключение ещё раз." }
        }
    }

    private fun attachSocket(s: Socket) {
        socket?.close(); socket = s
        writer = PrintWriter(s.getOutputStream(), true)
        val myName = getPreferences(MODE_PRIVATE).getString("username", "user") ?: "user"
        writer?.println("PULSE|USER|$myName")
        runOnUiThread { status.text = "● Вы в сети с другом · без интернета" }
        pendingMessage?.let { pending -> pendingMessage = null; io.execute { try { writer?.println(pending); addMessage(pending, true); runOnUiThread { input.text.clear() } } catch (_: Exception) { runOnUiThread { status.text = "Не удалось отправить сообщение" } } } }
        io.execute {
            try {
                val reader = BufferedReader(InputStreamReader(s.getInputStream(), Charsets.UTF_8))
                while (true) {
                    val line = reader.readLine() ?: break
                    when {
                        line.startsWith("PULSE|USER|") -> { val name = line.removePrefix("PULSE|USER|").take(24); localDb.save(name, "Wi-Fi Direct", selectedPeer?.deviceAddress ?: "") ; addMessage("Друг подключён: @$name", false) }
                        line.startsWith("PULSE|VOICE|") -> { val data = line.removePrefix("PULSE|VOICE|"); try { val bytes = Base64.decode(data, Base64.DEFAULT); val f = File(cacheDir, "received_${System.currentTimeMillis()}.m4a"); f.writeBytes(bytes); runOnUiThread { val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; addView(TextView(this@MainActivity).apply { text = "🎙 Голосовое (${bytes.size / 1024} КБ)"; setTextColor(-1); setPadding(8, 8, 8, 8) }); addView(Button(this@MainActivity).apply { text = "▶"; setOnClickListener { try { val mp = android.media.MediaPlayer(); mp.setDataSource(f.absolutePath); mp.setOnCompletionListener { it.release() }; mp.prepare(); mp.start() } catch (_: Exception) { Toast.makeText(this@MainActivity, "Не удалось воспроизвести", Toast.LENGTH_SHORT).show() } } }) }; messages.addView(row) } } catch (_: Exception) { addMessage("Получено повреждённое голосовое", false) } }
                        line.startsWith("PULSE|CALL_AUDIO|") -> addMessage("☎ Входящий запрос аудиозвонка", false)
                        line.startsWith("PULSE|CALL_VIDEO|") -> addMessage("▣ Входящий запрос видеозвонка", false)
                        line.startsWith("PULSE|") -> addMessage(line, false)
                        else -> addMessage(line, false)
                    }
                }
            } catch (_: Exception) { }
            runOnUiThread { status.text = "Соединение прервано. Подключитесь заново." }
        }
    }

    private fun sendMessage() {
        val value = input.text.toString().trim()
        if (value.isEmpty()) return
        val out = writer
        if (out == null || socket?.isConnected != true) {
            val target = userSearch.text.toString().trim().removePrefix("@")
            val cached = localDb.findExact(target)
            val nearby = cached?.second?.let { addr -> peers.firstOrNull { it.deviceAddress.equals(addr, true) } }
            if (cached == null || nearby == null) { status.text = "Друг не найден рядом. Сначала подключитесь к нему один раз и сохраните username."; return }
            pendingMessage = value
            selectedPeer = nearby
            connectTo(nearby)
            status.text = "Друг найден в офлайн-базе. Подключаемся для отправки..."
            return
        }
        io.execute {
            try { out.println(value); if (out.checkError()) throw IllegalStateException("send failed"); addMessage(value, true); runOnUiThread { input.text.clear() } }
            catch (_: Exception) { runOnUiThread { status.text = "Не удалось отправить. Проверьте соединение." } }
        }
    }

    private class LocalUsersDb(context: Context) : SQLiteOpenHelper(context, "pulse_local.db", null, 2) {
        override fun onCreate(db: SQLiteDatabase) { db.execSQL("CREATE TABLE users(username TEXT PRIMARY KEY, last_seen TEXT, device_address TEXT)") }
        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) { if (oldVersion < 2) db.execSQL("ALTER TABLE users ADD COLUMN device_address TEXT DEFAULT ''") }
        fun save(name: String, seen: String, address: String) { if (!name.matches(Regex("[A-Za-z0-9_]{3,24}"))) return; writableDatabase.execSQL("INSERT OR REPLACE INTO users(username,last_seen,device_address) VALUES(?,?,?)", arrayOf(name, seen, address)) }
        fun find(query: String): List<Pair<String, String>> { val c = readableDatabase.rawQuery("SELECT username,last_seen FROM users WHERE username LIKE ? ORDER BY username LIMIT 30", arrayOf("%$query%")); val out = mutableListOf<Pair<String,String>>(); c.use { while (it.moveToNext()) out.add(it.getString(0) to it.getString(1)) }; return out }
        fun findExact(query: String): Pair<String, String>? { if (query.isBlank()) return null; val c = readableDatabase.rawQuery("SELECT username,device_address FROM users WHERE username=? LIMIT 1", arrayOf(query)); return c.use { if (it.moveToFirst()) it.getString(0) to (it.getString(1) ?: "") else null } }
    }

    private fun makeReceiver() = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION -> if (hasPermission()) manager.requestPeers(channel) { onPeersChanged(it) }
                WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION -> if (hasPermission()) manager.requestConnectionInfo(channel) { onConnectionInfo(it) }
                WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION -> {
                    val state = intent.getIntExtra(WifiP2pManager.EXTRA_WIFI_STATE, -1)
                    runOnUiThread { if (state == WifiP2pManager.WIFI_P2P_STATE_DISABLED) status.text = "Включите Wi-Fi на телефоне" }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val filter = IntentFilter().apply {
            addAction(WifiP2pManager.WIFI_P2P_STATE_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_PEERS_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_CONNECTION_CHANGED_ACTION)
            addAction(WifiP2pManager.WIFI_P2P_THIS_DEVICE_CHANGED_ACTION)
        }
        receiver = makeReceiver()
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED) else @Suppress("DEPRECATION") registerReceiver(receiver, filter)
        registered = true
    }

    override fun onPause() {
        super.onPause()
        if (registered) { try { unregisterReceiver(receiver) } catch (_: Exception) {}; registered = false }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == permissionRequest && hasPermission()) startDiscovery()
        else if (requestCode == permissionRequest) status.text = "Нужно разрешение для поиска устройств поблизости"
    }

    override fun onDestroy() {
        super.onDestroy()
        try { socket?.close() } catch (_: Exception) {}
        releaseRecorder()
        try { server?.close() } catch (_: Exception) {}
        io.shutdownNow()
    }
}
