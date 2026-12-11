@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, ExperimentalFeatureBindingApi::class)

package space.kscience.maps.demo.composition

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import space.kscience.attributes.Attributes
import space.kscience.maps.compose.MapCanvasState
import space.kscience.maps.compose.MapView
import space.kscience.maps.compose.WebMercatorSpace
import space.kscience.maps.coordinates.Gmc
import space.kscience.maps.features.*
import kotlin.test.Test
import kotlin.test.assertEquals

class RoutePickingTest {
    private val west = Gmc.ofDegrees(55.75, 37.597)
    private val center = Gmc.ofDegrees(55.75, 37.6)
    private val east = Gmc.ofDegrees(55.75, 37.603)

    @Test
    fun paintedWidthExtendsOutsideGeographicBoundsButStopsAtTheEndpoint() {
        frames(listOf(west, east), widthPx = 14f, radiusDp = 1f) { state, density, probe ->
            val middle = state.toOffset(center, density)
            probe(middle + Offset(0f, 5f), true, true)
            probe(middle + Offset(0f, 9f), false, false)
            val end = state.toOffset(east, density)
            probe(end - Offset(3f, 0f), true, true)
            probe(end + Offset(4f, 0f), false, false)
        }
    }

    @Test
    fun thinRouteHasADensityScaledClickRadiusIncludingAtTheEndpoint() {
        frames(listOf(west, east), widthPx = 2f, radiusDp = null) { state, density, probe ->
            val middle = state.toOffset(center, density)
            val end = state.toOffset(east, density)
            val scale = density.density
            for ((dp, hit) in listOf(8f to true, 12f to false)) {
                probe(middle + Offset(0f, dp * scale), false, hit)
                probe(end + Offset(dp * scale, 0f), false, hit)
            }
        }
    }

    @Test
    fun bendUsesFiniteSegmentsRatherThanTheirInfiniteExtensions() {
        val southEast = Gmc.ofDegrees(55.748, 37.603)
        frames(listOf(west, center, center, southEast), widthPx = 6f, radiusDp = 2f) { state, density, probe ->
            val bend = state.toOffset(center, density)
            val end = state.toOffset(southEast, density)
            probe(bend - Offset(2f, 0f), true, true)
            probe((bend + end) / 2f, true, true)
            // Inside the route's bounding box, on the extension of the first segment only.
            probe(Offset((bend.x + end.x) / 2f, bend.y + 1f), false, false)
        }
    }

    private fun frames(
        points: List<Gmc>,
        widthPx: Float,
        radiusDp: Float?,
        checkFrame: (MapCanvasState, Density, (Offset, Boolean, Boolean) -> Unit) -> Unit,
    ) {
        val store = FeatureStore(WebMercatorSpace)
        val route = MultiLineFeature(WebMercatorSpace, points, Attributes<Feature<Gmc>> {
            ColorAttribute(Color.Magenta)
            StrokeAttribute(widthPx)
            if (radiusDp != null) ClickRadius(radiusDp)
        })
        store.feature("route", route)
        val picker = FeaturePicker(store)
        for (scale in listOf(1f, 2f)) {
            val density = Density(scale)
            val size = (240 * scale).toInt()
            for (zoom in listOf(14f, 15.25f)) {
                lateinit var state: MapCanvasState
                ImageComposeScene(width = size, height = size, density = density) {
                    state = MapCanvasState.remember(initialViewPoint = WebMercatorSpace.ViewPoint(center, zoom))
                    MapView(state, picker, Modifier.fillMaxSize())
                }.use { scene ->
                    scene.render().close()
                    val image = scene.render()
                    try {
                        val pixels = image.toComposeImageBitmap().toPixelMap()
                        checkFrame(state, density) { p, painted, hit ->
                            val x = p.x.toInt()
                            val y = p.y.toInt()
                            val at = "($x,$y), zoom=$zoom, density=$scale"
                            assertEquals(painted, pixels[x, y] == Color.Magenta, "stroke at $at")
                            assertEquals(hit, picker.pick(Offset(x + 0.5f, y + 0.5f))?.resolve() === route, "pick at $at")
                        }
                    } finally {
                        image.close()
                    }
                }
            }
        }
    }
}
