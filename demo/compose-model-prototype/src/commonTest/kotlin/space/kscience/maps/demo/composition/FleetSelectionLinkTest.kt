@file:OptIn(ExperimentalFeatureBindingApi::class)

package space.kscience.maps.demo.composition

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import space.kscience.maps.demo.model.FleetModel
import space.kscience.maps.features.ExperimentalFeatureBindingApi
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame

@OptIn(ExperimentalCoroutinesApi::class)
class FleetSelectionLinkTest {
    @Test
    fun rowAndMarkerUseTheSameIdWithoutChangingTheModelOrTheSecondMap() = runTest {
        val model = FleetModel()
        val source = FleetPresentation("fleet", model, backgroundScope)
        val link = FleetSelectionLink("fleet", model)
        val a = FleetView()
        val b = FleetView()
        backgroundScope.launch { source.renderInto(a, link.selection) }
        backgroundScope.launch { source.renderInto(b) }
        runCurrent()

        val snapshot = model.snapshot
        val vehicle = snapshot.vehicles[1]
        link.pickVehicle(vehicle.id)
        runCurrent()
        assertSame(vehicle, a.selectedVehicle())
        assertSame(snapshot, model.snapshot)
        assertNull(b.selection.value)

        val marker = source.prepared.value.vehicles.first()
        val markerRef = assertNotNull(a.binding.ref(marker.ref.mapPart()))
        link.pick(a.binding.ownerOf(markerRef)?.owner)
        runCurrent()
        assertEquals(marker.ref, link.selection.value)
        assertEquals(marker.ref, a.selection.value)
        assertNull(b.selection.value)
        link.pick(null)
        runCurrent()
        assertNull(a.selection.value)
        source.close()
    }

    @Test
    fun listWorksWithoutAMapAndRemountResolvesTheLatestVehicleById() = runTest {
        val model = FleetModel()
        val source = FleetPresentation("fleet", model, backgroundScope)
        val link = FleetSelectionLink("fleet", model)
        backgroundScope.launch { model.snapshots.collect(link::reconcile) }
        val first = FleetView()
        val binding = backgroundScope.launch { source.renderInto(first, link.selection) }
        runCurrent()
        binding.cancel()
        runCurrent()

        val vehicle = model.snapshot.vehicles[1]
        val conversions = source.projection.convertedVehiclePositions
        link.pickVehicle(vehicle.id)
        model.reorder()
        model.advance()
        runCurrent()
        assertEquals(vehicle.id, link.selection.value?.id)
        assertEquals(0, source.sourceCollectors.value)
        assertEquals(conversions, source.projection.convertedVehiclePositions)

        val second = FleetView()
        backgroundScope.launch { source.renderInto(second, link.selection) }
        runCurrent()
        assertSame(model.snapshot.vehicles.single { it.id == vehicle.id }, second.selectedVehicle())
        model.removeVehicle(vehicle.id)
        runCurrent()
        assertNull(link.selection.value)
        assertNull(second.selection.value)
        model.reset()
        runCurrent()
        assertNull(second.selectedVehicle())
        source.close()
    }

    @Test
    fun listIdsCannotSelectForeignSourcesOrMissingVehicles() {
        val model = FleetModel()
        val link = FleetSelectionLink("fleet", model)
        val route = DomainRef("fleet", EntityKind.ROUTE, model.snapshot.routes.first().id)
        link.pick(route)
        link.pickVehicle(route.id)
        link.pick(DomainRef("other", EntityKind.VEHICLE, model.snapshot.vehicles.first().id))
        assertEquals(route, link.selection.value)
    }
}
