package sh.hnet.messages

import android.app.Application
import android.content.res.Configuration
import android.content.res.Resources
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import sh.hnet.messages.contacts.People
import sh.hnet.messages.model.PhoneNumbers
import sh.hnet.messages.notify.MessageNotifications
import sh.hnet.messages.provider.MessageStore

class MessagesApplication : Application() {
    /** Work that outlives a screen; lives as long as the process. */
    val appScope = CoroutineScope(SupervisorJob())

    val preferences: Preferences by lazy { Preferences(this) }

    val store: MessageStore by lazy { MessageStore(this) }

    val people: People by lazy { People(this) }

    /** The conversation on screen right now (resumed), whose new messages need no notification (SPEC §5.12); null when none is. */
    val visibleThread = MutableStateFlow<Long?>(null)

    override fun onCreate() {
        PhoneNumbers.homeRegion = systemRegion()
        super.onCreate()
        MessageNotifications.createChannels(this)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // The phone's region setting may have changed
        PhoneNumbers.homeRegion = systemRegion()
    }

    /** The region of the phone's first language (not the app's own language, which may have none). */
    private fun systemRegion(): String? = Resources.getSystem().configuration.locales[0]?.country?.takeIf { it.length == 2 }
}
