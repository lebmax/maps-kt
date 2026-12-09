@file:OptIn(space.kscience.maps.features.ExperimentalFeatureBindingApi::class)

package space.kscience.maps.demo.composition

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import space.kscience.maps.compose.WebMercatorSpace
import space.kscience.maps.coordinates.Gmc
import space.kscience.maps.demo.model.MonitoringModel
import space.kscience.maps.demo.model.MonitoringSnapshot
import space.kscience.maps.demo.model.Position
import space.kscience.maps.demo.model.Sensor
import space.kscience.maps.demo.model.SiteId
import space.kscience.maps.demo.model.SiteKind
import space.kscience.maps.demo.model.Zone
import space.kscience.maps.demo.model.ZoneRing
import space.kscience.maps.features.CircleFeature
import space.kscience.maps.features.Feature
import space.kscience.maps.features.FeatureStore
import space.kscience.maps.features.PolygonFeature
import space.kscience.maps.features.resolve
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotSame
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SharedMonitoringStoreTest {
    private val northSensor = SiteId(SiteKind.SENSOR, "north")
    private val otherSensor = SiteId(SiteKind.SENSOR, "other")
    private val northZone = SiteId(SiteKind.ZONE, "north")
    private val southZone = SiteId(SiteKind.ZONE, "south")
    private val east2Offset = 20.0

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun mapsKeepSharedStoreGroupsIndependentAcrossUpdatesCloseAndReconnect() = runTest {
        val store = FeatureStore<Gmc>(WebMercatorSpace)
        val externalFeature = CircleFeature(WebMercatorSpace, Gmc.ofDegrees(0.0, 0.0))
        store.feature("external", externalFeature)

        val eastModel = MonitoringModel(snapshot(0.0))
        val east2Model = MonitoringModel(snapshot(east2Offset))
        val eastMap = MonitoringMap(store, "east")
        val east2Map = MonitoringMap(store, "east-2")
        var eastSelection: SiteId? = null
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        fun bind(model: MonitoringModel, map: MonitoringMap, selection: () -> SiteId?) = backgroundScope.launch(dispatcher) {
            model.snapshots.collect { map.apply(it, selection()) }
        }
        val eastCollector = bind(eastModel, eastMap) { eastSelection }
        val east2Collector = bind(east2Model, east2Map) { northSensor }

        val expectedParts = setOf(northSensor, otherSensor, northZone, southZone)
        assertEquals(expectedParts, boundOwners(eastMap))
        assertEquals(expectedParts, boundOwners(east2Map))
        val eastDescriptor = store.features.getValue("east")

        val east2Descriptor = store.features.getValue("east-2")
        val east2Snapshot = east2Model.snapshot
        val east2Features = expectedParts.associateWith { boundFeature(east2Map, it) }
        assertNotSame(boundFeature(eastMap, northSensor), east2Features.getValue(northSensor))
        assertNotSame(boundFeature(eastMap, northZone), east2Features.getValue(northZone))
        val east2NorthPoints = (east2Features.getValue(northZone) as PolygonFeature<*>).points
        val east2Overlap = viewPoint(0.5, 0.5, east2Offset)
        val east2SensorPoint = viewPoint(0.5, 2.0, east2Offset)

        fun assertEast2Unchanged() {
            assertSame(east2Snapshot, east2Model.snapshot)
            assertEquals(expectedParts, boundOwners(east2Map))
            assertSame(east2Descriptor, store.features["east-2"])
            east2Features.forEach { (id, feature) -> assertSame(feature, boundFeature(east2Map, id)) }
            assertSame(
                east2NorthPoints,
                (boundFeature(east2Map, northZone) as PolygonFeature<*>).points,
            )
            assertEquals(southZone, pickMonitoringOwner(east2Map, east2Overlap))
            assertEquals(northSensor, pickMonitoringOwner(east2Map, east2SensorPoint))
        }

        assertEquals(southZone, pickMonitoringOwner(eastMap, viewPoint(0.5, 0.5)))
        eastModel.reorder()
        assertEquals(northZone, pickMonitoringOwner(eastMap, viewPoint(0.5, 0.5)))
        assertEast2Unchanged()

        val oldEastNorthPoints = (boundFeature(eastMap, northZone) as PolygonFeature<*>).points
        val movedRing = ZoneRing(
            listOf(position(8.0, 0.0), position(10.0, 0.0), position(10.0, 2.0), position(8.0, 2.0)),
        )
        eastSelection = northZone
        eastModel.replaceRing("north", movedRing)
        assertNotSame(oldEastNorthPoints, (boundFeature(eastMap, northZone) as PolygonFeature<*>).points)
        assertEquals(northZone, pickMonitoringOwner(eastMap, viewPoint(9.0, 1.0)))
        assertEast2Unchanged()

        val removedFeatures = listOf(boundFeature(eastMap, northSensor), boundFeature(eastMap, northZone))
        eastModel.remove(northSensor)
        eastModel.remove(northZone)
        assertEquals(setOf(otherSensor, southZone), boundOwners(eastMap))
        assertTrue(removedFeatures.none { removed -> store.features.values.any { it === removed } })
        assertEast2Unchanged()

        val remainingEastFeatures = listOf(boundFeature(eastMap, otherSensor), boundFeature(eastMap, southZone))
        eastCollector.cancelAndJoin()
        eastMap.close()
        assertFalse(store.features.containsKey("east"))
        assertFalse(store.features.values.any { it === eastDescriptor })
        assertTrue(remainingEastFeatures.none { removed -> store.features.values.any { it === removed } })
        assertTrue(store.features.containsKey("east-2"))
        assertSame(externalFeature, store.features["external"])
        assertEast2Unchanged()

        eastModel.reset()
        assertFalse(store.features.containsKey("east"))
        assertNull(pickMonitoringOwner(eastMap, viewPoint(0.5, 0.5)))
        east2Model.reorder()
        assertEquals(northZone, pickMonitoringOwner(east2Map, east2Overlap))
        assertSame(east2NorthPoints, (boundFeature(east2Map, northZone) as PolygonFeature<*>).points)
        val beforeReconnect = expectedParts.associateWith { boundFeature(east2Map, it) }

        val latestSnapshot = eastModel.snapshot
        val reconnectedMap = MonitoringMap(store, "east")
        val reconnectedCollector = bind(eastModel, reconnectedMap) { null }
        val latestParts = latestSnapshot.sensors.map { SiteId(SiteKind.SENSOR, it.id) }.toSet() +
                latestSnapshot.zones.map { SiteId(SiteKind.ZONE, it.id) }
        assertEquals(latestParts, boundOwners(reconnectedMap))
        eastModel.remove(northZone)
        assertNull(reconnectedMap.binding.ref(northZone.mapPart()))
        beforeReconnect.forEach { (id, feature) -> assertSame(feature, boundFeature(east2Map, id)) }
        assertEquals(northZone, pickMonitoringOwner(east2Map, east2Overlap))

        reconnectedCollector.cancelAndJoin()
        east2Collector.cancelAndJoin()
        reconnectedMap.close()
        east2Map.close()
        assertEquals(setOf("external"), store.features.keys)
        assertSame(externalFeature, store.features["external"])
    }

    private fun snapshot(offset: Double): MonitoringSnapshot {
        val ring = ZoneRing(
            listOf(
                position(0.0, 0.0, offset),
                position(3.0, 0.0, offset),
                position(3.0, 1.0, offset),
                position(1.0, 1.0, offset),
                position(1.0, 3.0, offset),
                position(0.0, 3.0, offset),
            ),
        )
        return MonitoringSnapshot(
            revision = 0,
            sensors = listOf(
                Sensor("north", "North sensor", position(0.5, 2.0, offset), 12.5),
                Sensor("other", "Other sensor", position(5.0, 5.0, offset), 9.0),
            ),
            zones = listOf(Zone("north", "North", ring), Zone("south", "South", ring)),
        )
    }

    private fun position(x: Double, y: Double, offset: Double = 0.0) =
        Position(55.75 + (y + offset) * 0.002, 37.55 + (x + offset) * 0.003)

    private fun viewPoint(x: Double, y: Double, offset: Double = 0.0) = position(x, y, offset).let {
        WebMercatorSpace.ViewPoint(Gmc.ofDegrees(it.latitudeDegrees, it.longitudeDegrees), 16f)
    }

    private fun boundOwners(map: MonitoringMap): Set<SiteId> =
        map.store.features.keys.mapNotNullTo(mutableSetOf()) { path ->
            map.binding.ownerOf(map.store.ref<Feature<Gmc>>(path))?.owner
        }

    private fun boundFeature(map: MonitoringMap, id: SiteId) =
        map.binding.ref(id.mapPart())?.resolve() ?: error("No feature bound to $id")
}
