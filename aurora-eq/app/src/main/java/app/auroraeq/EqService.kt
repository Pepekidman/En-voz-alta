package app.auroraeq

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

class EqService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val chains = LinkedHashMap<Int, Pair<String, EffectChain>>() // sesión -> (paquete, cadena)
    private var globalChain: EffectChain? = null
    private lateinit var am: AudioManager

    private val sessionReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = handleSessionIntent(i)
    }

    private val deviceCb = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) = refreshOutput()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) = refreshOutput()
    }

    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        am = getSystemService(AUDIO_SERVICE) as AudioManager
        createChannel()
        startFg()
        Runtime.running.value = true

        val f = IntentFilter().apply {
            addAction(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION)
            addAction(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
        }
        ContextCompat.registerReceiver(this, sessionReceiver, f, ContextCompat.RECEIVER_EXPORTED)
        am.registerAudioDeviceCallback(deviceCb, null)
        refreshOutput()

        scope.launch {
            Store.state.collectLatest { reapply() }
        }
        scope.launch {
            Runtime.output.collectLatest { reapply() }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> Store.update { it.copy(enabled = !it.enabled) }
            AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION,
            AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION -> handleSessionIntent(intent)
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        Runtime.running.value = false
        runCatching { unregisterReceiver(sessionReceiver) }
        am.unregisterAudioDeviceCallback(deviceCb)
        chains.values.forEach { it.second.release() }; chains.clear()
        globalChain?.release(); globalChain = null
        Runtime.sessions.value = emptyList()
        scope.cancel()
        super.onDestroy()
    }

    // ---------- sesiones de audio anunciadas por las apps ----------
    private fun handleSessionIntent(i: Intent) {
        val session = i.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, -1)
        if (session <= 0) return
        val pkg = i.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME) ?: "desconocido"
        if (pkg == packageName) return
        when (i.action) {
            AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION -> {
                chains.remove(session)?.second?.release()
                chains[session] = pkg to EffectChain(session)
                Store.update { s -> if (pkg in s.seenApps) s else s.copy(seenApps = s.seenApps + pkg) }
                reapply()
            }
            AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION -> {
                chains.remove(session)?.second?.release()
                publish()
                updateNotification()
            }
        }
    }

    private fun reapply() {
        val s = Store.state.value
        val dev = Runtime.output.value.key
        chains.values.forEach { (pkg, chain) ->
            chain.apply(if (s.enabled) s.profileFor(pkg, dev) else null)
        }
        // Mezcla global (sesión 0): opcional, en muchos dispositivos modernos no tiene efecto.
        if (s.useSession0 && s.enabled) {
            val g = globalChain ?: EffectChain(0).also { globalChain = it }
            g.apply(s.profileFor(null, dev))
            Runtime.globalEngine.value = g.engine
        } else {
            globalChain?.release(); globalChain = null
            Runtime.globalEngine.value = null
        }
        publish()
        updateNotification()
    }

    private fun publish() {
        Runtime.sessions.value = chains.map { (id, v) -> ActiveSession(id, v.first, v.second.engine) }
    }

    // ---------- salida de audio (altavoz / cable / Bluetooth) ----------
    private fun refreshOutput() {
        val outs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
        fun pick(vararg types: Int) = outs.firstOrNull { it.type in types }
        val bt = pick(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_HEARING_AID, 26, 27, 30,
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO
        )
        val wired = pick(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET)
        val usb = pick(AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY)
        val info = when {
            bt != null -> {
                val nm = bt.productName?.toString()?.takeIf { it.isNotBlank() } ?: "Bluetooth"
                val addr = if (Build.VERSION.SDK_INT >= 28) bt.address else ""
                OutputInfo("bt:" + addr.ifBlank { nm }, nm, "bluetooth")
            }
            wired != null -> OutputInfo("wired", "Auriculares con cable", "wired")
            usb != null -> OutputInfo("usb", "Audio USB", "usb")
            else -> OutputInfo("speaker", "Altavoz del teléfono", "speaker")
        }
        Store.update { s ->
            if (s.knownDevices[info.key] == info.name) s else s.copy(knownDevices = s.knownDevices + (info.key to info.name))
        }
        Runtime.output.value = info
    }

    // ---------- notificación ----------
    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Ecualizador activo", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) }
        )
    }

    private fun buildNotification(): Notification {
        val s = Store.state.value
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val toggle = PendingIntent.getService(
            this, 1, Intent(this, EqService::class.java).setAction(ACTION_TOGGLE), PendingIntent.FLAG_IMMUTABLE
        )
        val apps = chains.size
        val text = if (!s.enabled) "En pausa · el audio suena sin procesar"
        else "${Runtime.output.value.name} · $apps ${if (apps == 1) "app conectada" else "apps conectadas"}"
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("Aurora EQ")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, if (s.enabled) "Pausar EQ" else "Activar EQ", toggle)
            .build()
    }

    private fun updateNotification() {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification())
    }

    private fun startFg() {
        val n = buildNotification()
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(NOTIF_ID, n)
    }

    companion object {
        const val CHANNEL = "eq"
        const val NOTIF_ID = 17
        const val ACTION_TOGGLE = "app.auroraeq.TOGGLE"

        fun start(ctx: Context, intent: Intent? = null) {
            val i = Intent(ctx, EqService::class.java)
            intent?.let { i.action = it.action; it.extras?.let { e -> i.putExtras(e) } }
            ContextCompat.startForegroundService(ctx, i)
        }
    }
}
