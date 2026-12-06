package space.kscience.maps.demo.model

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.math.abs

enum class SiteKind {
    SENSOR,
    ZONE,
}

data class SiteId(val kind: SiteKind, val id: String) {
    init {
        require(id.isNotBlank()) { "Site ID must not be blank" }
    }
}

data class Sensor(
    val id: String,
    val name: String,
    val position: Position,
    val temperatureC: Double,
) {
    init {
        require(id.isNotBlank()) { "Sensor ID must not be blank" }
        require(name.isNotBlank()) { "Sensor name must not be blank" }
        validatePosition(position)
        require(temperatureC.isFinite()) { "Temperature must be finite" }
    }
}

/** An open, simple planar ring with each latitude/longitude span limited to 0.15 degrees. */
class ZoneRing(vertices: List<Position>) {
    val vertices: List<Position> = immutableList(vertices)

    init {
        validateRing(this.vertices)
    }
}

data class Zone(val id: String, val name: String, val ring: ZoneRing) {
    init {
        require(id.isNotBlank()) { "Zone ID must not be blank" }
        require(name.isNotBlank()) { "Zone name must not be blank" }
    }
}

class MonitoringSnapshot(
    val revision: Long,
    sensors: List<Sensor>,
    zones: List<Zone>,
) {
    val sensors: List<Sensor> = immutableList(sensors)
    val zones: List<Zone> = immutableList(zones)

    init {
        require(revision >= 0) { "Revision must not be negative" }
        require(this.sensors.map { it.id }.toSet().size == this.sensors.size) {
            "Sensor IDs must be unique"
        }
        require(this.zones.map { it.id }.toSet().size == this.zones.size) {
            "Zone IDs must be unique"
        }
    }

    operator fun contains(id: SiteId): Boolean = when (id.kind) {
        SiteKind.SENSOR -> sensors.any { it.id == id.id }
        SiteKind.ZONE -> zones.any { it.id == id.id }
    }
}

class MonitoringModel(initial: MonitoringSnapshot = sampleMonitoring()) {
    private val mutableSnapshots = MutableStateFlow(initial)

    val snapshots: StateFlow<MonitoringSnapshot> = mutableSnapshots.asStateFlow()
    val snapshot: MonitoringSnapshot
        get() = mutableSnapshots.value

    fun sample() {
        val current = snapshot
        val nextSensors = current.sensors.map { sensor ->
            sensor.copy(temperatureC = sensor.temperatureC + TEMPERATURE_STEP_C)
        }
        publish(MonitoringSnapshot(current.revision + 1, nextSensors, current.zones))
    }

    fun reorder() {
        val current = snapshot
        publish(MonitoringSnapshot(current.revision + 1, current.sensors.reversed(), current.zones.reversed()))
    }

    fun remove(id: SiteId) {
        val current = snapshot
        when (id.kind) {
            SiteKind.SENSOR -> {
                val nextSensors = current.sensors.filterNot { it.id == id.id }
                if (nextSensors.size == current.sensors.size) return
                publish(MonitoringSnapshot(current.revision + 1, nextSensors, current.zones))
            }

            SiteKind.ZONE -> {
                val nextZones = current.zones.filterNot { it.id == id.id }
                if (nextZones.size == current.zones.size) return
                publish(MonitoringSnapshot(current.revision + 1, current.sensors, nextZones))
            }
        }
    }

    fun replaceRing(id: String, ring: ZoneRing) {
        val current = snapshot
        val zoneIndex = current.zones.indexOfFirst { it.id == id }
        require(zoneIndex >= 0) { "Unknown zone ID: $id" }
        val nextZones = current.zones.mapIndexed { index, zone ->
            if (index == zoneIndex) zone.copy(ring = ring) else zone
        }
        publish(MonitoringSnapshot(current.revision + 1, current.sensors, nextZones))
    }

    fun reset() {
        val current = snapshot
        val sample = sampleMonitoring()
        publish(MonitoringSnapshot(current.revision + 1, sample.sensors, sample.zones))
    }

    private fun publish(next: MonitoringSnapshot) {
        mutableSnapshots.value = next
    }
}

