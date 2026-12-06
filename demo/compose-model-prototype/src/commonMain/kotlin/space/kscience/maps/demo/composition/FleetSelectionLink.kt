package space.kscience.maps.demo.composition

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import space.kscience.maps.demo.model.FleetModel
import space.kscience.maps.demo.model.FleetSnapshot

/** Screen-owned selection shared by map A and the vehicle list, never by map B. */
internal class FleetSelectionLink(private val sourceId: String, private val model: FleetModel) {
    private val selected = MutableStateFlow<DomainRef?>(null)
    val selection = selected.asStateFlow()

    fun pickVehicle(id: String) = pick(DomainRef(sourceId, EntityKind.VEHICLE, id))

    fun pick(ref: DomainRef?) {
        if (ref == null || contains(model.snapshot, ref)) selected.value = ref
    }

    fun reconcile(snapshot: FleetSnapshot) {
        val ref = selected.value ?: return
        if (!contains(snapshot, ref)) selected.value = null
    }

    private fun contains(snapshot: FleetSnapshot, ref: DomainRef): Boolean =
        ref.sourceId == sourceId && when (ref.kind) {
            EntityKind.VEHICLE -> snapshot.vehicles.any { it.id == ref.id }
            EntityKind.ROUTE -> snapshot.routes.any { it.id == ref.id && it.geometry.points.isNotEmpty() }
        }
}
