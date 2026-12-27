package app.absentmotion.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProxyRulesTest {
    @Test fun proxySizeFollowsTheChosenShortSideAndCreateProxyAlwaysShrinks() {
        assertEquals(640 to 360, ProxyRules.size(3840, 2160, 360))
        assertEquals(1280 to 720, ProxyRules.size(3840, 2160, 720))
        assertEquals(ProxyRules.size(3840, 2160), ProxyRules.size(3840, 2160, ProxyRules.SHORT_SIDE))
        assertEquals(1920 to 1080, ProxyRules.size(1920, 1080, 360))
        assertEquals(640 to 360, ProxyRules.size(1920, 1080, 360, always = true))
        assertEquals(720 to 1280, ProxyRules.size(1080, 1920, 720, always = true))
        assertEquals(640 to 360, ProxyRules.size(640, 360, 720, always = true))
        assertTrue(ProxyRules.bytes(1920, 1080, 30, 60_000_000, 360, always = true) < ProxyRules.bytes(1920, 1080, 30, 60_000_000))
        assertEquals(listOf(360, 540, 720), ProxyRules.SHORT_SIDES)
    }

    @Test fun onlyVideosAbove1080pOrWithLongGopsGetACopy() {
        assertFalse(ProxyRules.needed(1920, 1080, 1_000_000, hdr = false))
        assertFalse(ProxyRules.needed(1080, 1920, 1_000_000, hdr = false))
        assertTrue(ProxyRules.needed(3840, 2160, 1_000_000, hdr = false))
        assertTrue(ProxyRules.needed(2160, 3840, 1_000_000, hdr = false))
        assertTrue(ProxyRules.needed(2560, 1080, 1_000_000, hdr = false))
        assertTrue(ProxyRules.needed(1440, 1440, 1_000_000, hdr = false))
        assertFalse(ProxyRules.needed(1280, 720, 2_000_000, hdr = false))
        assertTrue(ProxyRules.needed(1280, 720, 2_000_001, hdr = false))
        assertTrue(ProxyRules.needed(640, 360, Long.MAX_VALUE, hdr = false))
        assertEquals(1280 to 720, ProxyRules.size(1280, 720))
        assertEquals(1920 to 1080, ProxyRules.size(1920, 1080))
        assertEquals(1080 to 1920, ProxyRules.size(1080, 1920))
        assertFalse(ProxyRules.needed(3840, 2160, 10_000_000, hdr = true))
        assertFalse(ProxyRules.needed(0, 0, 10_000_000, hdr = false))
    }

    @Test fun copiesAre540pEvenAndKeepTheShape() {
        assertEquals(960 to 540, ProxyRules.size(3840, 2160))
        assertEquals(540 to 960, ProxyRules.size(2160, 3840))
        assertEquals(1280 to 540, ProxyRules.size(2560, 1080))
        assertEquals(640 to 360, ProxyRules.size(640, 360))
        val (w, h) = ProxyRules.size(1001, 3001)
        assertTrue(w % 2 == 0 && h % 2 == 0 && w == 540)
        assertEquals(3001.0 / 1001, h.toDouble() / w, 0.01)
    }

    @Test fun theCacheKeyFollowsTheFileVersion() {
        val uri = "content://media/external/video/media/42"
        val first = ProxyRules.key(uri, "1:2:3000:17.5")
        assertEquals(first, ProxyRules.key(uri, "1:2:3000:17.5"))
        assertEquals(32, first!!.length)
        assertTrue(first.all { it in '0'..'9' || it in 'a'..'f' })
        assertNotEquals(first, ProxyRules.key(uri, "1:2:3001:18.0"))
        assertNotEquals(first, ProxyRules.key("content://media/external/video/media/43", "1:2:3000:17.5"))
        assertNull(ProxyRules.key(uri, null))
    }

    @Test fun eachProxySizeHasItsOwnCopyAndTheDefaultKeepsTheOldName() {
        val uri = "content://media/external/video/media/42"
        val keys = ProxyRules.SHORT_SIDES.map { ProxyRules.key(uri, "1:2:3000:17.5", it) }
        assertEquals(3, keys.toSet().size)
        assertEquals(ProxyRules.key(uri, "1:2:3000:17.5"), ProxyRules.key(uri, "1:2:3000:17.5", ProxyRules.SHORT_SIDE))
    }

    @Test fun anHdrClipGetsAnAutomaticCopyOnlyWhenTheDecoderGivesSdr() {
        assertFalse(ProxyRules.needed(3840, 2160, 1_000_000, hdr = true))
        assertTrue(ProxyRules.needed(3840, 2160, 1_000_000, hdr = true, sdr = true))
        assertFalse(ProxyRules.needed(1920, 1080, 1_000_000, hdr = true, sdr = true))
    }

    @Test fun aCopyIsUsedOnlyWhenEveryFrameKeepsItsTime() {
        val source = longArrayOf(0, 33_333, 66_666, 100_000)
        assertTrue(ProxyRules.sameFrames(source, longArrayOf(0, 33_333, 66_667, 100_000)))
        assertFalse(ProxyRules.sameFrames(source, longArrayOf(0, 33_333, 66_666)))
        assertFalse(ProxyRules.sameFrames(source, longArrayOf(10_000, 43_333, 76_666, 110_000)))
    }

    @Test fun aCopyOfAVideoThatStartsLateBeginsWithItsFirstFrameTwice() {
        val late = longArrayOf(39_973, 73_307, 106_640)
        assertTrue(ProxyRules.sameFrames(late, longArrayOf(0, 39_978, 73_311, 106_644)))
        assertTrue(ProxyRules.sameFrames(late, late))
        assertFalse(ProxyRules.sameFrames(late, longArrayOf(0, 33_333, 66_667)))
        assertFalse(ProxyRules.sameFrames(late, longArrayOf(0, 39_978, 73_311)))
        assertFalse(ProxyRules.sameFrames(late, longArrayOf(0, 20_000, 39_978, 73_311, 106_644)))
    }

    @Test fun aSlowDecoderOnlyJumpsToAKeyPictureItHasNotSeenYet() {
        val syncs = longArrayOf(0, 1_000_000, 2_000_000)
        assertTrue(syncs.anyIn(900_000, 1_000_000))
        assertTrue(syncs.anyIn(900_000, 1_900_000))
        assertTrue(syncs.anyIn(Long.MIN_VALUE, 0))
        assertFalse(syncs.anyIn(1_000_000, 1_900_000))
        assertFalse(syncs.anyIn(2_000_000, 9_000_000))
        assertFalse(syncs.anyIn(500_000, 900_000))
        assertFalse(longArrayOf().anyIn(0, 9_000_000))
    }

    private val everyFiveSeconds = longArrayOf(0, 5_000_000, 10_000_000)

    private fun way(wanted: Long, at: Long, queuedTo: Long, joined: Long = Long.MIN_VALUE, late: Boolean, hurried: Boolean = true, mayFlush: Boolean = false, joins: Boolean = true) =
        everyFiveSeconds.wayTo(wanted, at, queuedTo, joined, late, hurried, mayFlush) { joins }

    @Test fun aPictureThatWasJumpedOverIsReadAgain() {
        assertEquals(Way.Join, way(wanted = 5_200_000, at = 2_600_000, queuedTo = 2_800_000, late = true))
        assertEquals(Way.On, way(wanted = 5_300_000, at = 2_700_000, queuedTo = 5_100_000, joined = 5_000_000, late = true))
        assertEquals(Way.Seek, way(wanted = 4_000_000, at = 2_700_000, queuedTo = 5_100_000, joined = 5_000_000, late = true))
        assertEquals(Way.Seek, way(wanted = 3_000_000, at = 2_700_000, queuedTo = 5_100_000, joined = 5_000_000, late = false))
        assertEquals(Way.Seek, way(wanted = 2_600_000, at = 2_700_000, queuedTo = 2_800_000, late = false))
    }

    @Test fun aJumpForwardEmptiesTheDecoderAtOnceAlsoAfterLatePictures() {
        for (joins in listOf(true, false)) {
            assertEquals(Way.Seek, way(wanted = 5_200_000, at = 2_600_000, queuedTo = 2_800_000, late = false, joins = joins))
            assertEquals(Way.Seek, way(wanted = 5_200_000, at = 2_600_000, queuedTo = 2_800_000, late = true, hurried = false, joins = joins))
            assertEquals(Way.On, way(wanted = 4_900_000, at = 2_600_000, queuedTo = 2_800_000, late = true, hurried = false, joins = joins))
        }
        assertEquals(Way.On, way(wanted = 5_200_000, at = 2_600_000, queuedTo = 2_800_000, late = true, joins = false))
        assertEquals(Way.Seek, way(wanted = 5_200_000, at = 2_600_000, queuedTo = 2_800_000, late = true, mayFlush = true, joins = false))
    }

    @Test fun aPictureFromBeforeTheKeyPictureTheDecoderStartedAtIsNeverShownLate() {
        val key = 5_000_000L
        assertFalse(newestPicture(key - 33_333, shown = 2_600_000, decodedTo = key - 1))
        assertTrue(newestPicture(key, shown = 2_600_000, decodedTo = key))
        assertFalse(newestPicture(key, shown = key, decodedTo = key))
    }

    @Test fun onlyAPictureThatNeedsNothingBeforeItMayFollowWithoutEmptyingTheDecoder() {
        fun sample(vararg units: Int) = java.nio.ByteBuffer.wrap(units.flatMap { listOf(0, 0, 0, 1, it, 9, 9) }.map { it.toByte() }.toByteArray())
        assertTrue(sample(0x67, 0x68, 0x06, 0x65).let { it.startsWithIdr(it.capacity()) })
        assertFalse(sample(0x67, 0x68, 0x06, 0x41, 0x65).let { it.startsWithIdr(it.capacity()) })
        assertFalse(sample(0x67, 0x68).let { it.startsWithIdr(it.capacity()) })
        assertFalse(java.nio.ByteBuffer.wrap(byteArrayOf(0, 0, 1)).startsWithIdr(3))
    }

    @Test fun theVideoChipComesBeforeTheProcessorEvenWhenTheClipIsFasterThanItPromises() {
        val chip = "OMX.qcom.video.decoder.avc"; val cpu = "OMX.google.h264.decoder"
        assertEquals(listOf(chip, cpu), decoderOrder(cpu, listOf(chip), listOf(cpu)) { true })
        assertEquals(listOf(cpu, chip), decoderOrder(cpu, listOf(chip), listOf(cpu)) { false })
        assertEquals(listOf(chip, cpu), decoderOrder(chip, listOf(chip), listOf(cpu)) { error("not asked") })
        assertEquals(listOf(chip, cpu), decoderOrder(null, listOf(chip), listOf(cpu)) { error("not asked") })
        assertEquals(listOf("b", "a", cpu), decoderOrder("b", listOf("a", "b"), listOf(cpu)) { error("not asked") })
        assertEquals(listOf(cpu), decoderOrder(cpu, emptyList(), listOf(cpu)) { error("not asked") })
    }

    @Test fun theLongestGopIncludesTheTail() {
        fun gap(vararg syncs: Long, last: Long, first: Long = 0L) = longestSyncGap(Stamps().apply { syncs.forEach(::add) }.sortedDistinct(), last, first)
        assertEquals(1_000_000L, gap(0L, 1_000_000L, 2_000_000L, last = 2_900_000L))
        assertEquals(5_000_000L, gap(0L, last = 5_000_000L))
        assertEquals(3_000_000L, gap(4_000_000L, 0L, 1_000_000L, last = 4_500_000L))
        assertEquals(Long.MAX_VALUE, gap(last = 1_000_000L))
        assertEquals(3_000_000L, gap(3_000_000L, 4_000_000L, last = 4_500_000L))
    }

    @Test fun aCopyIsOnlyMadeWithRoomForItAndAReserve() {
        val bytes = ProxyRules.bytes(3840, 2160, 30, 60_000_000)
        assertEquals(24_105_600L, bytes)
        assertTrue(ProxyRules.roomFor(bytes + ProxyRules.FREE_RESERVE, bytes))
        assertFalse(ProxyRules.roomFor(bytes + ProxyRules.FREE_RESERVE - 1, bytes))
    }

    @Test fun sampleTimesAreSortedOnceWithoutDuplicatesInPrimitiveArrays() {
        val stamps = Stamps()
        val decodeOrder = longArrayOf(0, 100_000, 33_333, 66_667, 200_000, 133_333, 166_667, 166_667)
        repeat(100) { block -> decodeOrder.forEach { stamps.add(it + block * 1_000_000L) } }
        val sorted = stamps.sortedDistinct()
        assertEquals(700, sorted.size)
        assertTrue((1 until sorted.size).all { sorted[it] > sorted[it - 1] })
        assertEquals(99_200_000L, sorted.last())
    }

    @Test fun errorMessagesNameTheSourceFrameNotItsMicroseconds() {
        val stamps = longArrayOf(0L, 33_366L, 66_733L, 2_502_500L)
        assertEquals("0", stamps.frameNumber(0L))
        assertEquals("3", stamps.frameNumber(2_502_500L))
        assertEquals("2", stamps.frameNumber(50_000L))
    }

    @Test fun aFailedCopyIsTriedAgainAFewTimesUnlessItsFramesDiffered() {
        assertEquals(0, ProxyRules.failures(null))
        assertEquals(2, ProxyRules.failures("2"))
        assertEquals(3, ProxyRules.failures("3", 3_600_000L))
        assertEquals(0, ProxyRules.failures("3", 25 * 3_600_000L))
        assertEquals(Int.MAX_VALUE, ProxyRules.failures(ProxyRules.FRAMES_DIFFER, 25 * 3_600_000L))
        assertEquals(1, ProxyRules.failures("java.lang.IllegalStateException: insufficient resources"))
        assertTrue(ProxyRules.failures(ProxyRules.FRAMES_DIFFER) >= ProxyRules.MAX_TRIES)
    }

    @Test fun aVideoWithoutAFrameRateGetsOneFromItsTimestamps() {
        assertEquals(30f, estimatedFps(LongArray(31) { it * 1_000_000L / 30 })!!, 0.01f)
        assertNull(estimatedFps(longArrayOf(0L)))
        assertNull(estimatedFps(longArrayOf(5L, 5L)))
    }
}
