package com.pepekidman.cielo

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.provider.Settings
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.sin

/** Datos simulados con el formato de Open-Meteo. */
fun sample(zone: String = "America/Argentina/Buenos_Aires", hourNow: Int = 14, codes: (Int) -> Int = { listOf(2, 1, 80, 63, 3, 0)[(it / 3) % 6] }): Pair<String, Long> {
    val z = ZoneId.of(zone)
    val day0 = LocalDate.of(2026, 12, 23)
    fun at(d: Int, h: Int, m: Int = 0) = day0.plusDays(d.toLong()).atTime(h, m).atZone(z).toEpochSecond()
    fun temp(i: Int) = 21 + 6 * sin((i % 24 - 9) * PI / 12)
    val now = at(0, hourNow, 20)
    val n = 0 until 240
    val d = 0 until 10
    val o = JSONObject().put("timezone", zone)
        .put("current", JSONObject(mapOf(
            "time" to at(0, hourNow, 15), "temperature_2m" to 26.4, "apparent_temperature" to 27.6, "relative_humidity_2m" to 54,
            "is_day" to (if (hourNow in 6..19) 1 else 0), "weather_code" to codes(hourNow), "pressure_msl" to 1013.2,
            "wind_speed_10m" to 14.0, "wind_direction_10m" to 135, "wind_gusts_10m" to 31.0)))
        .put("hourly", JSONObject()
            .put("time", JSONArray(n.map { at(it / 24, it % 24) }))
            .put("temperature_2m", JSONArray(n.map { if (it > 235) JSONObject.NULL else temp(it) }))
            .put("weather_code", JSONArray(n.map { codes(it) }))
            .put("is_day", JSONArray(n.map { if (it % 24 in 6..19) 1 else 0 }))
            .put("precipitation_probability", JSONArray(n.map { if (it > 200) JSONObject.NULL else if (codes(it) >= 51) 70 else 5 })))
        .put("daily", JSONObject()
            .put("time", JSONArray(d.map { at(it, 0) }))
            .put("weather_code", JSONArray(listOf(80, 0, 63, 3, 95, 1, 2, 45, 61, 0)))
            .put("temperature_2m_max", JSONArray(listOf(27, 31, 24, 22, 25, 28, 30, 26, 23, 27)))
            .put("temperature_2m_min", JSONArray(listOf(16, 18, 17, 13, 15, 16, 19, 17, 14, 15)))
            .put("precipitation_probability_max", JSONArray(listOf(70, 0, 85, 20, 90, 5, 0, 10, 60, JSONObject.NULL)))
            .put("precipitation_sum", JSONArray(listOf(4.2, 0, 12, 0, 20, 0, 0, 0, 3, 0)))
            .put("uv_index_max", JSONArray(listOf(9.1, 10, 5, 6, 4, 9, 9, 7, 5, 9)))
            .put("sunrise", JSONArray(d.map { at(it, 5, 38) })).put("sunset", JSONArray(d.map { at(it, 20, 6) })))
    return o.toString() to now
}

private val BA = Place("Buenos Aires", -34.6, -58.4)
private fun weather(s: Pair<String, Long>) = Weather.parse(BA, s.second - 300, s.first)

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "es-w400dp-h860dp-xhdpi")
class CieloTest {
    private val out = File("build/capturas").apply { mkdirs() }

