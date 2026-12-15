package app.auroraeq

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private fun iconFor(key: String): ImageVector = when {
    key.startsWith("bt:") -> Icons.Filled.Bluetooth
    key == "wired" -> Icons.Filled.Headphones
    key == "usb" -> Icons.Filled.Usb
    else -> Icons.Filled.Speaker
}

@Composable
fun OutputScreen() {
    val s by Store.state.collectAsState()
    val out by Runtime.output.collectAsState()
    val devices = (mapOf("speaker" to "Altavoz del teléfono", "wired" to "Auriculares con cable") + s.knownDevices).toList()
        .sortedBy { (k, _) -> if (k == out.key) 0 else 1 }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Card2 {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(iconFor(out.key), null, tint = C.Cyan, modifier = Modifier.size(34.dp))
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text("Salida actual", color = C.Muted, fontSize = 11.sp)
                        Text(out.name, color = C.Text, fontSize = 18.sp)
                        Text("Perfil aplicado: ${s.profileFor(null, out.key)?.name ?: "Sin ecualizar"}", color = C.Cyan, fontSize = 12.sp)
                    }
                }
            }
        }
        item {
            Text("Perfil por dispositivo de salida", color = C.Text, fontSize = 15.sp)
            Text(
                "Cada altavoz o auricular Bluetooth recuerda su propio ecualizador. Se aplica a las apps que no tengan un perfil propio.",
                color = C.Muted, fontSize = 12.sp
            )
        }
        items(devices, key = { it.first }) { (key, name) ->
            Card2 {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(iconFor(key), null, tint = if (key == out.key) C.Green else C.Muted)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(name, color = C.Text, fontSize = 14.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Text(if (key == out.key) "En uso" else "No conectado", color = if (key == out.key) C.Green else C.Muted, fontSize = 11.sp)
                        if (key.startsWith("bt:") && key != out.key) Text(
                            "Olvidar", color = C.Muted, fontSize = 11.sp,
                            modifier = Modifier.clickable { Store.update { st -> st.copy(knownDevices = st.knownDevices - key, deviceMap = st.deviceMap - key) } }
                        )
                    }
                    ProfilePicker(s, s.deviceMap[key], "Por defecto") { v ->
                        Store.update { st -> st.copy(deviceMap = if (v == null) st.deviceMap - key else st.deviceMap + (key to v)) }
                    }
                }
            }
        }
        item {
            Card2 {
                Text("Sonido por Bluetooth", color = C.Text, fontSize = 15.sp)
                Spacer(Modifier.height(4.dp))
                Text(
                    "El ecualizador procesa el audio dentro del teléfono antes de enviarlo, así que cualquier equipo Bluetooth " +
                        "(altavoz, auriculares, coche, TV) recibe el sonido ya ecualizado, con cualquier códec. " +
                        "Para máxima calidad activa LDAC / aptX HD en Opciones de desarrollador → Códec de audio Bluetooth. " +
                        "Desactiva ecualizadores propios del altavoz para no procesar dos veces.",
                    color = C.Muted, fontSize = 12.sp
                )
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}
