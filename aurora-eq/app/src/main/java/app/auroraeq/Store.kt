package app.auroraeq

import android.content.Context
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

object Store {
    private var sp: SharedPreferences? = null
    private val _state = MutableStateFlow(AppState())
    val state: StateFlow<AppState> = _state
    private val main = Handler(Looper.getMainLooper())
    private val saver = Runnable { persistNow() }

    @Synchronized
    fun init(ctx: Context) {
        if (sp != null) return
        sp = ctx.applicationContext.getSharedPreferences("aurora", Context.MODE_PRIVATE)
        _state.value = runCatching { sp!!.getString("state", null)?.let { decode(JSONObject(it)) } }.getOrNull()?.sanitized()
            ?: AppState()
    }

    /** Actualiza el estado; el guardado en disco se agrupa (evita escribir en cada movimiento de un fader). */
    @Synchronized
    fun update(f: (AppState) -> AppState) {
        val n = f(_state.value)
        if (n == _state.value) return
        _state.value = n
        main.removeCallbacks(saver)
        main.postDelayed(saver, 400)
    }

    @Synchronized
    fun persistNow() {
        main.removeCallbacks(saver)
        sp?.edit()?.putString("state", encode(_state.value).toString())?.apply()
    }

    fun factoryReset() {
        update { AppState() }
        persistNow()
    }

    // ---- exportar / importar perfiles ----
    fun exportProfiles(list: List<EqProfile>): String =
        JSONObject().put("auroraEq", 1).put("profiles", JSONArray().also { a -> list.forEach { a.put(encodeProfile(it)) } }).toString(2)

    /** Devuelve cuántos perfiles se importaron. Los ids se regeneran para no pisar los existentes. */
    fun importProfiles(text: String): Int {
        val a = JSONObject(text.trim()).getJSONArray("profiles")
        val now = System.currentTimeMillis()
        val list = (0 until a.length()).map { i ->
            decodeProfile(a.getJSONObject(i)).copy(id = "i${now}_$i").sanitized()
        }
        if (list.isEmpty()) return 0
        update { s -> s.copy(profiles = s.profiles + list) }
        return list.size
    }

    // ---- JSON ----
    private fun encodeProfile(p: EqProfile): JSONObject = JSONObject().apply {
        put("id", p.id); put("name", p.name); put("bands", p.bands)
        put("gains", JSONArray(p.gains.map { it.toDouble() }))
        put("preamp", p.preamp.toDouble()); put("bass", p.bass)
        put("spatial", p.spatial); put("loudness", p.loudness.toDouble()); put("balance", p.balance)
        p.base?.let { put("base", encodeProfile(it.copy(base = null))) }
    }

    private fun decodeProfile(p: JSONObject): EqProfile {
        val g = p.getJSONArray("gains")
        return EqProfile(
            p.getString("id"), p.optString("name", "Perfil"), p.optInt("bands", g.length()),
            (0 until g.length()).map { g.getDouble(it).toFloat() },
            p.optDouble("preamp", 0.0).toFloat(), p.optInt("bass"), p.optInt("spatial"),
            p.optDouble("loudness", 0.0).toFloat(), p.optInt("balance"),
            p.optJSONObject("base")?.let { runCatching { decodeProfile(it) }.getOrNull() }
        )
    }

    private fun encode(s: AppState) = JSONObject().apply {
        put("enabled", s.enabled); put("defaultId", s.defaultId); put("editingId", s.editingId)
        put("v", 2); put("rangeDb", s.rangeDb); put("useSession0", s.useSession0); put("autoGain", s.autoGain)
        put("profiles", JSONArray().also { a -> s.profiles.forEach { a.put(encodeProfile(it)) } })
        put("appMap", JSONObject(s.appMap as Map<*, *>))
        put("deviceMap", JSONObject(s.deviceMap as Map<*, *>))
        put("knownDevices", JSONObject(s.knownDevices as Map<*, *>))
        put("seenApps", JSONArray(s.seenApps))
    }

    private fun strMap(o: JSONObject?): Map<String, String> =
        o?.keys()?.asSequence()?.associateWith { o.getString(it) } ?: emptyMap()

    private fun decode(o: JSONObject): AppState {
        val profiles = o.optJSONArray("profiles")?.let { a ->
            (0 until a.length()).mapNotNull { i -> runCatching { decodeProfile(a.getJSONObject(i)) }.getOrNull() }
        }.orEmpty().ifEmpty { Presets.defaults() }
        val seen = o.optJSONArray("seenApps")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
        return AppState(
            enabled = o.optBoolean("enabled", true),
            defaultId = o.optString("defaultId", "flat"),
            editingId = o.optString("editingId", "flat"),
            profiles = profiles,
            appMap = strMap(o.optJSONObject("appMap")),
            deviceMap = strMap(o.optJSONObject("deviceMap")),
            knownDevices = strMap(o.optJSONObject("knownDevices")),
            seenApps = seen,
            rangeDb = o.optInt("rangeDb", 18),
            useSession0 = o.optBoolean("useSession0", false),
            // v2: la compensación pasa a estar activa por defecto (evita el salto de volumen al activar)
            autoGain = if (o.optInt("v", 1) < 2) true else o.optBoolean("autoGain", true)
        )
    }
}

data class ActiveSession(val session: Int, val pkg: String, val engine: String, val warning: String? = null)
data class OutputInfo(val key: String, val name: String, val kind: String)

/** Estado en vivo publicado por el servicio para la interfaz. */
object Runtime {
    val sessions = MutableStateFlow<List<ActiveSession>>(emptyList())
    val output = MutableStateFlow(OutputInfo("speaker", "Altavoz del teléfono", "speaker"))
    val running = MutableStateFlow(false)
    val globalEngine = MutableStateFlow<String?>(null)
    /** Comparación A/B: mientras está activo, el audio suena sin procesar. */
    val compare = MutableStateFlow(false)
}
