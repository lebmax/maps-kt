@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, ExperimentalFeatureBindingApi::class)

package space.kscience.maps.features

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.DrawStyle
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import space.kscience.maps.compose.MapCanvasState
import space.kscience.maps.compose.WebMercatorSpace
import space.kscience.maps.coordinates.Gmc

/** Exercise the real ordering, projection and optional pick-frame paths without Skia raster work. */
internal class FramePreparationProbe(private val store: FeatureStore<Gmc>) {
    private val sink = CommandSink()
    private val picker = FeaturePicker(store)
    private val scope = ComposeFeatureDrawScope(sink, stateForProbe(), emptyMap(), null)

    private fun stateForProbe(): MapCanvasState {
        lateinit var state: MapCanvasState
        ImageComposeScene(width = 1, height = 1) {
            state = MapCanvasState.remember(initialViewPoint = WebMercatorSpace.ViewPoint(Gmc.ofDegrees(55.8, 37.625), 14f))
        }.use { it.render().close() }
        state.canvasSize = DpSize(960.dp, 640.dp)
        return state
    }

    fun runFrame(withPicking: Boolean) {
        sink.commands = 0
        sink.vertices = 0
        sink.checksum = 0.0
        scope.drawFeatureFrame(store.features, if (withPicking) picker else null)
    }

    fun verify(featureCount: Int, withPicking: Boolean) {
        check(sink.commands == featureCount && sink.vertices == featureCount / 10 * 8)
        check(sink.checksum.isFinite() && sink.checksum > 0)
        check((picker.pick(sink.lastCenter) != null) == withPicking)
    }

    private class CommandSink : DrawScope by CanvasDrawScope() {
        override val size = Size(960f, 640f)
        var commands = 0
        var vertices = 0
        var checksum = 0.0
        var lastCenter = Offset.Zero

        override fun drawCircle(color: Color, radius: Float, center: Offset, alpha: Float, style: DrawStyle,
                                colorFilter: ColorFilter?, blendMode: BlendMode) {
            commands++
            lastCenter = center
            checksum += center.x + center.y
        }

        override fun drawPoints(points: List<Offset>, pointMode: PointMode, color: Color, strokeWidth: Float,
                                cap: StrokeCap, pathEffect: PathEffect?, alpha: Float, colorFilter: ColorFilter?,
                                blendMode: BlendMode) {
            commands++
            vertices += points.size
            for (i in points.indices) checksum += points[i].x + points[i].y
        }
    }
}
