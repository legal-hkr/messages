package sh.hnet.messages.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AddressesTest {
    @Test
    fun kinds() {
        assertEquals(AddressKind.NAME, Addresses.kind("mBank"))
        assertEquals(AddressKind.SHORT_CODE, Addresses.kind("8080"))
        assertEquals(AddressKind.NUMBER, Addresses.kind("+48 601 234 567"))
        assertEquals(AddressKind.NUMBER, Addresses.kind("601234567"))
        assertEquals(AddressKind.EMAIL, Addresses.kind("anna@example.com"))
        assertEquals(AddressKind.SELF_TOKEN, Addresses.kind("insert-address-token"))
        assertEquals(AddressKind.EMPTY, Addresses.kind(" "))
    }

    @Test
    fun keysIgnoreHowANumberIsWritten() {
        assertEquals("+48601234567", Addresses.key("+48 601-234-567"))
        assertEquals("mbank", Addresses.key("mBank"))
    }

    @Test
    fun replyingAndCalling() {
        assertFalse(Addresses.canReply("Orange"))
        assertTrue(Addresses.canReply("8080"))
        assertFalse(Addresses.canCall("8080"))
        assertTrue(Addresses.canCall("+48601234567"))
        assertEquals("…567", Addresses.tail("+48 601 234 567"))
    }

    @Test
    fun boxesAndDelivery() {
        assertEquals(Box.INBOX, Box.ofSmsType(1))
        assertEquals(Box.QUEUED, Box.ofSmsType(6))
        assertEquals(Box.SENT, Box.ofMmsBox(2))
        assertEquals(Delivery.NONE, Delivery.ofSmsStatus(-1))
        assertEquals(Delivery.DELIVERED, Delivery.ofSmsStatus(0))
        assertEquals(Delivery.DELIVERED, Delivery.ofSmsStatus(1))
        assertEquals(Delivery.PENDING, Delivery.ofSmsStatus(32))
        assertEquals(Delivery.FAILED, Delivery.ofSmsStatus(64))
    }
}
