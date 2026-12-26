package vn.edu.course.follow.location

import android.content.ComponentCallbacks2
import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.view.MotionEvent
import android.widget.FrameLayout
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.module.http.HttpRequestUtil
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory.*
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.tile.TileOperation
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon

internal enum class MapLoad { LOADING, READY, INCOMPLETE, FAILED }

internal data class Route(val lines: FeatureCollection, val bounds: LatLngBounds?) {
    companion object {
        fun from(samples: List<GeoPoint>): Route {
            val lines = segments(samples).flatMap { segment ->
                // Split again at the projection boundary instead of inventing a connection across it.
                val parts = mutableListOf(mutableListOf<Point>())
                for (p in segment) {
                    if (p.renderable()) parts.last().add(Point.fromLngLat(p.longitude, p.latitude))
                    else if (parts.last().isNotEmpty()) parts.add(mutableListOf())
                }
                parts.filter { it.size >= 2 }.map { Feature.fromGeometry(LineString.fromLngLats(it)) }
            }
            val points = samples.filter { it.renderable() }
            val first = points.firstOrNull()
            val bounds = if (first != null && points.any {
                it.latitude != first.latitude || it.longitude != first.longitude
            }) LatLngBounds.Builder().apply { points.forEach { include(it.latLng()) } }.build() else null
            return Route(FeatureCollection.fromFeatures(lines), bounds)
        }
    }
}

private fun GeoPoint.latLng() = LatLng(latitude, longitude)