fun sampleMonitoring(): MonitoringSnapshot = MonitoringSnapshot(
    revision = 0,
    sensors = listOf(
        Sensor("north", "North sensor", Position(55.797, 37.625), 17.5),
        Sensor("east", "East sensor", Position(55.811, 37.644), 19.2),
        Sensor("south", "South sensor", Position(55.792, 37.632), 14.8),
    ),
    zones = listOf(
        Zone(
            id = "north",
            name = "North zone",
            ring = ZoneRing(
                listOf(
                    Position(55.795, 37.620),
                    Position(55.795, 37.635),
                    Position(55.800, 37.635),
                    Position(55.800, 37.630),
                    Position(55.810, 37.630),
                    Position(55.810, 37.620),
                ),
            ),
        ),
        Zone(
            id = "east",
            name = "East zone",
            ring = ZoneRing(
                listOf(
                    Position(55.802, 37.638),
                    Position(55.802, 37.650),
                    Position(55.809, 37.650),
                    Position(55.809, 37.638),
                ),
            ),
        ),
    ),
)

private fun validateRing(vertices: List<Position>) {
    require(vertices.size >= 3) { "A ring must have at least three vertices" }
    vertices.forEach(::validatePosition)

    for (firstIndex in vertices.indices) {
        for (secondIndex in firstIndex + 1 until vertices.size) {
            require(!samePosition(vertices[firstIndex], vertices[secondIndex])) {
                "A ring must not repeat vertices or include its closing vertex"
            }
        }
    }

    val latitudeSpan = vertices.maxOf { it.latitudeDegrees } - vertices.minOf { it.latitudeDegrees }
    val longitudeSpan = vertices.maxOf { it.longitudeDegrees } - vertices.minOf { it.longitudeDegrees }
    require(latitudeSpan <= MAX_RING_SPAN_DEGREES && longitudeSpan <= MAX_RING_SPAN_DEGREES) {
        "A ring must be local: each coordinate span must not exceed 0.15 degrees"
    }
    require(abs(signedTwiceArea(vertices)) > 0.0) { "A ring must have non-zero area" }

    for (firstEdge in vertices.indices) {
        val firstStart = vertices[firstEdge]
        val firstEnd = vertices[(firstEdge + 1) % vertices.size]
        for (secondEdge in firstEdge + 1 until vertices.size) {
            if (secondEdge == firstEdge + 1 || firstEdge == 0 && secondEdge == vertices.lastIndex) continue
            val secondStart = vertices[secondEdge]
            val secondEnd = vertices[(secondEdge + 1) % vertices.size]
            require(!segmentsIntersect(firstStart, firstEnd, secondStart, secondEnd)) {
                "A ring must not self-intersect"
            }
        }
    }
}

private fun signedTwiceArea(vertices: List<Position>): Double {
    val origin = vertices.first()
    var area = 0.0
    for (index in vertices.indices) {
        val first = vertices[index]
        val second = vertices[(index + 1) % vertices.size]
        val firstX = first.longitudeDegrees - origin.longitudeDegrees
        val firstY = first.latitudeDegrees - origin.latitudeDegrees
        val secondX = second.longitudeDegrees - origin.longitudeDegrees
        val secondY = second.latitudeDegrees - origin.latitudeDegrees
        area += firstX * secondY - secondX * firstY
    }
    return area
}

private fun segmentsIntersect(a: Position, b: Position, c: Position, d: Position): Boolean {
    val abc = orientation(a, b, c)
    val abd = orientation(a, b, d)
    val cda = orientation(c, d, a)
    val cdb = orientation(c, d, b)

    if ((abc > 0.0 && abd < 0.0 || abc < 0.0 && abd > 0.0) &&
        (cda > 0.0 && cdb < 0.0 || cda < 0.0 && cdb > 0.0)
    ) return true

    return abc == 0.0 && onSegment(a, b, c) ||
        abd == 0.0 && onSegment(a, b, d) ||
        cda == 0.0 && onSegment(c, d, a) ||
        cdb == 0.0 && onSegment(c, d, b)
}

private fun orientation(a: Position, b: Position, point: Position): Double =
    (b.longitudeDegrees - a.longitudeDegrees) * (point.latitudeDegrees - a.latitudeDegrees) -
        (b.latitudeDegrees - a.latitudeDegrees) * (point.longitudeDegrees - a.longitudeDegrees)

private fun onSegment(a: Position, b: Position, point: Position): Boolean =
    point.longitudeDegrees in minOf(a.longitudeDegrees, b.longitudeDegrees)..maxOf(a.longitudeDegrees, b.longitudeDegrees) &&
        point.latitudeDegrees in minOf(a.latitudeDegrees, b.latitudeDegrees)..maxOf(a.latitudeDegrees, b.latitudeDegrees)

private fun samePosition(first: Position, second: Position): Boolean =
    first.latitudeDegrees == second.latitudeDegrees && first.longitudeDegrees == second.longitudeDegrees

private const val MAX_RING_SPAN_DEGREES = 0.15
private const val TEMPERATURE_STEP_C = 0.5
