package app.auroraeq

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Recibe el aviso de sesión de audio si el servicio aún no estaba corriendo. */
class AudioSessionReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        Store.init(c)
        if (Runtime.running.value) return // el receptor del servicio ya lo procesa
        // Android 12+ puede rechazar iniciar un servicio en primer plano desde segundo plano.
        runCatching { EqService.start(c, i) }
    }
}

/** Arranca el servicio tras reiniciar el teléfono o actualizar la app. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action != Intent.ACTION_BOOT_COMPLETED && i.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        Store.init(c)
        runCatching { EqService.start(c) }
    }
}
