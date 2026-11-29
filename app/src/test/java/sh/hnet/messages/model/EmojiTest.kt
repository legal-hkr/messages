package sh.hnet.messages.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmojiTest {
    @Test
    fun oneToThreeEmoji() {
        assertTrue(Emoji.onlyEmoji("👍"))
        assertTrue(Emoji.onlyEmoji("❤️"))
        assertTrue(Emoji.onlyEmoji("😂😂😂"))
        assertTrue(Emoji.onlyEmoji("🇵🇱"))
        assertTrue(Emoji.onlyEmoji("👨‍👩‍👧"))
        assertTrue(Emoji.onlyEmoji(" 👍 🎉 "))
    }

    @Test
    fun anythingElseIsText() {
        assertFalse(Emoji.onlyEmoji("😂😂😂😂"))
        assertFalse(Emoji.onlyEmoji("ok 👍"))
        assertFalse(Emoji.onlyEmoji("123"))
        assertFalse(Emoji.onlyEmoji(""))
        assertFalse(Emoji.onlyEmoji("ą"))
    }
}
