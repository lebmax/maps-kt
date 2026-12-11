@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class)

package space.kscience.maps.features

import kotlin.test.Test

@JsFun("() => navigator.userAgent + '; isolated=' + window.crossOriginIsolated")
private external fun runtime(): String

@JsFun("() => window.__karma__.config.featureBenchmarkSeed")
private external fun seed(): Int

class FeaturePipelineBenchmark {
    @Test
    fun measure() = measurePipeline("wasm", runtime(), seed()) { null }
}
