@file:OptIn(kotlin.js.ExperimentalWasmJsInterop::class, ExperimentalFeatureBindingApi::class)

package space.kscience.maps.features

import kotlinx.serialization.json.*
import space.kscience.maps.compose.WebMercatorSpace
import kotlin.random.Random
import kotlin.test.Test
import kotlin.time.TimeSource

@JsFun("() => window.__karma__.config.frameCpuProfile === true")
private external fun enabled(): Boolean
@JsFun("() => window.__karma__.config.featureBenchmarkSeed")
private external fun profileSeed(): Int
@JsFun("(label) => console.profile(label)")
private external fun begin(label: String)
@JsFun("(label) => console.profileEnd(label)")
private external fun end(label: String)

class WasmFrameCpuProfile {
    @Test
    fun profile() {
        if (!enabled()) return
        val seed = profileSeed()
        val origin = TimeSource.Monotonic.markNow()
        fun now() = origin.elapsedNow().inWholeNanoseconds
        for (n in listOf(100, 1000, 10000).shuffled(Random(seed))) {
            val store = FeatureStore(WebMercatorSpace)
            val binding = FeatureBinding<_, Int>(store, "fleet")
            binding.replace(List(n) { i ->
                FeaturePart(i, if (i % 10 == 0) "route" else "marker") to benchmarkFeature(i, false)
            })
            val probe = FramePreparationProbe(store)
            var warmups = 0
            val start = now()
            do { probe.runFrame(false); warmups++ } while (warmups < 64 || now() - start < 500_000_000L)
            var calls = 8
            while (true) {
                val t = now()
                repeat(calls) { probe.runFrame(false) }
                if (now() - t >= 250_000_000L) break
                calls *= 2
            }
            repeat(4) { block ->
                val label = "frame-$n-$block"
                fun sample(active: Boolean): LongArray {
                    val times = LongArray(calls)
                    if (active) begin(label)
                    try {
                        repeat(calls) { i ->
                            val t = now()
                            probe.runFrame(false)
                            times[i] = now() - t
                        }
                    } finally {
                        if (active) end(label)
                    }
                    probe.verify(n, false)
                    return times
                }
                val first = (block + seed) % 2 == 0
                val a = sample(first)
                val b = sample(!first)
                val row = buildJsonObject {
                    put("features", n); put("seed", seed); put("block", block)
                    put("profileFirst", first); put("warmups", warmups)
                    put("baseline_ns", buildJsonArray { (if (first) b else a).forEach { add(it) } })
                    put("profiled_ns", buildJsonArray { (if (first) a else b).forEach { add(it) } })
                }
                println("FRAME_CPU $row")
            }
            binding.close()
        }
    }
}
