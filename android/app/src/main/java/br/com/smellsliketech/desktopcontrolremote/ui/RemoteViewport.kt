package br.com.smellsliketech.desktopcontrolremote.ui

import android.content.pm.ActivityInfo
import android.content.res.Configuration

data class RemoteDisplayRect(
    val left: Float,
    val top: Float,
    val width: Float,
    val height: Float
) {
    val right: Float get() = left + width
    val bottom: Float get() = top + height

    fun toNormalized(x: Float, y: Float): Pair<Double, Double> {
        val nx = ((x - left) / width.coerceAtLeast(1f)).coerceIn(0f, 1f).toDouble()
        val ny = ((y - top) / height.coerceAtLeast(1f)).coerceIn(0f, 1f).toDouble()
        return nx to ny
    }
}

internal fun resolveFrameAspectSize(
    screenWidth: Int,
    screenHeight: Int,
    imageWidth: Int,
    imageHeight: Int
): Pair<Int, Int> {
    if (screenWidth > 0 && screenHeight > 0) {
        return screenWidth to screenHeight
    }
    if (imageWidth > 0 && imageHeight > 0) {
        return imageWidth to imageHeight
    }
    return 1920 to 1080
}

internal fun clampRemotePan(
    viewWidth: Float,
    viewHeight: Float,
    imageWidth: Int,
    imageHeight: Int,
    zoom: Float,
    panX: Float,
    panY: Float,
    fillScreen: Boolean
): Pair<Float, Float> {
    if (viewWidth <= 0f || viewHeight <= 0f || imageWidth <= 0 || imageHeight <= 0) {
        return 0f to 0f
    }
    val imgW = imageWidth.toFloat()
    val imgH = imageHeight.toFloat()
    val scale = if (fillScreen) {
        maxOf(viewWidth / imgW, viewHeight / imgH)
    } else {
        minOf(viewWidth / imgW, viewHeight / imgH)
    }
    val effectiveZoom = zoom.coerceIn(1f, 5f)
    val scaledW = imgW * scale * effectiveZoom
    val scaledH = imgH * scale * effectiveZoom
    val maxPanX = ((scaledW - viewWidth) / 2f).coerceAtLeast(0f)
    val maxPanY = ((scaledH - viewHeight) / 2f).coerceAtLeast(0f)
    return panX.coerceIn(-maxPanX, maxPanX) to panY.coerceIn(-maxPanY, maxPanY)
}

internal fun computeRemoteDisplayRect(
    viewWidth: Float,
    viewHeight: Float,
    imageWidth: Int,
    imageHeight: Int,
    zoom: Float = 1f,
    panX: Float = 0f,
    panY: Float = 0f,
    fillScreen: Boolean = false
): RemoteDisplayRect {
    if (viewWidth <= 0f || viewHeight <= 0f || imageWidth <= 0 || imageHeight <= 0) {
        return RemoteDisplayRect(0f, 0f, viewWidth.coerceAtLeast(0f), viewHeight.coerceAtLeast(0f))
    }
    val imgW = imageWidth.toFloat()
    val imgH = imageHeight.toFloat()
    val scale = if (fillScreen) {
        maxOf(viewWidth / imgW, viewHeight / imgH)
    } else {
        minOf(viewWidth / imgW, viewHeight / imgH)
    }
    val effectiveZoom = zoom.coerceIn(1f, 5f)
    val scaledW = imgW * scale * effectiveZoom
    val scaledH = imgH * scale * effectiveZoom
    val maxPanX = ((scaledW - viewWidth) / 2f).coerceAtLeast(0f)
    val maxPanY = ((scaledH - viewHeight) / 2f).coerceAtLeast(0f)
    val clampedX = panX.coerceIn(-maxPanX, maxPanX)
    val clampedY = panY.coerceIn(-maxPanY, maxPanY)
    val left = (viewWidth - scaledW) / 2f + clampedX
    val top = (viewHeight - scaledH) / 2f + clampedY
    return RemoteDisplayRect(left, top, scaledW, scaledH)
}

internal fun nextScreenOrientation(currentOrientation: Int): Int =
    if (currentOrientation == Configuration.ORIENTATION_LANDSCAPE) {
        ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
    } else {
        ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
    }
