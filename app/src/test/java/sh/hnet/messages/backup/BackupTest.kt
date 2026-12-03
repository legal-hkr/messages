package sh.hnet.messages.backup

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import sh.hnet.messages.DisplaySettings
import sh.hnet.messages.MmsSettings
import sh.hnet.messages.SendingSettings
import sh.hnet.messages.model.BlockingRules
import sh.hnet.messages.model.GroupSend
import sh.hnet.messages.model.NumberRule
import sh.hnet.messages.model.PictureSize
import sh.hnet.messages.model.RememberedSim
import sh.hnet.messages.model.SwipeAction
import sh.hnet.messages.model.VoiceQuality

class BackupTest {
    private fun file(settings: BackupSettings = BackupSettings(), rules: BackupRules = BackupRules()) =
        BackupFile(appVersion = "0.1.0", appVersionCode = 1, createdAt = "2026-12-03T10:00:00Z", settings = settings, rules = rules)

    @Test
    fun settingsGoAndComeBack() {
        val display = DisplaySettings(lastFirst = true, avatarColors = false, swipeRight = SwipeAction.READ, swipeLeft = SwipeAction.OFF)
        val sending = SendingSettings(deliveryReports = false, withoutPolish = true, partCounter = true, defaultSim = RememberedSim(7, 2, "Play"), separateSms = true)
        val mms = MmsSettings(autoDownload = false, inRoaming = true, pictureSize = PictureSize.COMPATIBLE, voiceQuality = VoiceQuality.COMPATIBLE)
        val text = Backup.encode(file(Backup.settingsOf(display, sending, mms, copyCode = false)))
        val back = (Backup.check(text) as BackupCheck.Valid).backup.settings
        assertEquals(display, Backup.display(back))
        // The SIM by slot and name: another phone's subscription id is another
        assertEquals(sending.copy(defaultSim = RememberedSim(Backup.NO_SUBSCRIPTION, 2, "Play")), Backup.sending(back))
        assertEquals(mms, Backup.mms(back))
        assertEquals(false, back.copyCode)
    }

    @Test
    fun absentOrUnknownSettingsAreDefaults() {
        val s = BackupSettings(swipeRight = "fly", pictureSize = "huge", defaultSim = BackupSim(0, "Play"))
        assertEquals(DisplaySettings(), Backup.display(s))
        assertEquals(SendingSettings(), Backup.sending(s))
        assertEquals(MmsSettings(), Backup.mms(s))
    }

    @Test
    fun rulesAreCleaned() {
        val rules = BlockingRules(unknown = true, numbers = listOf(NumberRule.Prefix("+4470"), NumberRule.Country("GB")), words = listOf("win"), removeOld = false)
        assertEquals(rules, Backup.blockingRules(Backup.rulesOf(rules)))
        val messy = BackupRules(prefixes = listOf("+0123", "4470", "+4470", "+4470"), countries = listOf("gb", "DE"), words = listOf(" Win ", "win", "two\nlines", ""))
        val read = Backup.blockingRules(messy)
        assertEquals(listOf(NumberRule.Prefix("+4470"), NumberRule.Country("DE")), read.numbers)
        assertEquals(listOf("Win"), read.words)
        assertTrue(read.removeOld)
    }

    @Test
    fun checksTheFile() {
        assertTrue(Backup.check("not json") is BackupCheck.NotOurs)
        assertTrue(Backup.check("""{"format":"sh.hnet.dialer.backup","formatVersion":1}""") is BackupCheck.NotOurs)
        assertEquals(BackupCheck.Newer(2), Backup.check("""{"format":"sh.hnet.messages.backup","formatVersion":2}"""))
        assertTrue(Backup.check("\uFEFF" + Backup.encode(file())) is BackupCheck.Valid)
        // Unknown fields of a later version within the format are left
        assertTrue(Backup.check("""{"format":"sh.hnet.messages.backup","formatVersion":1,"appVersion":"9","appVersionCode":9,"createdAt":"x","future":[1]}""") is BackupCheck.Valid)
        // The parser's details don't quote the file's numbers
        val details = (Backup.check("""{"format":"sh.hnet.messages.backup","formatVersion":1,"appVersion":"1","appVersionCode":"+48600111222","createdAt":"x"}""") as BackupCheck.NotOurs).details
        assertTrue(details, "600111222" !in details)
    }

    @Test
    fun addressesAndModes() {
        assertEquals(listOf("+48600111222", "Orange"), Backup.blockedNumbers(listOf(" +48600111222 ", "Orange", "+48600111222", "", "a\u0000b")))
        assertTrue(Backup.plainAddresses(listOf("+48600111222")))
        assertTrue(!Backup.plainAddresses(emptyList()))
        assertTrue(!Backup.plainKey("a\nb"))
        assertEquals(GroupSend.GROUP_MMS, Backup.mode(Backup.name(GroupSend.GROUP_MMS)))
        assertNull(Backup.mode("broadcast"))
        assertNull(Backup.sim(BackupSim(1, " ")))
    }
}
