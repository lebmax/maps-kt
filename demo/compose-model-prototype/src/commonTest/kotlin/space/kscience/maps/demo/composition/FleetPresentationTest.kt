package space.kscience.maps.demo.composition

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import space.kscience.maps.demo.model.FleetModel
import space.kscience.maps.demo.model.Position
import space.kscience.maps.demo.model.RouteGeometry
import space.kscience.maps.demo.model.sampleFleet
import space.kscience.maps.features.MultiLineFeature
import space.kscience.maps.features.CircleFeature
import space.kscience.maps.compose.WebMercatorSpace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class FleetPresentationTest {
    @Test
    fun preparedCollectionsCannotBeMutatedThroughViews() {
        val prepared = FleetProjection("fleet").prepare(sampleFleet())
        val view = FleetView()
        view.apply(prepared)
        assertNull(prepared.vehicles as? MutableList<*>)
        assertNull(prepared.routes as? MutableList<*>)
        val route = prepared.routes.first()
        val feature = view.store.features.getValue(route.ref.featureId) as MultiLineFeature<*>
        assertNull(feature.points as? MutableList<*>)
        assertNull(feature.points.subList(0, 2) as? MutableList<*>)
        assertSame(route.points, feature.points)
    }

    @Test
    fun viewsShareGeometryButNotStyleOrSelection() {
        val projection = FleetProjection("fleet")
        val prepared = projection.prepare(sampleFleet())
        val first = FleetView()
        val second = FleetView()
        first.apply(prepared)
        second.apply(prepared)
        val route = prepared.routes.first()
        val firstFeature = first.store.features.getValue(route.ref.featureId) as MultiLineFeature<*>
        val secondFeature = second.store.features.getValue(route.ref.featureId) as MultiLineFeature<*>
        assertSame(route.points, firstFeature.points)
        assertSame(firstFeature.points, secondFeature.points)
        first.select(prepared.vehicles.first().ref)
        first.setAppearance(ViewAppearance(alternate = true, routesVisible = false))
        assertNull(second.selection.value)
        assertTrue(second.store.features.containsKey(route.ref.featureId))
        assertFalse(first.store.features.containsKey(route.ref.featureId))
        assertEquals(128 * prepared.routes.size, projection.convertedRoutePoints)
    }

    @Test
    fun updatesKeepUnchangedGeometryAndResolveStableIds() {
        val model = FleetModel()
        val projection = FleetProjection("fleet")
        val first = projection.prepare(model.snapshot)
        val view = FleetView()
        view.apply(first)
        val selected = first.vehicles.first().ref
        view.select(selected)
        model.reorder()
        model.advance()
        val next = projection.prepare(model.snapshot)
        view.apply(next)
        assertSame(first.routes.first().points, next.routes.first().points)
        assertEquals(selected, view.selection.value)
        assertEquals(selected.id, view.selectedVehicle()?.id)
        assertEquals(model.snapshot.vehicles.first { it.id == selected.id }, view.selectedVehicle())
        model.removeVehicle(selected.id)
        view.apply(projection.prepare(model.snapshot))
        assertNull(view.selection.value)
        assertFalse(view.store.features.containsKey(selected.featureId))
        assertEquals(first.routes.sumOf { it.points.size }, projection.convertedRoutePoints)
    }

    @Test
    fun sourceIdentityPreventsLocalIdCollisions() {
        val model = sampleFleet()
        val a = FleetProjection("a:vehicle").prepare(model)
        val b = FleetProjection("a").prepare(model)
        val view = FleetView()
        view.apply(a)
        view.select(b.vehicles.first().ref)
        assertNull(view.selection.value)
        assertFalse(a.vehicles.first().ref.featureId == b.vehicles.first().ref.featureId)
    }

    @Test
    fun replacementDoesNotMutatePreviouslyPreparedGeometry() {
        val model = FleetModel()
        val projection = FleetProjection("fleet")
        val before = projection.prepare(model.snapshot)
        val route = before.routes.first()
        val originalPoints = route.points.toList()
        val count = projection.convertedRoutePoints
        model.replaceRoute(route.ref.id, RouteGeometry(listOf(Position(55.7, 37.6), Position(55.8, 37.7))))
        val after = projection.prepare(model.snapshot)
        assertEquals(originalPoints, route.points)
        assertEquals(count + 2, projection.convertedRoutePoints)
        assertSame(before.routes[1], after.routes[1])
        val view = FleetView()
        view.apply(after)
        view.setAppearance(ViewAppearance(alternate = true))
        val displayed = view.store.features.getValue(route.ref.featureId) as MultiLineFeature<*>
        assertSame(after.routes.first().points, displayed.points)
    }

    @Test
    fun emptyAndSinglePointRoutesDoNotCreateInvalidPolylines() {
        val model = FleetModel(sampleFleet(routePointCount = 0))
        val projection = FleetProjection("fleet")
        val view = FleetView()
        val empty = projection.prepare(model.snapshot)
        view.apply(empty)
        assertTrue(empty.routes.none { it.ref.featureId in view.store.features })
        model.replaceRoute(empty.routes.first().ref.id, RouteGeometry(listOf(Position(55.7, 37.6))))
        val next = projection.prepare(model.snapshot)
        view.apply(next)
        assertTrue(view.store.features[next.routes.first().ref.featureId] is CircleFeature<*>)
    }

    @Test
    fun pickingFindsMarkerBeforeUnderlyingRouteEvenAfterReinsertion() {
        val model = FleetModel()
        val projection = FleetProjection("fleet")
        val prepared = projection.prepare(model.snapshot)
        val view = FleetView()
        view.apply(prepared)
        val vehicle = prepared.vehicles.first()
        val point = WebMercatorSpace.ViewPoint(vehicle.position, 10.3f)
        view.selectAt(point)
        assertEquals(vehicle.ref, view.selection.value)
        model.removeVehicle(vehicle.ref.id)
        view.apply(projection.prepare(model.snapshot))
        model.reset()
        view.apply(projection.prepare(model.snapshot))
        view.selectAt(point)
        assertEquals(vehicle.ref, view.selection.value)
    }

    @Test
    fun closingViewsReleasesSubscriptionsWithoutStoppingModel() = runTest {
        val model = FleetModel()
        val presentation = FleetPresentation("fleet", model, backgroundScope)
        val first = FleetView()
        val second = FleetView()
        val a = backgroundScope.launch { presentation.renderInto(first) }
        val b = backgroundScope.launch { presentation.renderInto(second) }
        runCurrent()
        assertEquals(2, presentation.viewBindings.value)
        assertEquals(1, presentation.sourceCollectors.value)
        a.cancel()
        runCurrent()
        assertTrue(first.store.features.isEmpty())
        model.advance()
        runCurrent()
        assertEquals(model.snapshot.revision, second.revision.value)
        b.cancel()
        runCurrent()
        assertEquals(0, presentation.viewBindings.value)
        assertEquals(0, presentation.sourceCollectors.value)
        model.advance()
        val third = FleetView()
        val c = backgroundScope.launch { presentation.renderInto(third) }
        runCurrent()
        assertEquals(model.snapshot.revision, third.revision.value)
        presentation.close()
        runCurrent()
        assertTrue(third.store.features.isEmpty())
        assertTrue(c.isCompleted)
        model.advance()
    }
}
