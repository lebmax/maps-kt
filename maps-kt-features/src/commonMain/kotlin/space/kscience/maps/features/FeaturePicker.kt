@file:OptIn(ExperimentalFeatureBindingApi::class)

package space.kscience.maps.features

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.DpRect
import space.kscience.attributes.Attribute
import space.kscience.attributes.Attributes

/** Opt a [DrawFeature] into picking with bounds in dp relative to its drawing origin. */
@ExperimentalFeatureBindingApi
public object FeatureHitBoundsAttribute : Attribute<DpRect>

/**
 * Opt-in picking for one canvas and its [store], on the UI thread. No pointer listeners are installed.
 * Coordinates are canvas-local pixels. The last completed frame determines visibility, geometry and
 * order. Polygons use the filled screen path. Polylines use the rendered segments and [ClickRadius]
 * in dp around their centerline, including the endpoints. Dash gaps do not break a selectable route.
 * Non-interactive features pass through. Text uses its measured layout box, not glyph alpha;
 * custom drawing requires [FeatureHitBoundsAttribute]. Resolve a hit with
 * [FeatureBinding.ownerOf] or use [FeatureBinding.pick] for a particular layer.
 */
@ExperimentalFeatureBindingApi
public class FeaturePicker<T : Any>(public val store: FeatureStore<T>) {
    internal var frame: PickFrame<T>? = null

    /** Null before drawing, outside the canvas, on a miss, or if the painted target is now stale. */
    public fun pick(position: Offset): FeatureRef<T, Feature<T>>? {
        val hit = frame?.hit(position) ?: return null
        // Never deliver the click to a replacement or through a still-painted, removed target.
        return if (store.features[hit.id] === hit.feature) store.ref(hit.id) else null
    }
}

/** Pick globally first: another layer's topmost part must not expose a part below it. */
@ExperimentalFeatureBindingApi
public fun <T : Any, K : Any> FeatureBinding<T, K>.pick(
    picker: FeaturePicker<T>,
    position: Offset,
): FeaturePart<K>? = picker.pick(position)?.let(::ownerOf)

internal class PaintedTarget<T : Any>(val id: String, val feature: Feature<T>, val contains: (Offset) -> Boolean)

internal class PickFrame<T : Any>(private val size: Size) {
    private val targets = ArrayList<PaintedTarget<T>>()
    private var projectionIsCurrent: (() -> Boolean)? = null

    fun hit(position: Offset): PaintedTarget<T>? {
        if (!(position.x >= 0 && position.y >= 0 && position.x < size.width && position.y < size.height)) return null
        if (projectionIsCurrent?.invoke() == false) return null
        return targets.lastOrNull { it.contains(position) }
    }

    fun record(
        scope: FeatureDrawScope<T>,
        id: String,
        root: Feature<T>,
        leaf: Feature<T>,
        attrs: Attributes,
        paintedContains: ((Offset) -> Boolean)?,
    ) {
        val contains: (Offset) -> Boolean = with(scope) {
            when (leaf) {
                is TextFeature, is PolygonFeature, is MultiLineFeature -> paintedContains ?: return
                is DrawFeature -> {
                    val bounds = attrs[FeatureHitBoundsAttribute] ?: return
                    bounds.toRect().translate(leaf.position.toOffset())::contains
                }
                is CircleFeature -> {
                    val center = leaf.center.toOffset()
                    val radius = leaf.radius.toPx()
                    if ((attrs[AlphaAttribute] ?: 1f) <= 0f || attrs[ColorAttribute]?.alpha == 0f) return
                    val test: (Offset) -> Boolean = { (it - center).getDistanceSquared() < radius * radius }
                    test
                }
                is RectangleFeature -> {
                    if ((attrs[AlphaAttribute] ?: 1f) <= 0f || attrs[ColorAttribute]?.alpha == 0f) return
                    val center = leaf.center.toOffset()
                    val dimensions = leaf.size.toSize()
                    Rect(center - Offset(dimensions.width / 2, dimensions.height / 2), dimensions)::contains
                }
                is VectorIconFeature -> {
                    if ((attrs[AlphaAttribute] ?: 1f) <= 0f || leaf.color?.alpha == 0f) return
                    val dimensions = leaf.size.toSize()
                    Rect(leaf.center.toOffset() - Offset(dimensions.width / 2, dimensions.height / 2), dimensions)::contains
                }
                is BitmapIconFeature -> {
                    if ((attrs[AlphaAttribute] ?: 1f) <= 0f) return
                    Rect(leaf.center.toOffset(), Size(leaf.image.width.toFloat(), leaf.image.height.toFloat()))::contains
                }
                is DomainFeature -> {
                    if ((attrs[AlphaAttribute] ?: 1f) <= 0f || attrs[ColorAttribute]?.alpha == 0f) return
                    val canvas = state
                    val view = canvas.viewPoint
                    if (projectionIsCurrent == null) {
                        // DomainFeature.contains needs an inverse projection. Never use the next
                        // camera's transform to query this frame, or click through this shape.
                        val dimensions = canvas.canvasSize
                        projectionIsCurrent = { canvas.viewPoint == view && canvas.canvasSize == dimensions }
                    }
                    val units = Density(density, fontScale)
                    val test: (Offset) -> Boolean = { pixel ->
                        canvas.space.ViewPoint(canvas.toCoordinates(pixel, units), view.zoom) in leaf
                    }
                    test
                }
                else -> return
            }
        }
        targets.add(PaintedTarget(id, root, contains))
    }
}
