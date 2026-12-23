package com.pepekidman.cielo

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Geocoder
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.coroutines.resume

/** Error con un mensaje que se puede mostrar tal cual. */
class UserError(message: String) : Exception(message)

fun nowSec() = System.currentTimeMillis() / 1000

/** Datos, ubicación y ajustes. Todo queda en el teléfono; a Open-Meteo sólo va la coordenada redondeada. */
object Repo {
    private val mutex = Mutex()

    private fun prefs(c: Context) = c.getSharedPreferences("cielo", Context.MODE_PRIVATE)
    private fun file(c: Context) = File(c.filesDir, "clima.json")

    // ---------- lugar elegido (null = seguir la ubicación) ----------
    fun chosen(c: Context): Place? = prefs(c).getString("lugar", null)?.let { toPlace(JSONObject(it)) }

    fun choose(c: Context, p: Place?) {
        prefs(c).edit().putString("lugar", p?.let { toJson(it).toString() }).apply()
    }

    private fun toJson(p: Place) = JSONObject().put("n", p.name).put("la", p.lat).put("lo", p.lon)
    private fun toPlace(o: JSONObject) = Place(o.getString("n"), o.getDouble("la"), o.getDouble("lo"))

    // ---------- permisos ----------
    private fun granted(c: Context, p: String) = c.checkSelfPermission(p) == PackageManager.PERMISSION_GRANTED
    fun canLocate(c: Context) = granted(c, Manifest.permission.ACCESS_COARSE_LOCATION)
    fun canLocateInBackground(c: Context) =
        canLocate(c) && (Build.VERSION.SDK_INT < 29 || granted(c, Manifest.permission.ACCESS_BACKGROUND_LOCATION))

    // ---------- pronóstico ----------
    fun cached(c: Context): Weather? = runCatching {
        val o = JSONObject(file(c).readText())
        Weather.parse(toPlace(o.getJSONObject("p")), o.getLong("t"), o.getString("w"))
    }.getOrNull()

    /** Descarga el pronóstico, lo guarda y actualiza los widgets. */
    suspend fun refresh(c: Context): Weather = mutex.withLock {
        withContext(Dispatchers.IO) {
            val place = chosen(c) ?: locate(c)
                ?: cached(c)?.place?.takeIf { prefs(c).getBoolean("cacheEsUbicacion", false) }
                ?: throw UserError(
                    if (canLocate(c)) "No pude obtener tu ubicación. Activa la ubicación del teléfono o elige una ciudad."
                    else "Falta el permiso de ubicación. Puedes darlo o elegir una ciudad."
                )
            val json = get(
                "https://api.open-meteo.com/v1/forecast?latitude=${coord(place.lat)}&longitude=${coord(place.lon)}" +
                    "&current=temperature_2m,apparent_temperature,relative_humidity_2m,is_day,weather_code," +
                    "pressure_msl,wind_speed_10m,wind_direction_10m,wind_gusts_10m" +
                    "&hourly=temperature_2m,precipitation_probability,weather_code,is_day" +
                    "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max," +
                    "precipitation_sum,uv_index_max,sunrise,sunset" +
                    "&timezone=auto&timeformat=unixtime&forecast_days=10"
            )
            val t = nowSec()
            val w = runCatching { Weather.parse(place, t, json) }
                .getOrElse { throw UserError("El servicio del clima respondió algo inesperado. Intenta más tarde.") }
            val tmp = File(c.filesDir, "clima.tmp")
            tmp.writeText(JSONObject().put("p", toJson(place)).put("t", t).put("w", json).toString())
            tmp.renameTo(file(c))
            prefs(c).edit().putBoolean("cacheEsUbicacion", chosen(c) == null).apply()
            WeatherWidget.renderAll(c)
            w
        }
    }

    suspend fun search(query: String): List<Pair<Place, String>> = withContext(Dispatchers.IO) {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val r = JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?name=$q&count=10&language=es"))
            .optJSONArray("results") ?: return@withContext emptyList()
        (0 until r.length()).map { i ->
            val o = r.getJSONObject(i)
            Place(o.getString("name"), o.getDouble("latitude"), o.getDouble("longitude")) to
                listOf(o.optString("admin1"), o.optString("country")).filter { it.isNotBlank() }.joinToString(", ")
        }
    }

    /** Dos decimales (~1 km): suficiente para el clima y menos preciso que tu casa. */
    private fun coord(v: Double) = String.format(Locale.ROOT, "%.2f", v)

    private fun get(url: String): String {
        val con = URL(url).openConnection() as HttpURLConnection
        try {
            con.connectTimeout = 12_000
            con.readTimeout = 12_000
            if (con.responseCode != 200) throw UserError("El servicio del clima no está disponible (${con.responseCode}). Intenta más tarde.")
            return con.inputStream.bufferedReader().use { it.readText() }
        } catch (e: IOException) {
            throw UserError("Sin conexión. Revisa internet e intenta de nuevo.")
        } finally {
            con.disconnect()
        }
    }

    // ---------- ubicación (sin Google Play Services) ----------
    @SuppressLint("MissingPermission")
    private suspend fun locate(c: Context): Place? {
        if (!canLocate(c)) return null
        val lm = c.getSystemService(LocationManager::class.java)
        val last = lm.allProviders.mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.elapsedRealtimeNanos }
        val ageMin = last?.let { (SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos) / 60_000_000_000 }
        val loc = if (ageMin != null && ageMin < 10) last else current(lm) ?: last ?: return null
        return Place(nameOf(c, loc), loc.latitude, loc.longitude)
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private suspend fun current(lm: LocationManager): Location? {
        val wanted = if (Build.VERSION.SDK_INT >= 31) listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
        else listOf(LocationManager.NETWORK_PROVIDER)
        val provider = wanted.firstOrNull { p -> runCatching { lm.isProviderEnabled(p) }.getOrDefault(false) } ?: return null
        return withTimeoutOrNull(15_000) {
            suspendCancellableCoroutine { k ->
                val l = object : LocationListener {
                    override fun onLocationChanged(l: Location) { if (k.isActive) k.resume(l) }
                    // Vacíos a propósito: en Android 10 y anteriores no tienen implementación por defecto.
                    override fun onProviderDisabled(p: String) { if (k.isActive) k.resume(null) }
                    override fun onProviderEnabled(p: String) {}
                    @Deprecated("API antigua") override fun onStatusChanged(p: String?, s: Int, e: Bundle?) {}
                }
                k.invokeOnCancellation { lm.removeUpdates(l) }
                runCatching { lm.requestSingleUpdate(provider, l, Looper.getMainLooper()) }
                    .onFailure { if (k.isActive) k.resume(null) }
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun nameOf(c: Context, l: Location): String = runCatching {
        Geocoder(c, ES).getFromLocation(l.latitude, l.longitude, 1)?.firstOrNull()
            ?.let { it.locality ?: it.subAdminArea ?: it.adminArea }
    }.getOrNull() ?: "Tu ubicación"
}
