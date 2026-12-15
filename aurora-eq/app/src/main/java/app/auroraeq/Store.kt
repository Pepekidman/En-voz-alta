package app.auroraeq

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

object Store {
    private var sp: SharedPreferences? = null
    private val _state = MutableStateFlow(AppState())
    val state: StateFlow<AppState> = _state

    fun init(ctx: Context) {
        if (sp != null) return
        sp = ctx.applicationContext.getSharedPreferences("aurora", Context.MODE_PRIVATE)
        _state.value = runCatching { sp!!.getString("state", null)?.let { decode(JSONObject(it)) } }.getOrNull() ?: AppState()
    }

    @Synchronized
    fun update(f: (AppState) -> AppState) {
        val n = f(_state.value)
        _state.value = n
        sp?.edit()?.putString("state", encode(n).toString())?.apply()
    }

    // ---- JSON ----
    private fun encode(s: AppState) = JSONObject().apply {
        put("enabled", s.enabled); put("defaultId", s.defaultId); put("editingId", s.editingId)
        put("rangeDb", s.rangeDb); put("useSession0", s.useSession0)
        put("profiles", JSONArray().also { a ->
            s.profiles.forEach { p ->
                a.put(JSONObject().apply {
                    put("id", p.id); put("name", p.name); put("bands", p.bands)
                    put("gains", JSONArray(p.gains.map { it.toDouble() }))
                    put("preamp", p.preamp.toDouble()); put("bass", p.bass)
                    put("spatial", p.spatial); put("loudness", p.loudness.toDouble())
                })
            }
        })
        put("appMap", JSONObject(s.appMap as Map<*, *>))
        put("deviceMap", JSONObject(s.deviceMap as Map<*, *>))
        put("knownDevices", JSONObject(s.knownDevices as Map<*, *>))
        put("seenApps", JSONArray(s.seenApps))
    }

    private fun strMap(o: JSONObject?): Map<String, String> =
        o?.keys()?.asSequence()?.associateWith { o.getString(it) } ?: emptyMap()

    private fun decode(o: JSONObject): AppState {
        val profiles = o.getJSONArray("profiles").let { a ->
            (0 until a.length()).map { i ->
                val p = a.getJSONObject(i)
                val g = p.getJSONArray("gains")
                EqProfile(
                    p.getString("id"), p.getString("name"), p.getInt("bands"),
                    (0 until g.length()).map { g.getDouble(it).toFloat() },
                    p.optDouble("preamp", 0.0).toFloat(), p.optInt("bass"), p.optInt("spatial"),
                    p.optDouble("loudness", 0.0).toFloat()
                )
            }
        }.ifEmpty { Presets.defaults() }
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
            useSession0 = o.optBoolean("useSession0", false)
        )
    }
}

data class ActiveSession(val session: Int, val pkg: String, val engine: String)
data class OutputInfo(val key: String, val name: String, val kind: String)

/** Estado en vivo publicado por el servicio para la interfaz. */
object Runtime {
    val sessions = MutableStateFlow<List<ActiveSession>>(emptyList())
    val output = MutableStateFlow(OutputInfo("speaker", "Altavoz del teléfono", "speaker"))
    val running = MutableStateFlow(false)
    val globalEngine = MutableStateFlow<String?>(null)
}
