package sh.hnet.messages.sms

import android.telephony.SubscriptionManager
import kotlinx.coroutines.flow.first
import sh.hnet.messages.MessagesApplication
import sh.hnet.messages.data.ConversationSim
import sh.hnet.messages.data.Conversations
import sh.hnet.messages.model.RememberedSim
import sh.hnet.messages.model.Sim
import sh.hnet.messages.model.SimChoice
import sh.hnet.messages.model.SimPick
import sh.hnet.messages.phone.Sims

/**
 * The SIM a conversation sends with (SPEC §5.4.5): [SimChoice] over the phone's SIMs, the conversation's remembered one (the app's database, by its addresses), the SIM its newest received message came on, Settings' default and the system's. Blocking: off the main thread.
 */
class SimPicker(private val app: MessagesApplication) {
    suspend fun pick(addresses: Collection<String>, threadId: Long?): SimPick {
        val remembered = remembered(addresses)
        val last = threadId?.takeIf { it > 0 }?.let { runCatching { app.store.lastReceivedSubId(it) }.getOrNull() }
        return SimChoice.pick(Sims.active(app), remembered, last, app.preferences.sending.first().defaultSim, Sims.systemDefault())
    }

    /** The subscription to send with when nobody can be asked (a reply from a notification, to a declined call): asking falls back to the system's default, else the first SIM. */
    suspend fun subIdWithoutAsking(addresses: Collection<String>, threadId: Long?, emergency: Boolean = false): Int = when (val pick = pick(addresses, threadId)) {
        is SimPick.Only -> pick.subId
        is SimPick.Use -> pick.sim.subId
        SimPick.Ask -> fallback(emergency)
    }

    /**
     * Nobody to ask (SPEC-sim-and-composer §5, §9): an emergency number goes with the system's default SIM for calls, anything else with its default for SMS – each only while that SIM is active (a default may still point at one switched off) – else the first SIM.
     */
    private fun fallback(emergency: Boolean): Int {
        val sims = Sims.active(app)
        val preferred = if (emergency) SubscriptionManager.getDefaultVoiceSubscriptionId() else SubscriptionManager.getDefaultSmsSubscriptionId()
        return sims.firstOrNull { it.subId == preferred }?.subId ?: Sims.systemDefault()?.takeIf { id -> sims.any { it.subId == id } } ?: sims.firstOrNull()?.subId ?: -1
    }

    suspend fun remembered(addresses: Collection<String>): RememberedSim? =
        runCatching { app.database.sims().get(Conversations.key(addresses)) }.getOrNull()?.let { RememberedSim(it.subId, it.slot, it.name) }

    /** The user's choice for the conversation, kept (SPEC §5.4.5). */
    suspend fun remember(addresses: Collection<String>, sim: Sim) {
        app.database.sims().put(ConversationSim(Conversations.key(addresses), sim.subId, sim.slot, sim.name))
    }
}
