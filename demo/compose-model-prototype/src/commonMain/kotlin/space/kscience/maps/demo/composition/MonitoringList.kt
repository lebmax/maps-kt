package space.kscience.maps.demo.composition

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.Divider
import androidx.compose.material.MaterialTheme
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.round
import space.kscience.maps.demo.model.MonitoringSnapshot
import space.kscience.maps.demo.model.SiteId
import space.kscience.maps.demo.model.SiteKind

@Composable
internal fun MonitoringList(
    snapshot: MonitoringSnapshot,
    selected: SiteId?,
    onSelect: (SiteId) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (snapshot.sensors.isEmpty() && snapshot.zones.isEmpty()) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("No monitoring sites", color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f))
        }
        return
    }

    LazyColumn(modifier = modifier) {
        item(key = "section:sensors") {
            MonitoringSectionHeader("Sensors", snapshot.sensors.size)
        }
        items(snapshot.sensors, key = { "site:sensor:${it.id}" }) { sensor ->
            val siteId = SiteId(SiteKind.SENSOR, sensor.id)
            MonitoringListRow(
                name = sensor.name,
                id = sensor.id,
                detail = formatTemperatureC(sensor.temperatureC),
                selected = selected == siteId,
                onClick = { onSelect(siteId) },
            )
        }

        item(key = "section:zones") {
            MonitoringSectionHeader("Zones", snapshot.zones.size)
        }
        items(snapshot.zones, key = { "site:zone:${it.id}" }) { zone ->
            val siteId = SiteId(SiteKind.ZONE, zone.id)
            val vertexCount = zone.ring.vertices.size
            MonitoringListRow(
                name = zone.name,
                id = zone.id,
                detail = "$vertexCount ${if (vertexCount == 1) "vertex" else "vertices"}",
                selected = selected == siteId,
                onClick = { onSelect(siteId) },
            )
        }
    }
}

@Composable
private fun MonitoringSectionHeader(title: String, count: Int) {
    Text(
        text = "$title ($count)",
        modifier = Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colors.surface)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        color = MaterialTheme.colors.onSurface.copy(alpha = 0.7f),
        style = MaterialTheme.typography.subtitle2,
    )
}

@Composable
private fun MonitoringListRow(
    name: String,
    id: String,
    detail: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(
                    if (selected) MaterialTheme.colors.primary.copy(alpha = 0.08f) else Color.Transparent,
                )
                .selectable(
                    selected = selected,
                    role = Role.RadioButton,
                    onClick = onClick,
                )
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = name,
                    color = if (selected) MaterialTheme.colors.primary else MaterialTheme.colors.onSurface,
                    style = MaterialTheme.typography.body1,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "ID: $id",
                    color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                    style = MaterialTheme.typography.caption,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(12.dp))
            Text(
                text = detail,
                color = MaterialTheme.colors.onSurface,
                style = MaterialTheme.typography.body2,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Divider(color = MaterialTheme.colors.onSurface.copy(alpha = 0.08f))
    }
}

private fun formatTemperatureC(value: Double): String {
    val rounded = round(value * 10.0) / 10.0
    return "$rounded °C"
}
