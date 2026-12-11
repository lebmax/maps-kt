@file:OptIn(ExperimentalFeatureBindingApi::class)

package space.kscience.maps.features

import androidx.compose.ui.unit.dp
import kotlinx.serialization.json.*
import space.kscience.attributes.Attributes
import space.kscience.maps.compose.WebMercatorSpace
import space.kscience.maps.coordinates.Gmc
import kotlin.random.Random
import kotlin.time.TimeSource

private const val SAMPLES = 100
private const val BATCHES = 32

private enum class Case { ReplaceUnchanged, ReplaceOneMarker, ReplaceAll, Frame, FrameWithPicker }
private typealias Parts = List<Pair<FeaturePart<Int>, Feature<Gmc>>>

internal fun benchmarkFeature(i: Int, moved: Boolean): Feature<Gmc> {
    val shift = if (moved) 0.00005 else 0.0
    val lat = 55.8 + (i / 100 % 100 - 50) * 0.00005 + shift
    val lon = 37.625 + (i % 100 - 50) * 0.0001 + shift
    val style = Attributes<Feature<Gmc>> { ZAttribute((i % 7).toFloat()) }
    return if (i % 10 == 0) {
        MultiLineFeature(WebMercatorSpace, List(8) { j -> Gmc.ofDegrees(lat + j * 0.00002, lon + j * 0.00002) }, style)
    } else CircleFeature(WebMercatorSpace, Gmc.ofDegrees(lat, lon), 3.dp, style)
}

internal fun measurePipeline(platform: String, runtime: String, seed: Int, allocatedBytes: () -> Long?) {
    val origin = TimeSource.Monotonic.markNow()
    fun now() = origin.elapsedNow().inWholeNanoseconds
    var tick = Long.MAX_VALUE
    var previous = now()
    repeat(20000) {
        val next = now()
        if (next > previous) tick = minOf(tick, next - previous)
        previous = next
    }
    val random = Random(seed)
    for (count in listOf(100, 1000, 10000).shuffled(random)) {
        val base: Parts = List(count) { i -> FeaturePart(i, if (i % 10 == 0) "route" else "marker") to benchmarkFeature(i, false) }
        val all: Parts = base.mapIndexed { i, (part, _) -> part to benchmarkFeature(i, true) }
        val marker = count / 2 + 1
        val one: Parts = base.toMutableList().apply { set(marker, all[marker]) }
        val batchSize = when (count) { 100 -> 32; 1000 -> 4; else -> 1 }
        for (case in Case.entries.shuffled(random)) {
            val store = FeatureStore(WebMercatorSpace)
            val binding = FeatureBinding<Gmc, Int>(store, "fleet")
            binding.replace(base)
            val frame = if (case == Case.Frame || case == Case.FrameWithPicker) FramePreparationProbe(store) else null
            val picking = case == Case.FrameWithPicker
            val alternative = when (case) {
                Case.ReplaceOneMarker -> one
                Case.ReplaceAll -> all
                else -> base
            }
            var useBase = false
            val op: () -> Unit = if (frame == null) ({
                binding.replace(if (useBase) base else alternative)
                useBase = !useBase
            }) else ({ frame.runFrame(picking) })

            var warmups = 0
            val warmStart = now()
            do { op(); warmups++ } while (warmups < 64 || now() - warmStart < 250_000_000L)
            val single = LongArray(SAMPLES)
            val batches = LongArray(BATCHES)
            repeat(SAMPLES) { i ->
                val start = now()
                op()
                single[i] = now() - start
            }
            val before = allocatedBytes()
            repeat(BATCHES) { i ->
                val start = now()
                repeat(batchSize) { op() }
                batches[i] = now() - start
            }
            val after = allocatedBytes()
            if (frame != null) frame.verify(count, picking) else {
                val expected = if (useBase) alternative else base
                check(store.features.size == count + 1)
                for ((part, instance) in expected) check(binding.ref(part)?.resolve() === instance)
            }
            val row = buildJsonObject {
                put("platform", platform); put("runtime", runtime); put("seed", seed)
                put("features", count); put("case", case.name); put("warmups", warmups)
                put("min_clock_step_ns", tick); put("batch_size", batchSize)
                put("single_ns", buildJsonArray { single.forEach { add(it) } })
                put("batch_ns", buildJsonArray { batches.forEach { add(it) } })
                put("batch_allocated_bytes", if (before == null || after == null) JsonNull else JsonPrimitive(after - before))
            }
            println("FEATURE_PROBE $row")
            binding.close()
        }
    }
}
