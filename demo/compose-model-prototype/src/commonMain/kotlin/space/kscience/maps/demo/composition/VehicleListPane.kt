package space.kscience.maps.demo.composition

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.ui.unit.dp
import kotlin.math.round
import space.kscience.maps.demo.model.FleetSnapshot
import space.kscience.maps.demo.model.VehicleStatus

@Composable
internal fun VehicleListPane(
    snapshot: FleetSnapshot,
    selectedId: String?,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (snapshot.vehicles.isEmpty()) {
        Box(modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("No vehicles", color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f))
        }
    } else {
        LazyColumn(modifier = modifier) {
            items(snapshot.vehicles, key = { it.id }) { vehicle ->
                val selected = vehicle.id == selectedId
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(
                            if (selected) MaterialTheme.colors.primary.copy(alpha = 0.08f)
                            else Color.Transparent,
                        )
                        .selectable(
                            selected = selected,
                            role = Role.RadioButton,
                            onClick = { onSelect(vehicle.id) },
                        )
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier
                            .width(4.dp)
                            .height(48.dp)
                            .background(if (selected) MaterialTheme.colors.primary else Color.Transparent),
                    )
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Text(
                            vehicle.id,
                            style = MaterialTheme.typography.subtitle1,
                            color = if (selected) MaterialTheme.colors.primary else MaterialTheme.colors.onSurface,
                        )
                        Text("Status: ${vehicle.status.displayName()}", style = MaterialTheme.typography.body2)
                        Text(
                            "Lat ${formatCoordinate(vehicle.position.latitudeDegrees)}°, " +
                                "lon ${formatCoordinate(vehicle.position.longitudeDegrees)}°",
                            style = MaterialTheme.typography.caption,
                            color = MaterialTheme.colors.onSurface.copy(alpha = 0.6f),
                        )
                    }
                }
                Divider(color = MaterialTheme.colors.onSurface.copy(alpha = 0.08f))
            }
        }
    }
}

private fun VehicleStatus.displayName(): String = when (this) {
    VehicleStatus.IDLE -> "Idle"
    VehicleStatus.MOVING -> "Moving"
    VehicleStatus.STOPPED -> "Stopped"
}

private fun formatCoordinate(value: Double): String =
    (round(value * 100_000.0) / 100_000.0).toString()
