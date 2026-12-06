@file:OptIn(androidx.compose.ui.ExperimentalComposeUiApi::class, kotlin.js.ExperimentalWasmJsInterop::class)

package space.kscience.maps.demo.composition

import androidx.compose.ui.window.CanvasBasedWindow

@JsFun("(json) => { window.__mapsPrototype = JSON.parse(json); }")
private external fun publishDiagnostics(json: String)

fun main() {
    CanvasBasedWindow("Maps model prototype", canvasElementId = "ComposeTarget") {
        PrototypeApp(::publishDiagnostics)
    }
}
