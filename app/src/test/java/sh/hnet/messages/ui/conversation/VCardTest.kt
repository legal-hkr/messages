package sh.hnet.messages.ui.conversation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VCardTest {
    @Test
    fun formattedNameAndNumbers() {
        val card = VCard.parse("BEGIN:VCARD\r\nVERSION:3.0\r\nFN:Jan Kowalski\r\nN:Kowalski;Jan;;;\r\nTEL;TYPE=WORK:+48 694 220 118\r\nTEL;TYPE=CELL:600111222\r\nEND:VCARD\r\n")
        assertEquals("Jan Kowalski", card.name)
        assertEquals(listOf("+48 694 220 118", "600111222"), card.phones.map { it.number })
        assertEquals(listOf("WORK", "CELL"), card.phones.map { it.type })
    }

    @Test
    fun nameFromNWithoutFn() {
        val card = VCard.parse("BEGIN:VCARD\nVERSION:2.1\nN:Nowak;Anna\nTEL;CELL:601234567\nEND:VCARD")
        assertEquals("Anna Nowak", card.name)
        assertEquals("CELL", card.phones.single().type)
    }

    @Test
    fun foldedLinesAndTelUri() {
        val card = VCard.parse("BEGIN:VCARD\r\nVERSION:4.0\r\nFN:Bardzo Długie\r\n  Nazwisko\r\nTEL;VALUE=uri;TYPE=\"voice,cell\":tel:+48601234567\r\nEND:VCARD\r\n")
        assertEquals("Bardzo Długie Nazwisko", card.name)
        assertEquals("+48601234567", card.phones.single().number)
        assertEquals("CELL", card.phones.single().type)
    }

    @Test
    fun androidQuotedPrintableUtf8() {
        // As Android's Contacts exports a Polish name in vCard 2.1, with a soft line break
        val card = VCard.parse("BEGIN:VCARD\r\nVERSION:2.1\r\nN;CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:Wi=C5=9Bniewski;=C5=81ukasz;;;\r\nFN;CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:=C5=81ukasz Wi=C5=9B=\r\nniewski\r\nTEL;CELL:+48602114870\r\nEND:VCARD\r\n")
        assertEquals("Łukasz Wiśniewski", card.name)
        assertEquals("+48602114870", card.phones.single().number)
    }

    @Test
    fun iphoneGroupedProperties() {
        val card = VCard.parse("BEGIN:VCARD\r\nVERSION:3.0\r\nN:Zieli\\,ński;Tomek;;;\r\nFN:Tomek Zieliński\r\nitem1.TEL;type=pref:+48 795 300 412\r\nitem1.X-ABLabel:_\$!<Mobile>!\$_\r\nEND:VCARD\r\n")
        assertEquals("Tomek Zieliński", card.name)
        assertEquals("+48 795 300 412", card.phones.single().number)
        assertNull(card.phones.single().type)
    }

    @Test
    fun escapedName() {
        val card = VCard.parse("BEGIN:VCARD\nVERSION:3.0\nN:Kowalski\\, jr.;Jan;;;\nEND:VCARD")
        assertEquals("Jan Kowalski, jr.", card.name)
    }

    @Test
    fun rawCharacterInQuotedPrintable() {
        // A writer that left "ł" unencoded among encoded bytes
        val card = VCard.parse("BEGIN:VCARD\nVERSION:2.1\nFN;CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:Pawe=C5=82 Pawł\nEND:VCARD")
        assertEquals("Paweł Pawł", card.name)
    }

    @Test
    fun notHexAfterEquals() {
        val card = VCard.parse("BEGIN:VCARD\nVERSION:2.1\nFN;ENCODING=QUOTED-PRINTABLE:A=-1 B=+F\nEND:VCARD")
        assertEquals("A=-1 B=+F", card.name)
    }

    @Test
    fun escapedBackslashBeforeComma() {
        val card = VCard.parse("BEGIN:VCARD\nVERSION:3.0\nFN:a\\\\,b\nEND:VCARD")
        assertEquals("a\\,b", card.name)
    }

    @Test
    fun softBreakBeforeSpace() {
        val card = VCard.parse("BEGIN:VCARD\r\nVERSION:2.1\r\nFN;CHARSET=UTF-8;ENCODING=QUOTED-PRINTABLE:Jan=\r\n Kowalski\r\nEND:VCARD\r\n")
        assertEquals("Jan Kowalski", card.name)
    }

    @Test
    fun emptyCard() {
        val card = VCard.parse("BEGIN:VCARD\nEND:VCARD")
        assertNull(card.name)
        assertEquals(0, card.phones.size)
    }
}
