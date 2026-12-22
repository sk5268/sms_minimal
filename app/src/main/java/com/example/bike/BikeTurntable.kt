package com.example.bike

import android.content.Context
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.exponentialDecay
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The bike you can spin with a finger. 72 transparent frames (one every 5°) rendered from the real Xtreme 125R
 * model sit in `assets/bike/`; dragging scrubs through them, a flick carries on with momentum, and the bike
 * turns once by itself when it first appears. Frames are decoded on demand and the nearest few are kept.
 */
@Composable
fun BikeTurntable(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val position = remember { Animatable(0f) }            // in frames; wraps around
    var widthPx by remember { mutableIntStateOf(0) }

    // One slow turn on first show, so it is obviously a 3D thing.
    LaunchedEffect(Unit) { position.animateTo(BikeFrames.COUNT.toFloat(), tween(5200, easing = FastOutSlowInEasing)) }

    val frame = BikeFrames.wrap(Math.round(position.value))
    val bitmap by produceState<ImageBitmap?>(null, frame) {
        val bmp = BikeFrames.load(context, frame)
        value = bmp
        // Warm the neighbours so a drag in either direction never waits on a decode.
        for (step in 1..2) {
            BikeFrames.load(context, BikeFrames.wrap(frame + step))
            BikeFrames.load(context, BikeFrames.wrap(frame - step))
        }
    }

    val drag = rememberDraggableState { delta ->
        if (widthPx > 0) scope.launch { position.snapTo(position.value + delta / (widthPx / FRAMES_PER_SWIPE_WIDTH)) }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(BikeFrames.ASPECT)
            .drawBehind { drawPlinthBackdrop() }
            .onSizeChanged { widthPx = it.width }
            .draggable(
                state = drag,
                orientation = Orientation.Horizontal,
                onDragStarted = { scope.launch { position.stop() } },
                onDragStopped = { velocity ->
                    scope.launch {
                        // Pixels/s → frames/s, then let it coast to a stop.
                        val perSecond = velocity / (widthPx.coerceAtLeast(1) / FRAMES_PER_SWIPE_WIDTH)
                        position.animateDecay(perSecond, exponentialDecay(frictionMultiplier = 1.6f))
                    }
                }
            )
    ) {
        bitmap?.let {
            Image(bitmap = it, contentDescription = "Your bike. Drag to turn it.", contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth())
        }
    }
}

/**
 * Turntable plinth: a backlit halo behind the bike and a lit round platform under the wheels, so the black bike
 * separates from the near-black app background. The halo fades to the app colour at the edges.
 */
private fun DrawScope.drawPlinthBackdrop() {
    val w = size.width
    val h = size.height
    drawRect(
        Brush.radialGradient(
            0f to Color(0xFF3A3F4D), 0.75f to Color(0xFF0E0F12), 1f to Color(0xFF0E0F12),
            center = Offset(w / 2, h * 0.40f), radius = w * 0.62f
        )
    )
    val blue = Color(0xFF4086FF)
    // Platform: filled disc, soft glow, thin outer ring (an ellipse, seen from 13 degrees above).
    val cx = w / 2
    val cy = h * 0.86f
    val discW = w * 0.83f
    val discH = h * 0.23f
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
    val outerW = w * 0.97f
    val outerH = h * 0.28f
    drawOval(blue.copy(alpha = 0.35f), topLeft = Offset(cx - outerW / 2, cy - outerH / 2 + h * 0.01f), size = Size(outerW, outerH), style = Stroke(1.5f))
}

private const val FRAMES_PER_SWIPE_WIDTH = 60f   // dragging across the view turns the bike about 5/6 of a revolution

internal object BikeFrames {
    const val COUNT = 72
    /** Frames are 960×640. */
    const val ASPECT = 1.5f

    private val cache = object : LruCache<Int, ImageBitmap>(14) {}

    fun wrap(i: Int): Int = ((i % COUNT) + COUNT) % COUNT

    fun assetPath(i: Int) = "bike/bike_%02d.webp".format(wrap(i))

    suspend fun load(context: Context, i: Int): ImageBitmap? {
        val index = wrap(i)
        cache.get(index)?.let { return it }
        return withContext(Dispatchers.IO) {
            runCatching {
                context.applicationContext.assets.open(assetPath(index)).use { BitmapFactory.decodeStream(it) }?.asImageBitmap()
            }.getOrNull()?.also { cache.put(index, it) }
        }
    }
}
