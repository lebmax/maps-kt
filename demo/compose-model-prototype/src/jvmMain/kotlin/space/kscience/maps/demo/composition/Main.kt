package space.kscience.maps.demo.composition

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState

fun main() = application {
    Window(onCloseRequest = ::exitApplication, title = "Maps model prototype",
        state = rememberWindowState(width = 1100.dp, height = 780.dp)) {
        PrototypeApp()
    }
}
