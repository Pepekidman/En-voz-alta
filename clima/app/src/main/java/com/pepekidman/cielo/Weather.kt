package com.pepekidman.cielo

import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

val ES: Locale = Locale.forLanguageTag("es")

data class Place(val name: String, val lat: Double, val lon: Double)

data class Hour(val time: Long, val temp: Double, val code: Int, val isDay: Boolean, val rainProb: Int?)

data class Day(
    val date: LocalDate, val code: Int, val max: Double, val min: Double, val rainProb: Int?,
    val rainMm: Double, val uv: Double?, val sunrise: Long, val sunset: Long,
)

data class Current(
    val time: Long, val temp: Double, val feels: Double, val humidity: Int, val isDay: Boolean, val code: Int,
    val pressure: Double, val wind: Double, val windDir: Int, val gusts: Double,
)

/** Pronóstico de un lugar. Todas las horas son segundos Unix; [zone] es la zona horaria del lugar. */
data class Weather(
    val place: Place, val fetchedAt: Long, val zone: ZoneId,
    val current: Current, val hours: List<Hour>, val days: List<Day>,
) {
    fun local(t: Long): ZonedDateTime = Instant.ofEpochSecond(t).atZone(zone)

    /** ¿Las condiciones medidas aún valen como «ahora»? */
    fun isFresh(now: Long) = now - current.time < 90 * 60

    /** Lo que corresponde a [now]: el dato actual o, si quedó viejo, la hora prevista en el pronóstico. */
    fun at(now: Long): Hour {
        val h = hours.lastOrNull { it.time <= now }
        return if (isFresh(now) || h == null) Hour(current.time, current.temp, current.code, current.isDay, h?.rainProb) else h
    }

    fun nextHours(now: Long, n: Int) = hours.filter { it.time > now - 3600 }.take(n)

    fun today(now: Long) = local(now).toLocalDate().let { d -> days.firstOrNull { it.date == d } }

    fun daysFrom(now: Long) = local(now).toLocalDate().let { d -> days.filter { it.date >= d } }

    fun dayName(date: LocalDate, now: Long): String {
        val today = local(now).toLocalDate()
        return when (date) {
            today -> "Hoy"
            today.plusDays(1) -> "Mañana"
            else -> date.dayOfWeek.getDisplayName(TextStyle.FULL, ES).replaceFirstChar { it.uppercase(ES) }
        }
    }

    private fun hourText(t: Long) = local(t).hour.let { if (it == 1) "la 1 h" else "las $it h" }

    fun rainSummary(now: Long): String {
        val next = nextHours(now, 13)
        val wetNow = Sky.isWet(at(now).code)
        if (wetNow) {
            val dry = next.drop(1).firstOrNull { !Sky.isWet(it.code) } ?: return "Seguirá así las próximas 12 horas"
            return "Podría parar hacia ${hourText(dry.time)}"
        }
        val wet = next.drop(1).firstOrNull { Sky.isWet(it.code) && (it.rainProb ?: 100) >= 40 }
            ?: return "Sin lluvia prevista en las próximas 12 horas"
        val what = when (Sky.of(wet.code)) {
            Sky.SNOW -> "Nieve"
            Sky.THUNDER -> "Tormenta"
            else -> "Lluvia"
        }
        return "$what probable desde ${hourText(wet.time)}"
    }

    companion object {
        fun parse(place: Place, fetchedAt: Long, json: String): Weather {
            val o = JSONObject(json)
            val c = o.getJSONObject("current")
            val h = o.getJSONObject("hourly")
            val d = o.getJSONObject("daily")
            val zone = ZoneId.of(o.getString("timezone"))
            val ht = h.getJSONArray("time")
            val dt = d.getJSONArray("time")
            return Weather(
                place, fetchedAt, zone,
                Current(
                    c.getLong("time"), c.getDouble("temperature_2m"), c.getDouble("apparent_temperature"),
                    c.getDouble("relative_humidity_2m").roundToInt(), c.getInt("is_day") == 1, c.getInt("weather_code"),
                    c.getDouble("pressure_msl"), c.getDouble("wind_speed_10m"),
                    c.getDouble("wind_direction_10m").roundToInt(), c.getDouble("wind_gusts_10m"),
                ),
                // Los modelos pueden dejar huecos (null) al final: esas filas se omiten.
                (0 until ht.length()).mapNotNull { i ->
                    Hour(
                        ht.getLong(i), h.num("temperature_2m", i) ?: return@mapNotNull null,
                        h.num("weather_code", i)?.toInt() ?: return@mapNotNull null,
                        h.num("is_day", i) == 1.0, h.num("precipitation_probability", i)?.roundToInt(),
                    )
                },
                (0 until dt.length()).mapNotNull { i ->
                    Day(
                        // La API da la medianoche local; con el mediodía la fecha es segura aunque cambie la hora.
                        Instant.ofEpochSecond(dt.getLong(i) + 12 * 3600).atZone(zone).toLocalDate(),
                        d.num("weather_code", i)?.toInt() ?: return@mapNotNull null,
                        d.num("temperature_2m_max", i) ?: return@mapNotNull null,
                        d.num("temperature_2m_min", i) ?: return@mapNotNull null,
                        d.num("precipitation_probability_max", i)?.roundToInt(),
                        d.num("precipitation_sum", i) ?: 0.0, d.num("uv_index_max", i),
                        d.num("sunrise", i)?.toLong() ?: 0, d.num("sunset", i)?.toLong() ?: 0,
                    )
                },
            )
        }

        private fun JSONObject.num(key: String, i: Int): Double? {
            val a: JSONArray = optJSONArray(key) ?: return null
            return if (a.isNull(i)) null else a.optDouble(i).takeUnless { it.isNaN() }
        }
    }
}

