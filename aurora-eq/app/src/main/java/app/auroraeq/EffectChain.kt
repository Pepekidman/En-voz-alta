package app.auroraeq

import android.media.audiofx.AudioEffect
import android.media.audiofx.BassBoost
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Virtualizer
import android.os.Build
import android.util.Log
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/** Parámetros globales que afectan al cálculo final (no pertenecen al perfil). */
data class ApplyOptions(val autoGain: Boolean)

/**
 * Cadena de efectos sobre UNA sesión de audio (una app / un reproductor).
 * Se usa siempre desde un único hilo (el del servicio dedicado a efectos).
 *
 *  - Motor principal: DynamicsProcessing (Android 9+): EQ de 10/31 bandas, preamp, balance,
 *    graves como estante de baja frecuencia, loudness y limitador final (sin saturación).
 *  - Respaldo: Equalizer + BassBoost + LoudnessEnhancer del sistema.
 *  - Virtualizer para el efecto espacial en ambos motores.
 */
class EffectChain(private val session: Int, private val onControlChange: () -> Unit) {
    private var dp: DynamicsProcessing? = null
    private var dpBands = -1
    private var dpGains: FloatArray? = null
    private var dpInput: Pair<Float, Float>? = null
    private var eq: Equalizer? = null
    private var bass: BassBoost? = null
    private var virt: Virtualizer? = null
    private var loud: LoudnessEnhancer? = null

    private var last: Pair<EqProfile?, ApplyOptions>? = null
    private var fadedIn = false
    private val reclaims = ArrayDeque<Long>()
    @Volatile var lostControl = false
        private set

    var engine: String = "—"
        private set

    /** Fuerza a reaplicar todo en la próxima llamada (p. ej. al recuperar el control del efecto). */
    fun invalidate() { last = null; dpGains = null; dpInput = null }

    /** Aplica un perfil (o desactiva todo si es null). */
    fun apply(p: EqProfile?, opt: ApplyOptions) {
        val key = p?.copy(id = "", name = "", base = null) to opt
        if (key == last) return
        last = key
        if (p == null) { release(); engine = "Sin ecualizar"; return }
        var ok = Build.VERSION.SDK_INT >= 28 && applyDynamics(p, opt)
        if (ok) {
            releaseClassic()
        } else {
            ok = applyClassic(p, opt)
        }
        virt = tune(virt, p.spatial > 0, { Virtualizer(PRIORITY, session) }) { v ->
            if (v.strengthSupported) v.setStrength((p.spatial * 10).coerceIn(0, 1000).toShort())
        }
        if (!ok) engine = "No compatible con este dispositivo"
    }

    // ---------- DynamicsProcessing ----------
    private fun effectiveGains(p: EqProfile): FloatArray {
        val f = Bands.freqs(p.bands)
        return FloatArray(p.gains.size) { i ->
            (p.gains[i] + p.bass / 100f * 10f * Bands.bassWeight(f[i])).clampTo(-MAX_RANGE, MAX_RANGE + 10f)
        }
    }

    private fun channelGains(p: EqProfile, g: FloatArray, opt: ApplyOptions): Pair<Float, Float> {
        val headroom = if (opt.autoGain) -max(0f, g.maxOrNull() ?: 0f) else 0f
        val common = p.preamp + p.loudness + headroom
        fun att(b: Int): Float { // atenuación del canal opuesto al balance
            val lin = 1f - abs(b) / 100f
            return if (lin <= 0.001f) -60f else 20f * log10(lin)
        }
        val l = common + if (p.balance > 0) att(p.balance) else 0f
        val r = common + if (p.balance < 0) att(p.balance) else 0f
        return l to r
    }

