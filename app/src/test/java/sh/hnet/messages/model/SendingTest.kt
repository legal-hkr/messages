package sh.hnet.messages.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SendingTest {
    /** A stand-in for the platform's count: GSM 160/153 per part, Unicode 70/67 as soon as a character is outside ASCII. */
    private fun length(text: String): SmsLength {
        val unicode = text.any { it.code > 127 }
        val single = if (unicode) 70 else 160
        val multi = if (unicode) 67 else 153
        val units = text.length
        val parts = if (units <= single) 1 else (units + multi - 1) / multi
        val capacity = if (parts == 1) single else parts * multi
        return SmsLength(parts, units, capacity - units, unicode)
    }

    @Test
    fun theCounterShowsNearTheEndOfOnePartAndAlwaysWithSeveral() {
        assertNull(SmsCounting.counter("a".repeat(127), length("a".repeat(127)), withoutPolish = false))
        assertEquals(Counter(1, 128, 160, 128, 160, false), SmsCounting.counter("a".repeat(128), length("a".repeat(128)), withoutPolish = false))
        assertEquals(Counter(2, 161, 306, 8, 153, false), SmsCounting.counter("a".repeat(161), length("a".repeat(161)), withoutPolish = false))
        assertEquals(0.8f, SmsCounting.counter("a".repeat(128), length("a".repeat(128)), withoutPolish = false)!!.fraction)
        assertNull(SmsCounting.counter("", length(""), withoutPolish = false))
    }

    @Test
    fun theCounterSaysWhenPolishLettersGoAsPlainOnes() {
        val text = "zażółć " + "a".repeat(150)
        assertEquals(true, SmsCounting.counter(text, length(PolishLetters.plain(text)), withoutPolish = true)?.withoutPolish)
        assertEquals(false, SmsCounting.counter("a".repeat(150), length("a".repeat(150)), withoutPolish = true)?.withoutPolish)
    }



    @Test
    fun emergencyNumbersKeepTheirPolishLetters() {
        assertEquals("zazolc", SmsCounting.outgoing("zażółć", withoutPolish = true, emergency = false))
        assertEquals("zażółć", SmsCounting.outgoing("zażółć", withoutPolish = true, emergency = true))
        assertEquals("zażółć", SmsCounting.outgoing("zażółć", withoutPolish = false, emergency = false))
    }

    @Test
    fun resultsOfSending() {
        assertEquals(SendOutcome.Sent, SendResults.classify(SendResults.RESULT_OK, 0))
        assertEquals(SendOutcome.Queued(SendFailure.AIRPLANE), SendResults.classify(SendResults.RESULT_ERROR_RADIO_OFF, 0))
        assertEquals(SendOutcome.Queued(SendFailure.NO_SERVICE), SendResults.classify(SendResults.RESULT_ERROR_NO_SERVICE, 0))
        assertEquals(SendOutcome.Failed(SendFailure.REJECTED, 38), SendResults.classify(SendResults.RESULT_ERROR_GENERIC_FAILURE, 38))
        assertEquals(SendOutcome.Failed(SendFailure.OTHER, 1), SendResults.classify(SendResults.RESULT_ERROR_GENERIC_FAILURE, 0))
        assertEquals(SendOutcome.Failed(SendFailure.OTHER, 7), SendResults.classify(7, 0))
    }

    @Test
    fun waitingMessagesAreTriedLessAndLessOften() {
        assertEquals(listOf(1L, 5L, 15L, 60L, 60L), (0..4).map { SendResults.retryDelayMs(it) / 60_000L })
    }

    @Test
    fun aDraftWinsOverAllButAFailedMessage() {
        val sent = Message("sms:1", 1, Transport.SMS, 1, 0, Box.SENT, null, "Hello")
        assertEquals(Snippet.Draft("Bye now"), Snippets.of(sent, group = false, draft = "Bye\nnow"))
        assertEquals(Snippet.Failed, Snippets.of(sent.copy(box = Box.FAILED), group = false, draft = "Bye"))
        assertEquals(Snippet.Content(Who.You, "Hello", null), Snippets.of(sent, group = false, draft = "  "))
    }

}
