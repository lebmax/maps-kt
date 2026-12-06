package space.kscience.maps.demo.composition

import com.sun.management.ThreadMXBean
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import space.kscience.maps.demo.model.FleetModel
import space.kscience.maps.demo.model.sampleFleet
import java.io.File
import java.lang.management.ManagementFactory
import java.lang.ref.Reference
import kotlin.math.ceil

/** A bounded adapter experiment, not a renderer benchmark or a stable performance gate. */
fun main(args: Array<String>) {
    val samples = 256
    val warmup = 128
    val bean = (ManagementFactory.getThreadMXBean() as? ThreadMXBean)?.takeIf {
        it.isThreadAllocatedMemorySupported
    }?.apply { isThreadAllocatedMemoryEnabled = true }
    val rows = buildJsonArray {
        for (count in listOf(100, 1_000, 10_000)) {
            for (workload in listOf("positions", "style")) {
                // Alternate order to reduce systematic first-run bias; no statistical claim is made.
                for (shared in if (count == 1_000) listOf(true, false) else listOf(false, true)) {
                    val model = FleetModel(sampleFleet(count, 128))
                    val firstProjection = FleetProjection("fleet")
                    val secondProjection = if (shared) firstProjection else FleetProjection("fleet")
                    val first = FleetView()
                    val second = FleetView(ViewAppearance(alternate = true))
                    first.apply(firstProjection.prepare(model.snapshot))
                    second.apply(secondProjection.prepare(model.snapshot))
                    val durations = LongArray(samples)
                    val allocations = LongArray(samples)
                    for (iteration in 0 until warmup + samples) {
                        if (workload == "positions") model.advance()
                        val beforeBytes = bean?.getThreadAllocatedBytes(Thread.currentThread().id) ?: 0
                        val start = System.nanoTime()
                        if (workload == "positions") {
                            val prepared = firstProjection.prepare(model.snapshot)
                            first.apply(prepared)
                            second.apply(if (shared) prepared else secondProjection.prepare(model.snapshot))
                        } else {
                            first.setAppearance(ViewAppearance(alternate = iteration % 2 == 0))
                            second.setAppearance(ViewAppearance(alternate = iteration % 2 != 0))
                        }
                        val elapsed = System.nanoTime() - start
                        val allocated = (bean?.getThreadAllocatedBytes(Thread.currentThread().id) ?: 0) - beforeBytes
                        if (iteration >= warmup) {
                            durations[iteration - warmup] = elapsed
                            allocations[iteration - warmup] = allocated
                        }
                    }
                    durations.sort()
                    add(buildJsonObject {
                        put("vehicles", count)
                        put("workload", workload)
                        put("preparation", if (shared) "shared" else "independent-per-view-cached")
                        put("samples", samples)
                        put("warmup", warmup)
                        put("p50_ns", durations[samples / 2])
                        put("p95_ns", durations[ceil(samples * 0.95).toInt() - 1])
                        if (bean != null) put("mean_allocated_bytes", allocations.average())
                        put("route_points_converted", firstProjection.convertedRoutePoints +
                                if (shared) 0 else secondProjection.convertedRoutePoints)
                    })
                    first.close()
                    second.close()
                }
            }
        }
    }
    val report = buildJsonObject {
        put("java", System.getProperty("java.runtime.version"))
        put("os", System.getProperty("os.name"))
        put("scope", "Synchronous preparation and two derived FeatureStores; excludes model update, Compose and drawing")
        put("baseline", "Same adapter with a separate cached projection per view, not the existing renderer")
        put("limitations", "Single process, noisy workstation, no p95 acceptance gate; allocated bytes are not retained heap")
        put("measurements", rows)
        putJsonObject("retention_probe") {
            val before = usedHeapAfterGc()
            val model = FleetModel(sampleFleet(10_000, 128))
            val projection = FleetProjection("retention")
            val view = FleetView()
            repeat(100) {
                model.advance()
                view.apply(projection.prepare(model.snapshot))
            }
            val live = usedHeapAfterGc()
            put("heap_delta_bytes_with_latest_state", live - before)
            view.close()
            put("features_after_close", view.store.features.size)
            put("limitation", "GC/heap observation only; not an object census or a proof of zero leaks")
            Reference.reachabilityFence(model)
            Reference.reachabilityFence(projection)
            Reference.reachabilityFence(view)
        }
    }
    val output = File(args.single())
    output.parentFile.mkdirs()
    output.writeText(Json { prettyPrint = true }.encodeToString(JsonObject.serializer(), report))
    println("Adapter measurements: ${output.absolutePath}")
}

private fun usedHeapAfterGc(): Long {
    repeat(3) {
        System.gc()
        Thread.sleep(50)
    }
    return ManagementFactory.getMemoryMXBean().heapMemoryUsage.used
}
