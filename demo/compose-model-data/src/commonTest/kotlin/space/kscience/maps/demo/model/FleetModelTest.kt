package space.kscience.maps.demo.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class FleetModelTest {
    @Test
    fun snapshotsAndGeometryOwnImmutableLists() {
        val vehicle = Vehicle("vehicle-a", Position(55.75, 37.62))
        val point = Position(55.76, 37.63)
        val vehicleInput = mutableListOf(vehicle)
        val pointInput = mutableListOf(point)
        val geometry = RouteGeometry(pointInput)
        val route = Route("route-a", geometry)
        val routeInput = mutableListOf(route)
        val snapshot = FleetSnapshot(7, vehicleInput, routeInput)

        vehicleInput.clear()
        pointInput[0] = Position(55.77, 37.64)
        pointInput.clear()
        routeInput.clear()

        assertEquals(listOf(vehicle), snapshot.vehicles)
        assertEquals(listOf(route), snapshot.routes)
        assertEquals(listOf(point), geometry.points)
        assertNull(snapshot.vehicles as? MutableList<*>)
        assertNull(snapshot.routes as? MutableList<*>)
        assertNull(geometry.points as? MutableList<*>)
        assertMutationPathsAreReadOnly(snapshot.vehicles)
        assertMutationPathsAreReadOnly(snapshot.routes)
        assertMutationPathsAreReadOnly(geometry.points)
    }

    @Test
    fun previouslyPublishedSnapshotRemainsUnchanged() {
        val model = FleetModel()
        val oldSnapshot = model.snapshot
        val oldVehicles = oldSnapshot.vehicles.toList()
        val oldRoutes = oldSnapshot.routes.toList()

        model.advance()
        model.reorder()
        model.removeVehicle(oldVehicles.first().id)
        model.replaceRoute(oldRoutes.first().id, RouteGeometry(listOf(Position(55.7, 37.6))))

        assertEquals(0, oldSnapshot.revision)
        assertEquals(oldVehicles, oldSnapshot.vehicles)
        assertEquals(oldRoutes, oldSnapshot.routes)
        assertNotSame(oldSnapshot, model.snapshot)
    }

    @Test
    fun advancePreservesUnchangedRouteGeometryIdentity() {
        val model = FleetModel()
        val geometryById = model.snapshot.routes.associate { it.id to it.geometry }

        model.advance()

        model.snapshot.routes.forEach { route ->
            assertSame(geometryById.getValue(route.id), route.geometry)
        }
    }

    @Test
    fun reorderDeleteAndRouteReplacementKeepStableIds() {
        val model = FleetModel()
        val vehicleIds = model.snapshot.vehicles.map { it.id }
        val routeIds = model.snapshot.routes.map { it.id }
        val originalGeometry = model.snapshot.routes.associate { it.id to it.geometry }
        val removedId = vehicleIds.first()
        val replacement = RouteGeometry(listOf(Position(55.7, 37.6), Position(55.71, 37.61)))

        model.reorder()
        assertEquals(vehicleIds.reversed(), model.snapshot.vehicles.map { it.id })

        model.removeVehicle(removedId)
        assertEquals(vehicleIds.reversed().filterNot { it == removedId }, model.snapshot.vehicles.map { it.id })

        val replacedId = routeIds.first()
        model.replaceRoute(replacedId, replacement)
        assertEquals(routeIds, model.snapshot.routes.map { it.id })
        assertSame(replacement, model.snapshot.routes.first { it.id == replacedId }.geometry)
        model.snapshot.routes.filterNot { it.id == replacedId }.forEach { route ->
            assertSame(originalGeometry.getValue(route.id), route.geometry)
        }
    }

    @Test
    fun sampleFleetIsDeterministicConfigurableAndSpatiallyDistinct() {
        val first = sampleFleet()
        val second = sampleFleet()
        val configured = sampleFleet(vehicleCount = 5, routePointCount = 24)

        assertEquals(first.vehicles, second.vehicles)
        assertEquals(first.routes.map { it.geometry.points }, second.routes.map { it.geometry.points })
        assertEquals((0 until 12).map { "vehicle-$it" }, first.vehicles.map { it.id })
        assertEquals((0 until 3).map { "route-$it" }, first.routes.map { it.id })
        assertEquals(first.vehicles.size, first.vehicles.map { it.position }.distinct().size)
        assertTrue(first.vehicles.all { it.position.latitudeDegrees in 55.6..56.0 })
        assertTrue(first.vehicles.all { it.position.longitudeDegrees in 37.4..37.9 })
        assertTrue(first.routes.all { it.geometry.points.size == 128 })
        assertTrue(first.routes.all { it.geometry.points.distinct().size > 2 })
        assertEquals(5, configured.vehicles.size)
        assertTrue(configured.routes.all { it.geometry.points.size == 24 })
    }

    @Test
    fun invalidIdsAndCoordinatesAreRejectedBeforePublication() {
        val vehicle = Vehicle("vehicle-a", Position(55.75, 37.62))
        val geometry = RouteGeometry(emptyList())

        assertFailsWith<IllegalArgumentException> {
            FleetSnapshot(0, listOf(vehicle, vehicle.copy()), emptyList())
        }
        assertFailsWith<IllegalArgumentException> {
            FleetSnapshot(0, emptyList(), listOf(Route("route-a", geometry), Route("route-a", geometry)))
        }
        assertSnapshotRejectsVehiclePosition(Position(Double.NaN, 37.62))
        assertSnapshotRejectsRoutePosition(Position(55.75, Double.POSITIVE_INFINITY))
        assertSnapshotRejectsVehiclePosition(Position(90.0001, 0.0))
        assertSnapshotRejectsRoutePosition(Position(0.0, -180.0001))

        val model = FleetModel()
        val previous = model.snapshot
        assertFailsWith<IllegalArgumentException> {
            model.replaceRoute(previous.routes.first().id, RouteGeometry(listOf(Position(Double.NaN, 37.62))))
        }

        assertSame(previous, model.snapshot)
        assertSame(previous, model.snapshots.value)
    }

    private fun assertSnapshotRejectsVehiclePosition(position: Position) {
        assertFailsWith<IllegalArgumentException> {
            FleetSnapshot(0, listOf(Vehicle("vehicle-a", position)), emptyList())
        }
    }

    private fun assertSnapshotRejectsRoutePosition(position: Position) {
        assertFailsWith<IllegalArgumentException> {
            FleetSnapshot(0, emptyList(), listOf(Route("route-a", RouteGeometry(listOf(position)))))
        }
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
