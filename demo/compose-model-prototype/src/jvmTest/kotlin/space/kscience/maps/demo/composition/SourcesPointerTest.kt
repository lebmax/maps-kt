@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class)

package space.kscience.maps.demo.composition

import androidx.compose.ui.awt.ComposePanel
import androidx.compose.ui.graphics.toArgb
import java.awt.AWTEvent
import java.awt.GraphicsEnvironment
import java.awt.Point
import java.awt.Robot
import java.awt.Toolkit
import java.awt.event.AWTEventListener
import java.awt.event.InputEvent
import java.awt.event.MouseEvent
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.swing.JFrame
import javax.swing.SwingUtilities
import javax.swing.WindowConstants
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assume.assumeTrue

class SourcesPointerTest {
    @Test
    fun pointerInputSelectsSourcesAndRowsAcrossVisibilityChanges() {
        assumeTrue("Set MAPS_POINTER_TEST=1 to run the display-driven test", System.getenv("MAPS_POINTER_TEST") == "1")

        assertFalse(
            GraphicsEnvironment.isHeadless(),
            "MAPS_POINTER_TEST=1 requires a display; the requested pointer test cannot run headlessly",
        )

        val diagnostics = AtomicReference<String?>()
        val host = createHost(diagnostics)
        try {
            val pointer = Robot(host.panel.graphicsConfiguration.device)

            val initial = awaitDiagnostics(diagnostics, "initial SourcesScreen diagnostics") { state ->
                state["scenario"]?.jsonPrimitive?.content == "sources" &&
                    state["targets"]?.jsonObject?.keys?.containsAll(initialTargetKeys) == true &&
                    state["rows"]?.jsonObject?.keys?.containsAll(rowIds) == true &&
                    state["visible"]?.jsonObject?.keys?.containsAll(sourceIds) == true &&
                    paintedMapMatches(pointer, host.panel, state, state)
            }
            assertEquals(sourceIds.associateWith { true }, booleanObject(initial.getValue("visible").jsonObject))
            assertEquals(rowIds.associateWith { false }, booleanObject(initial.getValue("rows").jsonObject))

            assertTrue(initial.getValue("targets").jsonObject.keys.containsAll(initialTargetKeys))

            fun currentDiagnostics(): JsonObject = diagnostics.get()?.let {
                Json.parseToJsonElement(it).jsonObject
            } ?: error("SourcesScreen diagnostics are not available")
            fun press(key: String) = click(pointer, host.panel, target(currentDiagnostics(), key))
            fun pickRow(row: String) {
                press("row:$row")
                awaitSelection(diagnostics, row)
            }
            fun selectAt(point: TargetPoint, expected: String?) {
                awaitDiagnostics(diagnostics, "painted source layers before selecting $expected") { state ->
                    paintedMapMatches(pointer, host.panel, state, initial)
                }
                click(pointer, host.panel, point)
                awaitSelection(diagnostics, expected)
            }

            fun toggle(source: String, shown: Boolean): JsonObject {
                press("toggle:$source")
                return awaitDiagnostics(diagnostics, "$source ${if (shown) "shown" else "hidden"}") { state ->
                    val targets = state.getValue("targets").jsonObject
                    state.getValue("visible").jsonObject.getValue(source).jsonPrimitive.boolean == shown &&
                        roles.all { role -> stationIds.all { station ->
                            ("$role:$source:$station" in targets) == shown
                        } }
                }
            }

            val northPoints = roles.associateWith { role -> northClickPoint(initial, role) }
            val westSouth = target(initial, "marker:west:south")
            val eastSouth = target(initial, "marker:east:south")
            assertTrue(pointDistance(westSouth, eastSouth) > 16f, "West and East south markers must remain separate")

            for (role in roles) {
                for (source in sourceIds) {
                    pickRow("$source:north")
                    selectAt(target(initial, "$role:$source:south"), "$source:south")
                }
            }

            for ((role, startingRow) in listOf("marker" to "west:north", "label" to "east:south")) {
                pickRow(startingRow)
                selectAt(northPoints.getValue(role), "east:north")

                val eastHidden = toggle("east", shown = false)
                assertPointNear(
                    target(eastHidden, "marker:west:north"),
                    target(initial, "marker:east:north"),
                    "West north marker moved when East was hidden",
                )
                selectAt(northPoints.getValue(role), "west:north")

                val eastShown = toggle("east", shown = true)
                assertPointNear(
                    target(eastShown, "marker:west:north"),
                    target(initial, "marker:east:north"),
                    "West north marker moved when East was shown",
                )
                assertPointNear(
                    target(eastShown, "marker:east:north"),
                    target(initial, "marker:east:north"),
                    "East north marker moved when East was shown",
                )
                selectAt(northPoints.getValue(role), "east:north")
                selectAt(target(initial, "$role:west:south"), "west:south")
            }

            for ((hidden, other) in listOf("west" to "east", "east" to "west")) {
                val before = currentDiagnostics()
                val state = toggle(hidden, shown = false)
                for (station in stationIds) {
                    assertTrue(
                        "row:$hidden:$station" in state.getValue("targets").jsonObject,
                        "Hidden $hidden row $station disappeared from the list",
                    )
                }
                assertTrue("toggle:$hidden" in state.getValue("targets").jsonObject, "Hidden $hidden toggle disappeared")
                assertTrue("sample:$hidden" in state.getValue("targets").jsonObject, "Hidden $hidden sample control disappeared")

                for (row in rowIds) pickRow(row)
                for (role in roles) {
                    pickRow("$hidden:south")
                    selectAt(target(before, "$role:$hidden:south"), null)
                    selectAt(target(before, "$role:$other:south"), "$other:south")
                }

                val readings = state.getValue("readings").jsonObject
                val expected = readings.getValue("$hidden:north").jsonPrimitive.content.toDouble() + 0.5
                press("sample:$hidden")
                val sampled = awaitDiagnostics(diagnostics, "updated $hidden reading") {
                    it.getValue("readings").jsonObject.getValue("$hidden:north").jsonPrimitive.content.toDouble() == expected
                }
                assertEquals(readings["$other:north"], sampled.getValue("readings").jsonObject["$other:north"])
                val restored = toggle(hidden, shown = true)
                assertTrue("label:$hidden:south" in restored.getValue("targets").jsonObject, "Restored $hidden label target is missing")
                selectAt(target(before, "label:$hidden:south"), "$hidden:south")
            }
        } finally {
            disposeHost(host)
        }
    }
}

