package space.kscience.maps.demo.composition

import space.kscience.maps.compose.WebMercatorSpace
import space.kscience.maps.coordinates.Gmc
import space.kscience.maps.demo.model.*
import space.kscience.maps.features.FeatureStore
import space.kscience.maps.features.PolygonFeature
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
                assertEquals(zoneId, map.pick(viewPoint(0.5, 2.0, zoom)))
                assertEquals(zoneId, map.pick(viewPoint(1.0, 0.5, zoom)))
                assertNull(map.pick(viewPoint(2.0, 2.0, zoom)))
                assertNull(map.pick(viewPoint(-0.5, 0.5, zoom)))
            }
        }
    }

    @Test
    fun sensorWinsOverTheZoneWithTheSameIdAndRemovalRevealsTheZone() {
        val model = MonitoringModel(MonitoringSnapshot(0, listOf(sensor), listOf(zone)))
        val map = MonitoringMap()
        map.apply(model.snapshot, zoneId)
        assertEquals(sensorId, map.pick(viewPoint(0.5, 2.0)))
        model.remove(sensorId)
        map.apply(model.snapshot, null)
        assertEquals(zoneId, map.pick(viewPoint(0.5, 2.0)))
        assertEquals(setOf("monitoring", "monitoring/ZONE:north"), map.store.features.keys)
    }

    @Test
    fun pickingOverlappingZonesFollowsPaintOrderAfterReorder() {
        val other = zone.copy(id = "second")
        val model = MonitoringModel(MonitoringSnapshot(0, emptyList(), listOf(zone, other)))
        val map = MonitoringMap()
        map.apply(model.snapshot, null)
        assertEquals(SiteId(SiteKind.ZONE, "second"), map.pick(viewPoint(0.5, 2.0)))
        model.reorder()
        map.apply(model.snapshot, null)
        assertEquals(zoneId, map.pick(viewPoint(0.5, 2.0)))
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
        assertNull(first.pick(viewPoint(0.5, 2.0)))
        assertEquals(sensorId, replacement.pick(viewPoint(0.5, 2.0)))
    }

    @Test
    fun samplingAndSelectionReuseGeometryWhileRingReplacementInvalidatesPicking() {
        val model = MonitoringModel(MonitoringSnapshot(0, listOf(sensor), listOf(zone)))
        val map = MonitoringMap()
        fun points() = (map.store.features.getValue("monitoring/ZONE:north") as PolygonFeature<*>).points
        map.apply(model.snapshot, null)
        val original = points()
        val oldSnapshot = model.snapshot
        model.sample()
        map.apply(model.snapshot, zoneId)
        assertSame(original, points())
        assertNotEquals(oldSnapshot.sensors.first().temperatureC, model.snapshot.sensors.first().temperatureC)
        val triangle = ZoneRing(listOf(pos(3.0, 2.0), pos(4.0, 2.0), pos(4.0, 3.0)))
        model.replaceRing("north", triangle)
        map.apply(model.snapshot, zoneId)
        assertNotSame(original, points())
        assertEquals(vertices.size, original.size)
        assertSame(zone.ring, oldSnapshot.zones.first().ring)
        assertNull(map.pick(viewPoint(1.0, 0.5)))
        assertEquals(zoneId, map.pick(viewPoint(3.8, 2.2)))
    }
}
