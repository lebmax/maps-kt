package space.kscience.maps.features

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathHitTester
import androidx.compose.ui.graphics.PointMode
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.dp
import space.kscience.attributes.Attributes
import space.kscience.attributes.plus
import space.kscience.kmath.PerformancePitfall


//internal fun Color.toPaint(): Paint = Paint().apply {
//    isAntiAlias = true
//    color = toArgb()
//}


public fun <T : Any> FeatureDrawScope<T>.drawFeature(
    feature: Feature<T>,
    baseAttributes: Attributes,
): Unit = drawFeature(feature, baseAttributes, null)

internal fun <T : Any> FeatureDrawScope<T>.drawFeature(
    feature: Feature<T>,
    baseAttributes: Attributes,
    painted: ((Feature<T>, Attributes, ((Offset) -> Boolean)?) -> Unit)?,
) {
    val attributes = baseAttributes + feature.attributes
    val color = attributes[ColorAttribute] ?: Color.Red
    val alpha = attributes[AlphaAttribute] ?: 1f
    //avoid drawing invisible features
    if (attributes[VisibleAttribute] == false) return

    var paintedContains: ((Offset) -> Boolean)? = null
    when (feature) {
        is FeatureSelector -> return drawFeature(feature.selector(state.zoom), attributes, painted)
        is CircleFeature -> drawCircle(
            color,
            feature.radius.toPx(),
            center = feature.center.toOffset(),
            alpha = alpha
        )

        is RectangleFeature -> drawRect(
            color,
            topLeft = feature.center.toOffset() - Offset(
                feature.size.width.toPx() / 2,
                feature.size.height.toPx() / 2
            ),
            size = feature.size.toSize(),
            alpha = alpha
        )

        is LineFeature -> drawLine(
            color,
            feature.a.toOffset(),
            feature.b.toOffset(),
            strokeWidth = attributes[StrokeAttribute] ?: Stroke.HairlineWidth,
            pathEffect = attributes[PathEffectAttribute],
            alpha = alpha
        )

        is ArcFeature -> {
            val dpRect = feature.oval.toDpRect().toRect()

            val size = Size(dpRect.width, dpRect.height)

            drawArc(
                color = color,
                startAngle = (feature.startAngle.toDegrees().value).toFloat(),
                sweepAngle = (feature.arcLength.toDegrees().value).toFloat(),
                useCenter = false,
                topLeft = dpRect.topLeft,
                size = size,
                style = Stroke(),
                alpha = alpha
            )

        }

        is BitmapIconFeature -> drawImage(feature.image, feature.center.toOffset(), alpha = alpha)

        is VectorIconFeature -> {
            val offset = feature.center.toOffset()
            val size = feature.size.toSize()
            translate(offset.x - size.width / 2, offset.y - size.height / 2) {
                with(this@drawFeature.painterFor(feature)) {
                    draw(size, colorFilter = feature.color?.let { ColorFilter.tint(it) }, alpha = alpha)
                }
            }
        }

        is TextFeature -> {
            val position = feature.position.toOffset()
            if (painted != null && this is ComposeFeatureDrawScope<T>) {
                paintedContains = drawMeasuredText(feature.text, position)?.let { it::contains }
            } else {
                drawText(feature.text, position, attributes)
            }
        }

        is DrawFeature -> {
            val offset = feature.position.toOffset()
            translate(offset.x, offset.y) {
                feature.drawFeature(this)
            }
        }

        is FeatureGroup -> {
            //ignore groups
        }

        is PathFeature -> {
            TODO("MapPathFeature not implemented")
//                    val offset = feature.rectangle.center.toOffset() - feature.targetRect.center
//                    translate(offset.x, offset.y) {
//                        sca
//                        drawPath(feature.path, brush = feature.brush, style = feature.style)
//                    }
        }

        is PointsFeature -> {
            val points = feature.points.map { it.toOffset() }
            drawPoints(
                points = points,
                color = color,
                strokeWidth = attributes[StrokeAttribute] ?: 5f,
                pointMode = PointMode.Points,
                pathEffect = attributes[PathEffectAttribute],
                alpha = alpha
            )
        }

        is MultiLineFeature -> {
            val points = feature.points.map { it.toOffset() }
            val strokeWidth = attributes[StrokeAttribute] ?: Stroke.HairlineWidth
            drawPoints(
                points = points,
                color = color,
                strokeWidth = strokeWidth,
                pointMode = PointMode.Polygon,
                pathEffect = attributes[PathEffectAttribute],
                alpha = alpha
            )
            if (painted != null && points.size >= 2 && alpha > 0f && color.alpha > 0f) {
                val halfStroke = if (strokeWidth == Stroke.HairlineWidth) 0.5f else strokeWidth / 2
                val radius = attributes.lineClickRadius.dp.toPx().coerceAtLeast(0f)
                paintedContains = { points.containsRoutePoint(it, halfStroke, radius) }
            }
        }

        is PolygonFeature -> {
            if (feature.points.size < 3) return
            val vertices = feature.points.iterator()
            val first = vertices.next().toOffset()
            val polygonPath = Path()
            polygonPath.moveTo(first.x, first.y)
            for (point in vertices) {
                val (x, y) = point.toOffset()
                polygonPath.lineTo(x, y)
            }
            // PathHitTester needs the last-to-first segment as an explicit line.
            polygonPath.lineTo(first.x, first.y)
            polygonPath.close()
            drawPath(
                path = polygonPath,
                color = color,
                alpha = alpha
            )
            if (painted != null && alpha > 0f && color.alpha > 0f) {
                paintedContains = PathHitTester(polygonPath)::contains
            }
        }

        is ScalableImageFeature -> {
            val rect = feature.rectangle.toDpRect().toRect()
            val offset = rect.topLeft

            translate(offset.x, offset.y) {
                with(this@drawFeature.painterFor(feature)) {
                    draw(rect.size, alpha = alpha)
                }
            }
        }

        is PixelMapFeature -> {
            val rect = feature.rectangle.toDpRect().toRect()
            val xStep = rect.size.width / feature.pixelMap.shape[0]
            val yStep = rect.size.height / feature.pixelMap.shape[1]
            val pixelSize = Size(xStep, yStep)
            //TODO add re-clasterization for small pixel scales
            val offset = rect.topLeft
            translate(offset.x, offset.y) {
                @OptIn(PerformancePitfall::class)
                feature.pixelMap.elements().forEach { (index, color: Color?) ->
                    val (i, j) = index
                    if (color != null) {
                        drawRect(
                            color,
                            topLeft = Offset(
                                x = i * xStep,
                                y = rect.height - j * yStep
                            ),
                            size = pixelSize,
                            alpha = alpha
                        )
                    }
                }
            }
        }

        is CustomFeature<*> -> {
            //do nothing
        }
    }
    painted?.invoke(feature, attributes, paintedContains)
}

private fun List<Offset>.containsRoutePoint(point: Offset, halfStroke: Float, radius: Float): Boolean {
    val reach = maxOf(halfStroke, radius).toDouble()
    for (i in 1 until size) {
        val start = this[i - 1]
        val end = this[i]
        val dx = (end.x - start.x).toDouble()
        val dy = (end.y - start.y).toDouble()
        val lengthSq = dx * dx + dy * dy
        if (lengthSq == 0.0) continue

        val x = (point.x - start.x).toDouble()
        val y = (point.y - start.y).toDouble()
        val along = x * dx + y * dy
        // The painted stroke has flat caps. Only the click radius extends past an endpoint.
        if (along < 0.0 || along > lengthSq) {
            val endpoint = if (along < 0.0) start else end
            if ((point - endpoint).getDistanceSquared() <= radius * radius) return true
        } else {
            val cross = x * dy - y * dx
            if (cross * cross <= reach * reach * lengthSq) return true
        }
    }
    return false
}
