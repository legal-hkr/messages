package sh.hnet.messages.phone

/** The state of the phone's SIM card as sending cares about it. */
enum class SimCard { READY, ABSENT, LOCKED, OTHER }

/**
 * What the phone can send through right now, from public signals only (Dialer's, kept in step).
 *
 * @param inService The cellular network gives service
 * @param wifiCalling The carrier offers Wi-Fi calling and its tunnel over Wi-Fi is registered: its IMS carries SMS too
 */
data class PhoneSignals(val airplaneMode: Boolean, val sim: SimCard, val inService: Boolean, val wifiCalling: Boolean)

/** A problem card over the conversation list (SPEC §5.18). */
enum class PhoneProblem { NO_SIM, SIM_LOCKED, AIRPLANE, NO_SERVICE }

object PhoneProblems {
    /**
     * The SIM state of a phone with [slots] (two SIMs, one off, is no card): ready when any SIM is, else locked when any is,
     * else absent when every slot is empty (none at all counts as absent), else in between (a SIM being read, a network-locked one).
     */
    fun simOf(slots: List<SimCard>): SimCard = when {
        SimCard.READY in slots -> SimCard.READY
        SimCard.LOCKED in slots -> SimCard.LOCKED
        slots.all { it == SimCard.ABSENT } -> SimCard.ABSENT
        else -> SimCard.OTHER
    }

    /**
     * The one card to show, in this order: no SIM, SIM locked, airplane mode, no service. None while messages can go, over Wi-Fi alone too (the carrier's IMS).
     */
    fun of(signals: PhoneSignals): PhoneProblem? = when {
        signals.sim == SimCard.ABSENT -> PhoneProblem.NO_SIM
        signals.sim == SimCard.LOCKED -> PhoneProblem.SIM_LOCKED
        signals.wifiCalling -> null
        signals.airplaneMode -> PhoneProblem.AIRPLANE
        !signals.inService -> PhoneProblem.NO_SERVICE
        else -> null
    }
}
