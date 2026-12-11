@file:OptIn(
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class,
    androidx.compose.foundation.ExperimentalFoundationApi::class,
    space.kscience.maps.features.ExperimentalFeatureBindingApi::class,
)

package space.kscience.maps.demo.composition

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BasicTooltipBox
import androidx.compose.foundation.rememberBasicTooltipState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.PopupPositionProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.onEach
import kotlinx.serialization.json.*
import space.kscience.maps.compose.MapCanvasState
import space.kscience.maps.compose.MapView
import space.kscience.maps.compose.WebMercatorSpace
import space.kscience.maps.coordinates.Gmc
import space.kscience.maps.demo.model.FleetModel
import space.kscience.maps.demo.model.MonitoringModel
import space.kscience.maps.features.Feature
import space.kscience.maps.features.FeaturePicker
import space.kscience.maps.features.FeatureRef
import space.kscience.maps.features.ViewConfig
import space.kscience.maps.features.MouseListener

@Composable
fun PrototypeApp(onDiagnostics: (String) -> Unit = {}) {
    val fleet = remember { FleetModel() }
    val monitoring = remember { MonitoringModel() }
    var tab by remember { mutableIntStateOf(0) }
    MaterialTheme(colors = lightColors(primary = Color(0xFF147D92), secondary = Color(0xFFB54B3A))) {
        Column(Modifier.fillMaxSize().background(Color.White)) {
            TabRow(tab, backgroundColor = Color.White, contentColor = MaterialTheme.colors.primary) {
                Tab(tab == 0, { tab = 0 }, text = { Text("Fleet") })
                Tab(tab == 1, { tab = 1 }, text = { Text("Sensors & zones") })
                Tab(tab == 2, { tab = 2 }, text = { Text("Two sources") })
            }
            when (tab) {
                0 -> FleetScreen(fleet, onDiagnostics)
                1 -> MonitoringScreen(monitoring, onDiagnostics)
                else -> SourcesScreen(onDiagnostics)
            }
        }
    }
}

@Composable
private fun FleetScreen(model: FleetModel, onDiagnostics: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val presentation = remember { FleetPresentation("fleet", model, scope) }
    val link = remember { FleetSelectionLink("fleet", model) }
    val selection by link.selection.collectAsState()
    val selectedVehicleId = selection?.takeIf { it.kind == EntityKind.VEHICLE }?.id
    var running by remember { mutableStateOf(false) }
    var openA by remember { mutableStateOf(true) }
    var openB by remember { mutableStateOf(true) }
    var showList by remember { mutableStateOf(false) }
    var generationA by remember { mutableIntStateOf(0) }
    var generationB by remember { mutableIntStateOf(0) }
    val a = remember(generationA) { FleetView() }
    val b = remember(generationB, showList) { if (showList) null else FleetView(ViewAppearance(alternate = true)) }
    val snapshots = remember(model, link) { model.snapshots.onEach(link::reconcile) }
    val snapshot by snapshots.collectAsState(model.snapshot)
    val bindings by presentation.viewBindings.collectAsState()
    val collectors by presentation.sourceCollectors.collectAsState()
    val rects = remember { mutableStateMapOf<String, JsonObject>() }
    val panes = remember { mutableStateMapOf<String, JsonObject>() }
    val density = LocalDensity.current.density
    fun Modifier.record(name: String): Modifier = onGloballyPositioned {
        val json = it.boundsInWindow().toJson(density)
        if (rects[name] != json) rects[name] = json
    }

    LaunchedEffect(running) {
        while (running) {
            delay(100)
            model.advance()
        }
    }
    LaunchedEffect(a, openA) { if (openA) presentation.renderInto(a, link.selection) }
    LaunchedEffect(b, openB) { if (openB && b != null) presentation.renderInto(b) }
    DisposableEffect(a) { onDispose { a.close() } }
    DisposableEffect(b) { onDispose { b?.close() } }
    DisposableEffect(presentation) { onDispose { presentation.close() } }
    val diagnostics = buildJsonObject {
        put("revision", snapshot.revision)
        put("vehicles", snapshot.vehicles.size)
        put("running", running)
        put("bindings", bindings)
        put("sourceCollectors", collectors)
        put("convertedRoutePoints", presentation.projection.convertedRoutePoints)
        put("openA", openA)
        put("openB", openB)
        put("showList", showList)
        put("listSelection", selectedVehicleId?.let(::JsonPrimitive) ?: JsonNull)
        put("rects", JsonObject(rects.toMap()))
        put("panes", JsonObject(panes.toMap()))
    }.toString()
    SideEffect { onDiagnostics(diagnostics) }

    Column(Modifier.fillMaxSize().background(Color.White)) {
        FlowRow(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text("Fleet", Modifier.align(Alignment.CenterVertically).padding(end = 16.dp), style = MaterialTheme.typography.h6)
            Tool(if (running) Icons.Default.Pause else Icons.Default.PlayArrow, "Run", Modifier.record("run")) { running = !running }
            Tool(Icons.Default.SkipNext, "Step", Modifier.record("step")) { model.advance() }
            Tool(Icons.Default.SwapVert, "Reorder", Modifier.record("reorder")) { model.reorder() }
            Tool(Icons.Default.DeleteOutline, "Delete", Modifier.record("delete")) {
                val id = selectedVehicleId ?: b?.selectedVehicle()?.id ?: model.snapshot.vehicles.firstOrNull()?.id
                if (id != null) model.removeVehicle(id)
            }
            Tool(Icons.Default.RestartAlt, "Reset model", Modifier.record("reset")) { model.reset() }
            TextButton(onClick = { if (!openA) generationA++; openA = !openA }, modifier = Modifier.record("openA")) {
                Text(if (openA) "A: on" else "A: off")
            }
            TextButton(onClick = { if (!openB) generationB++; openB = !openB }, modifier = Modifier.record("openB")) {
                val name = if (showList) "List" else "B"
                Text(if (openB) "$name: on" else "$name: off")
            }
            Tool(if (showList) Icons.Default.Map else Icons.Default.List,
                if (showList) "Show map B" else "Show vehicle list", Modifier.record("switchB")) {
                showList = !showList
                openB = true
            }
            Text("rev ${snapshot.revision} / ${snapshot.vehicles.size}", Modifier.align(Alignment.CenterVertically).padding(8.dp))
        }
        Divider()
        TwoPanes(Modifier.weight(1f).fillMaxWidth()) { horizontal ->
            val initialZoom = if (horizontal) 10.3f else 9.5f
            PaneSlot("A", openA, a, presentation, initialZoom, { openA = false }, { generationA++; openA = true }, rects, panes, link::pick)
            if (b != null) {
                PaneSlot("B", openB, b, presentation, initialZoom, { openB = false }, { generationB++; openB = true }, rects, panes)
            } else if (openB) {
                VehicleListPane(snapshot, selectedVehicleId, link::pickVehicle, Modifier.fillMaxSize().record("list"))
            } else {
                ClosedPane("list", Modifier.record("reopenList")) { openB = true }
            }
        }
        Divider()
        Text("map bindings $bindings / active projections $collectors / route points ${presentation.projection.convertedRoutePoints}",
            Modifier.padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.caption)
    }
}