fun Double.deg(): String = "${roundToInt()}°"

/** Tipos de cielo: definen el color de fondo de la app y del widget. */
enum class Sky {
    CLEAR, CLOUDY, RAIN, SNOW, THUNDER;

    /** Colores iguales a los fondos del widget (tools/recursos.py). */
    fun colors(day: Boolean): Pair<Long, Long> = when (this) {
        CLEAR -> if (day) 0xFF1F6FD6 to 0xFF3A86D8 else 0xFF0B1437 to 0xFF2B3A78
        CLOUDY -> if (day) 0xFF456A94 to 0xFF5F80A6 else 0xFF161E36 to 0xFF3A4768
        RAIN -> if (day) 0xFF2D4A6E to 0xFF54789E else 0xFF0F1A30 to 0xFF2B4163
        SNOW -> if (day) 0xFF4F7199 to 0xFF7593B4 else 0xFF1C2949 to 0xFF4C6088
        THUNDER -> 0xFF1E1F45 to 0xFF514C86
    }

    fun background(day: Boolean): Int = when (this) {
        CLEAR -> if (day) R.drawable.bg_clear_day else R.drawable.bg_clear_night
        CLOUDY -> if (day) R.drawable.bg_cloudy_day else R.drawable.bg_cloudy_night
        RAIN -> if (day) R.drawable.bg_rain_day else R.drawable.bg_rain_night
        SNOW -> if (day) R.drawable.bg_snow_day else R.drawable.bg_snow_night
        THUNDER -> R.drawable.bg_thunder
    }

    companion object {
        fun of(code: Int) = when (code) {
            0, 1, 2 -> CLEAR
            in 51..67, in 80..82 -> RAIN
            in 71..77, 85, 86 -> SNOW
            in 95..99 -> THUNDER
            else -> CLOUDY
        }

        fun isWet(code: Int) = code >= 51

        /** Códigos WMO 4677, los que entrega Open-Meteo. */
        fun text(code: Int) = when (code) {
            0 -> "Despejado"
            1 -> "Mayormente despejado"
            2 -> "Parcialmente nublado"
            3 -> "Nublado"
            45, 48 -> "Niebla"
            51, 53, 55 -> "Llovizna"
            56, 57 -> "Llovizna helada"
            61 -> "Lluvia ligera"
            63 -> "Lluvia"
            65 -> "Lluvia intensa"
            66, 67 -> "Lluvia helada"
            71 -> "Nieve ligera"
            73, 77 -> "Nieve"
            75 -> "Nieve intensa"
            80 -> "Chubascos ligeros"
            81 -> "Chubascos"
            82 -> "Chubascos fuertes"
            85, 86 -> "Chubascos de nieve"
            95 -> "Tormenta"
            96, 99 -> "Tormenta con granizo"
            else -> "Sin datos"
        }

        fun icon(code: Int, day: Boolean): Int = when (code) {
            0 -> if (day) R.drawable.ic_w_clear_day else R.drawable.ic_w_clear_night
            1, 2 -> if (day) R.drawable.ic_w_partly_day else R.drawable.ic_w_partly_night
            45, 48 -> R.drawable.ic_w_fog
            51, 53, 55 -> R.drawable.ic_w_drizzle
            56, 57, 66, 67 -> R.drawable.ic_w_sleet
            61, 63, 65 -> R.drawable.ic_w_rain
            in 71..77, 85, 86 -> R.drawable.ic_w_snow
            in 80..82 -> if (day) R.drawable.ic_w_showers_day else R.drawable.ic_w_showers_night
            in 95..99 -> R.drawable.ic_w_thunder
            else -> R.drawable.ic_w_cloudy
        }
    }
}
