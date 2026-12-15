package app.auroraeq

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
fun SettingsScreen() {
    val ctx = LocalContext.current
    val s by Store.state.collectAsState()
    val sessions by Runtime.sessions.collectAsState()
    val gEngine by Runtime.globalEngine.collectAsState()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Card2 {
            Text("Rango del ecualizador", color = C.Text, fontSize = 15.sp)
            Text("Máximo de refuerzo/recorte por banda", color = C.Muted, fontSize = 12.sp)
            Spacer(Modifier.height(8.dp))
            SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                listOf(12, 18, 24).forEachIndexed { i, r ->
                    SegmentedButton(
                        selected = s.rangeDb == r, onClick = { Store.update { it.copy(rangeDb = r) } },
                        shape = SegmentedButtonDefaults.itemShape(i, 3)
                    ) { Text("±$r dB") }
                }
            }
        }

        Card2 {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Mezcla global (sesión 0)", color = C.Text, fontSize = 15.sp)
                    Text(
                        "Intenta ecualizar el audio de apps que no avisan su sesión. En Android recientes muchos equipos la ignoran; " +
                            "si activa doble procesado en alguna app, desactívala.",
                        color = C.Muted, fontSize = 12.sp
                    )
                    gEngine?.let { Text("Estado: $it", color = C.Cyan, fontSize = 11.sp) }
                }
                Switch(s.useSession0, { v -> Store.update { it.copy(useSession0 = v) } })
            }
        }

        Card2 {
            Text("Cómo conectar Spotify", color = C.Text, fontSize = 15.sp)
            Spacer(Modifier.height(4.dp))
            Text(
                "1. Deja Aurora EQ abierto o en segundo plano (la notificación debe verse).\n" +
                    "2. Abre Spotify y reproduce una canción.\n" +
                    "3. En la pestaña Apps verás Spotify como «Conectada». Elige su perfil.\n" +
                    "4. En Spotify → Ajustes → Reproducción, desactiva su ecualizador interno para no procesar dos veces.\n" +
                    "Si Spotify ya sonaba antes de abrir Aurora EQ, pausa y reproduce de nuevo.",
                color = C.Muted, fontSize = 12.sp, lineHeight = 17.sp
            )
        }

        Card2 {
            Text("Mantener activo en segundo plano", color = C.Text, fontSize = 15.sp)
            Text(
                "Algunos fabricantes cierran servicios para ahorrar batería. Excluye Aurora EQ de la optimización.",
                color = C.Muted, fontSize = 12.sp
            )
            Spacer(Modifier.height(8.dp))
            OutlinedButton(onClick = {
                ctx.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }) { Text("Ajustes de batería") }
        }

        Card2 {
            Text("Diagnóstico", color = C.Text, fontSize = 15.sp)
            Spacer(Modifier.height(4.dp))
            if (sessions.isEmpty()) Text("Sin sesiones de audio activas.", color = C.Muted, fontSize = 12.sp)
            sessions.forEach {
                Text("${appLabel(ctx, it.pkg)} · sesión ${it.session}\n   ${it.engine}", color = C.Muted, fontSize = 12.sp)
            }
        }

        OutlinedButton(onClick = {
            Store.update { st ->
                val ids = st.profiles.map { it.id }.toSet()
                st.copy(profiles = st.profiles + Presets.defaults().filter { it.id !in ids })
            }
        }, modifier = Modifier.fillMaxWidth()) { Text("Restaurar presets que falten") }

        Text("Aurora EQ 1.0 · Motor: DynamicsProcessing (Android 9+) con respaldo al ecualizador del sistema.", color = C.Muted, fontSize = 11.sp)
        Spacer(Modifier.height(12.dp))
    }
}