private data class TestHost(val frame: JFrame, val panel: ComposePanel)

private data class TargetPoint(val x: Float, val y: Float)

private val sourceIds = setOf("west", "east")
private val rowIds = setOf("west:north", "west:south", "east:north", "east:south")
private val stationIds = listOf("north", "south")
private val roles = listOf("marker", "label")
private val initialTargetKeys = setOf(
    "marker:west:north",
    "label:west:north",
    "marker:west:south",
    "label:west:south",
    "row:west:north",
    "row:west:south",
    "toggle:west",
    "marker:east:north",
    "label:east:north",
    "marker:east:south",
    "label:east:south",
    "row:east:north",
    "row:east:south",
    "toggle:east",
    "sample:west",
    "sample:east",
)

private fun createHost(diagnostics: AtomicReference<String?>): TestHost {
    lateinit var host: TestHost
    onEdt {
        val frame = JFrame("Sources pointer integration")
        var panel: ComposePanel? = null
        try {
            val composePanel = ComposePanel()
            panel = composePanel
            composePanel.setContent { SourcesScreen(onDiagnostics = diagnostics::set) }

            val bounds = GraphicsEnvironment.getLocalGraphicsEnvironment()
                .defaultScreenDevice.defaultConfiguration.bounds
            val width = minOf(1360, bounds.width - 40)
            val height = minOf(900, bounds.height - 80)
            frame.defaultCloseOperation = WindowConstants.DISPOSE_ON_CLOSE
            // toFront() alone doesn't guarantee that Robot's native input reaches this window.
            frame.isAlwaysOnTop = true
            frame.contentPane = composePanel
            frame.setBounds(
                bounds.x + (bounds.width - width) / 2,
                bounds.y + (bounds.height - height) / 2,
                width,
                height,
            )
            frame.isVisible = true
            frame.toFront()
            composePanel.requestFocusInWindow()
            host = TestHost(frame, composePanel)
        } catch (failure: Throwable) {
            runCatching { panel?.dispose() }
            frame.dispose()
            throw failure
        }
    }
    return host
}

private fun click(robot: Robot, panel: ComposePanel, target: TargetPoint) {
    val local = Point(target.x.roundToInt(), target.y.roundToInt())
    val point = onEdt {
        // Convert panel-local dp through Swing so HiDPI scaling is not applied twice.
        check(panel.contains(local)) { "Click outside panel: target=$local size=${panel.size}" }
        Point(local).also { SwingUtilities.convertPointToScreen(it, panel) }
    }
    robot.mouseMove(point.x, point.y)
    robot.waitForIdle()
    onEdt {
        val over = panel.getMousePosition(true)
        check(over != null && over.distance(local) <= 1.5) {
            "Panel is not under the pointer: target=$local screen=$point actual=$over"
        }
    }

    val released = CountDownLatch(1)
    var down: Point? = null
    var up: Point? = null
    var dragged = false
    val observer = AWTEventListener { raw ->
        if (raw is MouseEvent && SwingUtilities.isDescendingFrom(raw.component, panel)) {
            when (raw.id) {
                MouseEvent.MOUSE_PRESSED -> if (raw.button == MouseEvent.BUTTON1) down = raw.locationOnScreen
                MouseEvent.MOUSE_DRAGGED -> if (down != null) dragged = true
                MouseEvent.MOUSE_RELEASED -> if (raw.button == MouseEvent.BUTTON1) {
                    up = raw.locationOnScreen
                    released.countDown()
                }
            }
        }
    }
    val toolkit = Toolkit.getDefaultToolkit()
    toolkit.addAWTEventListener(observer, AWTEvent.MOUSE_EVENT_MASK or AWTEvent.MOUSE_MOTION_EVENT_MASK)
    try {
        // A Robot operates the shared OS pointer. Don't sleep with the button held.
        robot.mousePress(InputEvent.BUTTON1_DOWN_MASK)
        robot.mouseRelease(InputEvent.BUTTON1_DOWN_MASK)
        check(released.await(2, TimeUnit.SECONDS) && down?.distance(point)?.let { it <= 1.5 } == true &&
            up?.distance(point)?.let { it <= 1.5 } == true && !dragged) {
            "Expected one stationary click in Sources: target=$point press=$down release=$up drag=$dragged"
        }
    } finally {
        toolkit.removeAWTEventListener(observer)
    }
    robot.waitForIdle()
}

