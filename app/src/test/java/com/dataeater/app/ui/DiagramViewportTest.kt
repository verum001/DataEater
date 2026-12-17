package com.dataeater.app.ui

import org.junit.Assert.*
import org.junit.Test

class DiagramViewportTest {
    @Test fun enlargedDrawingsRetainDenseLines() {
        assertEquals(1, diagramSample(2800, 1979, true))
        assertEquals(1, diagramSample(3900, 2300, true))
        assertEquals(2, diagramSample(1100, 8192, true))
        assertEquals(4, diagramSample(2800, 1979, false))
    }

    @Test fun fitAndPanStopAtPageEdges() {
        val fit = DiagramViewport(1000, 1800, 2800, 1960, 1f, 450f, 1000f)
        assertEquals(0f, fit.left, 0.01f)
        assertEquals(550f, fit.top, 0.01f)
        val zoom = fit.copy(zoom = 6f, panX = 9999f, panY = -9999f)
        assertEquals(0f, zoom.left, 0.01f)
        assertEquals(1800f, zoom.top + zoom.pageHeight, 0.01f)
        assertEquals(0, zoom.region().left)
        assertEquals(1960, zoom.region().bottom)
    }

    @Test fun viewportStaysWithinSourceAndPixelBudget() {
        for (zoom in listOf(1f, 2.3f, 8f, 16f)) for (offset in listOf(-90000f, 0f, 530.8f, 90000f)) {
            val view = DiagramViewport(1080, 1820, 8192, 5789, zoom, offset, -offset)
            val r = view.region()
            assertTrue(r.left in 0 until r.right && r.right <= 8192)
            assertTrue(r.top in 0 until r.bottom && r.bottom <= 5789)
            assertTrue(view.screenX(r.left) <= maxOf(0f, view.left) + 0.01f)
            assertTrue(view.screenY(r.bottom) >= minOf(1820f, view.top + view.pageHeight) - 0.01f)
            assertTrue((r.right - r.left).toLong() * (r.bottom - r.top) <= 4_000_000L * r.sample * r.sample)
            if (zoom >= 8f) assertEquals(1, r.sample)
        }
        assertEquals(4, diagramSample(8192,5789,true))
        assertEquals(8, diagramSample(8192,5789,false))
    }

    @Test fun adaptivePhonePreparation() {
        val renderer = com.dataeater.app.builder.MobileReviewPdf
        assertEquals(4096, renderer.targetEdge(600,800,"Connection diagram"))
        assertEquals(3200, renderer.targetEdge(600,800,"1234\n".repeat(12)))
        assertEquals(2400, renderer.targetEdge(600,800,"Overview"))
    }
}