@Composable
internal fun TwoPanes(modifier: Modifier, content: @Composable (horizontal: Boolean) -> Unit) {
    BoxWithConstraints(modifier) {
        val horizontal = maxWidth >= 760.dp
        Layout({ content(horizontal) }, Modifier.fillMaxSize()) { panes, constraints ->
            val width = constraints.maxWidth
            val height = constraints.maxHeight
            val w = if (horizontal) width / 2 else width
            val h = if (horizontal) height else height / 2
            val first = panes[0].measure(Constraints.fixed(w, h))
            val second = panes[1].measure(Constraints.fixed(if (horizontal) width - w else w, if (horizontal) h else height - h))
            layout(width, height) {
                first.place(0, 0)
                second.place(if (horizontal) w else 0, if (horizontal) 0 else h)
            }
        }
    }
}

private class FleetClick(private val view: FleetView) {
    val picker = FeaturePicker(view.store)
    private var pressed: FeatureRef<Gmc, Feature<Gmc>>? = null

    fun press(position: Offset) {
        pressed = picker.pick(position)
    }

    fun complete(position: Offset, select: (DomainRef?) -> Unit) {
        val down = pressed
        pressed = null
        val up = picker.pick(position)
        if (down == null) {
            if (up == null) select(null)
            return
        }
        // A removed part's reference stays invalid even when its domain ID is reused.
        val part = view.binding.ownerOf(down) ?: return
        if (up != null && view.binding.ownerOf(up) == part) select(part.owner)
    }
}

