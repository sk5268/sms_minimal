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
import androidx.compose.ui.graphics.ImageBitmap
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
        if (widthPx > 0) scope.launch { position.snapTo(position.value - delta / (widthPx / FRAMES_PER_SWIPE_WIDTH)) }
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .aspectRatio(BikeFrames.ASPECT)
            .onSizeChanged { widthPx = it.width }
            .draggable(
                state = drag,
                orientation = Orientation.Horizontal,
                onDragStarted = { scope.launch { position.stop() } },
                onDragStopped = { velocity ->
                    scope.launch {
                        // Pixels/s → frames/s, then let it coast to a stop.
                        val perSecond = -velocity / (widthPx.coerceAtLeast(1) / FRAMES_PER_SWIPE_WIDTH)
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
