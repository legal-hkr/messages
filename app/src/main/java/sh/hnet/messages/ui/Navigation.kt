package sh.hnet.messages.ui

import sh.hnet.messages.share.Shared
import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** One back stack: the conversation list at the root, a new conversation, conversations, their details and Settings over it. */
@Serializable
sealed interface Screen : NavKey {
    @Serializable data object Home : Screen
    @Serializable data object NewConversation : Screen

    /** "Send to" (SPEC §5.16): the conversation for [shared], shared into the app or forwarded. */
    @Serializable data class ShareTo(val shared: Shared) : Screen

    /** A new conversation for [shared]: its people chosen, the content goes into its composer. */
    @Serializable data class NewConversationToShare(val shared: Shared) : Screen

    /** The archived conversations (SPEC §5.10). */
    @Serializable data object Archive : Screen

    /** Scheduled messages (SPEC §5.13). */
    @Serializable data object Scheduled : Screen

    /** The Blocked folder (SPEC §5.11). */
    @Serializable data object Blocked : Screen
    /** A conversation; [delivery]: the token of a link's text or shared content waiting for it (`MessagesApplication.pendingBodies`, `pendingShares`); [at]: the message to open it at (a search result), which pulses once; [session] tells a second opening at the same message from the first (review: the same key kept its old state and didn't jump). */
    @Serializable data class Conversation(val threadId: Long, val at: String? = null, val session: Long = 0, val details: Boolean = false, val delivery: Long = 0) : Screen

    /** A conversation's Media and files (SPEC §5.6). */
    @Serializable data class Media(val threadId: Long) : Screen

    /** Search in one conversation (SPEC §5.9: from its menu). */
    @Serializable data class Search(val threadId: Long) : Screen
    @Serializable data class Details(val threadId: Long) : Screen
    @Serializable data object Settings : Screen
    @Serializable data object SettingsSending : Screen
    @Serializable data object SettingsMms : Screen
    @Serializable data object SettingsAppearance : Screen
    @Serializable data object SettingsNotifications : Screen
    @Serializable data object SettingsBlocking : Screen
    @Serializable data object SettingsBlockedNumbers : Screen
    @Serializable data object SettingsBlockingPrefixes : Screen
    @Serializable data object SettingsBlockingWords : Screen
    @Serializable data object SettingsAbout : Screen
    @Serializable data object SettingsLicenses : Screen
    @Serializable data object SettingsLanguage : Screen
    @Serializable data object SettingsBackup : Screen
    @Serializable data object SettingsReset : Screen
    @Serializable data object SettingsWhatsNew : Screen
    @Serializable data object SettingsLicense : Screen
}

/**
 * A conversation an intent asked for (a notification, `sms:` links, Dialer's and Contacts' Message), by its thread or its addresses (the thread is found or made off the main thread), with a link's text ([body]) for the composer, never sent by itself. [id] tells requests apart, also across a recreated activity or process (the time it came, in nanoseconds since boot).
 */
data class OpenRequest(val id: Long, val threadId: Long? = null, val addresses: List<String> = emptyList(), val body: String? = null, val share: Shared? = null, val page: String? = null, val forward: Shared? = null)
