@file:OptIn(ExperimentalFeatureBindingApi::class)

package space.kscience.maps.features

import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.DpSize
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlin.test.*

// Binding and resolving parts must not depend on projection or hit geometry.
internal val bindingTestSpace: CoordinateSpace<Int> = object : CoordinateSpace<Int> {
    private fun unused(): Nothing = error("Unexpected geometry access")
    override fun Rectangle(first: Int, second: Int): Rectangle<Int> = unused()
    override fun Rectangle(center: Int, zoom: Float, size: DpSize): Rectangle<Int> = unused()
    override val defaultViewPoint: ViewPoint<Int> get() = unused()
    override fun ViewPoint(center: Int, zoom: Float): ViewPoint<Int> = unused()
    override fun ViewPoint<Int>.moveBy(delta: Int): ViewPoint<Int> = unused()
    override fun ViewPoint<Int>.zoomBy(zoomDelta: Float, invariant: Int): ViewPoint<Int> = unused()
    override fun Rectangle<Int>.withCenter(center: Int): Rectangle<Int> = unused()
    override fun Collection<Rectangle<Int>>.wrapRectangles(): Rectangle<Int>? = unused()
    override fun Collection<Int>.wrapPoints(): Rectangle<Int>? = unused()
    override fun Int.offsetTo(b: Int, zoom: Float): DpOffset = unused()
    override fun Int.isInsidePolygon(points: List<Int>): Boolean = unused()
}

internal class FeatureBindingTest {
    private data class SensorId(val value: String) {
        override fun toString(): String = "sensor"
    }

    private val store = FeatureStore(bindingTestSpace)
    private val north = SensorId("north")
    private val marker = FeaturePart(north, "marker")
    private val label = FeaturePart(north, "label")
    private fun circle(at: Int): Feature<Int> = CircleFeature(bindingTestSpace, at)

    @Test
    fun independentLayersResolveTheSameLocalPartsOnlyToTheirOwnOwner() {
        val west = FeatureBinding<Int, SensorId>(store, "west")
        val east = FeatureBinding<Int, SensorId>(store, "west-2")
        val outside = store.feature("background", circle(0))
        val eastMarker = circle(3)
        west.replace(listOf(marker to circle(1), label to circle(2)))
        east.replace(listOf(marker to eastMarker))

        val a = assertNotNull(west.ref(marker))
        val b = assertNotNull(west.ref(label))
        val c = assertNotNull(east.ref(marker))
        assertEquals(marker, west.ownerOf(a))
        assertEquals(label, west.ownerOf(b))
        assertEquals(north, west.ownerOf(b)?.owner)
        assertNull(west.ownerOf(c))
        assertNull(east.ownerOf(a))
        assertNull(west.ownerOf(outside))

        west.close()
        assertEquals(marker, east.ownerOf(c))
        assertSame(eastMarker, c.resolve())
        assertFalse(store.features.containsKey("west"))
        assertFalse(store.features.keys.any { it.startsWith("west/") })
        east.replace(listOf(label to circle(4)))
        assertEquals(label, east.ownerOf(assertNotNull(east.ref(label))))
        east.close()
        assertEquals(setOf("background"), store.features.keys)
    }

    @Test
    fun referencesSurviveReplacementAndReorderButNotRemovalAndReinsertion() {
        val layer = FeatureBinding<Int, SensorId>(store, "stations")
        val other = FeaturePart(SensorId("other/slash"), "marker")
        val shared = circle(1)
        layer.replace(listOf(marker to shared, other to shared, label to circle(2)))
        val first = assertNotNull(layer.ref(marker))
        val removed = assertNotNull(layer.ref(label))
        val second = assertNotNull(layer.ref(other))
        assertEquals(other, layer.ownerOf(second))
        assertSame(first.resolve(), second.resolve())

        val replacement = circle(4)
        layer.replace(listOf(other to shared, marker to replacement))
        assertSame(replacement, first.resolve())
        assertEquals(marker, layer.ownerOf(first))
        assertSame(shared, second.resolve())
        assertNull(layer.ref(label))
        assertNull(layer.ownerOf(removed))

        layer.replace(listOf(label to shared))
        assertNull(layer.ownerOf(removed))
        assertEquals(label, layer.ownerOf(assertNotNull(layer.ref(label))))
    }

    @Test
    fun duplicateOwnerAndPartAreRejectedWithoutPublishingPartialChanges() {
        val layer = FeatureBinding<Int, SensorId>(store, "stations")
        layer.replace(listOf(marker to circle(1)))
        val ref = assertNotNull(layer.ref(marker))
        val before = store.featureFlow.value
        assertFailsWith<IllegalArgumentException> {
            layer.replace(listOf(label to circle(2), marker to circle(3), label.copy() to circle(4)))
        }
        assertSame(before, store.featureFlow.value)
        assertEquals(marker, layer.ownerOf(ref))
        assertNull(layer.ref(label))
    }

    @Test
    fun storeObserversCanResolveEveryPublishedPartImmediately() {
        val layer = FeatureBinding<Int, SensorId>(store, "stations")
        val observations = mutableListOf<Set<FeaturePart<SensorId>?>>()
        val job = store.featureFlow.onEach { features ->
            observations += features.filterKeys { it != "stations" }.keys.map { id ->
                layer.ownerOf(store.ref<Feature<Int>>(id))
            }.toSet()
        }.launchIn(CoroutineScope(Dispatchers.Unconfined))
        try {
            val parts = listOf(marker to circle(1), label to circle(2))
            layer.replace(parts)
            layer.replace(parts.reversed())
            layer.replace(parts.take(1))
            layer.close()
            assertEquals(listOf(emptySet(), setOf(marker, label), setOf(marker), emptySet()), observations)
        } finally {
            job.cancel()
        }
    }

    @Test
    fun inputThatDetachesTheLayerCannotPublishIntoItsReplacement() {
        val original = FeatureBinding<Int, SensorId>(store, "stations")
        val interrupted = sequence {
            yield(marker to circle(1))
            original.close()
            val replacement = FeatureBinding<Int, SensorId>(store, "stations")
            replacement.replace(listOf(marker to circle(2)))
            yield(label to circle(3))
        }
        assertFailsWith<IllegalStateException> { original.replace(interrupted.asIterable()) }
        assertEquals(listOf(circle(2)), store.features.filterKeys { it != "stations" }.values.toList())
    }
}
