package space.kscience.maps.demo.composition

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathHitTester
import androidx.compose.ui.unit.dp
import space.kscience.attributes.Attributes
import space.kscience.attributes.modified
import space.kscience.maps.compose.WebMercatorSpace
import space.kscience.maps.coordinates.Gmc
import space.kscience.maps.coordinates.WebMercatorCoordinates
import space.kscience.maps.coordinates.WebMercatorProjection
import space.kscience.maps.demo.model.MonitoringSnapshot
import space.kscience.maps.demo.model.Position
import space.kscience.maps.demo.model.SiteId
import space.kscience.maps.demo.model.SiteKind
import space.kscience.maps.demo.model.ZoneRing
import space.kscience.maps.features.*
import kotlin.math.log2

private fun Position.gmc(): Gmc = Gmc.ofDegrees(latitudeDegrees, longitudeDegrees)

// Pan and zoom translate and scale this plane; neither changes polygon membership.
private const val REFERENCE_ZOOM = 16
private fun Gmc.projected(): Offset? = WebMercatorProjection.toMercator(this, REFERENCE_ZOOM)?.let { Offset(it.x, it.y) }

internal fun initialMonitoringView(snapshot: MonitoringSnapshot, widthDp: Float, heightDp: Float): ViewPoint<Gmc> {
    var left = Float.POSITIVE_INFINITY
    var right = Float.NEGATIVE_INFINITY
    var top = Float.POSITIVE_INFINITY
    var bottom = Float.NEGATIVE_INFINITY
    fun include(position: Position) {
        val p = position.gmc().projected() ?: return
        left = minOf(left, p.x)
        right = maxOf(right, p.x)
        top = minOf(top, p.y)
        bottom = maxOf(bottom, p.y)
    }
    snapshot.sensors.forEach { include(it.position) }
    snapshot.zones.forEach { it.ring.vertices.forEach(::include) }
    if (!left.isFinite()) return WebMercatorSpace.defaultViewPoint
    val focus = WebMercatorProjection.toGeodetic(WebMercatorCoordinates(REFERENCE_ZOOM, (left + right) / 2, (top + bottom) / 2))
    val scale = minOf(widthDp.coerceAtLeast(1f) / (right - left), heightDp.coerceAtLeast(1f) / (bottom - top))
    return WebMercatorSpace.ViewPoint(focus, (REFERENCE_ZOOM + log2(scale * 0.8f)).coerceIn(2f, 18f))
}

private class ProjectedZone(val ring: ZoneRing) {
    val points: List<Gmc> = buildList { ring.vertices.forEach { add(it.gmc()) } }
    private val origin = points.first().projected() ?: Offset.Zero
    val hitArea: PathHitTester? = run {
        val path = Path()
        points.forEachIndexed { index, point ->
            val p = point.projected()?.minus(origin) ?: return@run null
            if (index == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
        // PathHitTester indexes line segments; make the closing segment explicit.
        path.lineTo(0f, 0f)
        path.close()
        PathHitTester(path)
    }

    fun contains(point: Offset): Boolean = hitArea?.contains(point - origin) == true
}

/** One adapter owns one top-level group; the store can outlive the adapter. Single UI writer. */
internal class MonitoringMap(
    val store: FeatureStore<Gmc> = FeatureStore(WebMercatorSpace),
    groupId: String = "monitoring",
) : AutoCloseable {
    init {
        require(groupId.isNotBlank() && '/' !in groupId) { "Expected a top-level group ID: $groupId" }
        require(store.features.keys.none { it == groupId || it.startsWith("$groupId/") }) {
            "Feature namespace is already in use: $groupId"
        }
    }

    private val group = store.group(groupId) {}.resolve()
    private val zones = mutableMapOf<String, ProjectedZone>()
    private var drawOrder = emptyList<Target>()
    private var closed = false

    private class Target(val id: SiteId, val feature: DomainFeature<Gmc>, val zone: ProjectedZone? = null) {
        val key get() = "${id.kind.name}:${id.id}"
    }

    fun apply(snapshot: MonitoringSnapshot, selected: SiteId?) {
        check(!closed) { "Monitoring map is closed" }
        val next = buildList {
            snapshot.zones.forEachIndexed { index, zone ->
                val shape = zones[zone.id]?.takeIf { it.ring === zone.ring }
                    ?: ProjectedZone(zone.ring).also { zones[zone.id] = it }
                if (shape.hitArea == null) return@forEachIndexed
                val id = SiteId(SiteKind.ZONE, zone.id)
                val color = if (id == selected) Color(0xFFE7AD53) else Color(0xFFABD1CA)
                val style = attributes(color, (index - snapshot.zones.size).toFloat())
                add(Target(id, PolygonFeature(WebMercatorSpace, shape.points, style), shape))
            }
            snapshot.sensors.forEachIndexed { index, sensor ->
                val center = sensor.position.gmc()
                if (center.projected() == null) return@forEachIndexed
                val id = SiteId(SiteKind.SENSOR, sensor.id)
                val color = if (id == selected) Color(0xFFB54B3A) else Color(0xFF186A83)
                add(Target(id, CircleFeature(WebMercatorSpace, center, if (id == selected) 10.dp else 7.dp,
                    attributes(color, index.toFloat()))))
            }
        }
        zones.keys.retainAll(snapshot.zones.map { it.id }.toSet())
        val current = group.features
        val changes = mutableMapOf<String, Feature<Gmc>?>()
        val retained = next.mapTo(mutableSetOf()) { it.key }
        current.keys.filterNot { it in retained }.forEach { changes[it] = null }
        next.forEach { if (current[it.key] != it.feature) changes[it.key] = it.feature }
        if (changes.isNotEmpty()) group.putFeatures(changes)
        drawOrder = next
    }

    fun pick(point: ViewPoint<Gmc>): SiteId? {
        val p = point.focus.projected() ?: return null
        return drawOrder.lastOrNull { target ->
            val zone = target.zone
            if (zone == null) point in target.feature else zone.contains(p)
        }?.id
    }

    override fun close() {
        if (closed) return
        closed = true
        // Removing a group entry alone does not remove its children.
        if (drawOrder.isNotEmpty()) group.putFeatures(drawOrder.associate { it.key to null })
        store.removeFeature(group.groupId)
        drawOrder = emptyList()
        zones.clear()
    }

    private fun attributes(color: Color, z: Float): Attributes = Attributes.EMPTY.modified<Feature<Gmc>> {
        ColorAttribute(color)
        ZAttribute(z)
    }
}
