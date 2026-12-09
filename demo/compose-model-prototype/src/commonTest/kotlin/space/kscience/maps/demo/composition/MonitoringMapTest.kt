@file:OptIn(
    androidx.compose.ui.ExperimentalComposeUiApi::class,
    space.kscience.maps.features.ExperimentalFeatureBindingApi::class,
)

package space.kscience.maps.demo.composition

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.use
import space.kscience.maps.compose.MapCanvasState
import space.kscience.maps.compose.MapView
import space.kscience.maps.compose.WebMercatorSpace
import space.kscience.maps.coordinates.Gmc
import space.kscience.maps.demo.model.*
import space.kscience.maps.features.*
import kotlin.math.abs
import kotlin.test.*

class MonitoringMapTest {
    private val zoneId = SiteId(SiteKind.ZONE, "north")
    private val sensorId = SiteId(SiteKind.SENSOR, "north")
    private fun pos(x: Double, y: Double) = Position(55.75 + y * 0.002, 37.55 + x * 0.003)
    private val vertices = listOf(pos(0.0, 0.0), pos(3.0, 0.0), pos(3.0, 1.0),
        pos(1.0, 1.0), pos(1.0, 3.0), pos(0.0, 3.0))
    private val zone = Zone("north", "North", ZoneRing(vertices))
    private val sensor = Sensor("north", "North station", pos(0.5, 2.0), 12.5)
    private fun viewPoint(x: Double, y: Double, zoom: Float = 16f) = pos(x, y).let {
        WebMercatorSpace.ViewPoint(Gmc.ofDegrees(it.latitudeDegrees, it.longitudeDegrees), zoom)
    }

    @Test
    fun initialCameraContainsSensorsAndVerticesInBothLayouts() {
        val snapshot = sampleMonitoring()
        val positions = snapshot.sensors.map { it.position } + snapshot.zones.flatMap { it.ring.vertices }
        for ((width, height) in listOf(500f to 530f, 390f to 248f)) {
            val initial = initialMonitoringView(snapshot, width, height)
            for (position in positions) with(WebMercatorSpace) {
                val offset = position.let { Gmc.ofDegrees(it.latitudeDegrees, it.longitudeDegrees) }
                    .offsetTo(initial.focus, initial.zoom)
                assertTrue(abs(offset.x.value) < width / 2 && abs(offset.y.value) < height / 2)
            }
        }
        val one = MonitoringSnapshot(0, listOf(sensor), emptyList())
        assertTrue(initialMonitoringView(one, 390f, 248f).zoom.isFinite())
        val empty = MonitoringSnapshot(0, emptyList(), emptyList())
        assertEquals(WebMercatorSpace.defaultViewPoint, initialMonitoringView(empty, 390f, 248f))
    }

    @Test
    fun closedConcavePolygonPicksInteriorButNotTheNotchInEitherWinding() {
        for (ring in listOf(vertices, vertices.reversed())) {
            val map = MonitoringMap()
            map.apply(MonitoringSnapshot(0, emptyList(), listOf(zone.copy(ring = ZoneRing(ring)))), null)
            for (zoom in listOf(9.5f, 13f)) {
                assertEquals(zoneId, pickMonitoringOwner(map, viewPoint(0.5, 2.0, zoom)))
                assertEquals(zoneId, pickMonitoringOwner(map, viewPoint(1.0, 0.5, zoom)))
                assertNull(pickMonitoringOwner(map, viewPoint(2.0, 2.0, zoom)))
                assertNull(pickMonitoringOwner(map, viewPoint(-0.5, 0.5, zoom)))
            }
        }
    }

    @Test
    fun sensorWinsOverTheZoneWithTheSameIdAndRemovalRevealsTheZone() {
        val model = MonitoringModel(MonitoringSnapshot(0, listOf(sensor), listOf(zone)))
        val map = MonitoringMap()
        map.apply(model.snapshot, zoneId)
        assertEquals(sensorId, pickMonitoringOwner(map, viewPoint(0.5, 2.0)))
        model.remove(sensorId)
        map.apply(model.snapshot, null)
        assertEquals(zoneId, pickMonitoringOwner(map, viewPoint(0.5, 2.0)))
        assertNull(map.binding.ref(sensorId.mapPart()))
        assertNotNull(map.binding.ref(zoneId.mapPart())?.resolve())
    }

