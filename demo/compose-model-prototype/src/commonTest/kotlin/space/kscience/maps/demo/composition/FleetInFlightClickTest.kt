@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package space.kscience.maps.demo.composition

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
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
import space.kscience.maps.demo.model.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.fail

class FleetInFlightClickTest {
    @Test fun moveWithoutRedraw() = checkGesture(Change.Move, repaint = false)
    @Test fun moveWithRedraw() = checkGesture(Change.Move, repaint = true)
    @Test fun removeWithoutRedraw() = checkGesture(Change.Remove, repaint = false)
    @Test fun removeWithRedraw() = checkGesture(Change.Remove, repaint = true)
    @Test fun replaceWithSameIdWhilePressed() = checkGesture(Change.Replace, repaint = true)
    @Test fun moveStillUnderPointer() = checkGesture(Change.SmallMove, repaint = true)

    private enum class Change { Move, SmallMove, Remove, Replace }

    private fun checkGesture(change: Change, repaint: Boolean) = runTest {
        val car = sampleFleet().vehicles.first().copy(status = VehicleStatus.MOVING)
        val p = car.position
        val road = Route("route-0", RouteGeometry(listOf(
            p.copy(longitudeDegrees = p.longitudeDegrees - 0.05), p.copy(longitudeDegrees = p.longitudeDegrees + 0.05),
        )))
        val model = FleetModel(FleetSnapshot(0, listOf(car), listOf(road)))
        val presentation = FleetPresentation("fleet", model, backgroundScope)
        val link = FleetSelectionLink("fleet", model)
        val a = FleetView()
        val b = FleetView(ViewAppearance(alternate = true))
        fun publish() {
            // Drive the real adapters synchronously, independently of when the scene next draws.
            link.reconcile(model.snapshot)
            val data = presentation.projection.prepare(model.snapshot)
            a.apply(data, link.selection.value)
            b.apply(data)
        }
        publish()
        val rects = mutableStateMapOf<String, JsonObject>()
        val panes = mutableStateMapOf<String, JsonObject>()
        val vehicle = DomainRef("fleet", EntityKind.VEHICLE, car.id)
        val route = DomainRef("fleet", EntityKind.ROUTE, road.id)
        val markerColor = Color(0xFF147D92)
        val roadColor = Color(0xFF91B9AE)
        try {
            ImageComposeScene(width = 960, height = 520) {
                TwoPanes(Modifier.fillMaxSize()) {
                    PaneSlot("A", true, a, presentation, 10.3f, {}, {}, rects, panes) { ref ->
                        link.pick(ref)
                        a.select(link.selection.value)
                    }
                    PaneSlot("B", true, b, presentation, 10.3f, {}, {}, rects, panes)
                }
            }.use { scene ->
                fun press(at: Offset) = scene.sendPointerEvent(PointerEventType.Press, at,
                    buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
                fun release(at: Offset) = scene.sendPointerEvent(PointerEventType.Release, at, button = PointerButton.Primary)
                fun click(at: Offset) { press(at); release(at) }
                suspend fun frame(description: String, ready: (PixelMap) -> Boolean) {
                    repeat(100) {
                        val image = scene.render()
                        try { if (ready(image.toComposeImageBitmap().toPixelMap())) return } finally { image.close() }
                        withContext(Dispatchers.Default) { delay(16) }
                    }
                    fail("Missing frame: $description")
                }
                fun first(id: String) = panes[id]?.get("firstVehicle")?.jsonObject?.let {
                    Offset(it.getValue("x").jsonPrimitive.float, it.getValue("y").jsonPrimitive.float)
                }
                fun PixelMap.at(pos: Offset) = this[pos.x.toInt(), pos.y.toInt()]
                frame("initial markers") { pixels ->
                    first("A")?.let { pixels.at(it) } == markerColor &&
                        first("B")?.let { pixels.at(it) } == Color(0xFFB54B3A)
                }
                val old = assertNotNull(first("A"))
                click(assertNotNull(first("B")) + Offset(20f, 0f))
                assertEquals(route, b.selection.value)
                press(old)
                when (change) {
                    Change.Move -> repeat(200) { model.advance() }
                    Change.SmallMove -> repeat(27) { model.advance() }
                    Change.Remove, Change.Replace -> model.removeVehicle(car.id)
                }
                publish()
                if (change == Change.SmallMove) {
                    // This pixel was outside the initial 7 dp marker; the original center is still inside.
                    frame("moved marker still covering the press") {
                        it.at(old + Offset(2f, -9f)) == markerColor && it.at(old) == markerColor
                    }
                    release(old)
                    assertEquals(vehicle, link.selection.value)
                    assertEquals(route, b.selection.value)
                    return@use
                }
                if (repaint) frame("road exposed under held pointer") { it.at(old) == roadColor }
                if (change == Change.Replace) {
                    model.reset()
                    publish()
                    frame("new marker with original ID and position") { it.at(old) == markerColor }
                }
                release(old)
                assertNull(link.selection.value, "The old press must not select a different painted target")

                if (change == Change.Replace) {
                    click(old)
                    assertEquals(vehicle, link.selection.value)
                } else {
                    frame("road ready for a fresh click") { it.at(old) == roadColor }
                    click(old)
                    assertEquals(route, link.selection.value)
                    if (change == Change.Move) {
                        var moved: Offset? = null
                        frame("moved vehicle") { pixels ->
                            moved = pixels.firstMarkerPixel(rects.getValue("mapA"), markerColor)
                            moved != null
                        }
                        click(assertNotNull(moved))
                        assertEquals(vehicle, link.selection.value)
                    }
                }
                assertEquals(route, b.selection.value)
            }
        } finally {
            a.close()
            b.close()
            presentation.close()
        }
    }

    private fun PixelMap.firstMarkerPixel(map: JsonObject, color: Color): Offset? {
        fun coordinate(name: String) = map.getValue(name).jsonPrimitive.float.toInt()
        val xRange = coordinate("x") until coordinate("x") + coordinate("width")
        val yRange = coordinate("y") until coordinate("y") + coordinate("height")
        for (y in yRange) for (x in xRange) {
            if (this[x, y] == color) return Offset(x + 0.5f, y + 0.5f)
        }
        return null
    }
}
