@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, ExperimentalFeatureBindingApi::class)

package space.kscience.maps.demo.composition

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.use
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import space.kscience.maps.compose.MapCanvasState
import space.kscience.maps.compose.MapView
import space.kscience.maps.compose.WebMercatorSpace
import space.kscience.maps.demo.model.FleetModel
import space.kscience.maps.demo.model.FleetSnapshot
import space.kscience.maps.demo.model.Position
import space.kscience.maps.demo.model.RouteGeometry
import space.kscience.maps.demo.model.sampleFleet
import space.kscience.maps.features.CircleFeature
import space.kscience.maps.features.ExperimentalFeatureBindingApi
import space.kscience.maps.features.FeaturePicker
import space.kscience.maps.features.MultiLineFeature
import space.kscience.maps.features.pick
import space.kscience.maps.features.resolve
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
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
        val feature = view.binding.ref(route.ref.mapPart())?.resolve() as MultiLineFeature<*>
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
        val part = route.ref.mapPart()
        val firstFeature = first.binding.ref(part)?.resolve() as MultiLineFeature<*>
        val secondFeature = second.binding.ref(part)?.resolve() as MultiLineFeature<*>
        assertSame(route.points, firstFeature.points)
        assertSame(firstFeature.points, secondFeature.points)
        first.select(prepared.vehicles.first().ref)
        first.setAppearance(ViewAppearance(alternate = true, routesVisible = false))
        assertNull(second.selection.value)
        assertSame<Any?>(secondFeature, second.binding.ref(part)?.resolve())
        assertNull(first.binding.ref(part))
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
        assertNull(view.binding.ref(selected.mapPart()))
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
        assertNull(view.binding.ref(b.vehicles.first().ref.mapPart()))
        assertNotNull(view.binding.ref(a.vehicles.first().ref.mapPart()))
    }

    @Test
    fun hidingRouteWithSameLocalIdKeepsVehicleBoundAndSelected() {
        val sample = sampleFleet(vehicleCount = 1)
        val vehicle = sample.vehicles.single()
        val snapshot = FleetSnapshot(0, listOf(vehicle), listOf(sample.routes.first().copy(id = vehicle.id)))
        val data = FleetProjection("fleet").prepare(snapshot)
        val marker = data.vehicles.single().ref.mapPart()
        val route = data.routes.single().ref.mapPart()
        val view = FleetView()
        view.apply(data, marker.owner)
        val markerRef = assertNotNull(view.binding.ref(marker))
        val routeRef = assertNotNull(view.binding.ref(route))
        assertEquals(route, view.binding.ownerOf(routeRef))
        view.setAppearance(ViewAppearance(routesVisible = false))
        assertNull(view.binding.ownerOf(routeRef))
        assertEquals(marker, view.binding.ownerOf(markerRef))
        assertSame(vehicle, view.selectedVehicle())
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
        val displayed = view.binding.ref(route.ref.mapPart())?.resolve() as MultiLineFeature<*>
        assertSame(after.routes.first().points, displayed.points)
    }

    @Test
    fun emptyAndSinglePointRoutesDoNotCreateInvalidPolylines() {
        val model = FleetModel(sampleFleet(routePointCount = 0))
        val projection = FleetProjection("fleet")
        val view = FleetView()
        val empty = projection.prepare(model.snapshot)
        view.apply(empty)
        assertTrue(empty.routes.none { view.binding.ref(it.ref.mapPart()) != null })
        model.replaceRoute(empty.routes.first().ref.id, RouteGeometry(listOf(Position(55.7, 37.6))))
        val next = projection.prepare(model.snapshot)
        view.apply(next)
        assertTrue(view.binding.ref(next.routes.first().ref.mapPart())?.resolve() is CircleFeature<*>)
    }

    @Test
    fun removingAndReinsertingMarkerChangesTopPartWithoutRevivingItsOldReference() {
        val model = FleetModel()
        val projection = FleetProjection("fleet")
        val prepared = projection.prepare(model.snapshot)
        val view = FleetView()
        view.apply(prepared)
        val vehicle = prepared.vehicles.first().ref
        val marker = vehicle.mapPart()
        val oldMarker = assertNotNull(view.binding.ref(marker))
        val route = prepared.routes.first().ref.mapPart()
        val routeRef = assertNotNull(view.binding.ref(route))
        fun paintedPartAtVehicle() = FeaturePicker(view.store).let { picker ->
            ImageComposeScene(width = 96, height = 96) {
                val focus = prepared.vehicles.first().position
                val state = MapCanvasState.remember(initialViewPoint = WebMercatorSpace.ViewPoint(focus, 14f))
                MapView(state, picker, Modifier.fillMaxSize())
            }.use { scene ->
                scene.render().close()
                view.binding.pick(picker, Offset(48f, 48f))
            }
        }
        assertEquals(marker, paintedPartAtVehicle())
        model.removeVehicle(vehicle.id)
        view.apply(projection.prepare(model.snapshot))
        assertEquals(route, paintedPartAtVehicle())
        assertNull(view.binding.ownerOf(oldMarker))
        model.reset()
        view.apply(projection.prepare(model.snapshot))
        assertEquals(marker, paintedPartAtVehicle())
        assertNull(view.binding.ownerOf(oldMarker))
        assertEquals(marker, view.binding.ownerOf(assertNotNull(view.binding.ref(marker))))
        assertEquals(route, view.binding.ownerOf(routeRef))

        val other = view.store.feature("unrelated", routeRef.resolve())
        view.close()
        assertNull(view.binding.ownerOf(routeRef))
        assertSame(other.resolve(), view.store.features.values.single())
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