    private fun save(v: View, name: String) {
        val b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
        v.draw(Canvas(b))
        File(out, "$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun parse_omiteHuecosYFechaBien() {
        for (zone in listOf("America/Argentina/Buenos_Aires", "Asia/Tokyo", "Pacific/Auckland", "Europe/Madrid", "UTC")) {
            val s = sample(zone)
            val w = weather(s)
            assertEquals(236, w.hours.size)
            assertEquals(LocalDate.of(2026, 12, 23), w.today(s.second)!!.date)
            assertEquals("Hoy", w.dayName(w.days[0].date, s.second))
            assertEquals("Viernes", w.dayName(w.days[2].date, s.second))
            assertNull(w.days[9].rainProb)
        }
    }

    @Test fun datosViejos_usanLaHoraPrevista() {
        val s = sample()
        val w = weather(s)
        assertEquals(26.4, w.at(s.second).temp, .01)
        val later = s.second + 10 * 3600
        assertFalse(w.isFresh(later))
        assertEquals(0, w.local(w.at(later).time).hour)
        assertEquals(LocalDate.of(2026, 12, 24), w.daysFrom(later).first().date)
        assertNull(w.today(s.second + 20 * 86400))
    }

    @Test fun resumenDeLluvia() {
        val rain = sample { if (it in 17..19) 63 else 1 }
        assertEquals("Lluvia probable desde las 17 h", weather(rain).rainSummary(rain.second))
        val dry = sample { 0 }
        assertEquals("Sin lluvia prevista en las próximas 12 horas", weather(dry).rainSummary(dry.second))
        val wet = sample { if (it < 18) 63 else 1 }
        assertEquals("Podría parar hacia las 18 h", weather(wet).rainSummary(wet.second))
    }

    @Test fun brujula() {
        assertEquals("norte", compass(359)); assertEquals("sureste", compass(135)); assertEquals("norte", compass(360))
    }

    @Test fun codigosConocidosTienenTexto() {
        for (c in listOf(0, 1, 2, 3, 45, 48, 51, 53, 55, 56, 57, 61, 63, 65, 66, 67, 71, 73, 75, 77, 80, 81, 82, 85, 86, 95, 96, 99))
            assertNotEquals("Sin datos", Sky.text(c))
    }

    @Test fun widget_cabeEnSuTamanoMinimo() {
        val app = RuntimeEnvironment.getApplication()
        val dp = app.resources.displayMetrics.density
        val s = sample()
        for ((size, layout) in WeatherWidget.LAYOUTS) for (w in listOf(weather(s), null)) {
            val parent = FrameLayout(app)
            val v = WeatherWidget.views(app, layout, w, s.second).apply(app, parent)
            val h = size.height.toInt().coerceAtLeast(50)
            v.measure(View.MeasureSpec.makeMeasureSpec(((if (size.width < 200) 150 else 330) * dp).toInt(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec((h * dp).toInt(), View.MeasureSpec.EXACTLY))
            v.layout(0, 0, v.measuredWidth, v.measuredHeight)
            val name = app.resources.getResourceEntryName(layout)
            save(v, name + if (w == null) "_vacio" else "")
            fun check(x: View, top: Int) {
                assertTrue("$name: contenido cortado", top + x.top >= 0 && top + x.bottom <= v.height)
                if (x is TextView && x.text.isNotEmpty()) assertTrue("$name: «${x.text}» cortado (${x.height})", x.height >= x.lineHeight * .8)
                if (x is android.view.ViewGroup) for (i in 0 until x.childCount) check(x.getChildAt(i), top + x.top)
            }
            check(v, 0)
        }
    }

    @Test fun widget_colocadoMuestraLoGuardadoYSeRedibuja() {
        val app = RuntimeEnvironment.getApplication()
        val z = ZoneId.of("UTC")
        val shift = nowSec() - LocalDate.of(2026, 12, 23).atTime(14, 20).atZone(z).toEpochSecond()
        // Corre el pronóstico simulado (días enteros) hasta hoy.
        val json = Regex("\\b1[78]\\d{8}\\b").replace(sample("UTC").first) { (it.value.toLong() + Math.floorDiv(shift, 86400L) * 86400).toString() }
        fun guardar(ciudad: String) = File(app.filesDir, "clima.json").writeText(
            JSONObject().put("p", JSONObject().put("n", ciudad).put("la", 1.0).put("lo", 2.0)).put("t", nowSec()).put("w", json).toString())
        // Robolectric no ejecuta el inicializador automático de WorkManager.
        androidx.work.WorkManager.initialize(app, androidx.work.Configuration.Builder().build())
        guardar("Rosario")
        val m = shadowOf(android.appwidget.AppWidgetManager.getInstance(app))
        val id = m.createWidget(WeatherWidget::class.java, R.layout.widget_medium)
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals("Rosario", m.getViewFor(id).findViewById<TextView>(R.id.place).text.toString())
        guardar("Bogotá")
        WeatherWidget.renderAll(app)
        assertEquals("Bogotá", m.getViewFor(id).findViewById<TextView>(R.id.place).text.toString())
    }

    private fun shot(name: String, ui: UiState, height: Int = 860) {
        RuntimeEnvironment.setQualifiers("+h${height}dp")
        Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        val a = Robolectric.buildActivity(ComponentActivity::class.java).setup().get()
        a.setContent { CieloApp(ui) }
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofSeconds(2))
        save(a.window.decorView, name)
    }

    @Test fun pantalla_dia() = sample().let { shot("app_dia", UiState(weather(it), now = it.second, canAddWidget = true), 1850) }
    @Test fun pantalla_noche() = sample(hourNow = 22) { 0 }.let { shot("app_noche", UiState(weather(it), now = it.second)) }
    @Test fun pantalla_lluvia() = sample { 63 }.let { shot("app_lluvia", UiState(weather(it), now = it.second, error = "Sin conexión. Revisa internet e intenta de nuevo.")) }
    @Test fun pantalla_bienvenida() = shot("app_bienvenida", UiState(welcome = true))
}
