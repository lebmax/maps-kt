@file:OptIn(ExperimentalFeatureBindingApi::class)

package space.kscience.maps.features

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

internal class FeatureBindingLifecycleTest {

    @Test
    fun closeInvalidatesARefAfterTheSameGroupIsRecreated() {
        val store = FeatureStore(bindingTestSpace)
        val part = FeaturePart("owner", "circle")
        val firstBinding = FeatureBinding<Int, String>(store, "lifecycle")
        val firstFeature = CircleFeature(bindingTestSpace, 1)

        firstBinding.replace(listOf(part to firstFeature))
        val staleRef = assertNotNull(firstBinding.ref(part))
        assertEquals(part, firstBinding.ownerOf(staleRef))
        assertSame(firstFeature, staleRef.resolve())

        firstBinding.close()

        assertNull(firstBinding.ref(part))
        assertNull(firstBinding.ownerOf(staleRef))
        assertFailsWith<IllegalStateException> { staleRef.resolve() }

        val secondBinding = FeatureBinding<Int, String>(store, "lifecycle")
        val secondFeature = CircleFeature(bindingTestSpace, 2)
        secondBinding.replace(listOf(part to secondFeature))
        val currentRef = assertNotNull(secondBinding.ref(part))

        val afterReconnect = store.features
        firstBinding.close()
        assertFailsWith<IllegalStateException> { firstBinding.replace(emptyList()) }
        assertSame(afterReconnect, store.features)
        assertNull(secondBinding.ownerOf(staleRef))
        assertFailsWith<IllegalStateException> { staleRef.resolve() }
        assertEquals(part, secondBinding.ownerOf(currentRef))
        assertSame(secondFeature, currentRef.resolve())
    }

    @Test
    fun closeIsIdempotent() {
        val store = FeatureStore(bindingTestSpace)
        val binding = FeatureBinding<Int, String>(store, "lifecycle")
        binding.replace(listOf(FeaturePart("owner", "circle") to CircleFeature(bindingTestSpace, 1)))

        binding.close()
        val afterFirstClose = store.features
        binding.close()

        assertEquals(afterFirstClose, store.features)
        assertTrue(store.features.isEmpty())
    }

    @Test
    fun replaceAfterCloseIsRejectedWithoutChangingTheStore() {
        val store = FeatureStore(bindingTestSpace)
        val binding = FeatureBinding<Int, String>(store, "lifecycle")
        binding.replace(listOf(FeaturePart("owner", "circle") to CircleFeature(bindingTestSpace, 1)))
        binding.close()
        val afterClose = store.features

        assertFailsWith<IllegalStateException> {
            binding.replace(listOf(FeaturePart("owner", "circle") to CircleFeature(bindingTestSpace, 2)))
        }

        assertFeaturesUnchanged(store, afterClose)
    }

    @Test
    fun ownerOfRejectsARefFromAnotherStoreWithTheSameId() {
        val store = FeatureStore(bindingTestSpace)
        val binding = FeatureBinding<Int, String>(store, "lifecycle")
        val part = FeaturePart("owner", "circle")
        binding.replace(listOf(part to CircleFeature(bindingTestSpace, 1)))
        val localRef = assertNotNull(binding.ref(part))

        val otherStore = FeatureStore(bindingTestSpace)
        val otherFeature = CircleFeature(bindingTestSpace, 2)
        otherStore.feature(localRef.id, otherFeature)
        val foreignRef = otherStore.ref<Feature<Int>>(localRef.id)

        assertEquals(localRef.id, foreignRef.id)
        assertSame(otherFeature, foreignRef.resolve())
        assertEquals(part, binding.ownerOf(localRef))
        assertNull(binding.ownerOf(foreignRef))
    }

    @Test
    fun anOccupiedGroupIsRejectedWithoutChangingExistingFeatures() {
        val store = FeatureStore(bindingTestSpace)
        store.group("occupied") {}
        val before = store.features

        assertFailsWith<IllegalArgumentException> { FeatureBinding<Int, String>(store, "occupied") }

        assertFeaturesUnchanged(store, before)
    }

    @Test
    fun aGroupWithAnExistingChildIsRejectedWithoutChangingExistingFeatures() {
        val store = FeatureStore(bindingTestSpace)
        val existingFeature = CircleFeature(bindingTestSpace, 1)
        store.feature("occupied/child", existingFeature)
        val before = store.features

        assertFailsWith<IllegalArgumentException> { FeatureBinding<Int, String>(store, "occupied") }

        assertFeaturesUnchanged(store, before)
    }

    @Test
    fun anUnsafeGroupIdIsRejectedWithoutChangingExistingFeatures() {
        val store = FeatureStore(bindingTestSpace)
        val existingFeature = CircleFeature(bindingTestSpace, 1)
        store.feature("unsafe/group/child", existingFeature)
        val before = store.features

        assertFailsWith<IllegalArgumentException> { FeatureBinding<Int, String>(store, "unsafe/group") }

        assertFeaturesUnchanged(store, before)
    }

    private fun assertFeaturesUnchanged(
        store: FeatureStore<Int>,
        expected: Map<String, Feature<Int>>,
    ) {
        assertEquals(expected.keys, store.features.keys)
        expected.forEach { (id, feature) -> assertSame(feature, store.features[id]) }
    }
}
