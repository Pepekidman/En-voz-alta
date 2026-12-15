package app.auroraeq

import android.media.audiofx.AudioEffect
import android.media.audiofx.BassBoost
import android.media.audiofx.DynamicsProcessing
import android.media.audiofx.Equalizer
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Virtualizer
import android.os.Build
import android.util.Log
import kotlin.math.sqrt

/**
 * Cadena de efectos sobre UNA sesión de audio (una app / un reproductor).
 *  - Motor principal: DynamicsProcessing (API 28+): EQ de 10 o 31 bandas libres, preamp y limitador.
 *  - Respaldo: Equalizer clásico del dispositivo (bandas fijas del fabricante).
 *  - Extras: BassBoost, Virtualizer, LoudnessEnhancer.
 */
class EffectChain(private val session: Int) {
    private var dp: DynamicsProcessing? = null
    private var dpBands = -1
    private var eq: Equalizer? = null
    private var bass: BassBoost? = null
    private var virt: Virtualizer? = null
    private var loud: LoudnessEnhancer? = null

    var engine: String = "—"
        private set

    /** Aplica un perfil (o desactiva todo si es null). Devuelve true si algo quedó activo. */
    fun apply(p: EqProfile?): Boolean {
        if (p == null) { release(); engine = "Sin ecualizar"; return false }
        var ok = false
        if (Build.VERSION.SDK_INT >= 28) ok = applyDynamics(p)
        if (!ok) ok = applyClassic(p)
        applyExtras(p)
        if (!ok) engine = "No compatible"
        return ok
    }

    // ---------- DynamicsProcessing ----------
    private fun applyDynamics(p: EqProfile): Boolean = try {
        val n = p.gains.size
        if (dp == null || dpBands != n) {
            dp?.release(); dp = null
            val cfg = DynamicsProcessing.Config.Builder(
                DynamicsProcessing.VARIANT_FAVOR_FREQUENCY_RESOLUTION,
                2, true, n, false, 0, false, 0, true
            ).build()
            dp = DynamicsProcessing(0, session, cfg).also { it.enabled = true }
            dpBands = n
            dp!!.setLimiterAllChannelsTo(
                DynamicsProcessing.Limiter(true, true, 0, 1f, 80f, 10f, -1.5f, 0f)
            )
        }
        val d = dp!!
        val freqs = Bands.freqs(p.bands)
        for (ch in 0 until 2) {
            val eqCfg = DynamicsProcessing.Eq(true, true, n)
            for (i in 0 until n) {
                // El cutoff de cada banda es su borde superior: media geométrica con la siguiente.
                val cutoff = if (i < n - 1) sqrt(freqs[i] * freqs[i + 1]) else 22000f
                eqCfg.setBand(i, DynamicsProcessing.EqBand(true, cutoff, p.gains[i]))
            }
            d.setPreEqByChannelIndex(ch, eqCfg)
        }
        d.setInputGainAllChannelsTo(p.preamp)
        d.enabled = true
        engine = "DynamicsProcessing · ${n} bandas"
        eq?.release(); eq = null
        true
    } catch (t: Throwable) {
        Log.w("AuroraEQ", "DynamicsProcessing no disponible en sesión $session: ${t.message}")
        dp?.release(); dp = null; dpBands = -1
        false
    }

    // ---------- Equalizer clásico (respaldo) ----------
    private fun applyClassic(p: EqProfile): Boolean = try {
        if (eq == null) eq = Equalizer(0, session)
        val e = eq!!
        val range = e.bandLevelRange // milibelios
        val src = Bands.freqs(p.bands)
        for (b in 0 until e.numberOfBands) {
            val centerHz = e.getCenterFreq(b.toShort()) / 1000f
            val g = Bands.gainAt(src, p.gains, centerHz) + p.preamp
            val mb = (g * 100).toInt().coerceIn(range[0].toInt(), range[1].toInt())
            e.setBandLevel(b.toShort(), mb.toShort())
        }
        e.enabled = true
        engine = "Ecualizador del sistema · ${e.numberOfBands} bandas"
        true
    } catch (t: Throwable) {
        Log.w("AuroraEQ", "Equalizer no disponible en sesión $session: ${t.message}")
        eq?.release(); eq = null
        false
    }

    // ---------- Graves, espacial, loudness ----------
    private fun applyExtras(p: EqProfile) {
        bass = tune(bass, p.bass > 0, { BassBoost(0, session) }) { b ->
            if (b.strengthSupported) b.setStrength((p.bass * 10).coerceIn(0, 1000).toShort())
        }
        virt = tune(virt, p.spatial > 0, { Virtualizer(0, session) }) { v ->
            if (v.strengthSupported) v.setStrength((p.spatial * 10).coerceIn(0, 1000).toShort())
        }
        loud = tune(loud, p.loudness > 0f, { LoudnessEnhancer(session) }) { l ->
            l.setTargetGain((p.loudness * 100).toInt())
        }
    }

    private fun <T : AudioEffect> tune(cur: T?, wanted: Boolean, create: () -> T, set: (T) -> Unit): T? {
        if (!wanted) { cur?.release(); return null }
        return try {
            val fx = cur ?: create()
            set(fx)
            fx.enabled = true
            fx
        } catch (t: Throwable) {
            Log.w("AuroraEQ", "Efecto no disponible: ${t.message}")
            cur?.release(); null
        }
    }

    fun release() {
        runCatching { dp?.release() }; dp = null; dpBands = -1
        runCatching { eq?.release() }; eq = null
        runCatching { bass?.release() }; bass = null
        runCatching { virt?.release() }; virt = null
        runCatching { loud?.release() }; loud = null
    }
}
