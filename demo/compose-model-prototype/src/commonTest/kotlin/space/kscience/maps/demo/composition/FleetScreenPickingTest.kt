@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package space.kscience.maps.demo.composition

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.luminance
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
import kotlin.test.assertNotNull
import kotlin.test.fail

class FleetScreenPickingTest {
    @Test
    fun mapClicksResolveVisibleOwnersAndLinkOnlyMapAToTheList() = runTest {
        var state = JsonObject(emptyMap())
        val vehicle = Color(0xFF147D92)
        val alternate = Color(0xFFB54B3A)
        val selected = Color(0xFFD64C55)
        val route = Color(0xFF91B9AE)

        fun pane(id: String) = state["panes"]?.jsonObject?.get(id)?.jsonObject
        fun marker(id: String) = pane(id)?.get("firstVehicle")?.jsonObject?.let { Offset(it.number("x"), it.number("y")) }
        fun selection(id: String) = pane(id)?.get("selection")?.jsonPrimitive?.contentOrNull
        fun row() = state["listSelection"]?.jsonPrimitive?.contentOrNull
        fun rect(id: String) = state.getValue("rects").jsonObject.getValue(id).jsonObject.let {
            val x = it.number("x")
            val y = it.number("y")
            Rect(x, y, x + it.number("width"), y + it.number("height"))
        }

        ImageComposeScene(width = 1080, height = 720) {
            PrototypeApp { state = Json.parseToJsonElement(it).jsonObject }
        }.use { scene ->
            suspend fun awaitFrame(description: String, ready: (PixelMap) -> Boolean) {
                repeat(150) {
                    val image = scene.render()
                    try {
                        if (ready(image.toComposeImageBitmap().toPixelMap())) return
                    } finally {
                        image.close()
                    }
                    withContext(Dispatchers.Default) { delay(16) } // FeatureCanvas samples on the real clock.
                }
                fail("Did not render $description: $state")
            }
            fun click(point: Offset) {
                scene.sendPointerEvent(PointerEventType.Press, point,
                    buttons = PointerButtons(isPrimaryPressed = true), button = PointerButton.Primary)
                scene.sendPointerEvent(PointerEventType.Release, point, button = PointerButton.Primary)
            }

            var start: Offset? = null
            awaitFrame("both markers and route-0") { pixels ->
                if (pixels.at(marker("A")) != vehicle || pixels.at(marker("B")) != alternate) false
                else {
                    // route-0 starts farther west than either of the other sample routes.
                    start = pixels.firstColor(rect("mapA"), route)
                    start != null
                }
            }
            val a = assertNotNull(marker("A"))
            val b = assertNotNull(marker("B"))
            val end = assertNotNull(start)
            val beside = end - Offset(6f, 0f)
            val nearEnd = Rect(end - Offset(3f, 16f), end + Offset(16f, 16f))

            click(b)
            awaitFrame("vehicle on B only") { selection("B") == "vehicle-0" && selection("A") == null && it.at(b) == selected }
            click(a)
            awaitFrame("vehicle on A") { row() == "vehicle-0" && selection("A") == "vehicle-0" && it.at(a) == selected }
            click(beside)
            awaitFrame("route on A, vehicle on B") {
                selection("A") == "route-0" && row() == null && selection("B") == "vehicle-0" &&
                    it.at(a) == vehicle && it.at(b) == selected && it.firstColor(nearEnd, selected) != null
            }
            click(rect("routesA").center)
            awaitFrame("route hidden") {
                pane("A")?.get("routesVisible") == JsonPrimitive(false) && selection("A") == null &&
                    it.firstColor(nearEnd, selected) == null && it.firstColor(nearEnd, route) == null
            }
            click(a)
            awaitFrame("vehicle selected before probing the hidden route") { row() == "vehicle-0" && it.at(a) == selected }
            click(beside)
            awaitFrame("miss clears A only") {
                selection("A") == null && row() == null && selection("B") == "vehicle-0" && it.at(a) == vehicle
            }

            click(rect("switchB").center)
            awaitFrame("vehicle list") { state.getValue("showList") == JsonPrimitive(true) && "list" in state.getValue("rects").jsonObject }
            val firstRowStripe = rect("list").topLeft + Offset(14f, 26f)
            // Hover and press tint the row; compare the selection stripe to the adjacent empty gutter.
            fun PixelMap.firstRowHighlighted(): Boolean {
                val x = firstRowStripe.x.toInt()
                val y = firstRowStripe.y.toInt()
                return this[x, y].luminance() + 0.25f < this[x + 6, y].luminance()
            }
            click(firstRowStripe)
            awaitFrame("first row highlights its marker") {
                row() == "vehicle-0" && selection("A") == "vehicle-0" && it.firstRowHighlighted() && it.at(a) == selected
            }
            click(rect("routesA").center)
            awaitFrame("route visible") { it.firstColor(nearEnd, route) != null }
            click(beside)
            awaitFrame("route clears the visible row") {
                selection("A") == "route-0" && row() == null && !it.firstRowHighlighted() && it.at(a) == vehicle
            }
        }
    }
}

private fun JsonObject.number(name: String): Float = getValue(name).jsonPrimitive.float

private fun PixelMap.at(p: Offset?): Color? = if (p != null && p.x >= 0 && p.y >= 0 && p.x < width && p.y < height) {
    this[p.x.toInt(), p.y.toInt()]
} else null

private fun PixelMap.firstColor(rect: Rect, color: Color): Offset? {
    for (x in rect.left.toInt() until rect.right.toInt()) {
        for (y in rect.top.toInt() until rect.bottom.toInt()) {
            if (this[x, y] == color) return Offset(x + 0.5f, y + 0.5f)
        }
    }
    return null
}
