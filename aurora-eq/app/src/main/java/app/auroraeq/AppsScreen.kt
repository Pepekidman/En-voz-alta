package app.auroraeq

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private const val SPOTIFY = "com.spotify.music"

@Composable
fun AppsScreen() {
    val ctx = LocalContext.current
    val s by Store.state.collectAsState()
    val sessions by Runtime.sessions.collectAsState()
    var adding by remember { mutableStateOf(false) }
    val active = sessions.associateBy { it.pkg }

    val pkgs = buildList {
        if (isInstalled(ctx, SPOTIFY)) add(SPOTIFY)
        addAll(s.seenApps.filter { it != SPOTIFY })
        addAll(s.appMap.keys.filter { it !in this })
    }.distinct().sortedByDescending { it in active }

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Card2 {
                Text("EQ distinto para cada app", color = C.Text, fontSize = 16.sp)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Las apps aparecen aquí cuando empiezan a reproducir audio. Spotify, YouTube Music y la mayoría de reproductores se conectan solos; " +
                        "si una app no aparece, pausa y reanuda la reproducción.",
                    color = C.Muted, fontSize = 12.sp
                )
            }
        }
        if (pkgs.isEmpty()) item {
            Text("Aún no hay apps. Reproduce algo en Spotify y vuelve aquí.", color = C.Muted, modifier = Modifier.padding(16.dp))
        }
        items(pkgs, key = { it }) { pkg ->
            val sel = s.appMap[pkg]
            Card2 {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(pkg)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(appLabel(ctx, pkg), color = C.Text, fontSize = 15.sp, maxLines = 1)
                        val a = active[pkg]
                        Text(
                            when {
                                a != null -> "● Conectada · ${a.engine}"
                                pkg in s.seenApps -> "Sin reproducir"
                                else -> "Reproduce una canción para conectarla"
                            },
                            color = if (a != null) C.Green else C.Muted, fontSize = 11.sp, maxLines = 1
                        )
                    }
                    ProfilePicker(s, sel, "Por defecto (${s.profile(s.defaultId)?.name ?: "—"})") { v ->
                        Store.update { st -> st.copy(appMap = if (v == null) st.appMap - pkg else st.appMap + (pkg to v)) }
                    }
                }
            }
        }
        item {
            OutlinedButton(onClick = { adding = true }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Add, null); Spacer(Modifier.width(6.dp)); Text("Añadir app manualmente")
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    if (adding) {
        val apps = remember {
            val pm = ctx.packageManager
            val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            pm.queryIntentActivities(i, 0).map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
                .filter { it.first != ctx.packageName }.distinctBy { it.first }.sortedBy { it.second.lowercase() }
        }
        var q by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("Elegir app") },
            text = {
                Column {
                    OutlinedTextField(q, { q = it }, singleLine = true, label = { Text("Buscar") })
                    LazyColumn(Modifier.height(320.dp)) {
                        items(apps.filter { it.second.contains(q, true) }, key = { it.first }) { (pkg, label) ->
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    Store.update { st -> st.copy(seenApps = if (pkg in st.seenApps) st.seenApps else st.seenApps + pkg) }
                                    adding = false
                                }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically
                            ) { AppIcon(pkg, 36); Spacer(Modifier.width(12.dp)); Text(label) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { adding = false }) { Text("Cerrar") } }
        )
    }
}
