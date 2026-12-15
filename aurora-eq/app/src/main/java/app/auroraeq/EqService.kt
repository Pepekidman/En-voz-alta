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
import android.media.AudioPlaybackConfiguration
import android.media.audiofx.AudioEffect
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class EqService : Service() {
    /** Todo el trabajo con efectos de audio ocurre en un hilo propio, en orden, sin bloquear la interfaz. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val fx = Dispatchers.Default.limitedParallelism(1)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private val chains = LinkedHashMap<Int, Pair<String, EffectChain>>() // sesión -> (paquete, cadena); solo en `fx`
    private var globalChain: EffectChain? = null
    private lateinit var am: AudioManager
    private lateinit var nm: NotificationManager
    private var lastNotif: String? = null

    private val sessionReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = handleSessionIntent(Intent(i))
    }

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) = scheduleHealthCheck()
    }

    private val playbackCb = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) = scheduleHealthCheck()
    }

    private var healthJob: Job? = null

    /** Revisa en breve (agrupa varias pulsaciones de volumen seguidas). */
    private fun scheduleHealthCheck() {
        healthJob?.cancel()
        healthJob = scope.launch(fx) { delay(250); checkHealth() }
    }

    /** Solo en `fx`: recupera el control de los efectos que otra app nos quitó. */
    private fun checkHealth() {
        val s = Store.state.value
        val dev = Runtime.output.value.key
        val on = s.enabled && !Runtime.compare.value
        val opt = ApplyOptions(s.autoGain)
        var changed = false
        chains.values.forEach { (pkg, chain) ->
            if (chain.needsReclaim()) { chain.reclaim(if (on) s.profileFor(pkg, dev) else null, opt); changed = true }
        }
        globalChain?.let { g -> if (g.needsReclaim()) { g.reclaim(if (on) s.profileFor(null, dev) else null, opt); changed = true } }
        if (changed) publishSessions()
    }

    private fun publishSessions() {
        Runtime.sessions.value = chains.map { (id, v) ->
            ActiveSession(id, v.first, v.second.engine, if (v.second.lostControl) "Otro ecualizador (p. ej. el del fabricante) insiste en tomar el control" else null)
        }
        updateNotification()
    }

    private val deviceCb = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<out AudioDeviceInfo>?) = refreshOutput()
        override fun onAudioDevicesRemoved(removed: Array<out AudioDeviceInfo>?) = refreshOutput()
    }

    override fun onCreate() {
        super.onCreate()
        Store.init(this)
        am = getSystemService(AUDIO_SERVICE) as AudioManager
        nm = getSystemService(NotificationManager::class.java)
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

        // Vigilancia: al cambiar el volumen o la reproducción, el EQ del fabricante suele retomar el control.
        ContextCompat.registerReceiver(this, volumeReceiver, IntentFilter(VOLUME_CHANGED), ContextCompat.RECEIVER_NOT_EXPORTED)
        am.registerAudioPlaybackCallback(playbackCb, null)
        scope.launch(fx) {
            while (true) {
                delay(3000)
                if (chains.isNotEmpty() || globalChain != null) checkHealth()
            }
        }

        // Cualquier cambio relevante -> reaplicar. `conflate` descarta pasos intermedios al arrastrar rápido.
        scope.launch {
            combine(
                Store.state.map { it.copy(editingId = "", seenApps = emptyList(), knownDevices = emptyMap()) }.distinctUntilChanged(),
                Runtime.output, Runtime.compare
            ) { s, out, cmp -> Triple(s, out, cmp) }
                .conflate()
                .collect { withContext(fx) { reapply() } }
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
        runCatching { am.unregisterAudioDeviceCallback(deviceCb) }
        runCatching { unregisterReceiver(volumeReceiver) }
        runCatching { am.unregisterAudioPlaybackCallback(playbackCb) }
        Store.persistNow()
        scope.cancel()
        // Liberar efectos en su hilo; el proceso puede seguir vivo con la interfaz abierta.
        CoroutineScope(fx).launch {
            chains.values.forEach { it.second.dispose() }; chains.clear()
            globalChain?.dispose(); globalChain = null
            Runtime.sessions.value = emptyList()
            Runtime.globalEngine.value = null
        }
        super.onDestroy()
    }

    // ---------- sesiones de audio anunciadas por las apps ----------
    private fun handleSessionIntent(i: Intent) {
        val session = i.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, AudioEffect.ERROR_BAD_VALUE)
        if (session <= 0) return
        val pkg = i.getStringExtra(AudioEffect.EXTRA_PACKAGE_NAME)?.takeIf { it.isNotBlank() } ?: "desconocido"
        if (pkg == packageName) return
        val open = i.action == AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION
        if (open) Store.update { s -> if (pkg in s.seenApps) s else s.copy(seenApps = s.seenApps + pkg) }
        scope.launch(fx) {
            if (open) {
                if (chains[session]?.first == pkg) return@launch // aviso repetido de la misma sesión
                chains.remove(session)?.second?.dispose()
                chains[session] = pkg to EffectChain(session) { scheduleHealthCheck() }
                // Evita acumular sesiones huérfanas de apps que nunca avisan el cierre.
                while (chains.size > MAX_SESSIONS) chains.remove(chains.keys.first())?.second?.dispose()
            } else {
                chains.remove(session)?.second?.dispose()
            }
            reapply()
        }
    }

    /** Solo en `fx`. */
    private fun reapply() {
        val s = Store.state.value
        val dev = Runtime.output.value.key
        val on = s.enabled && !Runtime.compare.value
        val opt = ApplyOptions(s.autoGain)
        chains.values.forEach { (pkg, chain) -> chain.apply(if (on) s.profileFor(pkg, dev) else null, opt) }
        // Mezcla global (sesión 0): opcional; en muchos equipos modernos no tiene efecto.
        if (s.useSession0) {
            val g = globalChain ?: EffectChain(0) { scheduleHealthCheck() }.also { globalChain = it }
            g.apply(if (on) s.profileFor(null, dev) else null, opt)
            Runtime.globalEngine.value = g.engine
        } else {
            globalChain?.dispose(); globalChain = null
            Runtime.globalEngine.value = null
        }
        publishSessions()
    }

    // ---------- salida de audio (altavoz / cable / Bluetooth) ----------
    private fun refreshOutput() {
        val outs = runCatching { am.getDevices(AudioManager.GET_DEVICES_OUTPUTS) }.getOrNull() ?: return
        // Busca por orden de prioridad (no por el orden que devuelve el sistema).
        fun pick(vararg types: Int): AudioDeviceInfo? {
            for (t in types) outs.firstOrNull { it.type == t }?.let { return it }
            return null
        }
        val bt = pick(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, TYPE_BLE_HEADSET, TYPE_BLE_SPEAKER, TYPE_BLE_BROADCAST,
            AudioDeviceInfo.TYPE_HEARING_AID, AudioDeviceInfo.TYPE_BLUETOOTH_SCO
        )
        val wired = pick(AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET)
        val usb = pick(AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_ACCESSORY)
        val info = when {
            bt != null -> {
                val nm = bt.productName?.toString()?.trim()?.takeIf { it.isNotBlank() && it != Build.MODEL } ?: "Bluetooth"
                val addr = if (Build.VERSION.SDK_INT >= 28) bt.address.orEmpty() else ""
                // Direcciones anonimizadas (XX:XX...) no sirven como clave estable: usar el nombre.
                val key = if (addr.isNotBlank() && !addr.startsWith("XX") && addr != "00:00:00:00:00:00") addr else nm
                OutputInfo("bt:$key", nm, "bluetooth")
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
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "Ecualizador activo", NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) }
        )
    }

    private fun notifText(): String {
        val s = Store.state.value
        val apps = Runtime.sessions.value.map { it.pkg }.distinct().size
        return if (!s.enabled) "En pausa · el audio suena sin procesar"
        else "${Runtime.output.value.name} · $apps ${if (apps == 1) "app conectada" else "apps conectadas"}"
    }

    private fun buildNotification(text: String): Notification {
        val s = Store.state.value
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val toggle = PendingIntent.getService(
            this, 1, Intent(this, EqService::class.java).setAction(ACTION_TOGGLE),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle("Aurora EQ")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, if (s.enabled) "Pausar EQ" else "Activar EQ", toggle)
            .build()
    }

    private fun updateNotification() {
        val t = notifText() + Store.state.value.enabled
        if (t == lastNotif) return // evita reconstruir la notificación en cada movimiento de un fader
        lastNotif = t
        runCatching { nm.notify(NOTIF_ID, buildNotification(notifText())) }
    }

    private fun startFg() {
        val n = buildNotification(notifText())
        if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        else startForeground(NOTIF_ID, n)
    }

    companion object {
        const val CHANNEL = "eq"
        const val NOTIF_ID = 17
        const val ACTION_TOGGLE = "app.auroraeq.TOGGLE"
        private const val MAX_SESSIONS = 24
        private const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
        private const val TYPE_BLE_HEADSET = 26
        private const val TYPE_BLE_SPEAKER = 27
        private const val TYPE_BLE_BROADCAST = 30

        fun start(ctx: Context, intent: Intent? = null) {
            val i = Intent(ctx, EqService::class.java)
            intent?.let { i.action = it.action; it.extras?.let { e -> i.putExtras(e) } }
            ContextCompat.startForegroundService(ctx, i)
        }
    }
}
