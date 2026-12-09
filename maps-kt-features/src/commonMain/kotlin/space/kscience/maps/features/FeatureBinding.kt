package space.kscience.maps.features

/** The binding contract is being exercised by multiplatform clients before stabilization. */
@RequiresOptIn(level = RequiresOptIn.Level.WARNING)
@Retention(AnnotationRetention.BINARY)
public annotation class ExperimentalFeatureBindingApi

/** Application-owned identity and a stable part name, for example (station, "label"). */
@ExperimentalFeatureBindingApi
public data class FeaturePart<K : Any>(val owner: K, val partId: String)

/**
 * Binds parts of application objects to map features in an exclusive top-level [FeatureGroup].
 * [groupId] must be an unused path segment. The store, the objects and their lifetimes remain
 * caller-owned. Keys must have stable equality and hash codes; they are never encoded in paths.
 *
 * Use from a single writer. Do not write directly into the reserved group. The binding does not
 * subscribe to a source, perform hit testing or change application selection.
 */
@ExperimentalFeatureBindingApi
public class FeatureBinding<T : Any, K : Any>(
    private val store: FeatureStore<T>,
    groupId: String,
) : AutoCloseable {
    private val group: FeatureGroup<T>
    private var closed = false
    private var localIds: Map<FeaturePart<K>, String> = emptyMap()
    private var owners: Map<String, FeaturePart<K>> = emptyMap()

    init {
        require(groupId.isNotBlank() && '/' !in groupId) { "Expected a top-level group ID: $groupId" }
        require(store.features.keys.none { it == groupId || it.startsWith("$groupId/") }) {
            "Feature namespace is already in use: $groupId"
        }
        group = store.group(groupId) {}.resolve()
    }

    private fun attached(): Boolean = !closed && store.features[group.groupId] === group

    /**
     * Replace the complete set of bound parts. An omitted part is removed. Duplicate parts are
     * rejected before publication. A part that remains present retains its reference across updates;
     * one removed and later reinserted gets a new reference. Input order does not identify parts.
     */
    public fun replace(parts: Iterable<Pair<FeaturePart<K>, Feature<T>>>) {
        check(attached()) { "Feature binding is detached" }
        val previousIds = localIds
        val nextIds = mutableMapOf<FeaturePart<K>, String>()
        val nextOwners = mutableMapOf<String, FeaturePart<K>>()
        val changes = mutableMapOf<String, Feature<T>?>()
        val current = store.features
        for ((part, feature) in parts) {
            val id = previousIds[part] ?: FeatureStore.generateFeatureId("part")
            require(nextIds.put(part, id) == null) { "Duplicate bound part: $part" }
            val path = "${group.groupId}/$id"
            nextOwners[path] = part
            if (current[path] != feature) changes[id] = feature
        }
        for ((part, id) in previousIds) {
            if (part !in nextIds) changes[id] = null
        }

        // Iterating caller-supplied input can close or update this binding.
        check(attached() && localIds === previousIds) { "Feature binding changed during replacement" }
        // A synchronous featureFlow observer must see the index for the batch it receives.
        localIds = nextIds
        owners = nextOwners
        if (changes.isNotEmpty()) group.putFeatures(changes)
    }

    /** A store reference for a current part, or null after removal or detachment. */
    public fun ref(part: FeaturePart<K>): FeatureRef<T, Feature<T>>? =
        if (attached()) localIds[part]?.let { group.ref<Feature<T>>(it) } else null

    /** Resolve an existing store reference without parsing its path or inspecting the feature. */
    public fun ownerOf(ref: FeatureRef<T, *>): FeaturePart<K>? =
        if (ref.store === store && attached()) owners[ref.id] else null

    /** Remove the group's own entries in a single store update. Safe to call repeatedly. */
    override fun close() {
        if (closed) return
        val ownsGroup = attached()
        closed = true
        val previous = owners
        owners = emptyMap()
        localIds = emptyMap()
        if (ownsGroup) {
            store.putFeatures(buildMap {
                for (id in previous.keys) put(id, null)
                put(group.groupId, null)
            })
        }
    }
}
