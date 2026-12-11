@file:OptIn(ExperimentalFeatureBindingApi::class)

package space.kscience.maps.features

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import space.kscience.attributes.Attributes
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class RenderedPickingTest {
    @Test
    fun transparentPolygonDoesNotOccludeTheMarkerBelowIt() {
        val store = FeatureStore(PixelSpace)
        val center = Offset(20f, 20f)
        addCircle(store, "sensor", center, 5.dp, Color.Blue)
        store.feature("zone", PolygonFeature(PixelSpace,
            listOf(Offset(10f, 10f), Offset(40f, 10f), Offset(10f, 40f)),
            Attributes<Feature<Offset>> { ZAttribute(1f); AlphaAttribute(0f) }))
        val picker = FeaturePicker(store)
        val image = drawFrame(store, picker, PixelCanvasState())
        assertEquals(Color.Blue, image.toPixelMap()[20, 20])
        assertEquals("sensor", picker.pick(center)?.id)
    }

    @Test
    fun markerPickingUsesCanvasPixelsAndRejectsOutsideCanvas() {
        val state = PixelCanvasState()
        val store = FeatureStore(PixelSpace)
        addCircle(store, "marker", Offset(16f, 16f), 6.dp, Color.Magenta)
        val picker = FeaturePicker(store)

        val image = drawFrame(store, picker, state, density = 2f)

        assertEquals(Color.Magenta, image.toPixelMap()[32, 32])
        assertEquals("marker", picker.pick(Offset(32f, 32f))?.id)
        assertNull(picker.pick(Offset(-1f, 32f)))
        assertNull(picker.pick(Offset(128f, 32f)))
        assertNull(picker.pick(Offset(32f, 128f)))
        assertNull(picker.pick(Offset(44f, 32f)))
    }

    @Test
    fun markerAndLabelPartsResolveToTheirSharedOwner() {
        val state = PixelCanvasState()
        val store = FeatureStore(PixelSpace)
        val binding = FeatureBinding<Offset, String>(store, "stations")
        val markerPart = FeaturePart("station-1", "marker")
        val labelPart = FeaturePart("station-1", "label")
        val marker = CircleFeature(PixelSpace, Offset(16f, 18f), 5.dp)
        val label = DrawFeature(
            PixelSpace,
            Offset(34f, 30f),
            Attributes<Feature<Offset>> { FeatureHitBoundsAttribute(DpRect(3.dp, (-2).dp, 15.dp, 6.dp)) },
        ) {
            drawRect(Color.Cyan, Offset(3.dp.toPx(), (-2).dp.toPx()), Size(12.dp.toPx(), 8.dp.toPx()))
        }
        binding.replace(listOf(markerPart to marker, labelPart to label))
        val picker = FeaturePicker(store)

        val image = drawFrame(store, picker, state, density = 2f)

        val markerHit = assertNotNull(picker.pick(Offset(32f, 36f)))
        val labelHit = assertNotNull(picker.pick(Offset(80f, 60f)))
        assertEquals(markerPart, binding.ownerOf(markerHit))
        assertEquals(labelPart, binding.ownerOf(labelHit))
        assertEquals(Color.Cyan, image.toPixelMap()[80, 60])
        assertNull(picker.pick(Offset(68f, 60f))) // The anchor is to the left of the label.
    }

    @Test
    fun pickingFollowsZOrderAndUsesPaintOrderForEqualZ() {
        val state = PixelCanvasState()
        val store = FeatureStore(PixelSpace)
        val center = Offset(30f, 30f)
        addCircle(store, "high", center, 8.dp, Color.Magenta, z = 2f)
        addCircle(store, "equal-first", center, 8.dp, Color.Green, z = 1f)
        addCircle(store, "equal-last", center, 8.dp, Color.Yellow, z = 1f)
        addCircle(store, "low", center, 8.dp, Color.Blue, z = 0f)
        val picker = FeaturePicker(store)

        val highImage = drawFrame(store, picker, state)
        assertEquals("high", picker.pick(center)?.id)
        assertEquals(Color.Magenta, highImage.toPixelMap()[30, 30])

        store.removeFeature("high")
        val equalImage = drawFrame(store, picker, state)
        assertEquals("equal-last", picker.pick(center)?.id)
        assertEquals(Color.Yellow, equalImage.toPixelMap()[30, 30])
    }

    @Test
    fun intersectingRoutesAndCarMarkerFollowRenderedPickingOrder() {
        val state = PixelCanvasState()
        val store = FeatureStore(PixelSpace)
        val intersection = Offset(32f, 32f)
        val firstRoute = listOf(Offset(12f, 12f), Offset(52f, 52f))
        val secondRoute = listOf(Offset(12f, 52f), Offset(52f, 12f))

        fun addRoute(id: String, points: List<Offset>, color: Color, z: Float) {
            store.multiLine(
                points,
                Attributes<Feature<Offset>> {
                    ColorAttribute(color)
                    StrokeAttribute(8f)
                    ZAttribute(z)
                },
                id,
            )
        }

        addRoute("route-first", firstRoute, Color.Red, z = 1f)
        addRoute("route-last", secondRoute, Color.Blue, z = 1f)
        val picker = FeaturePicker(store)

        val equalZImage = drawFrame(store, picker, state)
        assertEquals(Color.Blue, equalZImage.toPixelMap()[32, 32])
        assertEquals("route-last", picker.pick(intersection)?.id)

        addRoute("route-first", firstRoute, Color.Red, z = 2f)
        val higherZImage = drawFrame(store, picker, state)
        assertEquals(Color.Red, higherZImage.toPixelMap()[32, 32])
        assertEquals("route-first", picker.pick(intersection)?.id)

        addCircle(store, "car", intersection, 5.dp, Color.Yellow, z = 3f)
        val carImage = drawFrame(store, picker, state)
        assertEquals(Color.Yellow, carImage.toPixelMap()[32, 32])
        assertEquals("car", picker.pick(intersection)?.id)

        store.removeFeature("car")
        val routeImage = drawFrame(store, picker, state)
        assertEquals(Color.Red, routeImage.toPixelMap()[32, 32])
        assertEquals("route-first", picker.pick(intersection)?.id)
    }

    @Test
    fun invisibleAndOutOfZoomFeaturesDoNotBlockPicking() {
        val state = PixelCanvasState()
        val store = FeatureStore(PixelSpace)
        val center = Offset(24f, 24f)
        addCircle(store, "base", center, 7.dp, Color.Blue, z = 0f)
        addCircle(store, "invisible", center, 7.dp, Color.Red, z = 2f, visible = false)
        addCircle(store, "zoomed", center, 7.dp, Color.Green, z = 3f, zoomRange = 3f..4f)
        val picker = FeaturePicker(store)

        val lowZoomImage = drawFrame(store, picker, state)
        assertEquals("base", picker.pick(center)?.id)
        assertEquals(Color.Blue, lowZoomImage.toPixelMap()[24, 24])

        state.viewPoint = PixelViewPoint(Offset.Zero, 3.5f)
        val highZoomImage = drawFrame(store, picker, state)
        assertEquals("zoomed", picker.pick(center)?.id)
        assertEquals(Color.Green, highZoomImage.toPixelMap()[24, 24])
    }

    @Test
    fun stalePaintedTopReturnsNullUntilRedrawThenExposesLowerFeature() {
        val state = PixelCanvasState()
        val store = FeatureStore(PixelSpace)
        val center = Offset(28f, 28f)
        addCircle(store, "bottom", center, 8.dp, Color.Blue, z = 0f)
        addCircle(store, "top", center, 8.dp, Color.Red, z = 1f)
        val picker = FeaturePicker(store)

        drawFrame(store, picker, state)
        assertEquals("top", picker.pick(center)?.id)

        addCircle(store, "top", center, 8.dp, Color.Green, z = 1f)
        assertNull(picker.pick(center))
        val replacedImage = drawFrame(store, picker, state)
        assertEquals("top", picker.pick(center)?.id)
        assertEquals(Color.Green, replacedImage.toPixelMap()[28, 28])

        store.removeFeature("top")
        assertNull(picker.pick(center))
        val removedImage = drawFrame(store, picker, state)
        assertEquals("bottom", picker.pick(center)?.id)
        assertEquals(Color.Blue, removedImage.toPixelMap()[28, 28])
    }
}

