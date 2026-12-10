package app.pdflibre.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp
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

    Scaffold(containerColor = MaterialTheme.colorScheme.background) { pad ->
        LazyColumn(
            Modifier.padding(bottom = pad.calculateBottomPadding()).fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(
                    Modifier.fillMaxWidth()
                        .background(Brush.linearGradient(listOf(Indigo, Violet)), RoundedCornerShape(bottomStart = 32.dp, bottomEnd = 32.dp))
                        .statusBarsPadding().padding(horizontal = 20.dp).padding(top = 20.dp, bottom = 24.dp),
                ) {
                    Text("Folio", color = Color.White, fontSize = 34.sp, fontWeight = FontWeight.ExtraBold)
                    Text("PDF, Word y Excel en una sola app, sin anuncios", color = Color.White.copy(alpha = 0.85f), style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(20.dp))
                    Button(
                        onClick = { open.launch(openTypes) },
                        modifier = Modifier.fillMaxWidth().height(56.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = Indigo),
                    ) { Text("Abrir archivo", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
                }
            }
            item { Text("Crear", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
            item {
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ToolCard("Imágenes o cámara", "IMG", Teal, Modifier.weight(1f)) { vm.screen = Screen.Images }
                    ToolCard("Documento de texto", "Aa", Amber, Modifier.weight(1f)) { vm.screen = Screen.TextDoc }
                }
            }
            item {
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ToolCard("Página en blanco", "PDF", Color(0xFFE11D48), Modifier.weight(1f)) { vm.newBlank() }
                    ToolCard("Unir PDFs", "+", Violet, Modifier.weight(1f)) { vm.screen = Screen.Merge }
                }
            }
            item {
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ToolCard("Nuevo Word", "W", Color(0xFF2563EB), Modifier.weight(1f)) { vm.newOffice(OfficeKind.DOCX) }
                    ToolCard("Nueva hoja Excel", "X", Color(0xFF16A34A), Modifier.weight(1f)) { vm.newOffice(OfficeKind.XLSX) }
                }
            }
            item {
                Card(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp), shape = RoundedCornerShape(20.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                ) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Usar como lector predeterminado", fontWeight = FontWeight.SemiBold)
                        Text(
                            "Abre un archivo desde cualquier app y elige «Folio» → «Siempre». También puedes ajustarlo en Apps predeterminadas.",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        FilledTonalButton(onClick = {
                            val i = Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
                            val fallback = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}"))
                            runCatching { ctx.startActivity(i) }.onFailure { runCatching { ctx.startActivity(fallback) } }
                        }) { Text("Abrir ajustes") }
                    }
                }
            }
            if (vm.recents.isNotEmpty()) {
                item { Text("Recientes", Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold) }
                items(vm.recents, key = { it.uri }) { r ->
                    Card(
                        Modifier.fillMaxWidth().padding(horizontal = 16.dp).clickable { vm.openUri(Uri.parse(r.uri)) },
                        shape = RoundedCornerShape(16.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    ) {
                        Row(Modifier.padding(start = 12.dp, top = 6.dp, bottom = 6.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                            val ext = r.name.substringAfterLast('.', "").lowercase()
                            val (tag, col) = when (ext) {
                                "docx" -> "W" to Color(0xFF2563EB)
                                "xlsx" -> "X" to Color(0xFF16A34A)
                                "pptx" -> "P" to Color(0xFFEA580C)
                                else -> "PDF" to Color(0xFFE11D48)
                            }
                            Badge(tag, col, 40)
                            Spacer(Modifier.width(12.dp))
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
private fun Badge(tag: String, color: Color, size: Int) {
    Box(
        Modifier.size(size.dp).background(color.copy(alpha = 0.15f), RoundedCornerShape(12.dp)),
        contentAlignment = Alignment.Center,
    ) { Text(tag, color = color, fontWeight = FontWeight.ExtraBold, fontSize = if (tag.length > 2) (size / 3.2f).sp else (size / 2.2f).sp) }
}

@Composable
private fun ToolCard(text: String, tag: String, color: Color, modifier: Modifier, onClick: () -> Unit) {
    Card(
        modifier.height(104.dp).clickable(onClick = onClick), shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Column(Modifier.fillMaxSize().padding(12.dp), verticalArrangement = Arrangement.SpaceBetween) {
            Badge(tag, color, 40)
            Text(text, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
