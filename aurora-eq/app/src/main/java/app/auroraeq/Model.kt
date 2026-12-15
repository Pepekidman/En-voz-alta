package app.auroraeq

import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

const val BYPASS = "__bypass__"
const val MAX_RANGE = 24f

object Bands {
    val ISO31 = floatArrayOf(
        20f, 25f, 31.5f, 40f, 50f, 63f, 80f, 100f, 125f, 160f, 200f, 250f, 315f, 400f, 500f, 630f,
        800f, 1000f, 1250f, 1600f, 2000f, 2500f, 3150f, 4000f, 5000f, 6300f, 8000f, 10000f, 12500f, 16000f, 20000f
    )
    val OCT10 = floatArrayOf(31f, 62f, 125f, 250f, 500f, 1000f, 2000f, 4000f, 8000f, 16000f)

    fun freqs(count: Int): FloatArray = if (count == 10) OCT10 else ISO31

    /** Interpolación lineal sobre eje logarítmico de frecuencia; fuera de rango mantiene los extremos. */
    fun gainAt(freqs: FloatArray, gains: List<Float>, f: Float): Float {
        if (gains.isEmpty()) return 0f
        if (f <= freqs.first()) return gains.first()
        if (f >= freqs.last()) return gains.last()
        var i = 0
        while (i < freqs.size - 2 && f > freqs[i + 1]) i++
        val t = (ln(f / freqs[i]) / ln(freqs[i + 1] / freqs[i]))
        return gains[i] + (gains[i + 1] - gains[i]) * t
    }

    fun resample(gains: List<Float>, from: Int, to: Int): List<Float> {
        if (from == to) return gains
        val src = freqs(from)
        return freqs(to).map { gainAt(src, gains, it).snap(0.1f) }
    }

    /** Peso del refuerzo de graves por frecuencia: pleno bajo 60 Hz, se desvanece hacia 250 Hz (estante suave). */
    fun bassWeight(f: Float): Float = when {
        f <= 60f -> 1f
        f >= 250f -> 0f
        else -> 1f - (ln(f / 60f) / ln(250f / 60f))
    }

    fun fmt(f: Float): String = if (f >= 1000f) {
        val k = f / 1000f
        (if (k % 1f == 0f) k.toInt().toString() else "%.1f".format(java.util.Locale.US, k)) + "k"
    } else f.toInt().toString()
}

data class EqProfile(
    val id: String,
    val name: String,
    val bands: Int,
    val gains: List<Float>,
    val preamp: Float = 0f,     // dB, -12..+12
    val bass: Int = 0,          // 0..100 (estante de graves, hasta +10 dB)
    val spatial: Int = 0,       // 0..100 (virtualizador / ensanche estéreo)
    val loudness: Float = 0f,   // dB, 0..12 (ganancia extra controlada por el limitador)
    val balance: Int = 0,       // -100 (izquierda) .. +100 (derecha)
    val base: EqProfile? = null // valores "de origen" para restaurar (perfiles creados por el usuario)
) {
    fun withGain(i: Int, g: Float) = copy(gains = gains.toMutableList().also { it[i] = g })
    fun withBands(n: Int) = if (n == bands) this else copy(bands = n, gains = Bands.resample(gains, bands, n))

    /** Mismos valores sonoros (ignora id, nombre y base). */
    fun sameSound(o: EqProfile?) = o != null && bands == o.bands && gains == o.gains && preamp == o.preamp &&
        bass == o.bass && spatial == o.spatial && loudness == o.loudness && balance == o.balance

    /** Copia los valores sonoros de otro perfil conservando identidad. */
    fun loadSound(o: EqProfile) = copy(
        bands = o.bands, gains = o.gains, preamp = o.preamp, bass = o.bass,
        spatial = o.spatial, loudness = o.loudness, balance = o.balance
    )

    fun flat() = copy(gains = gains.map { 0f }, preamp = 0f, bass = 0, spatial = 0, loudness = 0f, balance = 0)

    /** Corrige datos corruptos o fuera de rango. */
    fun sanitized(): EqProfile {
        val n = if (bands == 10) 10 else 31
        val g = when {
            gains.size == n -> gains
            gains.size == 10 || gains.size == 31 -> Bands.resample(gains, gains.size, n)
            else -> List(n) { 0f }
        }.map { if (it.isNaN()) 0f else it.clampTo(-MAX_RANGE, MAX_RANGE) }
        return copy(
            bands = n, gains = g, preamp = preamp.clampTo(-12f, 12f), bass = bass.coerceIn(0, 100),
            spatial = spatial.coerceIn(0, 100), loudness = loudness.clampTo(0f, 12f), balance = balance.coerceIn(-100, 100),
            base = base?.copy(base = null)?.sanitizedShallow()
        )
    }

    private fun sanitizedShallow() = copy(base = null).let { p ->
        val n = if (p.bands == 10) 10 else 31
        if (p.gains.size == n) p else p.copy(bands = n, gains = List(n) { 0f })
    }
}

object Presets {
    private fun p(id: String, name: String, g: List<Float>, preamp: Float = 0f, bass: Int = 0, spatial: Int = 0, loud: Float = 0f) =
        EqProfile(id, name, 10, g, preamp, bass, spatial, loud)