private const val CANVAS_SIZE_DP = 64

private fun drawFrame(
    store: FeatureStore<Offset>,
    picker: FeaturePicker<Offset>,
    state: PixelCanvasState,
    density: Float = 1f,
): ImageBitmap {
    val pixelSize = (CANVAS_SIZE_DP * density).toInt()
    val image = ImageBitmap(pixelSize, pixelSize)
    state.canvasSize = DpSize(CANVAS_SIZE_DP.dp, CANVAS_SIZE_DP.dp)
    CanvasDrawScope().draw(
        density = Density(density),
        layoutDirection = LayoutDirection.Ltr,
        canvas = Canvas(image),
        size = Size(pixelSize.toFloat(), pixelSize.toFloat()),
    ) {
        ComposeFeatureDrawScope(this, state, emptyMap(), null).drawFeatureFrame(store.features, picker)
    }
    return image
}

private fun addCircle(
    store: FeatureStore<Offset>,
    id: String,
    center: Offset,
    radius: Dp,
    color: Color,
    z: Float = 0f,
    visible: Boolean? = null,
    zoomRange: FloatRange? = null,
) {
    val attributes = Attributes<Feature<Offset>> {
        ZAttribute(z)
        ColorAttribute(color)
        if (visible != null) VisibleAttribute(visible)
        if (zoomRange != null) ZoomRangeAttribute(zoomRange)
    }
    store.circle(center, radius, attributes, id)
}

