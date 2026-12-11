package tv.cleanyour.core.flows

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class VideoCheckTest {
    private fun mp4(codecBox: String, profile: Int, padBefore: Int = 100_000): ByteArray {
        val head = ByteArray(padBefore) { (it % 251).toByte() }
        val box = codecBox.toByteArray() + byteArrayOf(1, profile.toByte(), 0, 31, 0, 0)
        return head + box + ByteArray(1000)
    }

    @Test fun h264High444IsNamed() {
        // The Celia loop: 1280x720, yuv444p, High 4:4:4 Predictive, its avcC past the first 64 KiB.
        assertEquals("it is H.264 High 4:4:4", VideoCheck.problem(mp4("avcC", 244).inputStream()))
    }

    @Test fun usualProfilesPass() {
        assertNull(VideoCheck.problem(mp4("avcC", 100).inputStream()))
        assertNull(VideoCheck.problem(mp4("avcC", 77).inputStream()))
        assertNull(VideoCheck.problem(mp4("hvcC", 2).inputStream()))
    }

    @Test fun tenBitAndHevcRangeExtensionsAreNamed() {
        assertNotNull(VideoCheck.problem(mp4("avcC", 110).inputStream()))
        assertNotNull(VideoCheck.problem(mp4("hvcC", 4).inputStream()))
    }

    @Test fun aBoxAcrossTheChunkEdgeIsFound() {
        // 'avcC' starting 2 bytes before the 64 KiB read boundary.
        assertEquals("it is H.264 High 4:4:4", VideoCheck.problem(mp4("avcC", 244, padBefore = 64 * 1024 - 2).inputStream()))
    }

    @Test fun noCodecBoxIsNoProblem() {
        assertNull(VideoCheck.problem(ByteArray(200_000).inputStream()))
    }
}
