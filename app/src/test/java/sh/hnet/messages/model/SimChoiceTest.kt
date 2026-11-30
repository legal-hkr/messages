package sh.hnet.messages.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SimChoiceTest {
    private val orange = Sim(1, 1, "Orange")
    private val play = Sim(2, 2, "Play")
    private val both = listOf(orange, play)

    @Test
    fun oneSimIsNoChoice() {
        assertEquals(SimPick.Only(1), SimChoice.pick(listOf(orange), RememberedSim(2, 2, "Play"), 2, null, 2))
        assertEquals(SimPick.Only(5), SimChoice.pick(emptyList(), null, null, null, 5))
    }

    @Test
    fun theRememberedSimWinsThenTheLastReceivedThenTheDefaults() {
        assertEquals(SimPick.Use(play, true), SimChoice.pick(both, RememberedSim(2, 2, "Play"), 1, RememberedSim(1, 1, "Orange"), 1))
        assertEquals(SimPick.Use(orange, false), SimChoice.pick(both, null, 1, RememberedSim(2, 2, "Play"), 2))
        assertEquals(SimPick.Use(play, false), SimChoice.pick(both, null, null, RememberedSim(2, 2, "Play"), 1))
        assertEquals(SimPick.Use(orange, false), SimChoice.pick(both, null, null, null, 1))
        assertEquals(SimPick.Ask, SimChoice.pick(both, null, null, null, -1))
    }

    @Test
    fun aSimPutBackWithAnotherIdIsFoundBySlotAndName() {
        assertEquals(play, SimChoice.resolve(RememberedSim(9, 2, "Play"), both))
        assertNull(SimChoice.resolve(RememberedSim(9, 2, "Heyah"), both))
    }

    @Test
    fun aGoneSimIsToldByName() {
        assertEquals("Heyah", SimChoice.gone(RememberedSim(9, 3, "Heyah"), both))
        assertNull(SimChoice.gone(RememberedSim(2, 2, "Play"), both))
        assertNull(SimChoice.gone(RememberedSim(2, 2, "Play"), emptyList()))
    }

    @Test
    fun slotOrderWithEsimsLast() {
        val esim = Sim(3, 0, "eSIM")
        assertEquals(listOf(orange, play, esim), SimChoice.ordered(listOf(esim, play, orange)))
    }
}