private class PixelCanvasState : CanvasState<Offset>(ViewConfig()) {
    override val space get() = PixelSpace
    override fun Rectangle<Offset>.toDpRect(): DpRect = error("No rectangle in this fixture")
    override fun ViewPoint<Offset>.moveBy(x: Dp, y: Dp): ViewPoint<Offset> = error("No pan in this fixture")
    override fun computeViewPoint(rectangle: Rectangle<Offset>): ViewPoint<Offset> = error("No fit in this fixture")
    override fun DpOffset.toCoordinates() = Offset(x.value, y.value)
    override fun Offset.toDpOffset() = DpOffset(x.dp, y.dp)
}

private data class PixelViewPoint(override val focus: Offset, override val zoom: Float) : ViewPoint<Offset>

// Identity projection: the tests exercise the renderer, not coordinate-space geometry.
private object PixelSpace : CoordinateSpace<Offset> {
    private fun unused(): Nothing = error("Unexpected geometry operation")
    override val defaultViewPoint get() = PixelViewPoint(Offset.Zero, 1f)
    override fun ViewPoint(center: Offset, zoom: Float) = PixelViewPoint(center, zoom)
    override fun Rectangle(first: Offset, second: Offset): Rectangle<Offset> = unused()
    override fun Rectangle(center: Offset, zoom: Float, size: DpSize): Rectangle<Offset> = unused()
    override fun ViewPoint<Offset>.moveBy(delta: Offset): ViewPoint<Offset> = unused()
    override fun ViewPoint<Offset>.zoomBy(zoomDelta: Float, invariant: Offset): ViewPoint<Offset> = unused()
    override fun Rectangle<Offset>.withCenter(center: Offset): Rectangle<Offset> = unused()
    override fun Collection<Rectangle<Offset>>.wrapRectangles(): Rectangle<Offset>? = unused()
    override fun Collection<Offset>.wrapPoints(): Rectangle<Offset>? = unused()
    override fun Offset.offsetTo(b: Offset, zoom: Float): DpOffset = unused()
    override fun Offset.isInsidePolygon(points: List<Offset>): Boolean = unused()
}