@Composable
internal fun PaneSlot(
    id: String,
    open: Boolean,
    view: FleetView,
    presentation: FleetPresentation,
    initialZoom: Float,
    onClose: () -> Unit,
    onOpen: () -> Unit,
    rects: MutableMap<String, JsonObject>,
    panes: MutableMap<String, JsonObject>,
    onPick: ((DomainRef?) -> Unit)? = null,
) {
    val density = LocalDensity.current
    fun Modifier.record(name: String): Modifier = onGloballyPositioned {
        val json = it.boundsInWindow().toJson(density.density)
        if (rects[name] != json) rects[name] = json
    }
    if (!open) {
        ClosedPane(id, Modifier.record("reopen$id"), onOpen)
        return
    }
    val revision by view.revision.collectAsState()
    val selection by view.selection.collectAsState()
    val appearance by view.appearance.collectAsState()
    val click = remember(view) { FleetClick(view) }
    val pickAt by rememberUpdatedState { position: Offset ->
        click.complete(position, onPick ?: view::select)
    }
    val mapState = MapCanvasState.remember(
        config = ViewConfig(
            zoomOnDoubleClick = false,
            onClick = MouseListener { event, _ ->
                if (event.buttons.isPrimaryPressed) pickAt(event.changes.first().position)
            },
        ),
        initialViewPoint = WebMercatorSpace.ViewPoint(Gmc.ofDegrees(55.80, 37.625), initialZoom),
    )
    var mapRect by remember { mutableStateOf(Rect.Zero) }
    val focus = mapState.viewPoint.focus
    val zoom = mapState.zoom
    val canvasSize = mapState.canvasSize
    val first = presentation.prepared.value.vehicles.firstOrNull()
    val offset = first?.let { mapState.toOffset(it.position, density) }
    val paneDiagnostics = buildJsonObject {
        put("revision", revision)
        put("selection", selection?.id?.let(::JsonPrimitive) ?: JsonNull)
        put("alternate", appearance.alternate)
        put("routesVisible", appearance.routesVisible)
        put("zoom", zoom)
        put("focus", focus.toString())
        put("width_dp", canvasSize.width.value)
        put("height_dp", canvasSize.height.value)
        if (first != null && offset != null) putJsonObject("firstVehicle") {
            put("id", first.ref.id)
            put("x", (mapRect.left + offset.x) / density.density)
            put("y", (mapRect.top + offset.y) / density.density)
        }
    }
    SideEffect { if (panes[id] != paneDiagnostics) panes[id] = paneDiagnostics }
    DisposableEffect(id) { onDispose { panes.remove(id) } }
    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(id, style = MaterialTheme.typography.h6)
            Text("rev $revision", Modifier.weight(1f).padding(horizontal = 8.dp), style = MaterialTheme.typography.caption)
            Tool(Icons.Default.Palette, "Style $id", Modifier.record("style$id")) {
                view.setAppearance(appearance.copy(alternate = !appearance.alternate))
            }
            Tool(if (appearance.routesVisible) Icons.Default.Route else Icons.Default.VisibilityOff, "Routes $id", Modifier.record("routes$id")) {
                if (appearance.routesVisible && selection?.kind == EntityKind.ROUTE) onPick?.invoke(null)
                view.setAppearance(appearance.copy(routesVisible = !appearance.routesVisible))
            }
            Tool(Icons.Default.CenterFocusStrong, "Reset view $id", Modifier.record("reset$id")) {
                mapState.viewPoint = WebMercatorSpace.ViewPoint(Gmc.ofDegrees(55.80, 37.625), initialZoom)
            }
            Tool(Icons.Default.Close, "Close $id", Modifier.record("close$id"), onClick = onClose)
        }
        Box(Modifier.weight(1f).fillMaxWidth().onGloballyPositioned {
            mapRect = it.boundsInWindow()
            val json = mapRect.toJson(density.density)
            if (rects["map$id"] != json) rects["map$id"] = json
        }.background(if (appearance.alternate) Color(0xFFFAF7F2) else Color(0xFFF1F6F5))) {
            Canvas(Modifier.fillMaxSize()) {
                val step = 48.dp.toPx()
                var x = 0f
                while (x < size.width) {
                    drawLine(Color(0xFFE0E7E5), Offset(x, 0f), Offset(x, size.height))
                    x += step
                }
                var y = 0f
                while (y < size.height) {
                    drawLine(Color(0xFFE0E7E5), Offset(0f, y), Offset(size.width, y))
                    y += step
                }
            }
            MapView(mapState, click.picker, Modifier.fillMaxSize().pointerInput(click) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        if (event.type == PointerEventType.Press && event.buttons.isPrimaryPressed &&
                            event.changes.first().changedToDownIgnoreConsumed()
                        ) click.press(event.changes.first().position)
                    }
                }
            })
        }
        Text(selection?.let { "${it.sourceId} / ${it.id}" } ?: "-",
            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp), style = MaterialTheme.typography.caption)
    }
}

@Composable
private fun ClosedPane(id: String, buttonModifier: Modifier, onOpen: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Color(0xFFF2F4F5)), contentAlignment = Alignment.Center) {
        TextButton(onClick = onOpen, modifier = buttonModifier) { Text("Open $id") }
    }
}

@Composable
internal fun Tool(icon: ImageVector, label: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    BasicTooltipBox(
        positionProvider = ToolTipPosition,
        state = rememberBasicTooltipState(),
        modifier = modifier,
        focusable = false,
        tooltip = { Surface(elevation = 4.dp) { Text(label, Modifier.padding(8.dp)) } },
    ) {
        IconButton(onClick, Modifier.size(40.dp), enabled = enabled) { Icon(icon, contentDescription = label) }
    }
}

private object ToolTipPosition : PopupPositionProvider {
    override fun calculatePosition(
        anchorBounds: IntRect,
        windowSize: IntSize,
        layoutDirection: LayoutDirection,
        popupContentSize: IntSize,
    ): IntOffset = IntOffset(
        anchorBounds.left.coerceIn(0, (windowSize.width - popupContentSize.width).coerceAtLeast(0)),
        (anchorBounds.bottom + 4).coerceIn(0, (windowSize.height - popupContentSize.height).coerceAtLeast(0)),
    )
}

private fun Rect.toJson(density: Float): JsonObject = buildJsonObject {
    put("x", left / density)
    put("y", top / density)
    put("width", width / density)
    put("height", height / density)
}
