package com.example.mediapreview.ui.viewer

import org.junit.Assert.assertEquals
import org.junit.Test

class CropMathTest {

    @Test
    fun computeFittedImageBounds_centersLandscapeImageInPortraitContainer() {
        val bounds = computeFittedImageBounds(
            containerWidth = 500f,
            containerHeight = 1000f,
            bitmapWidth = 2000,
            bitmapHeight = 1000,
        )
        assertEquals(0f, bounds.left, 0.01f)
        assertEquals(500f, bounds.right, 0.01f)
        assertEquals(375f, bounds.top, 0.01f)
        assertEquals(625f, bounds.bottom, 0.01f)
    }

    @Test
    fun fitAspectRatioInBounds_fitsSquareCentered() {
        val imageBounds = CropBounds(0f, 100f, 400f, 900f)
        val square = fitAspectRatioInBounds(imageBounds, 1f)
        assertEquals(400f, square.width, 0.01f)
        assertEquals(400f, square.height, 0.01f)
        assertEquals(300f, square.top, 0.01f)
        assertEquals(700f, square.bottom, 0.01f)
    }

    @Test
    fun mapCropBoundsToBitmapPixels_mapsNormalizedSelectionAccurately() {
        val imageBounds = CropBounds(100f, 200f, 500f, 600f)
        val crop = CropBounds(200f, 300f, 400f, 500f) // center 50%
        val px = mapCropBoundsToBitmapPixels(crop, imageBounds, bitmapWidth = 1000, bitmapHeight = 800)

        assertEquals(250, px.left)
        assertEquals(200, px.top)
        assertEquals(500, px.width)
        assertEquals(400, px.height)
    }
}
