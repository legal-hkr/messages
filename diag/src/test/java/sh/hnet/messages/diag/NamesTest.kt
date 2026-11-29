package sh.hnet.messages.diag

import org.junit.Assert.assertEquals
import org.junit.Test
import sh.hnet.messages.diag.Names.ConfigKind

class NamesTest {

    private val table = listOf(1 to "video", 4 to "hd", 8 to "wifi", 64 to "volte")

    @Test
    fun flagsNameEverySetBit() {
        assertEquals(listOf("hd", "volte"), Names.flags(68, table))
        assertEquals(emptyList<String>(), Names.flags(0, table))
    }

    @Test
    fun flagsKeepUnnamedBitsAsHex() {
        assertEquals(listOf("video", "0x300"), Names.flags(0x301, table))
    }

    @Test
    fun valueFallsBackToTheNumber() {
        assertEquals("wifi", Names.value(8, table))
        assertEquals("7", Names.value(7, table))
    }

    @Test
    fun configKindFromSuffix() {
        assertEquals(ConfigKind.BOOL, Names.configKind("carrier_volte_available_bool"))
        assertEquals(ConfigKind.STRING, Names.configKind("vvm_type_string"))
        assertEquals(ConfigKind.STRING_ARRAY, Names.configKind("emergency_number_prefix_string_array"))
        assertEquals(ConfigKind.INT_ARRAY, Names.configKind("carrier_nr_availabilities_int_array"))
        assertEquals(ConfigKind.INT, Names.configKind("vvm_port_number_int"))
        assertEquals(ConfigKind.LONG, Names.configKind("some_timer_long"))
        assertEquals(ConfigKind.BUNDLE, Names.configKind("imsvoice.config_bundle"))
        assertEquals(ConfigKind.UNKNOWN, Names.configKind("carrier_config_version"))
    }

    @Test
    fun histogramSortsByCountThenName() {
        assertEquals(listOf("b" to 3, "a" to 1, "c" to 1), Names.histogram(mapOf("c" to 1, "a" to 1, "b" to 3)))
    }

    @Test
    fun addressKindTellsAddressesApart() {
        assertEquals("international", Names.addressKind("+48 600 100 200"))
        assertEquals("international", Names.addressKind("0048600100200"))
        assertEquals("national", Names.addressKind("600100200"))
        assertEquals("shortCode", Names.addressKind("8080"))
        assertEquals("alphanumeric", Names.addressKind("mBank"))
        assertEquals("email", Names.addressKind("someone@example.com"))
        assertEquals("selfToken", Names.addressKind("insert-address-token"))
        assertEquals("empty", Names.addressKind("  "))
        assertEquals("empty", Names.addressKind(null))
    }

    @Test
    fun bucketGroupsRecipientCounts() {
        assertEquals(listOf("0", "1", "2", "3-5", "3-5", "6-10", "11+"), listOf(0, 1, 2, 3, 5, 10, 11).map(Names::bucket))
    }

    @Test
    fun statsUseNearestRank() {
        assertEquals(null, Names.stats(emptyList()))
        assertEquals(Names.Stats(1, 7, 7, 7), Names.stats(listOf(7)))
        assertEquals(Names.Stats(10, 5, 9, 10), Names.stats((10L downTo 1L).toList()))
    }

    @Test
    fun configKindFromTheConstantsName() {
        // MMS keys keep MmsConfig's old values without a type suffix, so the constant's name decides
        assertEquals(ConfigKind.UNKNOWN, Names.configKind("maxMessageSize"))
        assertEquals(ConfigKind.INT, Names.configKind("KEY_MMS_MAX_MESSAGE_SIZE_INT".lowercase()))
        assertEquals(ConfigKind.BOOL, Names.configKind("KEY_MMS_GROUP_MMS_ENABLED_BOOL".lowercase()))
        assertEquals(ConfigKind.STRING_ARRAY, Names.configKind("carrier_metered_apn_types_strings"))
    }

    @Test
    fun messagingKeysByNameOrValue() {
        assertEquals(true, Names.isMessagingKey("KEY_MMS_MAX_MESSAGE_SIZE_INT"))
        assertEquals(true, Names.isMessagingKey("enableSMSDeliveryReports"))
        assertEquals(true, Names.isMessagingKey("imssms.sms_over_ims_supported_bool"))
        assertEquals(false, Names.isMessagingKey("carrier_volte_available_bool"))
    }

    @Test
    fun polishLettersAloneAreReplaced() {
        assertEquals("Zazolc gesla jazn", Names.withoutPolishLetters("Zażółć gęślą jaźń"))
        assertEquals("ZAZOLC \uD83D\uDE00 €", Names.withoutPolishLetters("ZAŻÓŁĆ \uD83D\uDE00 €"))
        assertEquals(true, Names.hasPolishLetters("może"))
        assertEquals(false, Names.hasPolishLetters("moze \uD83D\uDE00"))
    }
}
