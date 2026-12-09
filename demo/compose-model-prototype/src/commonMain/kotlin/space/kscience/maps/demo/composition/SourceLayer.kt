@file:OptIn(ExperimentalFeatureBindingApi::class)

package space.kscience.maps.demo.composition

import androidx.compose.runtime.*
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.*
import space.kscience.attributes.Attributes
import space.kscience.attributes.modified
import space.kscience.maps.compose.WebMercatorSpace
import space.kscience.maps.coordinates.Gmc
import space.kscience.maps.demo.model.*
import space.kscience.maps.features.*

internal enum class StationSource(val id: String, val title: String, val color: Color, val markerZ: Float) {
    West("west", "West", Color(0xFF167989), 0f),
    East("east", "East", Color(0xFFA44732), 2f);

    fun model(): MonitoringModel {
        val longitude = if (this == West) 37.590 else 37.604
        return MonitoringModel(MonitoringSnapshot(0, listOf(
            Sensor("north", "North", Position(55.753, 37.60), if (this == West) 12.5 else 14.0),
            Sensor("south", "South", Position(55.747, longitude), if (this == West) 13.0 else 11.5),
        ), emptyList()))
    }
}

internal data class StationKey(val source: StationSource, val id: String)

internal class StationPart(
    val key: FeaturePart<StationKey>,
    val anchor: Gmc,
    val feature: Feature<Gmc>,
)

@Composable
internal fun stationParts(source: StationSource, sensors: List<Sensor>, selected: String?): List<StationPart> {
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    return remember(source, sensors, selected, density, measurer) {
        buildList {
            for (sensor in sensors) {
                val key = StationKey(source, sensor.id)
                val anchor = Gmc.ofDegrees(sensor.position.latitudeDegrees, sensor.position.longitudeDegrees)
                val active = selected == sensor.id
                val marker = CircleFeature(WebMercatorSpace, anchor, if (active) 10.dp else 8.dp,
                    Attributes.EMPTY.modified<Feature<Gmc>> { ColorAttribute(source.color); ZAttribute(source.markerZ) })
                add(StationPart(FeaturePart(key, "marker"), anchor, marker))

                val text = measurer.measure("${source.title} · ${sensor.name}", TextStyle(
                    color = if (active) Color.White else source.color, fontSize = 13.sp,
                ))
                val width = with(density) { text.size.width.toDp() } + 12.dp
                val height = with(density) { text.size.height.toDp() } + 6.dp
                val bounds = DpRect(14.dp, -height / 2, 14.dp + width, height / 2)
                val label = DrawFeature(WebMercatorSpace, anchor,
                    Attributes.EMPTY.modified<Feature<Gmc>> {
                        ZAttribute(source.markerZ + 1f)
                        FeatureHitBoundsAttribute(bounds)
                    }) {
                    val origin = Offset(bounds.left.toPx(), bounds.top.toPx())
                    drawRoundRect(if (active) source.color else Color.White, origin,
                        Size(width.toPx(), height.toPx()), CornerRadius(3.dp.toPx()))
                    drawText(text, topLeft = origin + Offset(6.dp.toPx(), 3.dp.toPx()))
                }
                add(StationPart(FeaturePart(key, "label"), anchor, label))
            }
        }
    }
}

@Composable
internal fun rememberStationBinding(
    store: FeatureStore<Gmc>, source: StationSource, parts: List<StationPart>,
): FeatureBinding<Gmc, StationKey> {
    val binding = remember(store, source) { FeatureBinding<Gmc, StationKey>(store, source.id) }
    LaunchedEffect(binding, parts) {
        binding.replace(parts.map { it.key to it.feature })
    }
    DisposableEffect(binding) { onDispose { binding.close() } }
    return binding
}
