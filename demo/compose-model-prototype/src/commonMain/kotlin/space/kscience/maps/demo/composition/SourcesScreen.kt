@file:OptIn(ExperimentalFeatureBindingApi::class)

package space.kscience.maps.demo.composition

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.*
import kotlinx.serialization.json.*
import space.kscience.maps.compose.MapCanvasState
import space.kscience.maps.compose.MapView
import space.kscience.maps.compose.WebMercatorSpace
import space.kscience.maps.coordinates.Gmc
import space.kscience.maps.features.*

private data class DisplayedStation(val selected: Boolean, val temperatureC: Double)

@Composable
internal fun SourcesScreen(onDiagnostics: (String) -> Unit = {}) {
    val sources = StationSource.entries
    val models = remember { sources.associateWith { it.model() } }
    val visible = remember { mutableStateMapOf(*sources.map { it to true }.toTypedArray()) }
    var selection by remember { mutableStateOf<StationKey?>(null) }
    val store = remember { FeatureStore<Gmc>(WebMercatorSpace) }
    val picker = remember(store) { FeaturePicker(store) }
    val snapshots = sources.associateWith { models.getValue(it).snapshots.collectAsState().value }
    val parts = sources.filter { visible.getValue(it) }.associateWith { source ->
        key(source) {
            stationParts(source, snapshots.getValue(source).sensors, selection?.takeIf { it.source == source }?.id)
        }
    }
    val bindings by rememberUpdatedState(parts.map { (source, marks) ->
        key(source) { rememberStationBinding(store, source, marks) }
    })
    val state = MapCanvasState.remember(
        config = ViewConfig(zoomOnDoubleClick = false, onClick = MouseListener { event, _ ->
            if (event.buttons.isPrimaryPressed) {
                selection = picker.pick(event.changes.first().position)?.let { hit ->
                    bindings.firstNotNullOfOrNull { it.ownerOf(hit) }?.owner
                }
            }
        }),
        initialViewPoint = WebMercatorSpace.ViewPoint(Gmc.ofDegrees(55.75, 37.60), 14f),
    )

    // Read-only window coordinates let both host tests send real pointer input.
    val density = LocalDensity.current.density
    var origin by remember { mutableStateOf(Offset.Zero) }
    val controls = remember { mutableStateMapOf<String, Offset>() }
    val rowStates = remember { mutableStateMapOf<String, DisplayedStation>() }
    fun Modifier.track(name: String) = onGloballyPositioned { controls[name] = it.boundsInWindow().center / density }
    val targets = buildJsonObject {
        fun target(name: String, x: Float, y: Float) = put(name, buildJsonObject { put("x", x); put("y", y) })
        controls.forEach { (name, p) -> target(name, p.x, p.y) }
        for (layer in parts.values) for (part in layer) {
            val anchor = with(state) { part.anchor.toDpOffset() }
            val center = part.feature.attributes[FeatureHitBoundsAttribute]?.let {
                DpOffset((it.left + it.right) / 2, (it.top + it.bottom) / 2)
            } ?: DpOffset.Zero
            target("${part.key.partId}:${part.key.owner.source.id}:${part.key.owner.id}",
                origin.x + anchor.x.value + center.x.value, origin.y + anchor.y.value + center.y.value)
        }
    }
    val diagnostics = buildJsonObject {
        put("scenario", "sources")
        put("targets", targets)
        put("visible", buildJsonObject { for (source in sources) put(source.id, visible.getValue(source)) })
        put("rows", buildJsonObject { rowStates.forEach { (id, row) -> put(id, row.selected) } })
        put("readings", buildJsonObject { rowStates.forEach { (id, row) -> put(id, row.temperatureC) } })
    }.toString()
    SideEffect { onDiagnostics(diagnostics) }

    TwoPanes(Modifier.fillMaxSize()) {
        MapView(state, picker, Modifier.fillMaxSize().background(Color(0xFFEAF1F1)).onGloballyPositioned {
            origin = it.positionInWindow() / density
        })
        Column(Modifier.fillMaxSize().background(Color.White).verticalScroll(rememberScrollState())) {
            for (source in sources) {
                val snapshot = snapshots.getValue(source)
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).background(source.color, CircleShape))
                    Text("${source.title} network", Modifier.weight(1f).padding(8.dp), style = MaterialTheme.typography.h6)
                    Tool(Icons.Default.Refresh, "Sample ${source.title}", Modifier.track("sample:${source.id}")) {
                        models.getValue(source).sample()
                    }
                    val shown = visible.getValue(source)
                    Tool(if (shown) Icons.Default.Visibility else Icons.Default.VisibilityOff,
                        if (shown) "Hide ${source.title}" else "Show ${source.title}", Modifier.track("toggle:${source.id}")) {
                        visible[source] = !shown
                    }
                }
                for (sensor in snapshot.sensors) {
                    val station = StationKey(source, sensor.id)
                    val id = "${source.id}:${sensor.id}"
                    val selected = selection == station
                    SideEffect { rowStates[id] = DisplayedStation(selected, sensor.temperatureC) }
                    Row(Modifier.fillMaxWidth().track("row:$id").selectable(selected) { selection = station }
                        .background(if (selected) source.color.copy(alpha = 0.14f) else Color.White)
                        .padding(horizontal = 20.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(sensor.name, Modifier.weight(1f))
                        Text("${sensor.temperatureC} °C", style = MaterialTheme.typography.body2)
                    }
                }
                Divider()
            }
        }
    }
}
