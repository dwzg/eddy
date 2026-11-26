package app.eddy.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class KnownSetupTest {
    private val base = KnownSetup(mapOf(1 to 0, 2 to 111, 3 to 246, 4 to 365), buttons = "121", racing = false, at = 1)

    @Test
    fun noChangesWhenTheSame() {
        assertEquals(emptyList(), KnownSetup.diff(base, base.copy(at = 2)))
        assertTrue(base.sameAs(base.copy(at = 99)))
    }

    @Test
    fun listsEachKindOfChange() {
        val now = base.copy(gears = base.gears + (3 to 250) + (1 to 4), buttons = "212", racing = true)
        assertEquals(
            listOf(
                SetupChange.GearOne(0, 4),
                SetupChange.Gear(3, 246, 250),
                SetupChange.Buttons("121", "212"),
                SetupChange.Mode(wasRacing = false, nowRacing = true),
            ),
            KnownSetup.diff(base, now),
        )
        assertFalse(SetupChange.GearOne(0, 4).restorable)
        assertTrue(SetupChange.Gear(3, 246, 250).restorable)
    }

    @Test
    fun speedCountChangeReplacesPerGearDiffs() {
        val now = base.copy(gears = mapOf(1 to 0, 2 to 120, 3 to 260))
        assertEquals(listOf(SetupChange.Speeds(4, 3)), KnownSetup.diff(base, now))
    }

    @Test
    fun unknownValuesAreNotChanges() {
        val now = base.copy(buttons = null, racing = null, gears = emptyMap())
        assertEquals(emptyList(), KnownSetup.diff(base, now))
    }

    @Test
    fun jsonRoundTrip() {
        assertEquals(base, KnownSetup.fromJson(base.toJson()))
        assertEquals(null, KnownSetup.fromJson("{"))
    }
}
