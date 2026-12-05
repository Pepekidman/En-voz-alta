package app.imprimirlibre.ipp

import android.content.Context
import android.net.ConnectivityManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.net.Inet4Address
import java.net.InetSocketAddress
import java.net.Socket

/** Busca impresoras IPP en la red local: mDNS (Bonjour) y, como respaldo, un barrido del puerto 631. */
class PrinterDiscovery(
    context: Context,
    private val onFound: (Printer) -> Unit,
    private val onBusy: (Boolean) -> Unit
) {
    private val app = context.applicationContext
    private val nsd = app.getSystemService(Context.NSD_SERVICE) as NsdManager
    private var lock: WifiManager.MulticastLock? = null
    private val listeners = ArrayList<NsdManager.DiscoveryListener>()
    private val queue = ArrayDeque<Pair<NsdServiceInfo, Boolean>>()
    private var resolving = false
    private var job: Job? = null

    fun start(scope: CoroutineScope) {
        stop()
        onBusy(true)
        try {
            val wifi = app.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            lock = wifi.createMulticastLock("imprimir-libre").apply { setReferenceCounted(false); acquire() }
        } catch (_: Exception) {}
        startNsd("_ipp._tcp.", false)
        startNsd("_ipps._tcp.", true)
        job = scope.launch(Dispatchers.IO) {
            try { scanSubnet(this) } catch (_: Exception) {}
            // mDNS suele responder en los primeros segundos
            kotlinx.coroutines.delay(2500)
            onBusy(false)
        }
    }

    fun stop() {
        job?.cancel(); job = null
        listeners.forEach { try { nsd.stopServiceDiscovery(it) } catch (_: Exception) {} }
        listeners.clear()
        synchronized(queue) { queue.clear(); resolving = false }
        try { lock?.release() } catch (_: Exception) {}
        lock = null
    }

    private fun startNsd(type: String, secure: Boolean) {
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String?) {}
            override fun onServiceFound(info: NsdServiceInfo) {
                synchronized(queue) { queue.addLast(Pair(info, secure)) }
                next()
            }
            override fun onServiceLost(info: NsdServiceInfo?) {}
            override fun onDiscoveryStopped(serviceType: String?) {}
            override fun onStartDiscoveryFailed(serviceType: String?, errorCode: Int) {}
            override fun onStopDiscoveryFailed(serviceType: String?, errorCode: Int) {}
        }
        try {
            nsd.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, l)
            listeners.add(l)
        } catch (_: Exception) {}
    }

    @Suppress("DEPRECATION")
    private fun next() {
        val item: Pair<NsdServiceInfo, Boolean>
        synchronized(queue) {
            if (resolving) return
            item = queue.removeFirstOrNull() ?: return
            resolving = true
        }
        val (info, secure) = item
        try {
            nsd.resolveService(info, object : NsdManager.ResolveListener {
                override fun onResolveFailed(serviceInfo: NsdServiceInfo?, errorCode: Int) { done() }
                override fun onServiceResolved(s: NsdServiceInfo) {
                    try { handle(s, secure) } finally { done() }
                }
            })
        } catch (_: Exception) { done() }
    }

    private fun done() { synchronized(queue) { resolving = false }; next() }

    private fun handle(s: NsdServiceInfo, secure: Boolean) {
        val addrs = if (Build.VERSION.SDK_INT >= 34) s.hostAddresses else listOfNotNull(s.host)
        val v4 = addrs.filterIsInstance<Inet4Address>().firstOrNull() ?: return
        fun txt(k: String): String? = s.attributes?.get(k)?.let { String(it, Charsets.UTF_8) }?.takeIf { it.isNotBlank() }
        val rp = (txt("rp") ?: "ipp/print").trimStart('/')
        onFound(
            Printer(
                host = v4.hostAddress ?: return,
                port = s.port,
                path = rp,
                secure = secure,
                name = s.serviceName ?: v4.hostAddress!!,
                model = txt("ty") ?: txt("product")?.trim('(', ')')
            )
        )
    }

    private suspend fun scanSubnet(scope: CoroutineScope) {
        val cm = app.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val lp = cm.getLinkProperties(cm.activeNetwork ?: return) ?: return
        val la = lp.linkAddresses.firstOrNull { it.address is Inet4Address && !it.address.isLoopbackAddress } ?: return
        val me = la.address.address
        val prefix = me.copyOf(3)
        val sem = Semaphore(48)
        (1..254).map { last ->
            scope.async(Dispatchers.IO) {
                if (!scope.isActive) return@async
                val ip = "${prefix[0].toInt() and 255}.${prefix[1].toInt() and 255}.${prefix[2].toInt() and 255}.$last"
                if (ip == la.address.hostAddress) return@async
                sem.withPermit {
                    if (!open631(ip)) return@withPermit
                    probe(ip)?.let(onFound)
                }
            }
        }.awaitAll()
    }

    private fun open631(ip: String): Boolean = try {
        Socket().use { it.connect(InetSocketAddress(ip, 631), 350); true }
    } catch (_: Exception) { false }

    companion object {
        /** Prueba rutas habituales hasta encontrar una impresora IPP que responda. */
        fun probe(host: String, port: Int = 631, secure: Boolean = false): Printer? {
            for (path in listOf("ipp/print", "ipp", "")) {
                val p = Printer(host, port, path, secure)
                try {
                    val caps = IppClient.getCaps(p, 3000)
                    return p.copy(name = caps.name ?: caps.makeAndModel ?: host, model = caps.makeAndModel)
                } catch (_: Exception) {}
            }
            return null
        }

        /** Acepta "192.168.1.5", "192.168.1.5:631" o "ipp://host:631/ipp/print". */
        fun parseManual(text: String): Printer? {
            val t = text.trim()
            if (t.isEmpty()) return null
            val m = Regex("^(?:(ipps?|https?)://)?([^/:\\s]+)(?::(\\d+))?(?:/(.*))?$").find(t) ?: return null
            val scheme = m.groupValues[1]
            val secure = scheme == "ipps" || scheme == "https"
            val port = m.groupValues[3].toIntOrNull() ?: 631
            val path = m.groupValues[4]
            val host = m.groupValues[2]
            if (path.isNotEmpty()) return Printer(host, port, path, secure, manual = true)
            return probe(host, port, secure)?.copy(manual = true)
        }
    }
}
