package sh.hnet.messages.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val EPS = 0.01f

class ViewerTest {
    private val portrait = Dim(1080f, 2400f)

    /** An MMS picture as carriers send it: 640 × 480. */
    private val picture = Dim(640f, 480f)

    @Test
    fun zoomGoesToTenTimesFitted() {
        // 640 px on 1080: fitted already enlarges it, so 10× is the limit
        assertEquals(10f, ZoomMath.maxScale(portrait, picture), EPS)
        // A large picture goes on to its own pixels: 16 320 px on 1080
        assertEquals(16320f / 1080f, ZoomMath.maxScale(portrait, Dim(16320f, 12240f)), EPS)
    }

    @Test
    fun doubleTapFillsTheScreen() {
        // A 4:3 landscape picture on a portrait screen: filled when its height meets the screen's
        val fitted = ZoomMath.fitted(portrait, picture)
        assertEquals(2400f / fitted.height, ZoomMath.fillScale(portrait, picture), EPS)
        // A picture of the screen's own shape already fills it: 2× instead
        assertEquals(2f, ZoomMath.fillScale(portrait, Dim(1080f, 2400f)), EPS)
    }

    @Test
    fun thePictureStaysOnScreen() {
        val fitted = ZoomMath.fitted(portrait, picture)
        assertEquals(Vec.ZERO, ZoomMath.constrain(Vec(500f, 500f), 1f, portrait, picture))
        val c = ZoomMath.constrain(Vec(5000f, -5000f), 2f, portrait, picture)
        assertEquals((fitted.width * 2 - 1080f) / 2, c.x, EPS)
        assertEquals(0f, c.y, EPS)
    }

    @Test
    fun zoomKeepsThePointUnderTheFingers() {
        val focus = Vec(900f, 300f)
        val offset = ZoomMath.offsetFor(Vec.ZERO, 1f, 2f, focus, portrait)
        // The focus is 360 px right of and 900 px above the centre: doubled, the picture moves by as much the other way
        assertEquals(-360f, offset.x, EPS)
        assertEquals(900f, offset.y, EPS)
    }

    @Test
    fun theEdgeHandsTheDragToThePages() {
        val excess = (ZoomMath.fitted(portrait, picture).width * 2 - 1080f) / 2
        assertTrue(ZoomMath.atEdge(Vec(excess, 0f), 2f, portrait, picture, dx = 10f))
        assertFalse(ZoomMath.atEdge(Vec(excess, 0f), 2f, portrait, picture, dx = -10f))
        assertTrue(ZoomMath.atEdge(Vec.ZERO, 1f, portrait, picture, dx = -10f))
    }

    @Test
    fun theCurrentPageStaysWhileItIsThere() {
        assertEquals(3L, ViewerPages.follow(3, listOf(3), listOf(1, 2, 3, 4)))
    }

    @Test
    fun aDeletedPageGivesWayToTheNextOne() {
        // The message of pages 3 and 4 deleted: the next one that stayed
        assertEquals(5L, ViewerPages.follow(3, listOf(1, 2, 3, 4, 5), listOf(1, 2, 5)))
        // The last ones deleted: the nearest before
        assertEquals(2L, ViewerPages.follow(4, listOf(1, 2, 3, 4), listOf(1, 2)))
        // Nothing left: the viewer closes
        assertNull(ViewerPages.follow(1, listOf(1), emptyList()))
    }

    @Test
    fun thePlayersTimes() {
        assertEquals("0:04", Playback.timeText(4_200))
        assertEquals("1:00", Playback.timeText(59_600))
        assertEquals("1:02:03", Playback.timeText(3_723_000))
        assertTrue(Playback.loops(10_000))
        assertFalse(Playback.loops(10_001))
        assertEquals(40L, Playback.frameMs(25f))
        assertEquals(41L, Playback.frameMs(null))
    }
}
