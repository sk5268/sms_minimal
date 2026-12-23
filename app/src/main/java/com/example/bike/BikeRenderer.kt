package com.example.bike

import android.content.Context
import android.view.Choreographer
import android.view.Surface
import android.view.TextureView
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.Filament
import com.google.android.filament.IndirectLight
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.SwapChain
import com.google.android.filament.Texture
import com.google.android.filament.View
import com.google.android.filament.Viewport
import com.google.android.filament.android.UiHelper
import com.google.android.filament.gltfio.AssetLoader
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.Gltfio
import com.google.android.filament.gltfio.ResourceLoader
import com.google.android.filament.gltfio.UbershaderProvider
import com.google.android.filament.utils.HDRLoader
import com.google.android.filament.utils.IBLPrefilterContext
import com.google.android.filament.utils.Utils
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Real-time 3D bike: Hero's Xtreme 125R (all-black, plates baked in) rendered by Filament into a transparent
 * [TextureView], so the Compose backdrop shows through. Everything runs on the main thread, as Filament requires.
 *
 * The camera orbits the bike. [azimuth] / [velocity] / [interacting] are driven by the gesture code; when nobody
 * is touching it, it turns slowly by itself. [zoom] narrows the field of view, so zoomed-in detail stays sharp.
 */
class BikeRenderer(
    private val context: Context,
    private val textureView: TextureView,
    private val zoom: () -> Float
) {
    /** Camera angle around the bike in degrees. */
    var azimuth = START_AZIMUTH_DEG
    /** Extra spin in degrees/s from a flick; decays back to the idle turn. */
    var velocity = 0f
    var interacting = false

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val choreographer = Choreographer.getInstance()

    private val engine: Engine
    private val renderer: Renderer
    private val scene: Scene
    private val view: View
    private val cameraEntity: Int
    private val camera: Camera
    private val uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK)
    private var swapChain: SwapChain? = null

    private val materialProvider: UbershaderProvider
    private val assetLoader: AssetLoader
    private val resourceLoader: ResourceLoader
    private var asset: FilamentAsset? = null
    private var assetShown = false
    private var indirectLight: IndirectLight? = null
    private var reflections: Texture? = null

    private var aspect = 1.5
    private var lastFrameNanos = 0L
    private var running = false
    private var destroyed = false

    init {
        Filament.init(); Gltfio.init(); Utils.init()
        engine = Engine.create()
        renderer = engine.createRenderer()
        scene = engine.createScene()
        view = engine.createView()
        cameraEntity = EntityManager.get().create()
        camera = engine.createCamera(cameraEntity)

        view.scene = scene
        view.camera = camera
        view.blendMode = View.BlendMode.TRANSLUCENT            // the Compose backdrop shows through
        // FXAA instead of 4x MSAA: the multisampled colour + depth targets cost ~45 MB of GPU memory.
        view.multiSampleAntiAliasingOptions = View.MultiSampleAntiAliasingOptions().apply { enabled = false }
        view.antiAliasing = View.AntiAliasing.FXAA
        // Only the three lamp lenses are transmissive; the extra refraction pass for them cost ~25 MB with no visible gain.
        view.setScreenSpaceRefractionEnabled(false)
        renderer.clearOptions = Renderer.ClearOptions().apply { clear = true; clearColor = floatArrayOf(0f, 0f, 0f, 0f) }

        uiHelper.isOpaque = false
        uiHelper.renderCallback = object : UiHelper.RendererCallback {
            override fun onNativeWindowChanged(surface: Surface) {
                swapChain?.let { engine.destroySwapChain(it) }
                swapChain = engine.createSwapChain(surface, uiHelper.swapChainFlags)
            }

            override fun onDetachedFromSurface() {
                swapChain?.let { engine.destroySwapChain(it); engine.flushAndWait() }
                swapChain = null
            }

            override fun onResized(width: Int, height: Int) {
                view.viewport = Viewport(0, 0, width, height)
                aspect = width.toDouble() / height.coerceAtLeast(1)
            }
        }
        uiHelper.attachTo(textureView)

        materialProvider = UbershaderProvider(engine)
        assetLoader = AssetLoader(engine, materialProvider, EntityManager.get())
        resourceLoader = ResourceLoader(engine)

        scope.launch { loadEnvironment() }
        scope.launch { loadBike() }
    }

    private var wantRun = false
    private var hidden = false

    fun resume() { wantRun = true; sync() }
    fun pause() { wantRun = false; sync() }

    /** True while the view is scrolled out of sight: no point spending GPU on it. */
    fun setHidden(value: Boolean) { hidden = value; sync() }

    private fun sync() {
        val shouldRun = wantRun && !hidden && !destroyed
        if (shouldRun && !running) {
            running = true
            lastFrameNanos = 0L
            choreographer.postFrameCallback(frameCallback)
        } else if (!shouldRun && running) {
            running = false
            choreographer.removeFrameCallback(frameCallback)
        }
    }

    private val frameCallback = object : Choreographer.FrameCallback {
        override fun doFrame(frameTimeNanos: Long) {
            if (!running || destroyed) return
            choreographer.postFrameCallback(this)
            // The slow idle turn only needs 30 fps; a finger or a coasting flick gets every frame.
            val busy = interacting || abs(velocity) > 1f
            if (!busy && lastFrameNanos != 0L && frameTimeNanos - lastFrameNanos < IDLE_FRAME_NANOS) return
            val dt = if (lastFrameNanos == 0L) 0f else ((frameTimeNanos - lastFrameNanos) / 1e9f).coerceAtMost(0.05f)
            lastFrameNanos = frameTimeNanos

            if (!interacting) {
                // Idle turn plus whatever is left of a flick, easing back to the idle turn.
                azimuth += (IDLE_DEG_PER_SECOND + velocity) * dt
                velocity *= exp(-FLICK_DECAY * dt)
                if (azimuth > 360f) azimuth -= 360f else if (azimuth < 0f) azimuth += 360f
            }
            updateCamera()
            updateModelLoading()

            val chain = swapChain
            if (uiHelper.isReadyToRender && chain != null && renderer.beginFrame(chain, frameTimeNanos)) {
                renderer.render(view)
                renderer.endFrame()
            }
        }
    }

    private fun updateCamera() {
        val a = Math.toRadians(azimuth.toDouble())
        val e = Math.toRadians(ELEVATION_DEG)
        val z = zoom().toDouble().coerceAtLeast(1.0)
        camera.lookAt(
            TARGET_X + DISTANCE * cos(e) * cos(a), TARGET_Y + DISTANCE * sin(e), TARGET_Z + DISTANCE * cos(e) * sin(a),
            TARGET_X, TARGET_Y, TARGET_Z, 0.0, 1.0, 0.0
        )
        // Zooming narrows the field of view about the target: the same sharp geometry, just bigger.
        // The base field of view always shows VISIBLE_WIDTH_M of the scene across the view, whatever its shape.
        val baseTan = (VISIBLE_WIDTH_M / 2) / (aspect * DISTANCE)
        val fov = Math.toDegrees(2 * atan(baseTan / z))
        camera.setProjection(fov, aspect, 0.1, 30.0, Camera.Fov.VERTICAL)
    }

    private fun updateModelLoading() {
        val a = asset ?: return
        if (assetShown) return
        resourceLoader.asyncUpdateLoad()
        if (resourceLoader.asyncGetLoadProgress() >= 1f) {
            a.releaseSourceData()
            scene.addEntities(a.entities)
            assetShown = true
        }
    }

    private suspend fun loadEnvironment() {
        val bytes = withContext(Dispatchers.IO) { readAsset("bike/studio.hdr") }
        if (destroyed) return
        val equirect = HDRLoader.createTexture(engine, bytes, HDRLoader.Options()) ?: return
        val prefilter = IBLPrefilterContext(engine)
        val toCube = IBLPrefilterContext.EquirectangularToCubemap(prefilter)
        val specular = IBLPrefilterContext.SpecularFilter(prefilter)
        val cube = toCube.run(equirect)
        engine.destroyTexture(equirect)
        val refl = specular.run(cube)
        engine.destroyTexture(cube)
        toCube.destroy(); specular.destroy(); prefilter.destroy()
        reflections = refl
        indirectLight = IndirectLight.Builder().reflections(refl).intensity(IBL_INTENSITY).build(engine).also { scene.indirectLight = it }
    }

    private suspend fun loadBike() {
        val bytes = withContext(Dispatchers.IO) { readAsset("bike/bike.glb") }
        if (destroyed) return
        val a = assetLoader.createAsset(bytes) ?: return
        asset = a
        resourceLoader.asyncBeginLoad(a)
    }

    /** Reads an asset into a direct buffer without holding a second full copy on the Java heap. */
    private fun readAsset(path: String): ByteBuffer {
        val chunks = ArrayList<ByteArray>()
        var total = 0
        context.assets.open(path).use { input ->
            while (true) {
                val chunk = ByteArray(CHUNK)
                var filled = 0
                while (filled < CHUNK) {
                    val n = input.read(chunk, filled, CHUNK - filled)
                    if (n < 0) break
                    filled += n
                }
                if (filled == 0) break
                chunks += if (filled == CHUNK) chunk else chunk.copyOf(filled)
                total += filled
                if (filled < CHUNK) break
            }
        }
        val out = ByteBuffer.allocateDirect(total)
        chunks.forEach { out.put(it) }
        chunks.clear()
        out.flip()
        return out
    }

    fun destroy() {
        if (destroyed) return
        pause()
        destroyed = true
        scope.cancel()
        uiHelper.detach()
        asset?.let {
            if (assetShown) scene.removeEntities(it.entities)
            assetLoader.destroyAsset(it)
        }
        resourceLoader.destroy()
        materialProvider.destroyMaterials()
        materialProvider.destroy()
        assetLoader.destroy()
        indirectLight?.let { scene.indirectLight = null; engine.destroyIndirectLight(it) }
        reflections?.let { engine.destroyTexture(it) }
        engine.destroyView(view)
        engine.destroyRenderer(renderer)
        engine.destroyScene(scene)
        engine.destroyCameraComponent(cameraEntity)
        EntityManager.get().destroy(cameraEntity)
        engine.destroy()
    }

    companion object {
        /** Same framing the preview frames used: front-left three-quarter view, 13 degrees above, 3.7 m away. */
        val START_AZIMUTH_DEG = Math.toDegrees(Math.atan2(1.9, -2.1)).toFloat()
        const val ELEVATION_DEG = 13.0
        const val DISTANCE = 3.7
        const val TARGET_X = 0.0
        const val TARGET_Y = 0.52
        const val TARGET_Z = 0.0
        /** Scene width shown across the view at the bike's distance (the bike is about 2 m long). */
        const val VISIBLE_WIDTH_M = 2.3
        const val IDLE_DEG_PER_SECOND = 12f      // a full turn in 30 seconds
        private const val IDLE_FRAME_NANOS = 28_000_000L   // just under 33 ms: 30 fps on 60 and 120 Hz screens
        const val FLICK_DECAY = 2.2f
        const val IBL_INTENSITY = 30_000f
        private const val CHUNK = 4 * 1024 * 1024
    }
}
