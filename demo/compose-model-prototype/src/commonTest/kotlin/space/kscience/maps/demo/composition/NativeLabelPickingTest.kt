@file:OptIn(ExperimentalFeatureBindingApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

package space.kscience.maps.demo.composition

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import space.kscience.attributes.Attributes
import space.kscience.maps.compose.MapCanvasState
import space.kscience.maps.compose.MapView
import space.kscience.maps.compose.WebMercatorSpace
import space.kscience.maps.coordinates.Gmc
import space.kscience.maps.features.*
import kotlin.test.*

class NativeLabelPickingTest {
    @Test
    fun changedCameraDoesNotClickThroughALineBeforeRedraw() {
        val store = FeatureStore(WebMercatorSpace)
        val layer = FeatureBinding<Gmc, String>(store, "roads")
        val picker = FeaturePicker(store)
        val center = Gmc.ofDegrees(55.75, 37.60)
        val road = FeaturePart("street", "line")
        layer.replace(listOf(
            FeaturePart("station", "marker") to CircleFeature(WebMercatorSpace, center, 12.dp),
            road to LineFeature(WebMercatorSpace, Gmc.ofDegrees(55.75, 37.598), Gmc.ofDegrees(55.75, 37.602),
                Attributes<Feature<Gmc>> { ZAttribute(1f) }),
        ))
        lateinit var state: MapCanvasState
        ImageComposeScene(width = 100, height = 100) {
            state = MapCanvasState.remember(initialViewPoint = WebMercatorSpace.ViewPoint(center, 14f))
            MapView(state, picker, Modifier.fillMaxSize())
        }.use { scene ->
            scene.render().close()
            assertEquals(road, layer.pick(picker, Offset(50f, 50f)))
            state.viewPoint = WebMercatorSpace.ViewPoint(center, 13f)
            assertNull(picker.pick(Offset(50f, 50f)))
            scene.render().close()
            assertEquals(road, layer.pick(picker, Offset(50f, 50f)))
        }
    }

    @Test
    fun pickUsesTheRenderedSelectorBranchAndInheritedVisibility() {
        val store = FeatureStore(WebMercatorSpace)
        val layer = FeatureBinding<Gmc, String>(store, "stations")
        val picker = FeaturePicker(store)
        val center = Gmc.ofDegrees(55.75, 37.60)
        val below = FeaturePart("base", "marker")
        val adaptive = FeaturePart("north", "marker")
        var calls = 0
        layer.replace(listOf(
            below to CircleFeature(WebMercatorSpace, center, 30.dp),
            adaptive to FeatureSelector(WebMercatorSpace, Attributes<Feature<Gmc>> { ZAttribute(2f) }) { zoom ->
                calls++
                CircleFeature(WebMercatorSpace, center, if (zoom >= 14f) 22.dp else 5.dp)
            },
        ))
        store.group("overlay") {
            group("hidden", Attributes<Feature<Gmc>> { VisibleAttribute(false) }) {
                circle(center, 40.dp, Attributes<Feature<Gmc>> { ZAttribute(9f) }, "invisible")
            }
        }
        for ((zoom, expected) in listOf(12.5f to below, 14f to adaptive)) {
            ImageComposeScene(width = 100, height = 100) {
                val state = MapCanvasState.remember(initialViewPoint = WebMercatorSpace.ViewPoint(center, zoom))
                MapView(state, picker, Modifier.fillMaxSize())
            }.use { scene ->
                scene.render().close()
                val afterDraw = calls
                assertEquals(expected, layer.pick(picker, Offset(65f, 50f)))
                assertEquals(afterDraw, calls, "Picking must not evaluate the selector again")
            }
        }
    }

    @Test
    fun pointerOnRenderedTextAndMarkerResolvesDifferentPartsOfNorth() {
        val store = FeatureStore(WebMercatorSpace)
        val layer = FeatureBinding<Gmc, String>(store, "sensors")
        val picker = FeaturePicker(store)
        val center = Gmc.ofDegrees(55.75, 37.60)
        val marker = FeaturePart("north", "marker")
        val label = FeaturePart("north", "label")
        var legacyMarkerClicks = 0
        layer.replace(listOf(
            marker to CircleFeature(WebMercatorSpace, center, 24.dp, Attributes<Feature<Gmc>> {
                ClickListenerAttribute.add(MouseListener { _, _ -> legacyMarkerClicks++ })
            }),
            label to TextFeature(WebMercatorSpace, center, "North", Attributes<Feature<Gmc>> { ZAttribute(1f) }) {},
        ))
        val clicks = mutableListOf<FeaturePart<String>?>()
        assertNull(picker.pick(Offset.Zero))
        ImageComposeScene(width = 180, height = 96) {
            val state = MapCanvasState.remember(
                config = ViewConfig(zoomOnDoubleClick = false, onClick = MouseListener { event, _ ->
                    clicks.add(layer.pick(picker, event.changes.first().position))
                }),
                initialViewPoint = WebMercatorSpace.ViewPoint(center, 14f),
            )
            MapView(state, picker, Modifier.fillMaxSize())
        }.use { scene ->
            val image = scene.render()
            try {
                val pixels = image.toComposeImageBitmap().toPixelMap()
                val mark = Offset(80.5f, 48.5f)
                assertEquals(Color.Red, pixels[80, 48])
                // Locate actual glyph ink in the quadrant where the label covers the marker.
                val ink = (49 until 63).firstNotNullOfOrNull { y ->
                    (91 until 105).firstOrNull { x ->
                        pixels[x, y].let { it.alpha > 0.9f && it.red < 0.4f }
                    }?.let { x -> Offset(x + 0.5f, y + 0.5f) }
                }
                assertNotNull(ink, "No label ink in the rendered frame")
                for (pos in listOf(mark, ink, Offset(4f, 4f))) {
                    scene.sendPointerEvent(PointerEventType.Press, pos,
                        buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
                    scene.sendPointerEvent(PointerEventType.Release, pos, button = PointerButton.Primary)
                }
                assertEquals(listOf(marker, label, null), clicks)
                // The opt-in pick didn't consume either click inside the listener's circle.
                assertEquals(2, legacyMarkerClicks)
            } finally {
                image.close()
            }
        }
        assertNull(picker.pick(Offset(80.5f, 48.5f)))
    }
}
