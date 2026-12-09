@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package space.kscience.maps.demo.composition

import androidx.compose.material.MaterialTheme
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
import space.kscience.maps.demo.model.MonitoringModel
import space.kscience.maps.demo.model.MonitoringSnapshot
import space.kscience.maps.demo.model.Position
import space.kscience.maps.demo.model.Sensor
import space.kscience.maps.demo.model.SiteId
import space.kscience.maps.demo.model.SiteKind
import space.kscience.maps.demo.model.Zone
import space.kscience.maps.demo.model.ZoneRing
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.test.fail

class MonitoringScreenPickingTest {
    @Test
    fun picksSensorAndConcaveZoneFromRenderedScreenAndRepaintsAfterRemoval() = runTest {
        val model = monitoringModel()
        val sensorId = SiteId(SiteKind.SENSOR, "north")
        val zoneId = SiteId(SiteKind.ZONE, "north")
        val sensorColor = Color(0xFF186A83)
        val selectedSensorColor = Color(0xFFB54B3A)
        val zoneColor = Color(0xFFABD1CA)
        val selectedZoneColor = Color(0xFFE7AD53)
        var state = JsonObject(emptyMap())

        ImageComposeScene(width = 1024, height = 768) {
            MaterialTheme {
                MonitoringScreen(model) { state = Json.parseToJsonElement(it).jsonObject }
            }
        }.use { scene ->
            fun selectedAs(id: SiteId): Boolean =
                state["selectedKind"]?.jsonPrimitive?.content == id.kind.name &&
                    state["selectedId"]?.jsonPrimitive?.content == id.id

            fun selectionIsEmpty(): Boolean =
                state["selectedKind"] == JsonNull && state["selectedId"] == JsonNull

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

            fun click(point: Offset) {
                scene.sendPointerEvent(
                    PointerEventType.Press,
                    point,
                    buttons = PointerButtons(isPrimaryPressed = true),
                    button = PointerButton.Primary,
                )
                scene.sendPointerEvent(PointerEventType.Release, point, button = PointerButton.Primary)
            }

            var sensorPoint: Offset? = null
            var nearbyFillPoint: Offset? = null
            var notchPoint: Offset? = null
            var nearbyFillIsZone = false
            var notchIsEmpty = false
            awaitFrame("initial sensor and zone pixels") { pixels ->
                val marker = findColorBounds(pixels, sensorColor)
                val fill = findColorBounds(pixels, zoneColor)
                if (state["sensors"]?.jsonPrimitive?.int != 1 ||
                    state["zones"]?.jsonPrimitive?.int != 1 || marker == null || fill == null
                ) {
                    false
                } else {
                    val center = marker.center
                    val nearbyFill = center + Offset(15f, 0f)
                    val notch = Offset(
                        (fill.left + 0.5f + (fill.right - fill.left) * 0.75f).toInt() + 0.5f,
                        (fill.top + 0.5f + (fill.bottom - fill.top) * 0.25f).toInt() + 0.5f,
                    )
                    sensorPoint = center
                    nearbyFillPoint = nearbyFill
                    notchPoint = notch
                    nearbyFillIsZone = pixels[nearbyFill.x.toInt(), nearbyFill.y.toInt()] == zoneColor
                    notchIsEmpty = pixels[notch.x.toInt(), notch.y.toInt()] != zoneColor
                    true
                }
            }

            val marker = assertNotNull(sensorPoint, "North sensor marker was not found in the screenshot")
            val fillPoint = assertNotNull(nearbyFillPoint, "No nearby zone-fill pixel outside the marker")
            val notch = assertNotNull(notchPoint, "Concave-notch probe was not computed")
            assertTrue(nearbyFillIsZone, "Marker center + (15, 0) must be inside the rendered zone fill")
            assertTrue(notchIsEmpty, "The concave-notch probe must be outside the rendered zone fill")

            click(marker)
            awaitFrame("SENSOR:north at its marker") { pixels ->
                selectedAs(sensorId) && pixels[marker.x.toInt(), marker.y.toInt()] == selectedSensorColor
            }

            click(fillPoint)
            awaitFrame("ZONE:north beside its marker") { pixels ->
                selectedAs(zoneId) && pixels[fillPoint.x.toInt(), fillPoint.y.toInt()] == selectedZoneColor
            }

            click(notch)
            awaitFrame("empty selection in the concave notch") { pixels ->
                selectionIsEmpty() && pixels[fillPoint.x.toInt(), fillPoint.y.toInt()] == zoneColor
            }

            click(marker)
            awaitFrame("SENSOR:north before removal") { pixels ->
                selectedAs(sensorId) && pixels[marker.x.toInt(), marker.y.toInt()] == selectedSensorColor
            }

            model.remove(sensorId)
            assertTrue(model.snapshot.sensors.isEmpty(), "The fixture sensor should be removed")
            awaitFrame("zone repaint after sensor removal") { pixels ->
                state["sensors"]?.jsonPrimitive?.int == 0 && selectionIsEmpty() &&
                    pixels[marker.x.toInt(), marker.y.toInt()] == zoneColor
            }

            click(marker)
            awaitFrame("ZONE:north at the removed sensor's former position") { pixels ->
                selectedAs(zoneId) && pixels[marker.x.toInt(), marker.y.toInt()] == selectedZoneColor
            }
        }
    }

    private fun monitoringModel(): MonitoringModel {
        fun point(x: Double, y: Double) = Position(
            latitudeDegrees = 55.8 + y * 0.002,
            longitudeDegrees = 37.6 + x * 0.002,
        )

        val zone = Zone(
            id = "north",
            name = "North zone",
            ring = ZoneRing(
                listOf(
                    point(0.0, 3.0),
                    point(0.0, 0.0),
                    point(3.0, 0.0),
                    point(3.0, 1.0),
                    point(1.0, 1.0),
                    point(1.0, 3.0),
                ),
            ),
        )
        val sensor = Sensor("north", "North sensor", point(0.5, 2.5), 18.0)
        return MonitoringModel(MonitoringSnapshot(0, listOf(sensor), listOf(zone)))
    }

    private data class ColorBounds(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val center: Offset
            get() = Offset((left + right + 1) / 2f, (top + bottom + 1) / 2f)
    }

    private fun findColorBounds(pixels: PixelMap, color: Color): ColorBounds? {
        var left = pixels.width
        var top = pixels.height
        var right = -1
        var bottom = -1
        for (y in 0 until pixels.height) {
            for (x in 0 until pixels.width) {
                if (pixels[x, y] == color) {
                    left = minOf(left, x)
                    top = minOf(top, y)
                    right = maxOf(right, x)
                    bottom = maxOf(bottom, y)
                }
            }
        }
        return if (right < left || bottom < top) null else ColorBounds(left, top, right, bottom)
    }

}
