@file:OptIn(ExperimentalFeatureBindingApi::class)

package space.kscience.maps.demo.composition

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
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

private fun ZoneRing.mapPoints(): List<Gmc>? = buildList {
    for (vertex in vertices) {
        val point = vertex.gmc()
        if (point.projected() == null) return null
        add(point)
    }
}

internal fun SiteId.mapPart(): FeaturePart<SiteId> = when (kind) {
    SiteKind.SENSOR -> FeaturePart(this, "marker")
    SiteKind.ZONE -> FeaturePart(this, "fill")
}

/** One adapter owns one top-level group; the store can outlive the adapter. Single UI writer. */
internal class MonitoringMap(
    val store: FeatureStore<Gmc> = FeatureStore(WebMercatorSpace),
    groupId: String = "monitoring",
) : AutoCloseable {
    val binding = FeatureBinding<Gmc, SiteId>(store, groupId)
    private val pointsByRing = mutableMapOf<ZoneRing, List<Gmc>>()
    private var closed = false

    fun apply(snapshot: MonitoringSnapshot, selected: SiteId?) {
        check(!closed) { "Monitoring map is closed" }
        binding.replace(buildList {
            snapshot.zones.forEachIndexed { index, zone ->
                val points = pointsByRing.getOrPut(zone.ring) { zone.ring.mapPoints() ?: return@forEachIndexed }
                val id = SiteId(SiteKind.ZONE, zone.id)
                val color = if (id == selected) Color(0xFFE7AD53) else Color(0xFFABD1CA)
                val style = attributes(color, (index - snapshot.zones.size).toFloat())
                add(id.mapPart() to PolygonFeature(WebMercatorSpace, points, style))
            }
            snapshot.sensors.forEachIndexed { index, sensor ->
                val center = sensor.position.gmc()
                if (center.projected() == null) return@forEachIndexed
                val id = SiteId(SiteKind.SENSOR, sensor.id)
                val color = if (id == selected) Color(0xFFB54B3A) else Color(0xFF186A83)
                add(id.mapPart() to CircleFeature(WebMercatorSpace, center, if (id == selected) 10.dp else 7.dp,
                    attributes(color, index.toFloat())))
            }
        })
        pointsByRing.keys.retainAll(snapshot.zones.mapTo(mutableSetOf()) { it.ring })
    }

    override fun close() {
        if (closed) return
        closed = true
        binding.close()
        pointsByRing.clear()
    }

    private fun attributes(color: Color, z: Float): Attributes = Attributes.EMPTY.modified<Feature<Gmc>> {
        ColorAttribute(color)
        ZAttribute(z)
    }
}
