@file:OptIn(ExperimentalFeatureBindingApi::class)

package space.kscience.maps.features

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawScopeMarker
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.toSize
import io.github.oshai.kotlinlogging.KLogger
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.sample
import space.kscience.attributes.Attributes
import space.kscience.attributes.plus
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.math.ceil

/**
 * An extension of [DrawScope] to include map-specific features
 */
@DrawScopeMarker
public abstract class FeatureDrawScope<T : Any>(
    public val state: CanvasState<T>,
) : DrawScope {
    public fun Offset.toCoordinates(): T = with(state) {
        toCoordinates(this@toCoordinates, this@FeatureDrawScope)
    }

    public open fun T.toOffset(): Offset = with(state) {
        toOffset(this@toOffset, this@FeatureDrawScope)
    }

    public fun Rectangle<T>.toDpRect(): DpRect = with(state) { toDpRect() }

    public abstract fun painterFor(feature: PainterFeature<T>): Painter

    public abstract fun drawText(text: String, position: Offset, attributes: Attributes)

    public companion object {
        public val logger: KLogger = KotlinLogging.logger("FeatureDrawScope")
    }
}

/**
 * Default implementation of FeatureDrawScope to be used in Compose (both schemes and Maps)
 */
@DrawScopeMarker
public class ComposeFeatureDrawScope<T : Any>(
    drawScope: DrawScope,
    state: CanvasState<T>,
    private val painterCache: Map<PainterFeature<T>, Painter>,
    private val textMeasurer: TextMeasurer?,
) : FeatureDrawScope<T>(state), DrawScope by drawScope {

    override fun drawText(text: String, position: Offset, attributes: Attributes) {
        drawMeasuredText(text, position)
    }

    internal fun drawMeasuredText(text: String, position: Offset): Rect? {
        if (position.x !in 0f..size.width || position.y !in 0f..size.height) return null
        return try {
            val layout = requireNotNull(textMeasurer).measure(text, constraints = Constraints(
                maxWidth = ceil(size.width - position.x).toInt(),
                maxHeight = ceil(size.height - position.y).toInt(),
            ), layoutDirection = layoutDirection, density = this)
            drawText(layout, topLeft = position)
            Rect(position, layout.size.toSize())
        } catch (ex: Exception) {
            logger.error(ex) { "Failed to measure text" }
            null
        }
    }

    override fun painterFor(feature: PainterFeature<T>): Painter =
        painterCache[feature] ?: error("Can't resolve painter for $feature")

    public companion object {
        private val logger = KotlinLogging.logger("ComposeFeatureDrawScope")
    }
}

@Composable
public fun <T : Any> FeatureSet<T>.pointerCache(): Map<PainterFeature<T>, Painter> = key(features) {
    features.values.filterIsInstance<PainterFeature<T>>().associateWith { it.getPainter() }
}


/**
 * Create a canvas with extended functionality (e.g., drawing text)
 *
 * @param draw additional custom content drawn underneath features
 */
@Composable
public fun <T : Any> FeatureCanvas(
    state: CanvasState<T>,
    featureFlow: StateFlow<Map<String, Feature<T>>>,
    modifier: Modifier = Modifier,
    sampleDuration: Duration = 20.milliseconds,
    draw: FeatureDrawScope<T>.() -> Unit = {},
): Unit = FeatureCanvasImpl(state, featureFlow, modifier, sampleDuration, null, draw)

/** Draw the picker's store and publish hit geometry after each completed feature frame. */
@ExperimentalFeatureBindingApi
@Composable
public fun <T : Any> FeatureCanvas(
    state: CanvasState<T>,
    picker: FeaturePicker<T>,
    modifier: Modifier = Modifier,
    sampleDuration: Duration = 20.milliseconds,
    draw: FeatureDrawScope<T>.() -> Unit = {},
): Unit = FeatureCanvasImpl(state, picker.store.featureFlow, modifier, sampleDuration, picker, draw)

@OptIn(FlowPreview::class)
@Composable
private fun <T : Any> FeatureCanvasImpl(
    state: CanvasState<T>,
    featureFlow: StateFlow<Map<String, Feature<T>>>,
    modifier: Modifier,
    sampleDuration: Duration,
    picker: FeaturePicker<T>?,
    draw: FeatureDrawScope<T>.() -> Unit,
) {
    if (picker != null) DisposableEffect(picker) { onDispose { picker.frame = null } }
    val textMeasurer = rememberTextMeasurer(0)

    val features: Map<String, Feature<T>> by featureFlow.sample(sampleDuration).collectAsState(featureFlow.value)

    val painterCache = features.values
        .filterIsInstance<PainterFeature<T>>()
        .associateWith { it.getPainter() }


    Canvas(modifier) {
        if (state.canvasSize != size.toDpSize()) {
            state.canvasSize = size.toDpSize()
        }
        clipRect {
            ComposeFeatureDrawScope(this, state, painterCache, textMeasurer).apply(draw).drawFeatureFrame(features, picker)
        }
        state.selectRect?.let { dpRect ->
            val rect = dpRect.toRect()
            drawRect(
                color = Color.Blue,
                topLeft = rect.topLeft,
                size = rect.size,
                alpha = 0.5f,
                style = Stroke(
                    width = 2f,
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f), 0f)
                )
            )
        }
    }
}

internal fun <T : Any> FeatureDrawScope<T>.drawFeatureFrame(features: Map<String, Feature<T>>, picker: FeaturePicker<T>?) {
    val frame = picker?.let { PickFrame<T>(size) }
    val cache = mutableMapOf<String, Attributes>()
    fun groupAttributes(path: String): Attributes = if (path.isEmpty()) Attributes.EMPTY else cache.getOrPut(path) {
        groupAttributes(path.substringBeforeLast('/', "")) + (features[path]?.attributes ?: Attributes.EMPTY)
    }
    val zoom = state.zoom
    for ((id, feature) in features.entries.sortedBy { it.value.z }) {
        if (zoom !in feature.zoomRange) continue
        val base = groupAttributes(id.substringBeforeLast('/', ""))
        if (frame == null) drawFeature(feature, base)
        else drawFeature(feature, base) { leaf, attributes, contains ->
            frame.record(this, id, feature, leaf, attributes, contains)
        }
    }
    if (picker != null) picker.frame = frame
}
