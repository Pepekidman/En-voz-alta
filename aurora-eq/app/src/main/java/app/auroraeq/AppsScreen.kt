package app.auroraeq

import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val SPOTIFY = "com.spotify.music"

@Composable
fun AppsScreen() {
    val ctx = LocalContext.current
    val s by Store.state.collectAsState()
    val sessions by Runtime.sessions.collectAsState()
    val out by Runtime.output.collectAsState()
    var adding by remember { mutableStateOf(false) }
    val active = sessions.groupBy { it.pkg }
    val spotifyInstalled = remember { isInstalled(ctx, SPOTIFY) }
    val labels = remember { mutableMapOf<String, String>() }
    fun label(pkg: String) = labels.getOrPut(pkg) { appLabel(ctx, pkg) }

    val pkgs = buildList {
        if (spotifyInstalled) add(SPOTIFY)
        addAll(s.seenApps)
        addAll(s.appMap.keys)
    }.distinct().sortedWith(compareByDescending<String> { it in active }.thenBy { if (it == SPOTIFY) 0 else 1 }.thenBy { label(it).lowercase() })

    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Card2 {
                Text("EQ distinto para cada app", color = C.Text, fontSize = 16.sp)
                Spacer(Modifier.height(4.dp))
                Text(
                    "Las apps aparecen al empezar a reproducir. Spotify, YouTube Music y la mayoría de reproductores se conectan solos; " +
                        "si una app no se conecta, pausa y reanuda la reproducción.",
                    color = C.Muted, fontSize = 12.sp
                )
            }
        }
        if (pkgs.isEmpty()) item {
            Text("Aún no hay apps. Reproduce algo en Spotify y vuelve aquí.", color = C.Muted, modifier = Modifier.padding(16.dp))
        }
        items(pkgs, key = { it }) { pkg ->
            val sel = s.appMap[pkg]
            val a = active[pkg]?.firstOrNull()
            val effective = s.profileFor(pkg, out.key)?.name ?: "Sin ecualizar"
            Card2 {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(pkg)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(label(pkg), color = C.Text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            when {
                                a?.warning != null -> "⚠ ${a.warning}"
                                a != null -> "● Conectada · $effective"
                                pkg in s.seenApps -> "En pausa · usará $effective"
                                else -> "Reproduce una canción para conectarla"
                            },
                            color = when { a?.warning != null -> C.Amber; a != null -> C.Green; else -> C.Muted },
                            fontSize = 11.sp, maxLines = 2
                        )
                    }
                    Spacer(Modifier.width(6.dp))
                    ProfilePicker(s, sel, "Por defecto") { v ->
                        Store.update { st -> st.copy(appMap = if (v == null) st.appMap - pkg else st.appMap + (pkg to v)) }
                    }
                    if (a == null && pkg != SPOTIFY) IconButton(onClick = {
                        Store.update { st -> st.copy(seenApps = st.seenApps - pkg, appMap = st.appMap - pkg) }
                    }, modifier = Modifier.size(32.dp)) { Icon(Icons.Filled.Close, "Quitar de la lista", tint = C.Muted, modifier = Modifier.size(18.dp)) }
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
        var apps by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
        LaunchedEffect(Unit) {
            apps = withContext(Dispatchers.IO) {
                val pm = ctx.packageManager
                val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                pm.queryIntentActivities(i, 0).map { it.activityInfo.packageName to it.loadLabel(pm).toString() }
                    .filter { it.first != ctx.packageName }.distinctBy { it.first }.sortedBy { it.second.lowercase() }
            }
        }
        var q by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { adding = false },
            title = { Text("Elegir app") },
            text = {
                Column {
                    OutlinedTextField(q, { q = it }, singleLine = true, label = { Text("Buscar") })
                    val list = apps
                    if (list == null) Box(Modifier.fillMaxWidth().height(120.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
                    else LazyColumn(Modifier.height(320.dp)) {
                        items(list.filter { it.second.contains(q, true) }, key = { it.first }) { (pkg, lbl) ->
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    Store.update { st -> st.copy(seenApps = if (pkg in st.seenApps) st.seenApps else st.seenApps + pkg) }
                                    adding = false
                                }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically
                            ) { AppIcon(pkg, 36); Spacer(Modifier.width(12.dp)); Text(lbl) }
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { adding = false }) { Text("Cerrar") } }
        )
    }
}
