package com.example.bike

import android.view.TextureView
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * The live 3D bike. It turns slowly by itself; one finger drags it round (a flick coasts on), two fingers pinch
 * to zoom, double-tap zooms in or back out. The 3D is drawn by [BikeRenderer]; the plinth under it is a Compose
 * backdrop that zooms with it.
 *
 * It opens big. As the page scrolls ([scrollPx]) it shrinks, slides up slower than the page, fades and tucks away;
 * once it is out of sight the renderer stops drawing, and a while after the app leaves the screen the GPU memory
 * is released altogether.
 */
@Composable
fun BikeTurntable(modifier: Modifier = Modifier, scrollPx: () -> Int = { 0 }) {
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val scope = rememberCoroutineScope()
    val zoom = remember { Animatable(1f) }
    var heightPx by remember { mutableIntStateOf(0) }
    fun collapse() = if (heightPx > 0) (scrollPx() / heightPx.toFloat()).coerceIn(0f, 1f) else 0f

    // Keep the GPU memory only while the app is on screen (and for a short grace period after it leaves).
    var live by remember { mutableStateOf(lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) }
    DisposableEffect(lifecycle) {
        var release: Job? = null
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> { release?.cancel(); live = true }
                Lifecycle.Event.ON_STOP -> release = scope.launch { delay(BACKGROUND_RELEASE_MS); live = false }
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); release?.cancel() }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(VIEW_ASPECT)
            .onSizeChanged { heightPx = it.height }
            .graphicsLayer {
                val p = collapse()
                transformOrigin = TransformOrigin(0.5f, 0.3f)
                val k = 1f - COLLAPSE_SHRINK * p
                scaleX = k; scaleY = k
                translationY = scrollPx() * COLLAPSE_LAG                     // the page moves up 1:1, the bike only part of that
                alpha = (1f - p / COLLAPSE_FADE_BY).coerceIn(0f, 1f)
            }
            .clipToBounds()
            .drawBehind { drawPlinthBackdrop(zoom.value) }
    ) {
        if (live) LiveBike(zoom) { collapse() >= HIDDEN_AT }
    }
}

@Composable
private fun LiveBike(zoom: Animatable<Float, *>, hidden: () -> Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val slop = LocalViewConfiguration.current.touchSlop
    val textureView = remember { TextureView(context) }
    val renderer = remember { BikeRenderer(context, textureView) { zoom.value } }

    DisposableEffect(renderer, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> renderer.resume()
                Lifecycle.Event.ON_PAUSE -> renderer.pause()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) renderer.resume()
        onDispose {
            lifecycle.removeObserver(observer)
            renderer.destroy()
        }
    }
    LaunchedEffect(renderer) { snapshotFlow(hidden).collect { renderer.setHidden(it) } }

    Box(Modifier.fillMaxSize()) {
        AndroidView(factory = { textureView }, modifier = Modifier.fillMaxSize())

        // Touch layer above the 3D view.
        Box(
            Modifier
                .fillMaxSize()
                .pointerInput(Unit) {
                    detectTapGestures(onDoubleTap = {
                        scope.launch { zoom.animateTo(if (zoom.value > 1.05f) 1f else DOUBLE_TAP_ZOOM, tween(280, easing = FastOutSlowInEasing)) }
                    })
                }
                .pointerInput(Unit) {
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false)
                        renderer.interacting = true
                        renderer.velocity = 0f
                        try {
                            val tracker = VelocityTracker()
                            var mode = 0                      // 0 undecided, 1 rotating, 2 pinching, -1 let the page scroll
                            var travelled = Offset.Zero
                            do {
                                val event = awaitPointerEvent()
                                val down = event.changes.filter { it.pressed }
                                if (down.size >= 2) {
                                    mode = 2
                                    val z = (zoom.value * event.calculateZoom()).coerceIn(1f, MAX_ZOOM)
                                    scope.launch { zoom.snapTo(z) }
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                } else if (down.size == 1 && (mode == 0 || mode == 1)) {
                                    val delta = event.calculatePan()
                                    travelled += delta
                                    if (mode == 0 && (abs(travelled.x) > slop || abs(travelled.y) > slop)) {
                                        mode = if (abs(travelled.x) > abs(travelled.y)) 1 else -1
                                    }
                                    if (mode == 1) {
                                        val c = down.first()
                                        tracker.addPosition(c.uptimeMillis, c.position)
                                        renderer.azimuth += delta.x * DEGREES_PER_SWIPE_WIDTH / size.width.coerceAtLeast(1)
                                        c.consume()
                                    }
                                }
                            } while (event.changes.any { it.pressed })
                            if (zoom.value < 1.02f) scope.launch { zoom.snapTo(1f) }
                            if (mode == 1) {
                                renderer.velocity = tracker.calculateVelocity().x * DEGREES_PER_SWIPE_WIDTH / size.width.coerceAtLeast(1)
                            }
                        } finally {
                            renderer.interacting = false      // also on cancellation, so the idle turn always resumes
                        }
                    }
                }
        )
    }
}

