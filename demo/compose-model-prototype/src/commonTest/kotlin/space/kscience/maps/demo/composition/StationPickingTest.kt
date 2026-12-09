@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package space.kscience.maps.demo.composition

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.use
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail

class StationPickingTest {
    @Test
    fun overlappingNorthSelectsThePaintedLayerFromMarkerAndLabel() = runTest {
        var state = JsonObject(emptyMap())
        ImageComposeScene(width = 960, height = 640) {
            SourcesScreen { state = Json.parseToJsonElement(it).jsonObject }
        }.use { scene ->
            fun target(id: String): Offset {
                val p = state.getValue("targets").jsonObject.getValue(id).jsonObject
                return Offset(p.getValue("x").jsonPrimitive.float, p.getValue("y").jsonPrimitive.float)
            }
            fun selected(id: String): Boolean {
                val rows = state["rows"]?.jsonObject ?: return false
                return rows.size == 4 && rows.all { (key, value) -> value.jsonPrimitive.boolean == (key == id) }
            }
            suspend fun awaitFrame(description: String, ready: (PixelMap) -> Boolean) {
                repeat(150) {
                    val image = scene.render()
                    try {
                        if (ready(image.toComposeImageBitmap().toPixelMap())) return
                    } finally {
                        image.close()
                    }
                    // The feature canvas samples its store on a real clock, not the test scheduler.
                    withContext(Dispatchers.Default) { delay(16) }
                }
                fail("Did not render $description: $state")
            }
            fun click(p: Offset) {
                scene.sendPointerEvent(PointerEventType.Press, p,
                    buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
                scene.sendPointerEvent(PointerEventType.Release, p, button = PointerButton.Primary)
            }

            awaitFrame("both sources") { state["targets"]?.jsonObject?.containsKey("row:west:south") == true }
            val marker = target("marker:east:north")
            assertEquals(marker, target("marker:west:north"))
            // Inside the left padding of both labels, away from their text and the marker.
            val label = marker + Offset(18f, 0f)
            suspend fun checkNorth(top: StationSource) {
                awaitFrame("${top.title} marker") { it[marker.x.toInt(), marker.y.toInt()] == top.color }
                for (point in listOf(marker, label)) {
                    click(target("row:west:south"))
                    awaitFrame("unselected north label") {
                        selected("west:south") && it[label.x.toInt(), label.y.toInt()] == Color.White
                    }
                    click(point)
                    awaitFrame("selected ${top.title} north label and row") {
                        selected("${top.id}:north") && it[label.x.toInt(), label.y.toInt()] == top.color
                    }
                }
            }
            checkNorth(StationSource.East)
            click(target("toggle:east"))
            checkNorth(StationSource.West)
            click(target("toggle:east"))
            checkNorth(StationSource.East)

            val westSouth = target("marker:west:south")
            for (shown in listOf(false, true)) {
                click(target("toggle:west"))
                awaitFrame("West layer visible=$shown") {
                    (it[westSouth.x.toInt(), westSouth.y.toInt()] == StationSource.West.color) == shown
                }
            }
            // West was attached last, but East is still painted on top of it.
            checkNorth(StationSource.East)
        }
    }
}
