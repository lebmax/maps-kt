package space.kscience.maps.demo.composition

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.*
import space.kscience.maps.compose.MapCanvasState
import space.kscience.maps.compose.MapView
import space.kscience.maps.demo.model.*
import space.kscience.maps.features.ExperimentalFeatureBindingApi
import space.kscience.maps.features.FeaturePicker
import space.kscience.maps.features.MouseListener
import space.kscience.maps.features.ViewConfig
import space.kscience.maps.features.pick

@Composable
internal fun MonitoringScreen(model: MonitoringModel, onDiagnostics: (String) -> Unit) {
    val snapshot by model.snapshots.collectAsState()
    var requested by remember(model) { mutableStateOf<SiteId?>(null) }
    val selected = requested?.takeIf { it in snapshot }
    var mapVisible by remember { mutableStateOf(true) }
    val pick: (SiteId?) -> Unit = { id -> if (id == null || id in model.snapshot) requested = id }

    SideEffect {
        if (requested?.let { it !in model.snapshot } == true) requested = null
        onDiagnostics(buildJsonObject {
            put("scenario", "monitoring")
            put("revision", snapshot.revision)
            put("sensors", snapshot.sensors.size)
            put("zones", snapshot.zones.size)
            put("mapVisible", mapVisible)
            put("selectedKind", selected?.kind?.name)
            put("selectedId", selected?.id)
        }.toString())
    }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Tool(Icons.Default.SkipNext, "Sample readings") { model.sample() }
            Tool(Icons.Default.SwapVert, "Reverse list order") { model.reorder() }
            Tool(Icons.Default.DeleteOutline, "Remove selected", enabled = selected != null) {
                selected?.let { model.remove(it); requested = null }
            }
            Tool(Icons.Default.RestartAlt, "Reset stations and zones") { model.reset(); requested = null }
            Tool(if (mapVisible) Icons.Default.VisibilityOff else Icons.Default.Map,
                if (mapVisible) "Hide map" else "Show map") { mapVisible = !mapVisible }
            Spacer(Modifier.weight(1f))
            Text("rev ${snapshot.revision}", style = MaterialTheme.typography.caption)
        }
        Divider()
        if (mapVisible) {
            TwoPanes(Modifier.weight(1f).fillMaxWidth()) {
                MonitoringMapPane(snapshot, selected, pick)
                MonitoringList(snapshot, selected, pick, Modifier.fillMaxSize())
            }
        } else {
            MonitoringList(snapshot, selected, pick, Modifier.weight(1f).fillMaxWidth())
        }
    }
}

@Composable
@OptIn(ExperimentalFeatureBindingApi::class)
private fun MonitoringMapPane(snapshot: MonitoringSnapshot, selected: SiteId?, onSelect: (SiteId?) -> Unit) {
    val map = remember { MonitoringMap() }
    val picker = remember(map) { FeaturePicker(map.store) }
    DisposableEffect(map) { onDispose { map.close() } }
    val pick by rememberUpdatedState(onSelect)
    LaunchedEffect(map, snapshot, selected) { map.apply(snapshot, selected) }

    Column(Modifier.fillMaxSize().background(Color(0xFFF1F6F5))) {
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
            val initial = remember { initialMonitoringView(snapshot, maxWidth.value, maxHeight.value) }
            val state = MapCanvasState.remember(
                config = ViewConfig(zoomOnDoubleClick = false, onClick = MouseListener { event, _ ->
                    if (event.buttons.isPrimaryPressed) pick(map.binding.pick(picker, event.changes.first().position)?.owner)
                }),
                initialViewPoint = initial,
            )
            MapView(state, picker, Modifier.fillMaxSize())
        }
        val caption = when (selected?.kind) {
            SiteKind.SENSOR -> snapshot.sensors.first { it.id == selected.id }.let { "${it.name}  ·  ${it.temperatureC} °C" }
            SiteKind.ZONE -> snapshot.zones.first { it.id == selected.id }.let { "${it.name}  ·  ${it.ring.vertices.size} vertices" }
            null -> "No selection"
        }
        Text(caption, Modifier.fillMaxWidth().background(Color.White).padding(8.dp), style = MaterialTheme.typography.caption)
    }
}
