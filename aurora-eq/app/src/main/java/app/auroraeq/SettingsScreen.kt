package app.auroraeq

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun SettingsScreen() {
    val ctx = LocalContext.current
    val s by Store.state.collectAsState()
    val sessions by Runtime.sessions.collectAsState()
    val gEngine by Runtime.globalEngine.collectAsState()
    var dialog by remember { mutableStateOf<String?>(null) } // "reset" | "import" | "range:N"

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card2 {
            Text("Rango del ecualizador", color = C.Text, fontSize = 15.sp)
            Text("Máximo de refuerzo/recorte por banda", color = C.Muted, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf(12, 18, 24).forEachIndexed { i, r ->
                    SegmentedButton(
                        selected = s.rangeDb == r,
                        onClick = {
                            val exceeds = s.profiles.any { p -> p.gains.any { kotlin.math.abs(it) > r } }
                            if (r < s.rangeDb && exceeds) dialog = "range:$r" else Store.update { it.copy(rangeDb = r) }
                        },
                        shape = SegmentedButtonDefaults.itemShape(i, 3)
                    ) { Text("±$r dB") }
                }
            }
        }

        Card2 {
            SettingSwitch(
                "Compensación automática de volumen",
                "Recomendado. Baja la ganancia general lo mismo que la banda más reforzada: al activar el EQ el volumen no se dispara ni satura.",
                s.autoGain
            ) { v -> Store.update { it.copy(autoGain = v) } }
        }

        Card2 {
            SettingSwitch(
                "Mezcla global (sesión 0)",
                "Intenta ecualizar apps que no avisan su sesión de audio. Muchos Android recientes la ignoran; si notas doble procesado en alguna app, desactívala.",
                s.useSession0
            ) { v -> Store.update { it.copy(useSession0 = v) } }
            gEngine?.let { Text("Estado: $it", color = C.Cyan, fontSize = 11.sp) }
        }

        Card2 {
            Text("Cómo conectar Spotify", color = C.Text, fontSize = 15.sp)
            Spacer(Modifier.height(4.dp))
            Text(
                "1. Deja Aurora EQ abierto o en segundo plano (la notificación debe verse).\n" +
                    "2. Abre Spotify y reproduce una canción.\n" +
                    "3. En la pestaña Apps verás Spotify como «Conectada». Elige su perfil.\n" +
                    "4. En Spotify → Ajustes → Calidad de audio / Reproducción, desactiva su ecualizador interno.\n" +
                    "Si Spotify ya sonaba antes de abrir Aurora EQ, pausa y reproduce de nuevo.\n" +
                    "En Samsung, desactiva Dolby Atmos / ecualizador de Sonido y vibración: pueden tomar el control del efecto.",
                color = C.Muted, fontSize = 12.sp, lineHeight = 17.sp
            )
        }

        Card2 {
            Text("Mantener activo en segundo plano", color = C.Text, fontSize = 15.sp)
            Text("Algunos fabricantes cierran servicios para ahorrar batería. Excluye Aurora EQ de la optimización.", color = C.Muted, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = { openBatterySettings(ctx) }) { Text("Ajustes de batería") }
        }

        Card2 {
            Text("Copia de seguridad de perfiles", color = C.Text, fontSize = 15.sp)
            Text("Exporta tus perfiles como texto (para guardarlos o pasarlos a otro teléfono) e impórtalos después.", color = C.Muted, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    val txt = Store.exportProfiles(s.profiles)
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, txt)
                        .putExtra(Intent.EXTRA_SUBJECT, "Perfiles Aurora EQ")
                    runCatching { ctx.startActivity(Intent.createChooser(send, "Exportar perfiles")) }
                        .onFailure { copy(ctx, txt) }
                }) { Text("Exportar") }
                OutlinedButton(onClick = { dialog = "import" }) { Text("Importar") }
            }
        }

        Card2 {
            Text("Diagnóstico", color = C.Text, fontSize = 15.sp)
            Spacer(Modifier.height(4.dp))
            if (sessions.isEmpty()) Text("Sin sesiones de audio activas.", color = C.Muted, fontSize = 12.sp)
            sessions.forEach {
                Text("${appLabel(ctx, it.pkg)} · sesión ${it.session}\n   ${it.engine}" + (it.warning?.let { w -> "\n   ⚠ $w" } ?: ""),
                    color = if (it.warning != null) C.Amber else C.Muted, fontSize = 12.sp)
            }
        }

        Card2 {
            Text("Restablecer", color = C.Text, fontSize = 15.sp)
            Text(
                "Restaurar presets recupera los perfiles de fábrica borrados o modificados (sin tocar los tuyos). " +
                    "Restablecer todo devuelve la app a su configuración inicial.",
                color = C.Muted, fontSize = 12.sp
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = {
                    Store.update { st ->
                        val factory = Presets.defaults().associateBy { it.id }
                        val kept = st.profiles.map { p -> factory[p.id] ?: p }
                        val ids = kept.map { it.id }.toSet()
                        st.copy(profiles = kept + factory.values.filter { it.id !in ids })
                    }
                    Toast.makeText(ctx, "Presets de fábrica restaurados", Toast.LENGTH_SHORT).show()
                }) { Text("Restaurar presets") }
                OutlinedButton(onClick = { dialog = "reset" }, colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFF87171))) {
                    Text("Restablecer todo")
                }
            }
        }

        Text("Aurora EQ ${appVersion(ctx)} · Motor: DynamicsProcessing (Android 9+) con respaldo al ecualizador del sistema.", color = C.Muted, fontSize = 11.sp)
        Spacer(Modifier.height(12.dp))
    }

    val d = dialog
    when {
        d == "reset" -> AlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text("¿Restablecer todo?") },
            text = { Text("Se borrarán tus perfiles, las asignaciones por app y por dispositivo y los ajustes. Se recuperan los presets de fábrica.") },
            confirmButton = { TextButton(onClick = { Store.factoryReset(); dialog = null }) { Text("Restablecer", color = Color(0xFFF87171)) } },
            dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancelar") } }
        )
        d != null && d.startsWith("range:") -> {
            val r = d.removePrefix("range:").toInt()
            AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text("Reducir rango a ±$r dB") },
                text = { Text("Algunos perfiles tienen bandas por encima de ±$r dB. Se recortarán a ese límite.") },
                confirmButton = {
                    TextButton(onClick = {
                        Store.update { st ->
                            st.copy(rangeDb = r, profiles = st.profiles.map { p -> p.copy(gains = p.gains.map { it.clampTo(-r.toFloat(), r.toFloat()) }) })
                        }
                        dialog = null
                    }) { Text("Recortar") }
                },
                dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancelar") } }
            )
        }
        d == "import" -> {
            var text by remember { mutableStateOf("") }
            var error by remember { mutableStateOf<String?>(null) }
            AlertDialog(
                onDismissRequest = { dialog = null },
                title = { Text("Importar perfiles") },
                text = {
                    Column {
                        OutlinedTextField(text, { text = it; error = null }, label = { Text("Pega aquí el texto exportado") },
                            modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 240.dp))
                        TextButton(onClick = {
                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.primaryClip?.getItemAt(0)?.coerceToText(ctx)?.toString()?.let { text = it }
                        }) { Text("Pegar del portapapeles") }
                        error?.let { Text(it, color = Color(0xFFF87171), fontSize = 12.sp) }
                    }
                },
                confirmButton = {
                    TextButton(enabled = text.isNotBlank(), onClick = {
                        runCatching { Store.importProfiles(text) }
                            .onSuccess { n -> Toast.makeText(ctx, "$n perfil(es) importados", Toast.LENGTH_SHORT).show(); dialog = null }
                            .onFailure { error = "El texto no es una exportación válida de Aurora EQ." }
                    }) { Text("Importar") }
                },
                dismissButton = { TextButton(onClick = { dialog = null }) { Text("Cancelar") } }
            )
        }
    }
}

@Composable
private fun SettingSwitch(title: String, desc: String, value: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = C.Text, fontSize = 15.sp)
            Text(desc, color = C.Muted, fontSize = 12.sp)
        }
        Spacer(Modifier.width(8.dp))
        Switch(value, onChange)
    }
}

private fun copy(ctx: Context, txt: String) {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    cm.setPrimaryClip(ClipData.newPlainText("Aurora EQ", txt))
    Toast.makeText(ctx, "Copiado al portapapeles", Toast.LENGTH_SHORT).show()
}

private fun openBatterySettings(ctx: Context) {
    val tries = listOf(
        Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + ctx.packageName))
    )
    for (i in tries) {
        if (runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return
    }
    Toast.makeText(ctx, "Abre Ajustes → Apps → Aurora EQ → Batería", Toast.LENGTH_LONG).show()
}

private fun appVersion(ctx: Context): String =
    runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName }.getOrNull() ?: ""