private fun target(diagnostics: JsonObject, key: String): TargetPoint {
    val value = diagnostics.getValue("targets").jsonObject.getValue(key).jsonObject
    return TargetPoint(
        value.getValue("x").jsonPrimitive.content.toFloat(),
        value.getValue("y").jsonPrimitive.content.toFloat(),
    )
}

private fun northClickPoint(diagnostics: JsonObject, role: String): TargetPoint {
    val west = target(diagnostics, "marker:west:north")
    val east = target(diagnostics, "marker:east:north")
    assertPointNear(west, east, "West and East north markers must share one point")
    // Both labels start 14 dp from the anchor; this point is inside either label and outside a selected marker.
    return when (role) {
        "marker" -> east
        "label" -> TargetPoint(east.x + 24f, east.y)
        else -> error("Unknown source role: $role")
    }
}

private fun pointDistance(first: TargetPoint, second: TargetPoint): Float =
    kotlin.math.hypot(
        (first.x - second.x).toDouble(),
        (first.y - second.y).toDouble(),
    ).toFloat()

private fun assertPointNear(actual: TargetPoint, expected: TargetPoint, message: String) {
    assertTrue(pointDistance(actual, expected) <= 0.5f, message)
}

private fun booleanObject(value: JsonObject): Map<String, Boolean> =
    value.mapValues { (_, item) -> item.jsonPrimitive.boolean }

private fun awaitSelection(diagnostics: AtomicReference<String?>, expected: String?): JsonObject =
    awaitDiagnostics(diagnostics, "row selection $expected") { selectionMatches(it, expected) }

// A model/visibility notification can precede the sampled canvas frame. Probe the actual
// marker and label padding before sending one click, never click again to wait for paint.
private fun paintedMapMatches(
    robot: Robot,
    panel: ComposePanel,
    state: JsonObject,
    initial: JsonObject,
): Boolean {
    val visible = booleanObject(state.getValue("visible").jsonObject)
    val rows = booleanObject(state.getValue("rows").jsonObject)
    val origin = onEdt {
        panel.locationOnScreen.takeIf { SwingUtilities.getWindowAncestor(panel).isActive }
    } ?: return false
    fun pixel(p: TargetPoint, dx: Int = 0): Int =
        robot.getPixelColor(origin.x + p.x.roundToInt() + dx, origin.y + p.y.roundToInt()).rgb

    fun matches(anchor: String, painted: StationSource?, station: String): Boolean {
        val point = target(initial, anchor)
        val background = 0xffeaf1f1.toInt()
        if (painted == null) return pixel(point) == background && pixel(point, 17) == background
        val row = "${painted.id}:$station"
        assertPointNear(target(state, "marker:$row"), point, "Viewport moved before clicking $row")
        val color = painted.color.toArgb()
        val label = if (rows.getValue(row)) color else java.awt.Color.WHITE.rgb
        return pixel(point) == color && pixel(point, 17) == label
    }
    val top = if (visible.getValue("east")) StationSource.East else StationSource.West
    return matches("marker:west:north", top, "north") && StationSource.entries.all { source ->
        matches("marker:${source.id}:south", source.takeIf { visible.getValue(it.id) }, "south")
    }
}

private fun selectionMatches(state: JsonObject, expected: String?): Boolean {
    val rows = state["rows"]?.jsonObject ?: return false
    return rowIds.all { id -> rows[id]?.jsonPrimitive?.boolean == (id == expected) }
}

private fun awaitDiagnostics(
    diagnostics: AtomicReference<String?>,
    description: String,
    condition: (JsonObject) -> Boolean,
): JsonObject {
    val deadline = System.nanoTime() + 15_000_000_000L
    var last: JsonObject? = null
    while (System.nanoTime() < deadline) {
        diagnostics.get()?.let { raw ->
            last = Json.parseToJsonElement(raw).jsonObject
            if (condition(last!!)) return last!!
        }
        Thread.sleep(25)
    }
    error("Timed out waiting for $description; last diagnostics: $last")
}

private fun disposeHost(host: TestHost) {
    onEdt {
        try {
            host.panel.dispose()
        } finally {
            host.frame.dispose()
        }
    }
}

private fun <T> onEdt(action: () -> T): T {
    if (SwingUtilities.isEventDispatchThread()) return action()
    val task = FutureTask(action)
    SwingUtilities.invokeAndWait(task)
    return task.get()
}
