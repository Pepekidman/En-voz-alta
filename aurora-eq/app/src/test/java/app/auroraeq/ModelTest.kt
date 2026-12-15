package app.auroraeq

import org.junit.Assert.*
import org.junit.Test

class ModelTest {
    @Test fun resampleKeepsShapeAndSize() {
        val g = List(10) { it.toFloat() }
        val r = Bands.resample(g, 10, 31)
        assertEquals(31, r.size)
        assertEquals(0f, r.first(), 0.01f)
        assertEquals(9f, r.last(), 0.01f)
        val back = Bands.resample(r, 31, 10)
        g.indices.forEach { assertEquals(g[it], back[it], 0.3f) }
    }

    @Test fun profilePriorityAppThenDeviceThenDefault() {
        val s = AppState(defaultId = "rock", appMap = mapOf("spotify" to "jazz", "yt" to BYPASS), deviceMap = mapOf("bt:jbl" to "bass"))
        assertEquals("jazz", s.profileFor("spotify", "bt:jbl")?.id)
        assertNull(s.profileFor("yt", "bt:jbl"))
        assertEquals("bass", s.profileFor("other", "bt:jbl")?.id)
        assertEquals("rock", s.profileFor("other", "speaker")?.id)
    }

    @Test fun sanitizeFixesCorruptData() {
        val bad = EqProfile("x", "x", 31, List(7) { 99f }, preamp = 50f, bass = 500, balance = -400)
        val s = AppState(profiles = listOf(bad), defaultId = "nope", editingId = "nope", appMap = mapOf("a" to "gone")).sanitized()
        val p = s.profiles.single()
        assertEquals(31, p.gains.size)
        assertEquals(12f, p.preamp)
        assertEquals(100, p.bass)
        assertEquals(-100, p.balance)
        assertEquals("x", s.defaultId)
        assertTrue(s.appMap.isEmpty())
    }

    @Test fun restoreFromFactoryAndBase() {
        val rock = Presets.factory("rock")!!
        val edited = rock.withGain(0, -10f).withBands(31)
        val restored = edited.loadSound(rock)
        assertTrue(restored.sameSound(rock))
        val custom = edited.copy(id = "u1", base = rock)
        assertTrue(custom.loadSound(custom.base!!).sameSound(rock))
    }

    @Test fun bassShelfWeights() {
        assertEquals(1f, Bands.bassWeight(30f))
        assertEquals(0f, Bands.bassWeight(1000f))
        val mid = Bands.bassWeight(120f)
        assertTrue(mid in 0.01f..0.99f)
    }

    @Test fun selectingProfileChangesWhatIsHeard() {
        // sin asignaciones: cambia el predeterminado
        var s = AppState(defaultId = "flat").select("rock", "spotify", "speaker")
        assertEquals("rock", s.profileFor("spotify", "speaker")?.id)
        assertEquals("rock", s.editingId)
        // con perfil propio de la app: cambia el de la app, no el predeterminado
        s = AppState(defaultId = "flat", appMap = mapOf("spotify" to "jazz")).select("rock", "spotify", "speaker")
        assertEquals("rock", s.profileFor("spotify", "speaker")?.id)
        assertEquals("flat", s.defaultId)
        // con perfil del altavoz Bluetooth: cambia el del dispositivo
        s = AppState(deviceMap = mapOf("bt:jbl" to "bass")).select("pop", "spotify", "bt:jbl")
        assertEquals("pop", s.deviceMap["bt:jbl"])
    }
}