    private fun applyDynamics(p: EqProfile, opt: ApplyOptions): Boolean = try {
        val n = p.gains.size
        val freqs = Bands.freqs(p.bands)
        val cut = FloatArray(n) { i -> if (i < n - 1) sqrt(freqs[i] * freqs[i + 1]) else 22000f }
        val g = effectiveGains(p)
        if (dp == null || dpBands != n) {
            dp?.release(); dp = null
            val cfg = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                2, true, n, false, 0, false, 0, true
            ).build()
            val d = DynamicsProcessing(PRIORITY, session, cfg)
            d.setControlStatusListener { _, granted -> controlChanged(granted) }
            d.setEnableStatusListener { _, enabled -> if (!enabled) onControlChange() }
            d.setLimiterAllChannelsTo(DynamicsProcessing.Limiter(true, true, 0, 1f, 80f, 10f, -1f, 0f))
            dp = d; dpBands = n; dpGains = null; dpInput = null
        }
        val d = dp!!
        val prev = dpGains
        if (prev == null && !fadedIn) {
            // Primera vez en esta sesión: entra gradualmente desde el sonido original (sin golpe de volumen).
            fadedIn = true
            val ch = channelGains(p, g, opt)
            d.setInputGainAllChannelsTo(0f)
            val e = DynamicsProcessing.Eq(true, true, n)
            for (i in 0 until n) e.setBand(i, DynamicsProcessing.EqBand(true, cut[i], 0f))
            d.setPreEqAllChannelsTo(e)
            d.enabled = true
            for (k in 1..FADE_STEPS) {
                val f = k / FADE_STEPS.toFloat()
                for (i in 0 until n) d.setPreEqBandAllChannelsTo(i, DynamicsProcessing.EqBand(true, cut[i], g[i] * f))
                d.setInputGainbyChannel(0, ch.first * f)
                d.setInputGainbyChannel(1, ch.second * f)
                Thread.sleep(FADE_STEP_MS)
            }
            dpInput = ch
        } else if (prev == null) {
            val e = DynamicsProcessing.Eq(true, true, n)
            for (i in 0 until n) e.setBand(i, DynamicsProcessing.EqBand(true, cut[i], g[i]))
            d.setPreEqAllChannelsTo(e)
        } else {
            // Solo las bandas que cambiaron: menos llamadas al sistema mientras se arrastra un fader.
            for (i in 0 until n) if (prev[i] != g[i]) d.setPreEqBandAllChannelsTo(i, DynamicsProcessing.EqBand(true, cut[i], g[i]))
        }
        dpGains = g
        val ch = channelGains(p, g, opt)
        if (ch != dpInput) {
            d.setInputGainbyChannel(0, ch.first)
            d.setInputGainbyChannel(1, ch.second)
            dpInput = ch
        }
        if (!d.enabled) d.enabled = true
        engine = "DynamicsProcessing · $n bandas"
        true
    } catch (t: Throwable) {
        Log.w(TAG, "DynamicsProcessing no disponible en sesión $session: ${t.message}")
        runCatching { dp?.release() }; dp = null; dpBands = -1; dpGains = null; dpInput = null
        false
    }

    // ---------- Equalizer clásico (respaldo) ----------
    private fun applyClassic(p: EqProfile, opt: ApplyOptions): Boolean {
        val ok = try {
            if (eq == null) eq = Equalizer(PRIORITY, session).also { e ->
                e.setControlStatusListener { _, granted -> controlChanged(granted) }
            }
            val e = eq!!
            val range = e.bandLevelRange // milibelios
            val src = Bands.freqs(p.bands)
            val values = (0 until e.numberOfBands).map { b -> Bands.gainAt(src, p.gains, e.getCenterFreq(b.toShort()) / 1000f) }
            val headroom = if (opt.autoGain) -max(0f, values.maxOrNull() ?: 0f) else 0f
            values.forEachIndexed { b, v ->
                val mb = ((v + p.preamp + headroom) * 100).toInt().coerceIn(range[0].toInt(), range[1].toInt())
                e.setBandLevel(b.toShort(), mb.toShort())
            }
            e.enabled = true
            engine = "Ecualizador del sistema · ${e.numberOfBands} bandas"
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Equalizer no disponible en sesión $session: ${t.message}")
            runCatching { eq?.release() }; eq = null
            false
        }
        bass = tune(bass, p.bass > 0, { BassBoost(PRIORITY, session) }) { b ->
            if (b.strengthSupported) b.setStrength((p.bass * 10).coerceIn(0, 1000).toShort())
        }
        loud = tune(loud, p.loudness > 0f, { LoudnessEnhancer(session) }) { l ->
            l.setTargetGain((p.loudness * 100).toInt())
        }
        return ok
    }

    private fun releaseClassic() {
        runCatching { eq?.release() }; eq = null
        runCatching { bass?.release() }; bass = null
        runCatching { loud?.release() }; loud = null
    }

    private fun <T : AudioEffect> tune(cur: T?, wanted: Boolean, create: () -> T, set: (T) -> Unit): T? {
        if (!wanted) { runCatching { cur?.release() }; return null }
        return try {
            val fx = cur ?: create()
            set(fx)
            if (!fx.enabled) fx.enabled = true
            fx
        } catch (t: Throwable) {
            Log.w(TAG, "Efecto no disponible: ${t.message}")
            runCatching { cur?.release() }; null
        }
    }

    private fun controlChanged(granted: Boolean) {
        val wasLost = lostControl
        lostControl = !granted
        if (granted && wasLost) invalidate()
        onControlChange()
    }

    /** true si otro ecualizador (fabricante, reproductor) nos quitó el control o desactivó el efecto. */
    fun needsReclaim(): Boolean {
        if (last?.first == null) return false
        val fx: AudioEffect = dp ?: eq ?: return false
        return runCatching { !fx.hasControl() || !fx.enabled }.getOrDefault(true)
    }

    /**
     * Vuelve a crear los efectos para recuperar el control (el último creado con prioridad máxima gana).
     * Limitado a 6 intentos por minuto para no entrar en una pelea infinita con otra app.
     */
    fun reclaim(p: EqProfile?, opt: ApplyOptions): Boolean {
        val now = System.currentTimeMillis()
        while (reclaims.isNotEmpty() && now - reclaims.first() > 60_000) reclaims.removeFirst()
        if (reclaims.size >= 6) { lostControl = true; return false }
        reclaims.addLast(now)
        release()
        last = null
        apply(p, opt)
        return true
    }

    fun release() {
        runCatching { dp?.release() }; dp = null; dpBands = -1; dpGains = null; dpInput = null
        releaseClassic()
        runCatching { virt?.release() }; virt = null
        lostControl = false
    }

    fun dispose() { release(); last = null }

    companion object {
        private const val TAG = "AuroraEQ"
        /** Prioridad máxima: gana el control frente al EQ del reproductor o del fabricante. */
        private const val PRIORITY = Int.MAX_VALUE
        private const val FADE_STEPS = 10
        private const val FADE_STEP_MS = 30L
    }
}
