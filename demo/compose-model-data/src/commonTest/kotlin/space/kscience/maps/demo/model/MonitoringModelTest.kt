package space.kscience.maps.demo.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class MonitoringModelTest {
    @Test
    fun snapshotsAndRingsOwnImmutableLists() {
        val sensor = Sensor("north", "North", Position(55.8, 37.625), 17.5)
        val vertices = mutableListOf(
            Position(55.799, 37.624),
            Position(55.799, 37.626),
            Position(55.801, 37.626),
            Position(55.801, 37.624),
        )
        val sensors = mutableListOf(sensor)
        val zones = mutableListOf(Zone("north", "North", ZoneRing(vertices)))
        val ring = zones.single().ring
        val snapshot = MonitoringSnapshot(7, sensors, zones)

        sensors.clear()
        zones.clear()
        vertices.clear()

        assertEquals(listOf(sensor), snapshot.sensors)
        assertEquals(listOf(Position(55.799, 37.624), Position(55.799, 37.626), Position(55.801, 37.626), Position(55.801, 37.624)), ring.vertices)
        assertNull(snapshot.sensors as? MutableList<*>)
        assertNull(snapshot.zones as? MutableList<*>)
        assertNull(ring.vertices as? MutableList<*>)
        assertMutationPathsAreReadOnly(snapshot.sensors)
        assertMutationPathsAreReadOnly(snapshot.zones)
        assertMutationPathsAreReadOnly(ring.vertices)
    }

    @Test
    fun sampleFixtureHasTypedCollisionAndSensorInsideConcaveZone() {
        val snapshot = sampleMonitoring()
        val northSensor = snapshot.sensors.single { it.id == "north" }
        val northZone = snapshot.zones.first()

        assertEquals(3, snapshot.sensors.size)
        assertEquals(2, snapshot.zones.size)
        assertEquals("north", northZone.id)
        assertTrue(SiteId(SiteKind.SENSOR, "north") in snapshot)
        assertTrue(SiteId(SiteKind.ZONE, "north") in snapshot)
        assertFalse(SiteId(SiteKind.SENSOR, "missing") in snapshot)
        assertTrue(pointInsideRing(northSensor.position, northZone.ring.vertices))
        assertFalse(pointInsideRing(Position(55.805, 37.632), northZone.ring.vertices))
    }

    @Test
    fun sampleChangesOnlyTemperaturesAndRetainsUnchangedRings() {
        val model = MonitoringModel()
        val before = model.snapshot
        val ringsById = before.zones.associate { it.id to it.ring }

        model.sample()

        assertEquals(1, model.snapshot.revision)
        assertEquals(before.sensors.map { it.copy(temperatureC = it.temperatureC + 0.5) }, model.snapshot.sensors)
        assertEquals(before.zones, model.snapshot.zones)
        model.snapshot.zones.forEach { zone -> assertSame(ringsById.getValue(zone.id), zone.ring) }
        assertEquals(0, before.revision)
        assertNotSame(before, model.snapshot)
        assertSame(model.snapshot, model.snapshots.value)
    }

    @Test
    fun reorderRemoveAndReplaceRingPreserveTypedIdsAndOtherRings() {
        val model = MonitoringModel()
        val original = model.snapshot
        val originalRings = original.zones.associate { it.id to it.ring }
        val replacement = rectangleRing(55.799, 37.623, 55.7995, 37.6235)

        model.reorder()
        assertEquals(original.sensors.reversed(), model.snapshot.sensors)
        assertEquals(original.zones.reversed(), model.snapshot.zones)
        model.snapshot.zones.forEach { zone -> assertSame(originalRings.getValue(zone.id), zone.ring) }

        model.remove(SiteId(SiteKind.SENSOR, "north"))
        assertFalse(SiteId(SiteKind.SENSOR, "north") in model.snapshot)
        assertTrue(SiteId(SiteKind.ZONE, "north") in model.snapshot)

        model.remove(SiteId(SiteKind.ZONE, "north"))
        assertFalse(SiteId(SiteKind.ZONE, "north") in model.snapshot)
        assertEquals(listOf("east"), model.snapshot.zones.map { it.id })

        model.replaceRing("east", replacement)
        assertSame(replacement, model.snapshot.zones.single().ring)
        assertFailsWith<IllegalArgumentException> { model.replaceRing("missing", replacement) }
        assertEquals(4, model.snapshot.revision)
    }

    @Test
    fun resetRestoresFixtureAndKeepsRevisionMonotonic() {
        val model = MonitoringModel()
        model.sample()
        model.reorder()
        val expected = sampleMonitoring()

        model.reset()

        assertEquals(3, model.snapshot.revision)
        assertEquals(expected.sensors, model.snapshot.sensors)
        assertEquals(expected.zones.map { it.id to it.name }, model.snapshot.zones.map { it.id to it.name })
        assertEquals(expected.zones.map { it.ring.vertices }, model.snapshot.zones.map { it.ring.vertices })
    }

    @Test
    fun invalidValuesAndSnapshotsAreRejected() {
        assertFailsWith<IllegalArgumentException> { SiteId(SiteKind.SENSOR, " ") }
        assertFailsWith<IllegalArgumentException> { Sensor("", "North", Position(55.8, 37.625), 17.5) }
        assertFailsWith<IllegalArgumentException> { Sensor("north", " ", Position(55.8, 37.625), 17.5) }
        assertFailsWith<IllegalArgumentException> {
            Sensor("north", "North", Position(55.8, 37.625), Double.NaN)
        }
        assertFailsWith<IllegalArgumentException> { Zone("", "North", rectangleRing(55.8, 37.62, 55.801, 37.621)) }
        assertFailsWith<IllegalArgumentException> { MonitoringSnapshot(-1, emptyList(), emptyList()) }

        val sensor = Sensor("north", "North", Position(55.8, 37.625), 17.5)
        assertFailsWith<IllegalArgumentException> {
            MonitoringSnapshot(0, listOf(sensor, sensor.copy()), emptyList())
        }
        val ring = rectangleRing(55.8, 37.62, 55.801, 37.621)
        val zone = Zone("north", "North", ring)
        assertFailsWith<IllegalArgumentException> {
            MonitoringSnapshot(0, emptyList(), listOf(zone, zone.copy()))
        }
        assertFailsWith<IllegalArgumentException> {
            Sensor("bad-position", "Bad", Position(90.1, 37.625), 17.5)
        }
    }

    @Test
    fun invalidRingsAreRejected() {
        assertFailsWith<IllegalArgumentException> { ZoneRing(listOf(Position(55.8, 37.62), Position(55.801, 37.62))) }
        assertFailsWith<IllegalArgumentException> {
            ZoneRing(listOf(Position(55.8, 37.62), Position(55.8, 37.621), Position(55.8, 37.622)))
        }
        assertFailsWith<IllegalArgumentException> {
            ZoneRing(
                listOf(
                    Position(55.8, 37.62),
                    Position(55.8, 37.622),
                    Position(55.802, 37.622),
                    Position(55.8, 37.62),
                ),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            ZoneRing(
                listOf(
                    Position(55.8000, 37.6200),
                    Position(55.8020, 37.6220),
                    Position(55.8020, 37.6200),
                    Position(55.8000, 37.6210),
                ),
            )
        }
        assertFailsWith<IllegalArgumentException> {
            rectangleRing(55.8, 37.62, 55.951, 37.621)
        }
        assertFailsWith<IllegalArgumentException> {
            ZoneRing(listOf(Position(Double.NaN, 37.62), Position(55.8, 37.621), Position(55.801, 37.62)))
        }
    }

    private fun rectangleRing(south: Double, west: Double, north: Double, east: Double): ZoneRing = ZoneRing(
        listOf(
            Position(south, west),
            Position(south, east),
            Position(north, east),
            Position(north, west),
        ),
    )

    private fun pointInsideRing(point: Position, vertices: List<Position>): Boolean {
        var inside = false
        var previousIndex = vertices.lastIndex
        for (currentIndex in vertices.indices) {
            val current = vertices[currentIndex]
            val previous = vertices[previousIndex]
            val crossesLatitude = (current.latitudeDegrees > point.latitudeDegrees) !=
                (previous.latitudeDegrees > point.latitudeDegrees)
            if (crossesLatitude) {
                val crossingLongitude = (previous.longitudeDegrees - current.longitudeDegrees) *
                    (point.latitudeDegrees - current.latitudeDegrees) /
                    (previous.latitudeDegrees - current.latitudeDegrees) + current.longitudeDegrees
                if (point.longitudeDegrees < crossingLongitude) inside = !inside
            }
            previousIndex = currentIndex
        }
        return inside
    }

    private fun assertMutationPathsAreReadOnly(values: List<*>) {
        val expected = values.toList()
        val mutableIterator = values.iterator() as? MutableIterator<*>
        if (mutableIterator != null && mutableIterator.hasNext()) {
            mutableIterator.next()
            assertFailsWith<UnsupportedOperationException> { mutableIterator.remove() }
        }

        val mutableSubList = values.subList(0, values.size) as? MutableList<*>
        if (mutableSubList != null) {
            assertFailsWith<UnsupportedOperationException> { mutableSubList.clear() }
        }

        assertEquals(expected, values)
    }
}
