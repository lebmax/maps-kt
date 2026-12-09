@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, ExperimentalFeatureBindingApi::class)

package space.kscience.maps.demo.composition

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.use
import space.kscience.attributes.Attributes
import space.kscience.maps.compose.MapCanvasState
import space.kscience.maps.compose.MapView
import space.kscience.maps.compose.WebMercatorSpace
import space.kscience.maps.coordinates.Gmc
import space.kscience.maps.features.*
import kotlin.test.Test
import kotlin.test.assertEquals

class PolygonPickingTest {
    @Test
    fun concaveFillMatchesPicksOnBothSidesOfClosingEdgeAfterZoom() {
        fun geo(x: Double, y: Double) = Gmc.ofDegrees(55.75 + y * 0.001, 37.6 + x * 0.002)
        // The cap of the narrow arm is the implicit last-to-first segment.
        val ring = listOf(geo(0.0, 3.0), geo(0.0, 0.0), geo(3.0, 0.0),
            geo(3.0, 1.0), geo(1.0, 1.0), geo(1.0, 3.0))
        val probes = listOf(geo(0.5, 2.85) to true, geo(0.5, 3.15) to false,
            geo(2.0, 0.5) to true, geo(2.0, 2.0) to false)
        for (points in listOf(ring, ring.reversed())) {
            val store = FeatureStore(WebMercatorSpace)
            store.feature("zone", PolygonFeature(WebMercatorSpace, points,
                Attributes<Feature<Gmc>> { ColorAttribute(Color.Magenta) }))
            val picker = FeaturePicker(store)
            val center = geo(1.5, 1.5)
            lateinit var state: MapCanvasState
            ImageComposeScene(width = 240, height = 240) {
                state = MapCanvasState.remember(initialViewPoint = WebMercatorSpace.ViewPoint(center, 14f))
                MapView(state, picker, Modifier.fillMaxSize())
            }.use { scene ->
                scene.render().close()
                for (zoom in listOf(14f, 15.25f)) {
                    state.viewPoint = WebMercatorSpace.ViewPoint(center, zoom)
                    val image = scene.render()
                    try {
                        val pixels = image.toComposeImageBitmap().toPixelMap()
                        for ((point, inside) in probes) {
                            val dp = with(state) { point.toDpOffset() }
                            val x = dp.x.value.toInt()
                            val y = dp.y.value.toInt()
                            assertEquals(inside, pixels[x, y] == Color.Magenta, "fill at ($x,$y), zoom $zoom")
                            assertEquals(inside, picker.pick(Offset(x + 0.5f, y + 0.5f)) != null,
                                "pick at ($x,$y), zoom $zoom")
                        }
                    } finally {
                        image.close()
                    }
                }
            }
        }
    }
}
