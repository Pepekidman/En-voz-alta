package app.auroraeq

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Recibe el aviso de sesión de audio si el servicio aún no estaba corriendo. */
class AudioSessionReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        Store.init(c)
        if (Runtime.running.value || !Store.state.value.enabled) return
        // Android 12+ puede rechazar iniciar un servicio en primer plano desde segundo plano.
        runCatching { EqService.start(c, i) }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        Store.init(c)
        runCatching { EqService.start(c) }
    }
}
