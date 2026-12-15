package app.auroraeq

import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap

@Composable
fun Card2(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(C.Surface.copy(alpha = 0.92f)).padding(16.dp),
        content = content
    )
}

fun appLabel(ctx: Context, pkg: String): String = try {
    ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString()
} catch (e: Exception) { pkg }

fun isInstalled(ctx: Context, pkg: String) = try { ctx.packageManager.getApplicationInfo(pkg, 0); true } catch (e: PackageManager.NameNotFoundException) { false }

@Composable
fun AppIcon(pkg: String, size: Int = 44) {
    val ctx = LocalContext.current
    val bmp = remember(pkg) {
        runCatching { ctx.packageManager.getApplicationIcon(pkg).toBitmap(96, 96).asImageBitmap() }.getOrNull()
    }
    if (bmp != null) Image(bmp, null, Modifier.size(size.dp).clip(RoundedCornerShape(12.dp)))
    else Box(Modifier.size(size.dp).clip(RoundedCornerShape(12.dp)).background(C.Surface2))
}

/** Selector de perfil: opcional "usar predeterminado" y "sin ecualizar". */
@Composable
fun ProfilePicker(
    state: AppState, selected: String?, inheritLabel: String?, onSelect: (String?) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    val label = when (selected) {
        null -> inheritLabel ?: "—"
        BYPASS -> "Sin ecualizar"
        else -> state.profile(selected)?.name ?: "—"
    }
    Box {
        FilledTonalButton(
            onClick = { open = true }, contentPadding = PaddingValues(start = 12.dp, end = 4.dp),
            modifier = Modifier.widthIn(max = 150.dp),
            colors = ButtonDefaults.filledTonalButtonColors(containerColor = C.Surface2, contentColor = C.Text)
        ) {
            Text(label, fontSize = 13.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            Icon(Icons.Filled.ArrowDropDown, null)
        }
        DropdownMenu(open, { open = false }) {
            if (inheritLabel != null) DropdownMenuItem(text = { Text(inheritLabel) }, onClick = { onSelect(null); open = false })
            DropdownMenuItem(text = { Text("Sin ecualizar") }, onClick = { onSelect(BYPASS); open = false })
            HorizontalDivider()
            state.profiles.forEach { p ->
                DropdownMenuItem(
                    text = { Text(p.name) }, onClick = { onSelect(p.id); open = false },
                    trailingIcon = { if (p.id == selected) Text("✓", color = C.Cyan) }
                )
            }
        }
    }
}
