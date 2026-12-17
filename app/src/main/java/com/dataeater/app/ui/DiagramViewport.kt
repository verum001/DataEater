package com.dataeater.app.ui

import kotlin.math.min
import kotlin.math.ceil
import kotlin.math.floor

/** Source-to-screen mapping shared by the immediate bitmap and the verified high-resolution region. */
internal data class DiagramViewport(
    val width: Int, val height: Int, val sourceWidth: Int, val sourceHeight: Int,
    val zoom: Float, val panX: Float, val panY: Float,
) {
    private val scale = min(width.toFloat() / sourceWidth, height.toFloat() / sourceHeight) * zoom
    val pageWidth = sourceWidth * scale
    val pageHeight = sourceHeight * scale
    private val limitX = ((pageWidth - width) / 2).coerceAtLeast(0f)
    private val limitY = ((pageHeight - height) / 2).coerceAtLeast(0f)
    val x = panX.coerceIn(-limitX, limitX)
    val y = panY.coerceIn(-limitY, limitY)
    val left = (width - pageWidth) / 2 + x
    val top = (height - pageHeight) / 2 + y
    data class Region(val left: Int, val top: Int, val right: Int, val bottom: Int, val sample: Int)

    /** Round outward so no part of the visible source is lost. */
    fun region(): Region {
        val l = floor(-left / scale).toInt().coerceIn(0, sourceWidth - 1)
        val t = floor(-top / scale).toInt().coerceIn(0, sourceHeight - 1)
        val r = ceil((width - left) / scale).toInt().coerceIn(l + 1, sourceWidth)
        val b = ceil((height - top) / scale).toInt().coerceIn(t + 1, sourceHeight)
        var sample = 1
        while (true) {
            val w = (r - l + sample - 1) / sample
            val h = (b - t + sample - 1) / sample
            if (w <= 4096 && h <= 4096 && w.toLong() * h <= 4_000_000L) break
            sample *= 2
        }
        return Region(l, t, r, b, sample)
    }

    fun screenX(pixel: Int) = left + scale * pixel
    fun screenY(pixel: Int) = top + scale * pixel
}

internal fun diagramSample(width: Int, height: Int, large: Boolean): Int {
    val limit = if (!large) 1024 else if (width.toLong() * height > 12_000_000L) 2048 else 4096
    var sample = 1
    while (maxOf(width, height) > limit * sample || width.toLong() * height > 12_000_000L * sample * sample) sample *= 2
    return sample
}
