package vn.edu.course.follow.location

import android.graphics.RectF
import android.view.View
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import vn.edu.course.follow.ui.FollowTheme

@RunWith(AndroidJUnit4::class)
class MapSurfaceTest {
    @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()
    private val first = GeoPoint(10.774, 106.700, 32.0, 1)
    private val second = first.copy(latitude = 10.775, longitude = 106.701, capturedAtMs = 10_000)

    private fun View.mapView(): MapView? {
        if (this is MapView) return this
        if (this is ViewGroup) for (i in 0 until childCount) getChildAt(i).mapView()?.let { return it }
        return null
    }

    private fun nativeMap(): MapLibreMap {
        val result = AtomicReference<MapLibreMap>()
        compose.waitUntil(30_000) {
            compose.runOnUiThread {
                compose.activity.window.decorView.mapView()?.getMapAsync { result.set(it) }
            }
            result.get() != null
        }
        val native = requireNotNull(result.get())
        compose.waitUntil(45_000) {
            compose.runOnUiThread { native.style?.getLayer("follow-marker") != null }
        }
        return native
    }

    private fun rendered(map: MapLibreMap, layer: String) {
        compose.waitUntil(30_000) {
            compose.runOnUiThread {
                val v = requireNotNull(compose.activity.window.decorView.mapView())
                map.queryRenderedFeatures(RectF(0f, 0f, v.width.toFloat(), v.height.toFloat()), layer).isNotEmpty()
            }
        }
    }

    @Test fun nativeLayersFollowTheSelectedPointAndRelease() {
        // The local test style and coordinates exist only inside this test APK.
        val local = File(compose.activity.cacheDir, "map-test.json").apply {
            writeText("""{"version":8,"sources":{},"layers":[{"id":"base","type":"background","paint":{"background-color":"#eef5ef"}}]}""")
        }
        val visible = mutableStateOf(true)
        val selected = mutableStateOf(first)
        val history = mutableStateOf(false)
        val network = InstrumentationRegistry.getArguments().getString("openFreeMap") == "true"
        val style = mutableStateOf(if (network) MapSource.LIGHT else "file://" + local.absolutePath)
        compose.setContent {
            FollowTheme {
                if (visible.value) PositionMap(selected.value,
                    if (history.value) listOf(first, second) else emptyList(), !history.value, style.value)
            }
        }
        val map = nativeMap()
        val original = compose.runOnUiThread { requireNotNull(compose.activity.window.decorView.mapView()) }
        compose.onNodeWithText("© OpenStreetMap contributors", substring = true).assertIsDisplayed()
        rendered(map, "follow-marker")
        rendered(map, "follow-accuracy")
        // At street zoom Liberty replaces its 2D building layer with extrusions.
        if (network) rendered(map, "building-3d")
        compose.runOnUiThread {
            assertTrue(map.uiSettings.isZoomGesturesEnabled && map.uiSettings.isScrollGesturesEnabled &&
                map.uiSettings.isRotateGesturesEnabled)
            assertEquals(0, map.prefetchZoomDelta)
            selected.value = second
        }
        compose.onNodeWithText("Về vị trí thiết bị").performClick()
        compose.waitUntil(10_000) {
            compose.runOnUiThread { kotlin.math.abs((map.cameraPosition.target?.latitude ?: 0.0) - second.latitude) < 0.00001 }
        }
        compose.runOnUiThread { history.value = true }
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Xem toàn tuyến").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Xem toàn tuyến").performClick()
        rendered(map, "follow-route")
        compose.runOnUiThread { assertSame(original, compose.activity.window.decorView.mapView()) }
        if (network) {
            compose.runOnUiThread { style.value = MapSource.DARK }
            compose.waitUntil(10_000) { compose.runOnUiThread { original.isDestroyed } }
            val dark = nativeMap()
            rendered(dark, "building")
            rendered(dark, "follow-route")
            rendered(dark, "follow-marker")
        }
        compose.runOnUiThread { visible.value = false }
        compose.waitUntil(10_000) { compose.runOnUiThread { original.isDestroyed && compose.activity.window.decorView.mapView() == null } }
        local.delete()
    }
}
