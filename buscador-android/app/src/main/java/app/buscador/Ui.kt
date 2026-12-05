@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package app.buscador

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import android.os.Environment
import android.os.StatFs

// ---------------------------------------------------------------- permiso

@Composable
fun PermissionScreen(onGrant: () -> Unit) {
    Column(
        Modifier.fillMaxSize().systemBarsPadding().padding(32.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text("🔎", fontSize = 72.sp)
        Spacer(Modifier.height(16.dp))
        Text("Encuentra cualquier archivo", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(12.dp))
        Text(
            "Para buscar en todas las carpetas y unidades de tu teléfono necesito el permiso \"Acceso a todos los archivos\". " +
                "Todo ocurre en tu dispositivo: nada se envía a internet.",
            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(24.dp))
        Button(onClick = onGrant, modifier = Modifier.fillMaxWidth().height(52.dp)) { Text("Conceder acceso") }
        Spacer(Modifier.height(8.dp))
        Text("Activa el interruptor y vuelve a esta pantalla.", style = MaterialTheme.typography.bodySmall)
    }
}

// ---------------------------------------------------------------- app

@Composable
fun AppScreen(vm: AppVm) {
    val files by vm.files.collectAsState()
    val stats by vm.stats.collectAsState()
    val scanning by vm.scanning.collectAsState()
    val found by vm.found.collectAsState()
    val opened by vm.opened.collectAsState()
    val ctx = LocalContext.current

    var tab by rememberSaveable { mutableIntStateOf(0) }
    var catScreen by rememberSaveable { mutableStateOf<String?>(null) }
    var menu by remember { mutableStateOf<FileItem?>(null) }
    var confirmDelete by remember { mutableStateOf<FileItem?>(null) }
    var details by remember { mutableStateOf<FileItem?>(null) }

    val open: (FileItem) -> Unit = { if (openFile(ctx, it)) vm.markOpened(it) }
    val actions = Actions(open) { menu = it }

    BackHandler(enabled = catScreen != null) { catScreen = null }

    Scaffold(
        topBar = {
            Column {
                TopAppBar(
                    title = {
                        Column {
                            Text("Buscador", fontWeight = FontWeight.Bold)
                            Text(
                                if (scanning) "Indexando… $found archivos" else "${stats.count} archivos · ${formatSize(stats.size)}",
                                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    actions = { IconButton(onClick = { vm.rescan() }, enabled = !scanning) { Icon(Icons.Default.Refresh, "Actualizar") } }
                )
                if (scanning) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
        },
        bottomBar = {
            NavigationBar {
                listOf("🔎" to "Buscar", "🕒" to "Recientes", "🗂️" to "Tipos", "📊" to "Espacio").forEachIndexed { i, (e, l) ->
                    NavigationBarItem(
                        selected = tab == i, onClick = { tab = i; catScreen = null },
                        icon = { Text(e, fontSize = 22.sp) }, label = { Text(l) }
                    )
                }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when {
                tab == 0 -> SearchTab(files, opened, actions)
                tab == 1 -> RecentTab(files, actions)
                tab == 2 -> {
                    val c = catScreen?.let { n -> Cat.entries.firstOrNull { it.name == n } }
                    if (c == null) CategoriesTab(stats) { catScreen = it.name }
                    else CategoryDetail(c, files, actions) { catScreen = null }
                }
                else -> StorageTab(stats, actions)
            }
        }
    }

    menu?.let { item ->
        ModalBottomSheet(onDismissRequest = { menu = null }) {
            Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
                Text(item.name, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(item.dir, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Spacer(Modifier.height(8.dp))
                SheetAction("Abrir", Icons.Default.PlayArrow) { menu = null; open(item) }
                SheetAction("Compartir", Icons.Default.Share) { menu = null; shareFile(ctx, item) }
                SheetAction("Detalles y ruta", Icons.Default.Info) { menu = null; details = item }
                SheetAction("Eliminar", Icons.Default.Delete) { menu = null; confirmDelete = item }
            }
        }
    }
    confirmDelete?.let { item ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("¿Eliminar archivo?") },
            text = { Text("${item.name}\n(${formatSize(item.size)})\n\nEsta acción no se puede deshacer.") },
            confirmButton = {
                TextButton(onClick = {
                    if (!vm.delete(item)) android.widget.Toast.makeText(ctx, "No se pudo eliminar", android.widget.Toast.LENGTH_SHORT).show()
                    confirmDelete = null
                }) { Text("Eliminar", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancelar") } }
        )
    }
    details?.let { item ->
        AlertDialog(
            onDismissRequest = { details = null },
            title = { Text(item.name) },
            text = { Text("Tipo: ${item.cat.label}\nTamaño: ${formatSize(item.size)}\nModificado: ${formatDate(item.modified)}\n\nUbicación:\n${item.dir}") },
            confirmButton = { TextButton(onClick = { details = null }) { Text("Cerrar") } }
        )
    }
}

class Actions(val open: (FileItem) -> Unit, val more: (FileItem) -> Unit)

@Composable
private fun SheetAction(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(onClick = onClick).padding(vertical = 14.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(16.dp))
        Text(label, style = MaterialTheme.typography.bodyLarge)
    }
}

// ---------------------------------------------------------------- filas

@Composable
fun Thumb(item: FileItem, size: Int = 52) {
    val bmp by produceState<android.graphics.Bitmap?>(null, item.path) {
        if (item.cat == Cat.IMAGES || item.cat == Cat.VIDEOS) value = withContext(Dispatchers.IO) { Thumbs.load(item) }
    }
    Box(
        Modifier.size(size.dp).clip(RoundedCornerShape(14.dp)).background(item.cat.color.copy(alpha = 0.16f)),
        contentAlignment = Alignment.Center
    ) {
        val b = bmp
        if (b != null) {
            Image(b.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
            if (item.cat == Cat.VIDEOS) Text("▶", color = Color.White, fontSize = 18.sp)
        } else {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text(item.cat.emoji, fontSize = 20.sp)
                if (item.ext.isNotEmpty() && item.ext.length <= 5)
                    Text(item.ext.uppercase(), fontSize = 9.sp, fontWeight = FontWeight.Bold, color = item.cat.color)
            }
        }
    }
}

@Composable
fun FileRow(item: FileItem, a: Actions, showDir: Boolean = true) {
    Row(
        Modifier.fillMaxWidth().clickable { a.open(item) }.padding(start = 16.dp, top = 6.dp, bottom = 6.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Thumb(item)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(item.name, maxLines = 2, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
            Text(
                "${formatSize(item.size)} · ${formatDate(item.modified)}",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (showDir) Text(
                item.dir.removePrefix("/storage/emulated/0").ifEmpty { "/" },
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline,
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        IconButton(onClick = { a.more(item) }) { Icon(Icons.Default.MoreVert, "Más") }
    }
}

@Composable
fun Empty(emoji: String, text: String) {
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        Text(emoji, fontSize = 56.sp)
        Spacer(Modifier.height(8.dp))
        Text(text, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun CatChips(sel: Cat?, onSel: (Cat?) -> Unit) {
    LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        item { FilterChip(selected = sel == null, onClick = { onSel(null) }, label = { Text("Todo") }) }
        items(Cat.entries.toList()) { c ->
            FilterChip(selected = sel == c, onClick = { onSel(if (sel == c) null else c) }, label = { Text("${c.emoji} ${c.label}") })
        }
    }
}

@Composable
fun SortMenu(sort: Sort, options: List<Sort>, onSort: (Sort) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        AssistChip(onClick = { open = true }, label = { Text("↕ ${sort.label}") })
        DropdownMenu(open, { open = false }) {
            options.forEach { s -> DropdownMenuItem(text = { Text(s.label) }, onClick = { onSort(s); open = false }) }
        }
    }
}

fun sortItems(list: List<FileItem>, s: Sort): List<FileItem> = when (s) {
    Sort.DATE, Sort.RELEVANCE -> list.sortedByDescending { it.modified }
    Sort.SIZE -> list.sortedByDescending { it.size }
    Sort.NAME -> list.sortedBy { it.lname }
}

// ---------------------------------------------------------------- buscar

@Composable
fun SearchTab(files: List<FileItem>, opened: List<String>, a: Actions) {
    var query by rememberSaveable { mutableStateOf("") }
    var cat by rememberSaveable { mutableStateOf<String?>(null) }
    var sort by rememberSaveable { mutableStateOf(Sort.RELEVANCE) }
    val catV = cat?.let { Cat.valueOf(it) }

    val results by produceState<List<FileItem>>(emptyList(), files, query, cat, sort) {
        if (query.isBlank()) { value = emptyList(); return@produceState }
        delay(120)
        value = withContext(Dispatchers.Default) {
            val tokens = query.lowercase().trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            val hits = ArrayList<Pair<Int, FileItem>>()
            for (f in files) {
                if (catV != null && f.cat != catV) continue
                if (!tokens.all { f.lpath.contains(it) }) continue
                val score = when {
                    f.lname.startsWith(tokens[0]) && tokens.all { f.lname.contains(it) } -> 0
                    tokens.all { f.lname.contains(it) } -> 1
                    else -> 2
                }
                hits.add(score to f)
            }
            when (sort) {
                Sort.RELEVANCE -> hits.sortedWith(compareBy({ it.first }, { -it.second.modified })).map { it.second }
                else -> sortItems(hits.map { it.second }, sort)
            }.take(1500)
        }
    }

    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(
            value = query, onValueChange = { query = it },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            placeholder = { Text("Buscar archivos o carpetas…") },
            leadingIcon = { Icon(Icons.Default.Search, null) },
            trailingIcon = { if (query.isNotEmpty()) IconButton({ query = "" }) { Icon(Icons.Default.Close, "Borrar") } },
            singleLine = true, shape = RoundedCornerShape(28.dp),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(),
        )
        CatChips(catV) { cat = it?.name }
        Spacer(Modifier.height(4.dp))
        if (query.isBlank()) {
            val byPath = remember(files) { files.associateBy { it.path } }
            val recents = opened.mapNotNull { byPath[it] }
            if (recents.isEmpty()) Empty("🔎", "Escribe para buscar en todo el teléfono")
            else LazyColumn(Modifier.fillMaxSize()) {
                item { Text("Abiertos recientemente", Modifier.padding(16.dp, 8.dp), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) }
                items(recents, key = { it.path }) { FileRow(it, a) }
            }
        } else {
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("${results.size} resultados", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge)
                SortMenu(sort, Sort.entries, { sort = it })
            }
            if (results.isEmpty()) Empty("🤷", "Sin resultados")
            else LazyColumn(Modifier.fillMaxSize()) { items(results, key = { it.path }) { FileRow(it, a) } }
        }
    }
}

// ---------------------------------------------------------------- recientes

@Composable
fun RecentTab(files: List<FileItem>, a: Actions) {
    var period by rememberSaveable { mutableIntStateOf(1) }
    var cat by rememberSaveable { mutableStateOf<String?>(null) }
    var onlyDl by rememberSaveable { mutableStateOf(false) }
    val catV = cat?.let { Cat.valueOf(it) }

    val list by produceState<List<FileItem>>(emptyList(), files, period, cat, onlyDl) {
        value = withContext(Dispatchers.Default) {
            val now = System.currentTimeMillis()
            val since = when (period) { 0 -> startOfToday(); 1 -> now - 7 * 86_400_000L; 2 -> now - 30 * 86_400_000L; else -> 0L }
            files.asSequence()
                .filter { it.modified >= since && (catV == null || it.cat == catV) }
                .filter { !onlyDl || it.lpath.contains("/download") || it.lpath.contains("telegram") || it.lpath.contains("whatsapp") }
                .sortedByDescending { it.modified }.take(600).toList()
        }
    }

    Column(Modifier.fillMaxSize()) {
        LazyRow(contentPadding = PaddingValues(16.dp, 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("Hoy", "7 días", "30 días", "Siempre").forEachIndexed { i, l ->
                item { FilterChip(selected = period == i, onClick = { period = i }, label = { Text(l) }) }
            }
            item { FilterChip(selected = onlyDl, onClick = { onlyDl = !onlyDl }, label = { Text("📥 Descargas") }) }
        }
        CatChips(catV) { cat = it?.name }
        Spacer(Modifier.height(4.dp))
        if (list.isEmpty()) Empty("🕒", "No hay archivos en este periodo")
        else LazyColumn(Modifier.fillMaxSize()) {
            var last = ""
            list.forEach { f ->
                val d = dayLabel(f.modified)
                if (d != last) { last = d; item(key = "h$d") { Text(d, Modifier.padding(16.dp, 12.dp, 16.dp, 2.dp), fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary) } }
                item(key = f.path) { FileRow(f, a) }
            }
        }
    }
}

// ---------------------------------------------------------------- tipos

@Composable
fun CategoriesTab(stats: Stats, onPick: (Cat) -> Unit) {
    LazyVerticalGrid(
        GridCells.Fixed(2), Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        gridItems(Cat.entries.toList()) { c ->
            val (n, s) = stats.perCat[c] ?: (0 to 0L)
            Card(
                onClick = { onPick(c) }, shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = c.color.copy(alpha = 0.14f))
            ) {
                Column(Modifier.padding(18.dp).fillMaxWidth()) {
                    Box(Modifier.size(48.dp).clip(CircleShape).background(c.color.copy(alpha = 0.25f)), contentAlignment = Alignment.Center) {
                        Text(c.emoji, fontSize = 24.sp)
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(c.label, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleMedium)
                    Text("$n archivos", style = MaterialTheme.typography.bodyMedium)
                    Text(formatSize(s), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}

@Composable
fun CategoryDetail(cat: Cat, files: List<FileItem>, a: Actions, onBack: () -> Unit) {
    var sort by rememberSaveable { mutableStateOf(Sort.DATE) }
    var ext by rememberSaveable { mutableStateOf<String?>(null) }
    val inCat = remember(files, cat) { files.filter { it.cat == cat } }
    val exts = remember(inCat) { inCat.groupingBy { it.ext }.eachCount().entries.sortedByDescending { it.value }.take(12).map { it.key } }
    val list = remember(inCat, sort, ext) { sortItems(inCat.filter { ext == null || it.ext == ext }, sort).take(1500) }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack) { Icon(Icons.Default.ArrowBack, "Volver") }
            Text("${cat.emoji} ${cat.label}", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            SortMenu(sort, listOf(Sort.DATE, Sort.SIZE, Sort.NAME), { sort = it })
            Spacer(Modifier.width(12.dp))
        }
        if (exts.size > 1) LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            item { FilterChip(selected = ext == null, onClick = { ext = null }, label = { Text("Todos") }) }
            items(exts) { e -> FilterChip(selected = ext == e, onClick = { ext = if (ext == e) null else e }, label = { Text(e.ifEmpty { "sin ext." }) }) }
        }
        if (list.isEmpty()) Empty(cat.emoji, "Nada por aquí")
        else LazyColumn(Modifier.fillMaxSize()) { items(list, key = { it.path }) { FileRow(it, a) } }
    }
}

// ---------------------------------------------------------------- espacio

@Composable
fun StorageTab(stats: Stats, a: Actions) {
    val (total, free) = remember {
        try { val s = StatFs(Environment.getExternalStorageDirectory().path); s.totalBytes to s.availableBytes } catch (_: Throwable) { 0L to 0L }
    }
    var showFolders by rememberSaveable { mutableStateOf(false) }
    LazyColumn(Modifier.fillMaxSize()) {
        item {
            Card(Modifier.padding(16.dp).fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
                Column(Modifier.padding(20.dp)) {
                    Text("Almacenamiento", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    if (total > 0) {
                        Spacer(Modifier.height(8.dp))
                        Text("${formatSize(total - free)} usados de ${formatSize(total)}", style = MaterialTheme.typography.headlineSmall)
                        Spacer(Modifier.height(8.dp))
                        LinearProgressIndicator(progress = { (total - free).toFloat() / total }, Modifier.fillMaxWidth().height(10.dp).clip(CircleShape))
                        Text("${formatSize(free)} libres", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                    }
                    if (stats.size > 0) {
                        Spacer(Modifier.height(16.dp))
                        Text("Tus archivos por tipo", style = MaterialTheme.typography.labelLarge)
                        Spacer(Modifier.height(6.dp))
                        Row(Modifier.fillMaxWidth().height(14.dp).clip(CircleShape)) {
                            Cat.entries.forEach { c ->
                                val s = stats.perCat[c]?.second ?: 0L
                                if (s > 0) Box(Modifier.weight(s.toFloat() / stats.size).fillMaxHeight().background(c.color))
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Cat.entries.forEach { c ->
                                val s = stats.perCat[c]?.second ?: 0L
                                if (s > 0) Row(verticalAlignment = Alignment.CenterVertically) {
                                    Box(Modifier.size(10.dp).clip(CircleShape).background(c.color))
                                    Text(" ${c.label} ${formatSize(s)}", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
        }
        item {
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = !showFolders, onClick = { showFolders = false }, label = { Text("Archivos más pesados") })
                FilterChip(selected = showFolders, onClick = { showFolders = true }, label = { Text("Carpetas más pesadas") })
            }
        }
        if (!showFolders) items(stats.biggest, key = { it.path }) { FileRow(it, a) }
        else items(stats.folders, key = { it.first }) { (dir, size) ->
            Row(Modifier.fillMaxWidth().padding(16.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("📁", fontSize = 24.sp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(dir.substringAfterLast('/'), fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(dir.removePrefix("/storage/emulated/0"), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Text(formatSize(size), fontWeight = FontWeight.Bold)
            }
        }
    }
}
