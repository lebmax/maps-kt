package space.kscience.maps.features

import com.sun.management.ThreadMXBean
import java.lang.management.ManagementFactory
import kotlin.test.Test

class FeaturePipelineBenchmark {
    @Test
    fun measure() {
        val bean = (ManagementFactory.getThreadMXBean() as? ThreadMXBean)?.takeIf {
            it.isThreadAllocatedMemorySupported
        }?.apply { isThreadAllocatedMemoryEnabled = true }
        val runtime = System.getProperty("java.vm.name") + " " + System.getProperty("java.runtime.version") +
            "; heap_max_bytes=" + Runtime.getRuntime().maxMemory() +
            "; gc=" + ManagementFactory.getGarbageCollectorMXBeans().joinToString { it.name }
        measurePipeline("jvm", runtime,
            System.getenv("MAPS_FEATURE_SEED")?.toInt() ?: 1) { bean?.currentThreadAllocatedBytes }
    }
}
