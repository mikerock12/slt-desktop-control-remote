package br.com.smellsliketech.desktopcontrolremote

import android.content.pm.ActivityInfo
import android.content.res.Configuration
import br.com.smellsliketech.desktopcontrolremote.ui.clampRemotePan
import br.com.smellsliketech.desktopcontrolremote.ui.computeRemoteDisplayRect
import br.com.smellsliketech.desktopcontrolremote.ui.nextScreenOrientation
import br.com.smellsliketech.desktopcontrolremote.ui.resolveFrameAspectSize
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteViewportTest {

    @Test
    fun fitShowsEntireDesktopOnWidePhoneWithoutClipping() {
        val rect = computeRemoteDisplayRect(
            viewWidth = 2160f,
            viewHeight = 1060f,
            imageWidth = 1920,
            imageHeight = 1080
        )
        assertTrue(rect.left >= 0f)
        assertTrue(rect.top >= 0f)
        assertTrue(rect.right <= 2160f)
        assertTrue(rect.bottom <= 1060f)
        assertEquals(1060f, rect.height, 0.01f)
        assertEquals(1060f * (16f / 9f), rect.width, 0.5f)
        assertEquals(16f / 9f, rect.width / rect.height, 0.001f)
        val topLeft = rect.toNormalized(rect.left, rect.top)
        val bottomRight = rect.toNormalized(rect.right, rect.bottom)
        assertEquals(0.0, topLeft.first, 1e-6)
        assertEquals(0.0, topLeft.second, 1e-6)
        assertEquals(1.0, bottomRight.first, 1e-6)
        assertEquals(1.0, bottomRight.second, 1e-6)
    }

    @Test
    fun fitShowsEntireDesktopInPortraitWithLetterboxMargins() {
        val rect = computeRemoteDisplayRect(
            viewWidth = 1080f,
            viewHeight = 2200f,
            imageWidth = 1920,
            imageHeight = 1080
        )
        assertEquals(1080f, rect.width, 0.01f)
        assertEquals(1080f / (16f / 9f), rect.height, 0.5f)
        assertTrue(rect.top > 0f)
        assertTrue(rect.bottom < 2200f)
        assertEquals(0.5, rect.toNormalized(rect.left + rect.width / 2f, rect.top + rect.height / 2f).first, 1e-6)
    }

    @Test
    fun fitIgnoresPanAtDefaultZoomAndClampsPanWhenZoomed() {
        val unzoomed = computeRemoteDisplayRect(2000f, 1100f, 1920, 1080, zoom = 1f, panX = 500f, panY = -500f)
        assertEquals((2000f - unzoomed.width) / 2f, unzoomed.left, 0.01f)
        assertEquals((1100f - unzoomed.height) / 2f, unzoomed.top, 0.01f)

        val zoomed = computeRemoteDisplayRect(2000f, 1100f, 1920, 1080, zoom = 3f, panX = 100_000f, panY = -100_000f)
        assertTrue(zoomed.left <= 0f)
        assertTrue(zoomed.top <= 0f)
        assertTrue(zoomed.right >= 2000f)
        assertTrue(zoomed.bottom >= 1100f)
    }

    @Test
    fun fillScreenCoversWholeViewportWhileFitRemainsDefault() {
        val fill = computeRemoteDisplayRect(2400f, 1080f, 1920, 1080, fillScreen = true)
        assertTrue(fill.width >= 2400f)
        assertTrue(fill.height >= 1080f)
        assertTrue(fill.left <= 0f)
        assertTrue(fill.top <= 0f)
        assertTrue(fill.right >= 2400f)
        assertTrue(fill.bottom >= 1080f)
    }

    @Test
    fun rotationAlternatesExplicitLandscapeAndPortrait() {
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT,
            nextScreenOrientation(Configuration.ORIENTATION_LANDSCAPE)
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            nextScreenOrientation(Configuration.ORIENTATION_PORTRAIT)
        )
        assertEquals(
            ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE,
            nextScreenOrientation(Configuration.ORIENTATION_UNDEFINED)
        )
    }

    @Test
    fun aspectSizeFallbackAndPanClampPreventDistortion() {
        assertEquals(1920 to 1080, resolveFrameAspectSize(1920, 1080, 1280, 720))
        assertEquals(1280 to 720, resolveFrameAspectSize(0, 0, 1280, 720))
        assertEquals(1920 to 1080, resolveFrameAspectSize(0, 0, 0, 0))

        val (cx, cy) = clampRemotePan(2000f, 1100f, 1920, 1080, zoom = 1f, panX = 5000f, panY = -5000f, fillScreen = false)
        assertEquals(0f, cx, 0.001f)
        assertEquals(0f, cy, 0.001f)
    }
}
