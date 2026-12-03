package sh.hnet.messages.model

/** Why a message didn't go (SPEC §5.3.4): shown in its details and the "Not sent" notification. */
enum class SendFailure { NO_SERVICE, AIRPLANE, REJECTED, OTHER }

/**
 * What a part's sending result means (LOGIKA §6): sent; waiting for service (the radio off or no service – it goes again by itself); or failed with its reason and the code to show.
 */
sealed interface SendOutcome {
    data object Sent : SendOutcome
    data class Queued(val reason: SendFailure) : SendOutcome
    data class Failed(val reason: SendFailure, val code: Int) : SendOutcome
}

/** No Android: the platform's result codes are mirrored, so it is tested on the JVM. */
object SendResults {
    /** `Activity.RESULT_OK`. */
    const val RESULT_OK = -1

    /** `SmsManager.RESULT_ERROR_RADIO_OFF`: airplane mode, or the radio switched off. */
    const val RESULT_ERROR_RADIO_OFF = 2

    /** `SmsManager.RESULT_ERROR_NO_SERVICE`. */
    const val RESULT_ERROR_NO_SERVICE = 4

    /** `SmsManager.RESULT_RADIO_NOT_AVAILABLE`, `RESULT_RIL_RADIO_NOT_AVAILABLE`, `RESULT_RIL_NETWORK_NOT_READY`: the radio isn't ready. */
    const val RESULT_RADIO_NOT_AVAILABLE = 9
    const val RESULT_RIL_RADIO_NOT_AVAILABLE = 100
    const val RESULT_RIL_NETWORK_NOT_READY = 116

    /** `SmsManager.RESULT_ERROR_GENERIC_FAILURE`: the network refused, often with the carrier's cause as the intent's "errorCode". */
    const val RESULT_ERROR_GENERIC_FAILURE = 1

    /**
     * @param result The sent intent's result code
     * @param errorCode The intent's "errorCode" extra (the carrier's or the radio's cause), 0 or less when none came
     */
    fun classify(result: Int, errorCode: Int): SendOutcome = when (result) {
        RESULT_OK -> SendOutcome.Sent
        RESULT_ERROR_RADIO_OFF -> SendOutcome.Queued(SendFailure.AIRPLANE)
        RESULT_ERROR_NO_SERVICE -> SendOutcome.Queued(SendFailure.NO_SERVICE)
        // The radio not ready yet (a restart, a modem reset): it waits for service as without it (review)
        RESULT_RADIO_NOT_AVAILABLE, RESULT_RIL_RADIO_NOT_AVAILABLE, RESULT_RIL_NETWORK_NOT_READY -> SendOutcome.Queued(SendFailure.NO_SERVICE)
        RESULT_ERROR_GENERIC_FAILURE -> if (errorCode > 0) SendOutcome.Failed(SendFailure.REJECTED, errorCode) else SendOutcome.Failed(SendFailure.OTHER, result)
        else -> SendOutcome.Failed(SendFailure.OTHER, result)
    }

    /** How long a queued message waits before it is tried again, by the attempt: 1, 5, 15 minutes, then every hour. */
    fun retryDelayMs(attempt: Int): Long = when (attempt) {
        0 -> 60_000L
        1 -> 5 * 60_000L
        2 -> 15 * 60_000L
        else -> 60 * 60_000L
    }

    /** A delivery report's TP-Status (3GPP TS 23.040): 0–31 delivered, 32–63 still trying, the rest failed. */
    fun delivery(status: Int): Delivery = when {
        status < 0 -> Delivery.NONE
        status <= 31 -> Delivery.DELIVERED
        status <= 63 -> Delivery.PENDING
        else -> Delivery.FAILED
    }
}