/** Created exclusively by AndroidView with an explicit lifecycle, never inflated from XML. */
@android.annotation.SuppressLint("ViewConstructor")
internal class MapSurface(
    context: Context,
    private val owner: LifecycleOwner,
    private val styleUrl: String,
    initial: GeoPoint,
    private val routeColor: Int,
    private val status: (MapLoad) -> Unit
) : FrameLayout(context), DefaultLifecycleObserver, ComponentCallbacks2 {
    private val view: MapView
    private var map: MapLibreMap? = null
    private var style: Style? = null
    private var point = initial
    private var route: Route? = null
    private var markerColor = routeColor
    private var following = true
    private var released = false
    private var resumed = false
    private var started = false
    private var initialFit = true
    private var loaded = false

    init {
        MapLibre.getInstance(context.applicationContext)
        // Cancellation logs can include tile URLs even when failure URLs are disabled.
        HttpRequestUtil.setLogEnabled(false)
        HttpRequestUtil.setPrintRequestUrlOnFailure(false)
        val options = MapLibreMapOptions.createFromAttributes(context)
            .textureMode(true)
            .camera(CameraPosition.Builder().target(initial.latLng()).zoom(initial.initialZoom()).build())
            .zoomGesturesEnabled(true).rotateGesturesEnabled(true).scrollGesturesEnabled(true)
            .maxZoomPreference(19.0).setPrefetchZoomDelta(0)
            // Attribution is always displayed as linked text directly below the map in Compose.
            .attributionEnabled(false).logoEnabled(false)
        view = MapView(context, options)
        addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        view.onCreate(null)
        view.setMaximumFps(30)
        view.addOnDidFailLoadingMapListener { if (!released) status(MapLoad.FAILED) }
        view.addOnRenderErrorListener { if (!released) status(MapLoad.FAILED) }
        view.addOnTileActionListener { operation, _, _, _, _, _, _ ->
            if (!released && operation == TileOperation.Error) {
                status(MapLoad.INCOMPLETE)
            }
        }
        view.addOnDidFinishRenderingMapListener { complete ->
            if (!released && complete && loaded) status(MapLoad.READY)
        }
        view.getMapAsync { native ->
            if (released) return@getMapAsync
            map = native
            native.setPrefetchZoomDelta(0)
            native.setTileCacheEnabled(true)
            native.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) {
                    following = false
                    initialFit = false
                }
            }
            native.setStyle(Style.Builder().fromUri(styleUrl)) { ready ->
                if (released) return@setStyle
                style = ready
                installLayers(ready)
                loaded = true
                if (following && (!initialFit || point != initial)) recenter()
                if (initialFit && route?.bounds != null) fitRoute()
            }
        }
        owner.lifecycle.addObserver(this)
        context.applicationContext.registerComponentCallbacks(this)
    }

    private fun installLayers(style: Style) {
        style.addSource(GeoJsonSource("follow-path"))
        style.addLayer(LineLayer("follow-route-edge", "follow-path").withProperties(
            lineColor(Color.WHITE), lineOpacity(.70f), lineWidth(6f),
            lineJoin(Property.LINE_JOIN_ROUND), lineCap(Property.LINE_CAP_ROUND)))
        style.addLayer(LineLayer("follow-route", "follow-path").withProperties(
            lineColor(routeColor), lineWidth(3.5f),
            lineJoin(Property.LINE_JOIN_ROUND), lineCap(Property.LINE_CAP_ROUND)))
        style.addSource(GeoJsonSource("follow-radius"))
        style.addLayer(FillLayer("follow-accuracy", "follow-radius"))
        style.addSource(GeoJsonSource("follow-fix"))
        style.addLayer(CircleLayer("follow-marker", "follow-fix").withProperties(
            circleRadius(8f), circleStrokeWidth(3f), circleStrokeColor(Color.WHITE)))
        route?.let { style.getSourceAs<GeoJsonSource>("follow-path")?.setGeoJson(it.lines) }
        updateMarker()
    }

    private fun updateMarker() {
        val active = style ?: return
        val ring = point.accuracyRing().map { Point.fromLngLat(it.longitude, it.latitude) }
        active.getSourceAs<GeoJsonSource>("follow-radius")?.setGeoJson(Polygon.fromLngLats(listOf(ring)))
        active.getSourceAs<GeoJsonSource>("follow-fix")?.setGeoJson(Point.fromLngLat(point.longitude, point.latitude))
        active.getLayerAs<CircleLayer>("follow-marker")?.setProperties(circleColor(markerColor))
        active.getLayerAs<FillLayer>("follow-accuracy")?.setProperties(
            fillColor(markerColor), fillOpacity(.21f), fillOutlineColor(markerColor))
    }

    fun display(next: GeoPoint, color: Int, path: Route?, history: Boolean) {
        if (released) return
        val moved = next != point
        if (moved || markerColor != color) {
            point = next
            markerColor = color
            updateMarker()
            if (moved && history) recenter()
            else if (moved && following) map?.easeCamera(CameraUpdateFactory.newLatLng(next.latLng()), 350)
        }
        if (route !== path) {
            route = path
            if (path != null) {
                style?.getSourceAs<GeoJsonSource>("follow-path")?.setGeoJson(path.lines)
                if (initialFit && style != null && path.bounds != null) fitRoute()
            } else {
                style?.getSourceAs<GeoJsonSource>("follow-path")
                    ?.setGeoJson(FeatureCollection.fromFeatures(emptyList<Feature>()))
            }
        }
    }

    fun recenter() {
        following = true
        initialFit = false
        map?.easeCamera(CameraUpdateFactory.newLatLngZoom(point.latLng(), point.initialZoom()), 400)
    }

    fun fitRoute() {
        val bounds = route?.bounds ?: return recenter()
        initialFit = false
        following = false
        view.post {
            if (!released && view.width > 0 && view.height > 0) {
                val padding = minOf((36 * resources.displayMetrics.density).toInt(), minOf(view.width, view.height) / 4)
                map?.easeCamera(CameraUpdateFactory.newLatLngBounds(bounds, padding), 450)
            }
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> parent?.requestDisallowInterceptTouchEvent(true)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> parent?.requestDisallowInterceptTouchEvent(false)
        }
        return super.dispatchTouchEvent(event)
    }

    override fun onStart(owner: LifecycleOwner) {
        if (!started && !released) { view.onStart(); started = true }
    }
    override fun onResume(owner: LifecycleOwner) {
        if (!resumed && !released) { view.onResume(); resumed = true }
    }
    override fun onPause(owner: LifecycleOwner) {
        if (resumed) { view.onPause(); resumed = false }
    }
    override fun onStop(owner: LifecycleOwner) {
        onPause(owner)
        if (started) { view.onStop(); started = false }
    }
    override fun onDestroy(owner: LifecycleOwner) = release()
    override fun onConfigurationChanged(newConfig: Configuration) = super.onConfigurationChanged(newConfig)
    override fun onTrimMemory(level: Int) { if (level >= 10 && !released) view.onLowMemory() }
    @Deprecated("Required for older Android versions")
    override fun onLowMemory() { if (!released) view.onLowMemory() }

    fun release() {
        if (released) return
        released = true
        owner.lifecycle.removeObserver(this)
        context.applicationContext.unregisterComponentCallbacks(this)
        onStop(owner)
        style = null
        map = null
        view.onDestroy()
    }
}
