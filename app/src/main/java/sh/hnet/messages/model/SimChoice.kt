package sh.hnet.messages.model

/**
 * A SIM as the app shows it: its subscription id, its [slot] (1-based; 0 for an eSIM without one), the [name] the user gave it in the system (else the carrier's), and its own [number] when the system knows it (the SIM menu's second line, SPEC-sim-and-composer §4).
 */
data class Sim(val subId: Int, val slot: Int, val name: String, val number: String? = null)

/**
 * The SIM remembered for a conversation, or Settings' default: its subscription id, plus its [slot] and [name] to find it again where the id no longer matches (a SIM taken out and put back gets a new one; a backup restored on another phone).
 */
data class RememberedSim(val subId: Int, val slot: Int, val name: String)

/** Which SIM a message goes out with (SPEC §5.4.5, LOGIKA §15). */
sealed interface SimPick {
    /** No choice to make: one SIM, or none ([subId] then the system's default for SMS, which may be invalid). */
    data class Only(val subId: Int) : SimPick

    /** This SIM; [remembered] when it is the conversation's own choice. */
    data class Use(val sim: Sim, val remembered: Boolean) : SimPick

    /** Nothing tells: the menu opens on Send (once; the choice is then remembered). */
    data object Ask : SimPick
}

/** The choice of a SIM for a conversation (SPEC §5.4.5); pure, tested on the JVM (the emulator and the owner's phone have one SIM). */
object SimChoice {
    /**
     * Two SIMs or more: the conversation's remembered one (while it is in the phone), else the SIM its newest received message came on, else Settings' default, else the system's default for SMS, else asking. One SIM or none: no choice.
     */
    fun pick(sims: List<Sim>, remembered: RememberedSim?, lastReceived: Int?, settingsDefault: RememberedSim?, systemDefault: Int?): SimPick {
        if (sims.size < 2) return SimPick.Only(sims.singleOrNull()?.subId ?: systemDefault ?: -1)
        resolve(remembered, sims)?.let { return SimPick.Use(it, remembered = true) }
        sims.firstOrNull { it.subId == lastReceived }?.let { return SimPick.Use(it, remembered = false) }
        resolve(settingsDefault, sims)?.let { return SimPick.Use(it, remembered = false) }
        sims.firstOrNull { it.subId == systemDefault }?.let { return SimPick.Use(it, remembered = false) }
        return SimPick.Ask
    }

    /** The SIM [remembered] means: by its id, else the one in the same slot with the same name. */
    fun resolve(remembered: RememberedSim?, sims: List<Sim>): Sim? {
        remembered ?: return null
        return sims.firstOrNull { it.subId == remembered.subId }
            ?: sims.firstOrNull { remembered.slot > 0 && it.slot == remembered.slot && it.name == remembered.name }
    }

    /**
     * The conversation's remembered SIM is gone (taken out, turned off) while another one is in the phone: its name, for the card "(Play) is gone" (SPEC §5.18); null otherwise.
     */
    fun gone(remembered: RememberedSim?, sims: List<Sim>): String? =
        remembered?.takeIf { sims.isNotEmpty() && resolve(it, sims) == null }?.name

    /** The SIMs in slot order (SPEC §5.4.5), eSIMs without a slot last. */
    fun ordered(sims: List<Sim>): List<Sim> = sims.sortedWith(compareBy({ it.slot == 0 }, { it.slot }))

    fun remember(sim: Sim): RememberedSim = RememberedSim(sim.subId, sim.slot, sim.name)
}