    @Test
    fun pickingOverlappingZonesFollowsPaintOrderAfterReorder() {
        val other = zone.copy(id = "second")
        val model = MonitoringModel(MonitoringSnapshot(0, emptyList(), listOf(zone, other)))
        val map = MonitoringMap()
        map.apply(model.snapshot, null)
        assertEquals(SiteId(SiteKind.ZONE, "second"), pickMonitoringOwner(map, viewPoint(0.5, 2.0)))
        model.reorder()
        map.apply(model.snapshot, null)
        assertEquals(zoneId, pickMonitoringOwner(map, viewPoint(0.5, 2.0)))
    }

    @Test
    fun closedAdapterCannotModifyTheNextOwnerOfItsGroup() {
        val store = FeatureStore<Gmc>(WebMercatorSpace)
        val snapshot = MonitoringSnapshot(0, listOf(sensor), listOf(zone))
        val first = MonitoringMap(store, "district")
        first.apply(snapshot, null)
        assertFailsWith<IllegalArgumentException> { MonitoringMap(store, "district") }
        first.close()
        assertTrue(store.features.isEmpty())

        val replacement = MonitoringMap(store, "district")
        replacement.apply(snapshot, sensorId)
        val features = store.features
        first.close()
        assertFailsWith<IllegalStateException> { first.apply(snapshot, zoneId) }
        assertSame(features, store.features)
        assertNull(pickMonitoringOwner(first, viewPoint(0.5, 2.0)))
        assertEquals(sensorId, pickMonitoringOwner(replacement, viewPoint(0.5, 2.0)))
    }

    @Test
    fun samplingAndSelectionReuseGeometryWhileRingReplacementInvalidatesPicking() {
        val model = MonitoringModel(MonitoringSnapshot(0, listOf(sensor), listOf(zone)))
        val map = MonitoringMap()
        fun polygon() = map.binding.ref(zoneId.mapPart())?.resolve() as PolygonFeature<Gmc>
        fun points() = polygon().points
        map.apply(model.snapshot, null)
        val originalRef = assertNotNull(map.binding.ref(zoneId.mapPart()))
        val original = points()
        val oldSnapshot = model.snapshot
        model.sample()
        map.apply(model.snapshot, zoneId)
        assertSame(original, points())
        assertSame(originalRef.resolve(), polygon())
        assertNotEquals(oldSnapshot.sensors.first().temperatureC, model.snapshot.sensors.first().temperatureC)
        val triangle = ZoneRing(listOf(pos(3.0, 2.0), pos(4.0, 2.0), pos(4.0, 3.0)))
        model.replaceRing("north", triangle)
        map.apply(model.snapshot, zoneId)
        assertNotSame(original, points())
        assertEquals(vertices.size, original.size)
        assertSame(zone.ring, oldSnapshot.zones.first().ring)
        assertSame(originalRef.resolve(), polygon())
        assertNull(pickMonitoringOwner(map, viewPoint(1.0, 0.5)))
        assertEquals(zoneId, pickMonitoringOwner(map, viewPoint(3.8, 2.2)))
    }
}

internal fun pickMonitoringOwner(map: MonitoringMap, viewPoint: ViewPoint<Gmc>): SiteId? {
    val picker = FeaturePicker(map.store)
    val center = Offset(50f, 50f)
    return ImageComposeScene(width = 100, height = 100) {
        val state = MapCanvasState.remember(initialViewPoint = viewPoint)
        MapView(state, picker, Modifier.fillMaxSize())
    }.use { scene ->
        val image = scene.render()
        try {
            map.binding.pick(picker, center)?.owner
        } finally {
            image.close()
        }
    }
}
