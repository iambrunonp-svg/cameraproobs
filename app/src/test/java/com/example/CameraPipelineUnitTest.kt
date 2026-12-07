package com.example

import com.example.model.AspectRatioPreset
import com.example.model.VideoResolution
import com.example.streaming.LowLatencyVideoEncoder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CameraPipelineUnitTest {

    @Test
    fun computeDimensions_4k_16_9_isExactAndAligned() {
        val (w, h) = VideoResolution.UHD_4K.computeDimensions(AspectRatioPreset.RATIO_16_9)
        assertEquals(3840, w)
        assertEquals(2160, h)
        assertEquals(0, w % 16)
        assertEquals(0, h % 16)
    }

    @Test
    fun computeDimensions_4k_9_16_tiktokReels_isVerticalAndAligned() {
        val (w, h) = VideoResolution.UHD_4K.computeDimensions(AspectRatioPreset.RATIO_9_16)
        assertEquals(2160, w)
        assertEquals(3840, h)
        assertTrue(h > w)
        assertEquals(0, w % 16)
        assertEquals(0, h % 16)
    }

    @Test
    fun computeDimensions_1080p_4_5_instagram_isAligned() {
        val (w, h) = VideoResolution.FHD_1080.computeDimensions(AspectRatioPreset.RATIO_4_5)
        assertEquals(1536, w)
        assertEquals(1920, h)
        assertEquals(0, w % 16)
        assertEquals(0, h % 16)
    }

    @Test
    fun splitAnnexBNals_splits3And4ByteStartCodesCleanly() {
        val stream = byteArrayOf(
            0x00, 0x00, 0x00, 0x01, 0x67, 0x42, 0x00,
            0x00, 0x00, 0x01, 0x68, 0xCE.toByte(),
            0x00, 0x00, 0x00, 0x01, 0x65, 0x88.toByte(), 0x84.toByte()
        )
        val nals = LowLatencyVideoEncoder.splitAnnexBNals(stream)
        assertEquals(3, nals.size)
        assertEquals(0x67, nals[0][0].toInt() and 0xFF)
        assertEquals(0x68, nals[1][0].toInt() and 0xFF)
        assertEquals(0x65, nals[2][0].toInt() and 0xFF)
    }
}
