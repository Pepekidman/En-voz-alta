package app.pdflibre.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.pdflibre.AppViewModel
import app.pdflibre.Screen
import app.pdflibre.office.OfficeKind
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(vm: AppViewModel) {
    val ctx = LocalContext.current
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.openUri(uri)
    }
    val openTypes = arrayOf(
        "application/pdf",
        OfficeKind.DOCX.mime, OfficeKind.XLSX.mime, OfficeKind.PPTX.mime,
        "application/octet-stream",
    )

    Scaffold(topBar = { TopAppBar(title = { Text("PDF Libre", fontWeight = FontWeight.Bold) }) }) { pad ->
        LazyColumn(
            Modifier.padding(pad).fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Button(
                    onClick = { open.launch(openTypes) },
                    modifier = Modifier.fillMaxWidth().height(64.dp),
                ) { Text("Abrir archivo (PDF, Word, Excel, PowerPoint)", style = MaterialTheme.typography.titleMedium) }
            }
            item { Text("Crear", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary) }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ToolCard("Desde imágenes o cámara", Modifier.weight(1f)) { vm.screen = Screen.Images }
                    ToolCard("Documento de texto", Modifier.weight(1f)) { vm.screen = Screen.TextDoc }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ToolCard("Página en blanco", Modifier.weight(1f)) { vm.newBlank() }
                    ToolCard("Unir PDFs", Modifier.weight(1f)) { vm.screen = Screen.Merge }
                }
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ToolCard("Nuevo documento Word", Modifier.weight(1f)) { vm.newOffice(OfficeKind.DOCX) }
                    ToolCard("Nueva hoja de Excel", Modifier.weight(1f)) { vm.newOffice(OfficeKind.XLSX) }
                }
            }
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Usar como lector predeterminado", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Abre un PDF desde cualquier app y elige «PDF Libre» → «Siempre». También puedes ajustarlo en Apps predeterminadas.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        OutlinedButton(onClick = {
                            val i = Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
                            val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
                            runCatching { ctx.startActivity(i) }.onFailure { runCatching { ctx.startActivity(fallback) } }
                        }) { Text("Abrir ajustes") }
                    }
                }
            }
            if (vm.recents.isNotEmpty()) {
                item { Text("Recientes", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary) }
                items(vm.recents, key = { it.uri }) { r ->
                    Card(Modifier.fillMaxWidth().clickable { vm.openUri(Uri.parse(r.uri)) }) {
                        Row(Modifier.padding(start = 16.dp, top = 4.dp, bottom = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(r.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                                Text(
                                    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(r.time)),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                            IconButton(onClick = { vm.forgetRecent(r.uri) }) {
                                Icon(Icons.Default.Close, contentDescription = "Quitar de recientes")
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolCard(text: String, modifier: Modifier, onClick: () -> Unit) {
    Card(modifier.height(84.dp).clickable(onClick = onClick)) {
        Box(Modifier.fillMaxSize().padding(12.dp), contentAlignment = Alignment.CenterStart) {
            Text(text, fontWeight = FontWeight.Medium)
        }
    }
}
