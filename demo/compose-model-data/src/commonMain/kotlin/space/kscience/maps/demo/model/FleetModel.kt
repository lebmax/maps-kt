package space.kscience.maps.demo.model

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.PI
import kotlin.math.sin

data class Position(val latitudeDegrees: Double, val longitudeDegrees: Double)

enum class VehicleStatus {
    IDLE,
    MOVING,
    STOPPED,
}

data class Vehicle(
    val id: String,
    val position: Position,
    val status: VehicleStatus = VehicleStatus.MOVING,
)

class RouteGeometry(points: Iterable<Position>) {
    val points: List<Position> = immutableList(points)

    init {
        this.points.forEach(::validatePosition)
    }
}

data class Route(val id: String, val geometry: RouteGeometry)

class FleetSnapshot(
    val revision: Long,
    vehicles: List<Vehicle>,
    routes: List<Route>,
) {
    val vehicles: List<Vehicle> = immutableList(vehicles)
    val routes: List<Route> = immutableList(routes)

    init {
        require(this.vehicles.map { it.id }.toSet().size == this.vehicles.size) {
            "Vehicle IDs must be unique"
        }
        require(this.routes.map { it.id }.toSet().size == this.routes.size) {
            "Route IDs must be unique"
        }
        this.vehicles.forEach { validatePosition(it.position) }
    }
}

class FleetModel(initial: FleetSnapshot = sampleFleet()) {
    private val mutableSnapshots = MutableStateFlow(initial)

    val snapshots: StateFlow<FleetSnapshot> = mutableSnapshots.asStateFlow()
    val snapshot: FleetSnapshot
        get() = mutableSnapshots.value

    fun advance() {
        val current = snapshot
        val nextVehicles = current.vehicles.map { vehicle ->
            if (vehicle.status != VehicleStatus.MOVING) {
                vehicle
            } else {
                vehicle.copy(
                    position = Position(
                        latitudeDegrees = (vehicle.position.latitudeDegrees + MOVEMENT_STEP_DEGREES)
                            .coerceIn(-90.0, 90.0),
                        longitudeDegrees = (vehicle.position.longitudeDegrees + MOVEMENT_STEP_DEGREES)
                            .coerceIn(-180.0, 180.0),
                    ),
                )
            }
        }
        publish(FleetSnapshot(current.revision + 1, nextVehicles, current.routes))
    }

    fun reorder() {
        val current = snapshot
        publish(FleetSnapshot(current.revision + 1, current.vehicles.reversed(), current.routes))
    }

    fun removeVehicle(id: String) {
        val current = snapshot
        val nextVehicles = current.vehicles.filterNot { it.id == id }
        if (nextVehicles.size == current.vehicles.size) return
        publish(FleetSnapshot(current.revision + 1, nextVehicles, current.routes))
    }

    fun replaceRoute(id: String, geometry: RouteGeometry) {
        val current = snapshot
        val routeIndex = current.routes.indexOfFirst { it.id == id }
        require(routeIndex >= 0) { "Unknown route ID: $id" }
        val nextRoutes = current.routes.mapIndexed { index, route ->
            if (index == routeIndex) route.copy(geometry = geometry) else route
        }
        publish(FleetSnapshot(current.revision + 1, current.vehicles, nextRoutes))
    }

    fun reset() {
        val current = snapshot
        val sample = sampleFleet()
        publish(FleetSnapshot(current.revision + 1, sample.vehicles, sample.routes))
    }

    private fun publish(next: FleetSnapshot) {
        mutableSnapshots.value = next
    }
}

fun sampleFleet(vehicleCount: Int = 12, routePointCount: Int = 128): FleetSnapshot {
    require(vehicleCount >= 0) { "vehicleCount must not be negative" }
    require(routePointCount >= 0) { "routePointCount must not be negative" }

    val routes = (0 until ROUTE_COUNT).map { routeIndex ->
        val points = (0 until routePointCount).map { pointIndex ->
            val progress = if (routePointCount <= 1) {
                0.0
            } else {
                pointIndex.toDouble() / (routePointCount - 1).toDouble()
            }
            routePosition(routeIndex, progress)
        }
        Route("route-$routeIndex", RouteGeometry(points))
    }

    val vehiclesPerRoad = (vehicleCount + ROUTE_COUNT - 1) / ROUTE_COUNT
    val vehicles = (0 until vehicleCount).map { index ->
        val roadIndex = index % ROUTE_COUNT
        val vehicleOnRoad = index / ROUTE_COUNT
        val progress = (vehicleOnRoad + 1).toDouble() / (vehiclesPerRoad + 1).toDouble()
        val status = when (index % 3) {
            0 -> VehicleStatus.IDLE
            1 -> VehicleStatus.MOVING
            else -> VehicleStatus.STOPPED
        }
        Vehicle(
            id = "vehicle-$index",
            position = routePosition(roadIndex, progress),
            status = status,
        )
    }

    return FleetSnapshot(revision = 0, vehicles = vehicles, routes = routes)
}

private class ImmutableList<T>(values: Iterable<T>) : AbstractList<T>() {
    private val elements = values.toList()

    override val size: Int
        get() = elements.size

    override fun get(index: Int): T = elements[index]
}

internal fun <T> immutableList(values: Iterable<T>): List<T> = ImmutableList(values)

internal fun validatePosition(position: Position) {
    require(position.latitudeDegrees.isFinite() && position.longitudeDegrees.isFinite()) {
        "Coordinates must be finite"
    }
    require(position.latitudeDegrees in -90.0..90.0) { "Latitude must be between -90 and 90 degrees" }
    require(position.longitudeDegrees in -180.0..180.0) { "Longitude must be between -180 and 180 degrees" }
}

private fun routePosition(routeIndex: Int, progress: Double): Position {
    val phase = 2.0 * PI * progress
    return when (routeIndex) {
        0 -> Position(
            latitudeDegrees = 55.72 + 0.012 * sin(2.0 * phase),
            longitudeDegrees = 37.50 + 0.22 * progress,
        )

        1 -> Position(
            latitudeDegrees = 55.68 + 0.14 * progress,
            longitudeDegrees = 37.55 + 0.012 * sin(3.0 * phase),
        )

        else -> Position(
            latitudeDegrees = 55.82 + 0.10 * progress + 0.008 * sin(2.0 * phase),
            longitudeDegrees = 37.73 - 0.20 * progress + 0.014 * sin(phase),
        )
    }
}

private const val ROUTE_COUNT = 3
private const val MOVEMENT_STEP_DEGREES = 0.0001