    private fun f(vararg v: Int) = v.map { it.toFloat() }

    fun defaults(): List<EqProfile> = listOf(
        p("flat", "Plano", f(0, 0, 0, 0, 0, 0, 0, 0, 0, 0)),
        p("bass", "Graves potentes", f(6, 5, 4, 2, 0, 0, 0, 0, 0, 0), preamp = -3f, bass = 30),
        p("treble", "Agudos claros", f(0, 0, 0, 0, 0, 1, 3, 5, 7, 8), preamp = -3f),
        p("vocal", "Voces", f(-3, -2, -1, 1, 3, 5, 4, 2, 0, -1)),
        p("rock", "Rock", f(5, 4, 2, -1, -2, -1, 2, 4, 5, 6), preamp = -2f),
        p("pop", "Pop", f(-1, 1, 3, 4, 3, 0, -1, -1, 1, 2)),
        p("jazz", "Jazz", f(3, 2, 1, 2, -1, -1, 0, 1, 2, 3)),
        p("classic", "Clásica", f(4, 3, 2, 1, -1, -1, 0, 2, 3, 4)),
        p("electro", "Electrónica", f(7, 6, 2, 0, -2, 2, 1, 2, 5, 6), preamp = -3f, bass = 20),
        p("hiphop", "Hip-Hop", f(7, 6, 2, 3, -1, -1, 1, -1, 2, 3), preamp = -3f, bass = 25),
        p("loud", "Loudness", f(6, 4, 1, -1, -2, -2, -1, 1, 4, 5), preamp = -2f, loud = 4f),
        p("btspk", "Altavoz Bluetooth", f(4, 3, 1, -2, -2, 0, 2, 3, 2, 1), spatial = 35),
        p("night", "Noche", f(-5, -4, -2, 0, 1, 2, 1, 0, 0, 0), loud = 5f)
    )

    fun factory(id: String): EqProfile? = defaults().firstOrNull { it.id == id }
}

data class AppState(
    val enabled: Boolean = true,
    val defaultId: String = "flat",
    val editingId: String = "flat",
    val profiles: List<EqProfile> = Presets.defaults(),
    val appMap: Map<String, String> = emptyMap(),        // paquete -> id de perfil | BYPASS
    val deviceMap: Map<String, String> = emptyMap(),     // clave de salida -> id de perfil | BYPASS
    val knownDevices: Map<String, String> = emptyMap(),  // clave de salida -> nombre
    val seenApps: List<String> = emptyList(),
    val rangeDb: Int = 18,
    val useSession0: Boolean = false,
    val autoGain: Boolean = true                         // compensa refuerzos: nunca más fuerte que el original
) {
    fun profile(id: String?): EqProfile? = profiles.firstOrNull { it.id == id }
    val editing: EqProfile get() = profile(editingId) ?: profiles.first()

    /** Perfil efectivo: ajuste de la app > ajuste de la salida (p. ej. altavoz Bluetooth) > predeterminado. */
    fun profileFor(pkg: String?, deviceKey: String?): EqProfile? {
        val appSel = pkg?.let { appMap[it] }
        if (appSel == BYPASS) return null
        val id = appSel ?: deviceKey?.let { deviceMap[it] } ?: defaultId
        if (id == BYPASS) return null
        return profile(id) ?: profiles.firstOrNull()
    }

    /** Qué ajuste decide el sonido de esta app en esta salida (para editar exactamente lo que se oye). */
    fun target(pkg: String?, deviceKey: String?): Target = when {
        pkg != null && appMap.containsKey(pkg) -> Target.App(pkg)
        deviceKey != null && deviceMap.containsKey(deviceKey) -> Target.Device(deviceKey)
        else -> Target.Default
    }

    /** Elegir un perfil en la pantalla del EQ: pasa a sonar en lo que se está escuchando y queda en edición. */
    fun select(id: String, pkg: String?, deviceKey: String?): AppState = when (val t = target(pkg, deviceKey)) {
        is Target.App -> copy(appMap = appMap + (t.pkg to id), editingId = id)
        is Target.Device -> copy(deviceMap = deviceMap + (t.key to id), editingId = id)
        Target.Default -> copy(defaultId = id, editingId = id)
    }

    /** Estado coherente tras cargar o editar (ids válidos, perfiles saneados). */
    fun sanitized(): AppState {
        val ps = profiles.map { it.sanitized() }.distinctBy { it.id }.ifEmpty { Presets.defaults() }
        val ids = ps.map { it.id }.toSet() + BYPASS
        return copy(
            profiles = ps,
            defaultId = if (defaultId in ids && defaultId != BYPASS) defaultId else ps.first().id,
            editingId = if (editingId in ids && editingId != BYPASS) editingId else ps.first().id,
            appMap = appMap.filterValues { it in ids },
            deviceMap = deviceMap.filterValues { it in ids },
            rangeDb = rangeDb.coerceIn(6, 24)
        )
    }
}

sealed class Target {
    data class App(val pkg: String) : Target()
    data class Device(val key: String) : Target()
    object Default : Target()
}

fun Float.snap(step: Float = 0.5f): Float = (this / step).roundToInt() * step
fun Float.clampTo(lo: Float, hi: Float) = max(lo, min(hi, this))
