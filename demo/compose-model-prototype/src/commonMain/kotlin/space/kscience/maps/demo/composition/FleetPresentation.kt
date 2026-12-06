package space.kscience.maps.demo.composition

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import space.kscience.attributes.Attributes
import space.kscience.attributes.modified
import space.kscience.maps.compose.WebMercatorSpace
import space.kscience.maps.coordinates.Gmc
import space.kscience.maps.demo.model.FleetModel
import space.kscience.maps.demo.model.FleetSnapshot
import space.kscience.maps.demo.model.Position
import space.kscience.maps.demo.model.Route
import space.kscience.maps.demo.model.Vehicle
import space.kscience.maps.demo.model.VehicleStatus
import space.kscience.maps.features.CircleFeature
import space.kscience.maps.features.ColorAttribute
import space.kscience.maps.features.Feature
import space.kscience.maps.features.FeatureStore
import space.kscience.maps.features.DomainFeature
import space.kscience.maps.features.MultiLineFeature
import space.kscience.maps.features.StrokeAttribute
import space.kscience.maps.features.ZAttribute
import space.kscience.maps.features.ViewPoint

internal enum class EntityKind { VEHICLE, ROUTE }

internal data class DomainRef(val sourceId: String, val kind: EntityKind, val id: String) {
    val featureId: String get() = "${sourceId.length}:$sourceId:${kind.name}:$id"
}

internal class PreparedVehicle(val ref: DomainRef, val position: Gmc, val model: Vehicle)
internal class PreparedRoute(val ref: DomainRef, val points: List<Gmc>, val model: Route)

internal class PreparedFleet(
    val revision: Long,
    val vehicles: List<PreparedVehicle>,
    val routes: List<PreparedRoute>,
)

/** Normalization belongs to the source projection, never to an individual view. */
internal class FleetProjection(private val sourceId: String) {
    private var snapshot: FleetSnapshot? = null
    private var prepared: PreparedFleet? = null
    private var vehicles = emptyMap<String, PreparedVehicle>()
    private var routes = emptyMap<String, PreparedRoute>()
    var convertedRoutePoints: Int = 0
        private set
    var convertedVehiclePositions: Int = 0
        private set

    fun prepare(value: FleetSnapshot): PreparedFleet {
        if (snapshot === value) return requireNotNull(prepared)
        val nextVehicles = value.vehicles.map { vehicle ->
            val previous = vehicles[vehicle.id]
            if (previous?.model == vehicle) {
                previous
            } else {
                val position = if (previous?.model?.position == vehicle.position) {
                    previous.position
                } else {
                    convertedVehiclePositions++
                    vehicle.position.toCoordinates()
                }
                PreparedVehicle(DomainRef(sourceId, EntityKind.VEHICLE, vehicle.id), position, vehicle)
            }
        }
        val nextRoutes = value.routes.map { route ->
            val previous = routes[route.id]
            if (previous?.model?.geometry === route.geometry) {
                previous
            } else {
                convertedRoutePoints += route.geometry.points.size
                PreparedRoute(
                    DomainRef(sourceId, EntityKind.ROUTE, route.id),
                    PreparedList(route.geometry.points.map { it.toCoordinates() }),
                    route,
                )
            }
        }
        vehicles = nextVehicles.associateBy { it.ref.id }
        routes = nextRoutes.associateBy { it.ref.id }
        return PreparedFleet(value.revision, PreparedList(nextVehicles), PreparedList(nextRoutes)).also {
            snapshot = value
            prepared = it
        }
    }

    private fun Position.toCoordinates(): Gmc = Gmc.ofDegrees(latitudeDegrees, longitudeDegrees)
}

/** Wrap only fresh, privately owned normalization results; do not expose their mutable iterators. */
private class PreparedList<T>(private val elements: List<T>) : AbstractList<T>() {
    override val size: Int get() = elements.size
    override fun get(index: Int): T = elements[index]
}

internal data class ViewAppearance(val alternate: Boolean = false, val routesVisible: Boolean = true)

/** Each view owns its derived store, listeners and selection, but not its source. Single UI writer. */
internal class FleetView(initialAppearance: ViewAppearance = ViewAppearance()) : AutoCloseable {
    val store = FeatureStore<Gmc>(WebMercatorSpace)
    private val _selection = MutableStateFlow<DomainRef?>(null)
    val selection: StateFlow<DomainRef?> get() = _selection
    private val _revision = MutableStateFlow(-1L)
    val revision: StateFlow<Long> get() = _revision
    private val _appearance = MutableStateFlow(initialAppearance)
    val appearance: StateFlow<ViewAppearance> get() = _appearance
    private var prepared: PreparedFleet? = null
    private var entries = emptyMap<String, Entry>()
    private var closed = false

    private class Entry(
        val ref: DomainRef,
        val data: Any,
        val selected: Boolean,
        val appearance: ViewAppearance,
        val feature: Feature<Gmc>,
    )

    fun apply(value: PreparedFleet, selected: DomainRef? = _selection.value) {
        check(!closed) { "View is closed" }
        prepared = value
        _selection.value = selected?.takeIf(::contains)
        render()
        _revision.value = value.revision
    }