/** The hero frame (a little taller than wide) and how it folds away as the page scrolls. */
private const val VIEW_ASPECT = 1.1f
private const val DEGREES_PER_SWIPE_WIDTH = 300f   // dragging across the view turns the bike most of a revolution
private const val MAX_ZOOM = 3.5f
private const val DOUBLE_TAP_ZOOM = 2.2f
private const val COLLAPSE_SHRINK = 0.45f          // scale reached when scrolled one hero-height
private const val COLLAPSE_LAG = 0.5f              // share of the scroll the bike is moved back down by
private const val COLLAPSE_FADE_BY = 0.85f         // fully faded by this much of the hero-height scrolled
private const val HIDDEN_AT = 0.9f                 // stop rendering past this
private const val BACKGROUND_RELEASE_MS = 20_000L

/**
 * Turntable plinth: a backlit halo behind the bike, a soft contact shadow, and a lit round platform under the
 * wheels, so the black bike separates from the near-black app background. Placed by projecting the ground circle
 * through the same camera [BikeRenderer] uses. [zoom] scales everything about the view centre, exactly as narrowing
 * the camera's field of view does.
 */
private fun DrawScope.drawPlinthBackdrop(zoom: Float) {
    val w = size.width
    val h = size.height
    val e = Math.toRadians(BikeRenderer.ELEVATION_DEG)
    val groundDepth = BikeRenderer.DISTANCE + BikeRenderer.TARGET_Y * sin(e)
    val ppm = (w / BikeRenderer.VISIBLE_WIDTH_M).toFloat()                       // pixels per metre at the bike
    val groundPpm = (ppm * BikeRenderer.DISTANCE / groundDepth).toFloat()      // ... at the ground under it
    val cx = w / 2
    val cy = h / 2 + (BikeRenderer.TARGET_Y * cos(e)).toFloat() * groundPpm   // where the ground centre sits at every angle
    val tilt = sin(e).toFloat()                                                // a ground circle squashes to this ratio
    withTransform({ scale(zoom, zoom, pivot = Offset(w / 2, h / 2)) }) {
        drawRect(
            Brush.radialGradient(
                0f to Color(0xFF3A3F4D), 0.75f to Color(0xFF0E0F12), 1f to Color(0xFF0E0F12),
                center = Offset(w / 2, h * 0.45f), radius = ppm * 1.85f
            )
        )
        val blue = Color(0xFF4086FF)
        val discW = groundPpm * 2.2f
        val discH = discW * tilt
        drawOval(
            Brush.radialGradient(0f to Color(0xFF2D313C), 0.7f to Color(0xFF1A1C23), 1f to Color(0xFF1A1C23), center = Offset(cx, cy), radius = discW / 2),
            topLeft = Offset(cx - discW / 2, cy - discH / 2), size = Size(discW, discH)
        )
        for (i in 1..4) {   // glow: widening translucent strokes
            drawOval(
                blue.copy(alpha = 0.07f), topLeft = Offset(cx - discW / 2 - i * 2.5f, cy - discH / 2 - i), size = Size(discW + i * 5f, discH + i * 2f),
                style = Stroke(width = i * 4f)
            )
        }
        drawOval(Color.White.copy(alpha = 0.22f), topLeft = Offset(cx - discW / 2, cy - discH / 2), size = Size(discW, discH), style = Stroke(1.5f))
        val outerW = groundPpm * 2.68f
        val outerH = outerW * tilt
        drawOval(blue.copy(alpha = 0.35f), topLeft = Offset(cx - outerW / 2, cy - outerH / 2 + groundPpm * 0.03f), size = Size(outerW, outerH), style = Stroke(1.5f))
        // Contact shadow under the bike's footprint.
        val shW = groundPpm * 1.84f
        val shH = shW * 0.14f
        drawOval(
            Brush.radialGradient(0f to Color.Black.copy(alpha = 0.7f), 1f to Color.Transparent, center = Offset(cx, cy), radius = shW / 2),
            topLeft = Offset(cx - shW / 2, cy - shH / 2), size = Size(shW, shH)
        )
    }
}
