package sh.hnet.messages.ui.conversation

import android.content.Context
import android.os.Build
import android.text.SpannableString
import android.text.style.URLSpan
import android.text.util.Linkify
import android.util.LruCache
import android.app.ActivityOptions
import android.view.textclassifier.TextClassification
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextClassifier
import android.view.textclassifier.TextLinks

/** What a recognized piece of text is (SPEC §5.3.3). */
enum class LinkKind { URL, EMAIL, PHONE, ADDRESS, DATE }

/** A recognized piece of a message's text: [start] to [end], and what opening it uses ([value]: the address, number or link). */
data class TextLink(val start: Int, val end: Int, val kind: LinkKind, val value: String)

/**
 * Links, numbers, e-mail and street addresses and dates in a message, offline (SPEC §5.3.3, LOGIKA §5): the system's text classifier (AOSP's runs on the phone, in ExtServices), else Android's `Linkify` patterns, which know no street addresses or dates. Remembered per message, so scrolling doesn't classify again. Classifying blocks: off the main thread.
 */
object Links {
    private val cache = LruCache<String, List<TextLink>>(512)

    fun find(context: Context, key: String, text: String): List<TextLink> {
        if (text.isBlank()) return emptyList()
        // The text in the key: a row id freed by a delete may come back with another message
        val cached = "$key:${text.hashCode()}:${text.length}"
        cache.get(cached)?.let { return it }
        val links = classified(context, text) ?: linkified(text)
        cache.put(cached, links)
        return links
    }

    private fun classified(context: Context, text: String): List<TextLink>? {
        val classifier = context.getSystemService(TextClassificationManager::class.java)?.textClassifier ?: return null
        if (classifier === TextClassifier.NO_OP || text.length > classifier.maxGenerateLinksTextLength) return null
        return try {
            val request = TextLinks.Request.Builder(text)
                .setEntityConfig(TextClassifier.EntityConfig.Builder().setIncludedTypes(TYPES.keys).includeTypesFromTextClassifier(false).build())
                .build()
            classifier.generateLinks(request).links.mapNotNull { link ->
                val type = (0 until link.entityCount).map { link.getEntity(it) }.firstOrNull { it in TYPES } ?: return@mapNotNull null
                val piece = text.substring(link.start, link.end)
                TextLink(link.start, link.end, TYPES.getValue(type), piece)
            }
        } catch (_: Exception) {
            // A classifier that fails (missing, or busy at start): the patterns stand in
            null
        }
    }

    private fun linkified(text: String): List<TextLink> {
        val spannable = SpannableString(text)
        Linkify.addLinks(spannable, Linkify.WEB_URLS or Linkify.EMAIL_ADDRESSES or Linkify.PHONE_NUMBERS)
        return spannable.getSpans(0, spannable.length, URLSpan::class.java).map { span ->
            val start = spannable.getSpanStart(span)
            val end = spannable.getSpanEnd(span)
            val url = span.url
            when {
                url.startsWith("tel:") -> TextLink(start, end, LinkKind.PHONE, url.removePrefix("tel:"))
                url.startsWith("mailto:") -> TextLink(start, end, LinkKind.EMAIL, url.removePrefix("mailto:"))
                else -> TextLink(start, end, LinkKind.URL, url)
            }
        }.sortedBy { it.start }
    }

    private val TYPES = mapOf(
        TextClassifier.TYPE_URL to LinkKind.URL,
        TextClassifier.TYPE_EMAIL to LinkKind.EMAIL,
        TextClassifier.TYPE_PHONE to LinkKind.PHONE,
        TextClassifier.TYPE_ADDRESS to LinkKind.ADDRESS,
        TextClassifier.TYPE_DATE to LinkKind.DATE,
        TextClassifier.TYPE_DATE_TIME to LinkKind.DATE,
    )

    /**
     * A date's action, as the classifier offers it for that piece of the text (typically the calendar app at that day): the date itself isn't public in a text link, so the classifier's own action is taken. False when it offers none.
     */
    fun openDate(context: Context, text: String, link: TextLink): Boolean {
        val classifier = context.getSystemService(TextClassificationManager::class.java)?.textClassifier ?: return false
        return try {
            val action = classifier.classifyText(TextClassification.Request.Builder(text, link.start, link.end).build()).actions.firstOrNull() ?: return false
            // The app is on screen and the user tapped: the classifier's intent may open its activity (Android 16 asks the sender to say so; before, the platform's default)
            val options = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA) {
                ActivityOptions.makeBasic().setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS).toBundle()
            } else {
                null
            }
            action.actionIntent.send(context, 0, null, null, null, null, options)
            true
        } catch (_: Exception) {
            false
        }
    }
}