    fun select(ref: DomainRef) {
        if (closed || !contains(ref)) return
        _selection.value = ref
        render()
    }

    fun selectedVehicle(): Vehicle? = prepared?.vehicles?.firstOrNull { it.ref == _selection.value }?.model

    fun hitTest(point: ViewPoint<Gmc>): DomainRef? = entries.values.firstOrNull {
        val feature = it.feature
        feature is DomainFeature && point in feature
    }?.ref

    fun selectAt(point: ViewPoint<Gmc>) {
        if (closed) return
        _selection.value = hitTest(point)
        render()
    }

    fun setAppearance(value: ViewAppearance) {
        if (closed || _appearance.value == value) return
        _appearance.value = value
        if (!value.routesVisible && _selection.value?.kind == EntityKind.ROUTE) _selection.value = null
        render()
    }

    private fun contains(ref: DomainRef?): Boolean = ref != null && prepared?.let { value ->
        value.vehicles.any { it.ref == ref } ||
                (_appearance.value.routesVisible && value.routes.any { it.ref == ref && it.points.isNotEmpty() })
    } == true

    private fun render() {
        val value = prepared ?: return
        val appearance = _appearance.value
        val next = LinkedHashMap<String, Entry>()
        val changes = LinkedHashMap<String, Feature<Gmc>?>()
        fun feature(ref: DomainRef, data: Any, create: (Attributes) -> Feature<Gmc>) {
            val selected = ref == _selection.value
            val previous = entries[ref.featureId]
            val entry = if (previous?.data === data && previous.selected == selected && previous.appearance == appearance) {
                previous
            } else {
                val color = when {
                    selected -> Color(0xFFD64C55)
                    ref.kind == EntityKind.ROUTE -> if (appearance.alternate) Color(0xFFE4B065) else Color(0xFF91B9AE)
                    data is PreparedVehicle && data.model.status == VehicleStatus.STOPPED -> Color(0xFF747B83)
                    appearance.alternate -> Color(0xFFB54B3A)
                    else -> Color(0xFF147D92)
                }
                val attributes = Attributes.EMPTY.modified<Feature<Gmc>> {
                    ColorAttribute(color)
                    StrokeAttribute(if (selected) 5f else 3f)
                    ZAttribute(if (ref.kind == EntityKind.VEHICLE) 2f else 1f)
                }
                Entry(ref, data, selected, appearance, create(attributes))
            }
            next[ref.featureId] = entry
            if (entry !== previous) changes[ref.featureId] = entry.feature
        }
        // Match visual priority without relying on FeatureStore insertion order after updates.
        value.vehicles.forEach { vehicle ->
            feature(vehicle.ref, vehicle) {
                CircleFeature(WebMercatorSpace, vehicle.position, if (vehicle.ref == _selection.value) 10.dp else 7.dp, it)
            }
        }
        if (appearance.routesVisible) value.routes.forEach { route ->
            if (route.points.isNotEmpty()) feature(route.ref, route) {
                if (route.points.size == 1) {
                    CircleFeature(WebMercatorSpace, route.points.single(), 3.dp, it)
                } else {
                    MultiLineFeature(WebMercatorSpace, route.points, it)
                }
            }
        }
        entries.keys.filterNot { it in next }.forEach { changes[it] = null }
        if (changes.isNotEmpty()) store.putFeatures(changes)
        entries = next
    }

    override fun close() {
        if (closed) return
        closed = true
        store.putFeatures(store.features.keys.associateWith { null })
        entries = emptyMap()
        prepared = null
        _selection.value = null
    }
}

internal class FleetPresentation(sourceId: String, model: FleetModel, parentScope: CoroutineScope) : AutoCloseable {
    private val job = SupervisorJob(parentScope.coroutineContext[Job])
    private val scope = CoroutineScope(parentScope.coroutineContext + job)
    val projection = FleetProjection(sourceId)
    private val _viewBindings = MutableStateFlow(0)
    val viewBindings: StateFlow<Int> get() = _viewBindings
    private val _sourceCollectors = MutableStateFlow(0)
    val sourceCollectors: StateFlow<Int> get() = _sourceCollectors
    val prepared: StateFlow<PreparedFleet> = model.snapshots
        .onStart { _sourceCollectors.value++ }
        .onCompletion { _sourceCollectors.value-- }
        .map { projection.prepare(it) }
        .stateIn(scope, SharingStarted.WhileSubscribed(), projection.prepare(model.snapshot))

    suspend fun renderInto(view: FleetView, selection: StateFlow<DomainRef?>? = null): Unit = coroutineScope {
        val bindingScope = this
        val cancellation = job.invokeOnCompletion { bindingScope.cancel() }
        _viewBindings.value++
        try {
            if (selection == null) {
                prepared.collect { view.apply(it) }
            } else {
                prepared.combine(selection) { data, ref -> view.apply(data, ref) }.collect()
            }
        } finally {
            cancellation.dispose()
            _viewBindings.value--
            view.close()
        }
    }

    override fun close() {
        job.cancel()
    }
}
