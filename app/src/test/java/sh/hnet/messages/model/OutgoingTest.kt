package sh.hnet.messages.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class OutgoingTest {
    private val orange = MmsLimits()

    @Test
    fun picturesFitTheBoxInTheirOwnOrientation() {
        // A 12 MP landscape photo: 640 × 480
        assertEquals(640 to 480, MmsPacking.pictureSize(4000, 3000, orange))
        // The same in portrait: 480 × 640, not squeezed into 640 × 480
        assertEquals(480 to 640, MmsPacking.pictureSize(3000, 4000, orange))
        // A panorama: its long side to 640
        assertEquals(640 to 160, MmsPacking.pictureSize(4000, 1000, orange))
        // Never enlarged
        assertEquals(320 to 240, MmsPacking.pictureSize(320, 240, orange))
    }

    @Test
    fun pictureSizesGiveTheirBoxes() {
        assertEquals(640 to 480, PictureSize.COMPATIBLE.box(orange))
        assertEquals(800 to 600, PictureSize.MEDIUM.box(orange))
        assertEquals(1024 to 768, PictureSize.LARGE.box(orange))
        assertEquals(1600 to 1200, PictureSize.BEST.box(orange))
        // A carrier allowing more than the best's box: its own (the emulator's 2592 × 1944)
        assertEquals(2592 to 1944, PictureSize.BEST.box(MmsLimits(maxWidth = 2592, maxHeight = 1944)))
        // A 12 MP portrait photo in the best box: 1200 × 1600
        assertEquals(1200 to 1600, MmsPacking.pictureSize(3000, 4000, PictureSize.BEST.box(orange)))
    }

    @Test
    fun attachmentsThatFitGoInOneMms() {
        assertEquals(listOf(listOf(0, 1, 2)), MmsPacking.pack(listOf(80_000L, 90_000L, 70_000L), first = 200, budget = orange.budget))
    }

    @Test
    fun attachmentsOverTheLimitAreSplitInOrder() {
        // 3 × 120 KB on a 292 KB budget: two and one, in their order
        val sizes = listOf(120_000L, 120_000L, 120_000L)
        assertEquals(listOf(listOf(0, 1), listOf(2)), MmsPacking.pack(sizes, first = 0, budget = orange.budget))
        // The text counts in the first MMS only: a long one pushes the second picture on
        assertEquals(listOf(listOf(0), listOf(1, 2)), MmsPacking.pack(sizes, first = 60_000, budget = orange.budget))
    }

    @Test
    fun oneTooLargeGoesAlone() {
        assertEquals(listOf(listOf(0), listOf(1), listOf(2)), MmsPacking.pack(listOf(10L, 400_000L, 10L), first = 0, budget = orange.budget))
    }

    @Test
    fun aTextThatDoesntFitBesideTheFirstAttachmentGoesFirstOnItsOwn() {
        // A 290 KB video and 10 KB of text: two MMS, the text first
        assertEquals(listOf(emptyList(), listOf(0)), MmsPacking.pack(listOf(290_000L), first = 10_000, budget = orange.budget))
    }

    @Test
    fun noAttachmentsIsOneMmsWithTheText() {
        assertEquals(listOf(emptyList<Int>()), MmsPacking.pack(emptyList(), first = 5_000, budget = orange.budget))
    }

    @Test
    fun anMmsRingShowsFromEightyPercentOfTheFirstMms() {
        val budget = orange.budget
        // 200 KB of 292 KB: under 80 %, no ring
        assertEquals(null, MmsPacking.counter(listOf(200_000L), first = 0, budget = budget))
        // 250 KB with 1 KB of text: the ring, the text counted in
        val one = MmsPacking.counter(listOf(250_000L), first = 1_000, budget = budget)!!
        assertEquals(1, one.parts)
        assertEquals(251_000, one.usedInPart)
        assertEquals(budget.toInt(), one.partCapacity)
    }

    @Test
    fun anMmsRingFillsWithTheLastMms() {
        // 3 × 120 KB: two MMS, the last holding one picture; the text only in the first
        val split = MmsPacking.counter(listOf(120_000L, 120_000L, 120_000L), first = 5_000, budget = orange.budget)!!
        assertEquals(2, split.parts)
        assertEquals(120_000, split.usedInPart)
        // The text alone first, then one video: the video fills the last
        val textFirst = MmsPacking.counter(listOf(290_000L), first = 10_000, budget = orange.budget)!!
        assertEquals(2, textFirst.parts)
        assertEquals(290_000, textFirst.usedInPart)
        // One too large fills its ring, never more
        assertEquals(1f, MmsPacking.counter(listOf(10L, 400_000L), first = 0, budget = orange.budget)!!.fraction)
    }

    @Test
    fun aVoiceNoteRunsAsLongAsOneMmsHolds() {
        // Orange's 292 KB: about a minute and a half in AAC, three minutes in AMR-NB
        assertEquals(93, VoiceNotes.limitMs(orange.budget, VoiceQuality.QUALITY) / 1000)
        assertEquals(184, VoiceNotes.limitMs(orange.budget, VoiceQuality.COMPATIBLE) / 1000)
    }

    @Test
    fun aGroupIsAnsweredAsOneUnlessNewAndSeparate() {
        assertEquals(GroupSend.ONE, GroupSend.of(1, hasMessages = false, separateSetting = true, carrierGroupMms = true))
        // A new conversation with several people follows the setting
        assertEquals(GroupSend.GROUP_MMS, GroupSend.of(3, hasMessages = false, separateSetting = false, carrierGroupMms = true))
        assertEquals(GroupSend.SEPARATE, GroupSend.of(3, hasMessages = false, separateSetting = true, carrierGroupMms = true))
        // Someone's group MMS is answered to the group, whatever the setting
        assertEquals(GroupSend.GROUP_MMS, GroupSend.of(3, hasMessages = true, separateSetting = true, carrierGroupMms = true))
        // A carrier without group MMS: always separate
        assertEquals(GroupSend.SEPARATE, GroupSend.of(3, hasMessages = true, separateSetting = false, carrierGroupMms = false))
    }

    @Test
    fun draftsKeepTheirAttachments() {
        val attached = listOf(
            OutgoingAttachment("a", AttachmentKind.PHOTO, "image/jpeg", "IMG_1.jpg", 81_000, scaled = true, file = "12/a", width = 640, height = 480),
            OutgoingAttachment("b", AttachmentKind.VIDEO, "video/mp4", "film.mp4", 900_000, tooLarge = true),
            OutgoingAttachment("c", AttachmentKind.AUDIO, "audio/mp4", "Nagranie.m4a", 40_000, file = "12/c", durationMs = 12_400),
        )
        assertEquals(attached, Json.decodeFromString<List<OutgoingAttachment>>(Json.encodeToString(attached)))
    }
}
