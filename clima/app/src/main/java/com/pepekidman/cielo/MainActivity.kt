package com.pepekidman.cielo

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.graphics.Color as AColor
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

data class UiState(
    val weather: Weather? = null,
    val loading: Boolean = false,
    val error: String? = null,
    val now: Long = nowSec(),
    val following: Boolean = true,
    val welcome: Boolean = false,
    val canAddWidget: Boolean = false,
    /** Hay widget, sigue la ubicación y falta el permiso en segundo plano. */
    val offerBackground: Boolean = false,
)

class MainActivity : ComponentActivity() {
    private var ui by mutableStateOf(UiState())
    private var job: Job? = null

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        enableEdgeToEdge(SystemBarStyle.dark(AColor.TRANSPARENT), SystemBarStyle.dark(AColor.TRANSPARENT))
        ui = ui.copy(weather = Repo.cached(this))
        setContent {
            val ask = rememberLauncherForActivityResult(RequestPermission()) { ok ->
                if (ok) pick(null)
                else {
                    sync()
                    ui = ui.copy(error = "Sin permiso de ubicación. Puedes elegir una ciudad o darlo en los ajustes del teléfono.")
                }
            }
            val askBackground = rememberLauncherForActivityResult(RequestPermission()) { sync() }
            // Mantiene «ahora» al día con la pantalla abierta.
            LaunchedEffect(Unit) { while (true) { delay(60_000); ui = ui.copy(now = nowSec()) } }
            CieloApp(
                ui,
                onRefresh = { load() },
                onUseLocation = { if (Repo.canLocate(this)) pick(null) else ask.launch(Manifest.permission.ACCESS_COARSE_LOCATION) },
                onPick = { pick(it) },
                onSearch = { Repo.search(it) },
                onAddWidget = {
                    getSystemService(AppWidgetManager::class.java)
                        .requestPinAppWidget(ComponentName(this, WeatherWidget::class.java), null, null)
                },
                onAllowBackground = {
                    if (Build.VERSION.SDK_INT >= 29) askBackground.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                },
                onOpenSettings = {
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
                },
                onOpenSource = { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://open-meteo.com/"))) } },
            )
        }
    }

    override fun onResume() {
        super.onResume()
        sync()
        val w = Repo.cached(this)
        if (!ui.welcome && (w == null || nowSec() - w.fetchedAt > 600)) load()
    }

    /** Relee del sistema lo que puede haber cambiado fuera de la app. */
    private fun sync() {
        val m = getSystemService(AppWidgetManager::class.java)
        val hasWidget = m.getAppWidgetIds(ComponentName(this, WeatherWidget::class.java)).isNotEmpty()
        val following = Repo.chosen(this) == null
        val w = Repo.cached(this)
        ui = ui.copy(
            weather = w, now = nowSec(), following = following,
            welcome = w == null && following && !Repo.canLocate(this),
            canAddWidget = !hasWidget && m.isRequestPinAppWidgetSupported,
            offerBackground = hasWidget && following && Repo.canLocate(this) && !Repo.canLocateInBackground(this),
        )
    }

    private fun pick(p: Place?) {
        Repo.choose(this, p)
        load()
    }

    private fun load() {
        job?.cancel()
        ui = ui.copy(loading = true, error = null, welcome = false)
        job = lifecycleScope.launch {
            try {
                Repo.refresh(applicationContext)
                sync()
            } catch (e: UserError) {
                sync()
                ui = ui.copy(error = e.message)
            }
            ui = ui.copy(loading = false)
        }
    }
}
