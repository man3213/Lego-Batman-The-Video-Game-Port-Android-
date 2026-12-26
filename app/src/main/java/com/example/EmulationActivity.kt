package com.example

import android.hardware.display.DisplayManager
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.view.Display
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Restore
import androidx.compose.material.icons.rounded.Save
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import com.example.data.DeviceProfileDetector
import com.example.data.LauncherRepository
import com.example.data.LegoBatmanCheck
import com.example.data.LegoBatmanValidator
import com.example.nativebridge.LibretroNative
import com.example.ui.StatusPill
import com.example.ui.VirtualPadOverlay
import com.example.ui.theme.GothamGold
import com.example.ui.theme.GothamGoldBorder
import com.example.ui.theme.GothamGoldContainer
import com.example.ui.theme.GothamMidnight
import com.example.ui.theme.GothamNavy
import com.example.ui.theme.GothamSurfaceElevated
import com.example.ui.theme.GothamTextMuted
import com.example.ui.theme.GothamTextPrimary
import com.example.ui.theme.GothamTextSecondary
import com.example.ui.theme.LegoBatmanPspTheme
import com.example.ui.theme.StatusInfo
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import java.io.File
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.roundToInt

class EmulationActivity : ComponentActivity() {

    companion object {
        const val EXTRA_GAME_PATH = "game_path"
        const val EXTRA_GAME_NAME = "game_name"
        const val EXTRA_GAME_TITLE = "game_title"
        const val EXTRA_RESOLUTION = "resolution"
        const val EXTRA_FRAMESKIP = "frameskip"
        const val EXTRA_TARGET_FPS = "target_fps"
        const val EXTRA_ASPECT_MODE = "aspect_mode"
        const val EXTRA_RENDERING_MODE = "rendering_mode"
        const val EXTRA_LINEAR_FILTER = "linear_filter"
        const val EXTRA_HW_TRANSFORM = "hw_transform"
        const val EXTRA_VERTEX_CACHE = "vertex_cache"
        const val EXTRA_FAST_MEMORY = "fast_memory"
        const val EXTRA_DISABLE_SLOW_EFFECTS = "disable_slow_effects"
        const val EXTRA_LAZY_TEX_CACHE = "lazy_tex_cache"
        const val EXTRA_SW_SKINNING = "sw_skinning"
        const val EXTRA_CACHE_ISO = "cache_iso"
        const val EXTRA_DEVICE_TIER = "device_tier"
        const val EXTRA_SHOW_FPS = "show_fps"
        const val EXTRA_VIRTUAL_PAD = "virtual_pad"
        const val EXTRA_PAD_OPACITY = "pad_opacity"
        const val EXTRA_PAD_SCALE = "pad_scale"
        const val EXTRA_HAPTIC = "haptic_feedback"
        const val EXTRA_PREVIEW_MODE = "preview_mode"
    }

    private var glView: GLSurfaceView? = null
    private var activeSurfaceHolder: SurfaceHolder? = null
    private var engineRunning = false
    private var activeTargetFps = 0
    private var activeDisplayHz = 60f
    private var onMenuToggleRequested: (() -> Unit)? = null
    private var onInputPreviewUpdate: ((String) -> Unit)? = null

    private var fpsLastRenderedCount = 0
    private var fpsLastTimeNs = 0L
    private var displayManager: DisplayManager? = null
    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {}
        override fun onDisplayRemoved(displayId: Int) {}
        override fun onDisplayChanged(displayId: Int) {
            if (displayId != Display.DEFAULT_DISPLAY) return
            val realHz = displayManager?.getDisplay(Display.DEFAULT_DISPLAY)?.mode?.refreshRate ?: return
            if (abs(realHz - activeDisplayHz) > 1.0f) {
                activeDisplayHz = realHz
                if (engineRunning) {
                    LibretroNative.setTargetFps(activeTargetFps, realHz)
                }
            }
        }
    }

    @OptIn(ExperimentalLayoutApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        hideSystemBars()

        val previewMode = intent.getBooleanExtra(EXTRA_PREVIEW_MODE, false)
        val gamePath = intent.getStringExtra(EXTRA_GAME_PATH) ?: ""
        val gameName = intent.getStringExtra(EXTRA_GAME_NAME) ?: "game.iso"
        val gameTitle = intent.getStringExtra(EXTRA_GAME_TITLE) ?: "PSP Game"
        val resolution = intent.getStringExtra(EXTRA_RESOLUTION) ?: "480x272"
        val frameskip = intent.getStringExtra(EXTRA_FRAMESKIP) ?: "auto"
        val initialTargetFps = intent.getIntExtra(EXTRA_TARGET_FPS, 0).let {
            if (it in setOf(0, 30, 45, 60)) it else 0
        }
        activeTargetFps = initialTargetFps
        displayManager = getSystemService(DisplayManager::class.java)
        displayManager?.registerDisplayListener(displayListener, null)
        activeDisplayHz = lockDisplayToTargetHz(initialTargetFps)
        val aspectMode = intent.getIntExtra(EXTRA_ASPECT_MODE, 0)
        val renderingMode = intent.getStringExtra(EXTRA_RENDERING_MODE) ?: "Buffered rendering"
        val linearFilter = intent.getBooleanExtra(EXTRA_LINEAR_FILTER, true)
        val hwTransform = intent.getBooleanExtra(EXTRA_HW_TRANSFORM, true)
        val vertexCache = intent.getBooleanExtra(EXTRA_VERTEX_CACHE, true)
        val fastMemory = intent.getBooleanExtra(EXTRA_FAST_MEMORY, true)
        val disableSlowEffects = intent.getBooleanExtra(EXTRA_DISABLE_SLOW_EFFECTS, true)
        val lazyTexCache = intent.getBooleanExtra(EXTRA_LAZY_TEX_CACHE, true)
        val swSkinning = intent.getBooleanExtra(EXTRA_SW_SKINNING, true)
        val cacheIsoInRam = intent.getBooleanExtra(EXTRA_CACHE_ISO, false)
        val initialShowFps = intent.getBooleanExtra(EXTRA_SHOW_FPS, true)
        val initialVirtualPad = intent.getBooleanExtra(EXTRA_VIRTUAL_PAD, true)
        val padOpacity = intent.getFloatExtra(EXTRA_PAD_OPACITY, 0.72f)
        val padScale = intent.getFloatExtra(EXTRA_PAD_SCALE, 1.0f)
        val hapticEnabled = intent.getBooleanExtra(EXTRA_HAPTIC, true)

        val repo = LauncherRepository(applicationContext)
        val deviceProfile = DeviceProfileDetector.detect(applicationContext)
        val deviceTier = intent.getStringExtra(EXTRA_DEVICE_TIER) ?: deviceProfile.tier.name
        val coreFile = File(applicationInfo.nativeLibraryDir, "libppsspp_libretro.so")
        val saveStateFile = repo.getSaveStateFile(gameName)

        if (!previewMode && gamePath.isNotBlank() && File(gamePath).exists()) {
            val check = LegoBatmanValidator.validateFile(File(gamePath), gameName)
            if (check !is LegoBatmanCheck.Valid) {
                val msg = (check as? LegoBatmanCheck.Rejected)?.reason
                    ?: "Diblokir: Port ini khusus LEGO Batman: The Videogame (ULUS-10380 / ULES-01151)."
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                finish()
                return
            }
        }

        val canRunNative = !previewMode &&
            LibretroNative.isBridgeAvailable &&
            coreFile.exists() &&
            gamePath.isNotBlank() &&
            File(gamePath).exists()

        if (canRunNative) {
            try {
                engineRunning = true
                // Size FBO tightly to selected internal resolution to prevent Mali TBDR bandwidth stalls
                val (resW, resH) = parseResolution(resolution)
                val fboW = resW.coerceAtMost(deviceProfile.recommendedFboWidth)
                val fboH = resH.coerceAtMost(deviceProfile.recommendedFboHeight)
                LibretroNative.setMaxFboSize(fboW, fboH)
                LibretroNative.configure(
                    corePath = coreFile.absolutePath,
                    gamePath = gamePath,
                    systemDir = repo.getSystemDir().absolutePath,
                    saveDir = repo.getSavesDir().absolutePath,
                    aspectMode = aspectMode,
                    linearFilter = linearFilter
                )
                val isAutoFs = frameskip == "auto"
                val parsedBaseFs = if (isAutoFs) 2 else (frameskip.toIntOrNull() ?: 2).coerceIn(0, 4)
                val gameSizeBytes = File(gamePath).length()
                val safeCacheIso = cacheIsoInRam &&
                    deviceProfile.totalRamGb >= 5.0f &&
                    gameSizeBytes in 1L..(1400L * 1024L * 1024L)

                LibretroNative.setBaseFrameskip(parsedBaseFs, isAutoFs || frameskip != "0")
                LibretroNative.setTargetFps(initialTargetFps, activeDisplayHz)
                LibretroNative.setCoreVar("ppsspp_cpu_core", "jit")
                LibretroNative.setCoreVar("ppsspp_locked_cpu_speed", "off")
                LibretroNative.setCoreVar("ppsspp_software_rendering", "disabled")
                LibretroNative.setCoreVar("ppsspp_hardware_tessellation", "disabled")
                LibretroNative.setCoreVar("ppsspp_texture_deposterize", "disabled")
                LibretroNative.setCoreVar("ppsspp_force_lag_sync", "disabled")
                LibretroNative.setCoreVar("ppsspp_disable_range_culling", "disabled")
                LibretroNative.setCoreVar("ppsspp_audio_latency", "medium")
                LibretroNative.setCoreVar(
                    "ppsspp_rendering_mode",
                    if (renderingMode.contains("skip", ignoreCase = true)) "nonbuffered" else "buffered"
                )
                LibretroNative.setCoreVar("ppsspp_internal_resolution", resolution)
                LibretroNative.setCoreVar("ppsspp_frameskiptype", "number of frames")
                LibretroNative.setCoreVar("ppsspp_frameskip", if (initialTargetFps == 30) "1" else parsedBaseFs.toString())
                LibretroNative.setCoreVar("ppsspp_auto_frameskip", if (initialTargetFps == 30) "disabled" else if (isAutoFs || frameskip != "0") "enabled" else "disabled")
                LibretroNative.setCoreVar("ppsspp_io_timing_method", "fast")
                LibretroNative.setCoreVar("ppsspp_separate_io_thread", "enabled")
                LibretroNative.setCoreVar("ppsspp_cache_iso", if (safeCacheIso) "enabled" else "disabled")
                LibretroNative.setCoreVar("ppsspp_lazy_texture_caching", if (lazyTexCache) "enabled" else "disabled")
                // Disabling retain_changed_textures avoids heavy Mali memory churn & micro-stutters
                LibretroNative.setCoreVar("ppsspp_retain_changed_textures", "disabled")
                // Skipping GPU readbacks prevents synchronous glReadPixels stalls on mobile TBDR GPUs
                LibretroNative.setCoreVar("ppsspp_skip_gpu_readbacks", "skip")
                LibretroNative.setCoreVar("ppsspp_disable_slow_framebuffer_effects", if (disableSlowEffects) "enabled" else "disabled")
                LibretroNative.setCoreVar(
                    "ppsspp_lower_resolution_for_effects",
                    when {
                        disableSlowEffects -> "aggressive"
                        deviceTier == "BALANCED" -> "balanced"
                        else -> "off"
                    }
                )
                LibretroNative.setCoreVar("ppsspp_block_transfer_gpu", "enabled")
                LibretroNative.setCoreVar("ppsspp_unsafe_func_replacements", "enabled")
                LibretroNative.setCoreVar("ppsspp_software_skinning", if (swSkinning) "enabled" else "disabled")
                LibretroNative.setCoreVar("ppsspp_gpu_hardware_transform", if (hwTransform) "enabled" else "disabled")
                LibretroNative.setCoreVar("ppsspp_vertex_cache", if (vertexCache) "enabled" else "disabled")
                LibretroNative.setCoreVar("ppsspp_fast_memory", if (fastMemory) "enabled" else "disabled")
                LibretroNative.setCoreVar("ppsspp_ignore_bad_memory_access", "enabled")
                LibretroNative.setCoreVar("ppsspp_spline_quality", if (deviceTier == "HIGH") "medium" else "low")
                LibretroNative.setCoreVar("ppsspp_texture_filtering", if (linearFilter) "auto" else "nearest")
                LibretroNative.setCoreVar("ppsspp_texture_scaling_level", "off")
                LibretroNative.setCoreVar("ppsspp_texture_anisotropic_filtering", if (deviceTier == "HIGH") "4x" else "off")
                LibretroNative.setCoreVar("ppsspp_button_preference", "cross")
            } catch (t: Throwable) {
                engineRunning = false
                Toast.makeText(
                    this,
                    "Gagal menyiapkan engine native: ${t.localizedMessage ?: "error"}",
                    Toast.LENGTH_LONG
                ).show()
            }
        }

        setContent {
            LegoBatmanPspTheme {
                var showPad by remember { mutableStateOf(initialVirtualPad) }
                var showFps by remember { mutableStateOf(initialShowFps) }
                var targetFpsState by remember { mutableIntStateOf(initialTargetFps) }
                var showMenu by remember { mutableStateOf(false) }
                var currentFps by remember { mutableIntStateOf(0) }
                var lastInputLabel by remember { mutableStateOf("Sentuh tombol atau analog untuk menguji") }

                onMenuToggleRequested = { showMenu = !showMenu }
                onInputPreviewUpdate = { label -> lastInputLabel = label }

                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black)
                ) {
                    if (canRunNative && engineRunning) {
                        AndroidView(
                            modifier = Modifier.fillMaxSize(),
                            factory = { ctx ->
                                GLSurfaceView(ctx).apply {
                                    setEGLContextClientVersion(deviceProfile.glesMajor)
                                    preserveEGLContextOnPause = true
                                    // Hardware DPU upscales 720p backbuffer for free — slashes Mali bandwidth by ~60%
                                    val useScaledSurface = resolution == "480x272" || deviceTier != "HIGH"
                                    if (useScaledSurface) {
                                        val dm = ctx.resources.displayMetrics
                                        val longSide = maxOf(dm.widthPixels, dm.heightPixels).coerceAtLeast(1)
                                        val shortSide = minOf(dm.widthPixels, dm.heightPixels).coerceAtLeast(1)
                                        if (shortSide > 720) {
                                            val targetH = 720
                                            val targetW = ((longSide.toFloat() / shortSide.toFloat()) * targetH)
                                                .roundToInt()
                                                .let { if (it % 2 != 0) it + 1 else it }
                                                .coerceIn(960, 1920)
                                            holder.setFixedSize(targetW, targetH)
                                        }
                                    }
                                    holder.addCallback(object : SurfaceHolder.Callback {
                                        override fun surfaceCreated(h: SurfaceHolder) {
                                            activeSurfaceHolder = h
                                            applySurfaceFrameRate(h, activeTargetFps)
                                        }

                                        override fun surfaceChanged(h: SurfaceHolder, format: Int, width: Int, height: Int) {
                                            activeSurfaceHolder = h
                                        }

                                        override fun surfaceDestroyed(h: SurfaceHolder) {
                                            if (activeSurfaceHolder === h) activeSurfaceHolder = null
                                        }
                                    })
                                    setRenderer(object : GLSurfaceView.Renderer {
                                        override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
                                            // Keep PPSSPP JIT & GL thread on big performance cores (Cortex-A76)
                                            try {
                                                Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_DISPLAY)
                                            } catch (_: Throwable) {}
                                            val ok = LibretroNative.onSurfaceCreated()
                                            if (!ok) {
                                                val err = LibretroNative.getLastError()
                                                runOnUiThread {
                                                    Toast.makeText(
                                                        ctx,
                                                        if (err.isNotBlank()) err else "Gagal memuat game PSP!",
                                                        Toast.LENGTH_LONG
                                                    ).show()
                                                    finish()
                                                }
                                            }
                                        }

                                        override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
                                            LibretroNative.onSurfaceChanged(w, h)
                                        }

                                        override fun onDrawFrame(gl: GL10?) {
                                            LibretroNative.onDrawFrame()
                                            val now = System.nanoTime()
                                            val totalRendered = LibretroNative.getRenderedFrameCount()
                                            if (fpsLastTimeNs == 0L) {
                                                fpsLastTimeNs = now
                                                fpsLastRenderedCount = totalRendered
                                                return
                                            }
                                            val elapsed = now - fpsLastTimeNs
                                            if (elapsed >= 1_000_000_000L) {
                                                val deltaFrames = (totalRendered - fpsLastRenderedCount).coerceAtLeast(0)
                                                val measured = (deltaFrames * 1_000_000_000L / elapsed).toInt()
                                                fpsLastRenderedCount = totalRendered
                                                fpsLastTimeNs = now
                                                runOnUiThread { currentFps = measured }
                                            }
                                        }
                                    })
                                    renderMode = GLSurfaceView.RENDERMODE_CONTINUOUSLY
                                    glView = this
                                }
                            }
                        )
                    } else {
                        // Safe Diagnostic / Interactive Controller Preview Mode
                        Image(
                            painter = painterResource(R.drawable.img_bg_launcher),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .fillMaxSize()
                                .alpha(0.32f)
                        )
                        Column(
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(horizontal = 48.dp)
                                .background(GothamMidnight.copy(alpha = 0.85f), RoundedCornerShape(20.dp))
                                .padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            StatusPill(
                                label = if (previewMode) "PREVIEW KONTROL" else "CORE BELUM DIRAKIT",
                                color = if (previewMode) StatusInfo else StatusWarning
                            )
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = gameTitle,
                                style = MaterialTheme.typography.titleLarge,
                                color = GothamGold,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = stringResource(R.string.engine_missing_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = GothamTextSecondary,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(10.dp))
                            Text(
                                text = lastInputLabel,
                                style = MaterialTheme.typography.labelSmall,
                                color = StatusSuccess,
                                textAlign = TextAlign.Center
                            )
                            Spacer(Modifier.height(12.dp))
                            OutlinedButton(
                                onClick = { finish() },
                                border = BorderStroke(1.dp, GothamGoldBorder),
                                shape = RoundedCornerShape(10.dp),
                                modifier = Modifier.testTag("back_to_launcher_button")
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = null, tint = GothamGold)
                                Spacer(Modifier.width(6.dp))
                                Text(stringResource(R.string.action_exit_launcher), color = GothamGold)
                            }
                        }
                    }

                    if (showPad) {
                        VirtualPadOverlay(
                            opacity = padOpacity,
                            scale = padScale,
                            hapticEnabled = hapticEnabled,
                            onButton = { id, pressed ->
                                if (engineRunning) {
                                    LibretroNative.setButton(id, pressed)
                                } else {
                                    onInputPreviewUpdate?.invoke("Tombol ID $id: ${if (pressed) "DITEKAN" else "DILEPAS"}")
                                }
                            },
                            onAnalog = { x, y ->
                                if (engineRunning) {
                                    LibretroNative.setAnalog(x, y)
                                } else if (x != 0 || y != 0) {
                                    onInputPreviewUpdate?.invoke("Analog: X=$x, Y=$y")
                                }
                            }
                        )
                    }

                    // Top bar overlay: FPS & Menu button
                    Row(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .windowInsetsPadding(WindowInsets.safeDrawing)
                            .padding(top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (showFps && engineRunning) {
                            val fpsHealthy = when (targetFpsState) {
                                30 -> currentFps >= 26
                                45 -> currentFps >= 39
                                else -> currentFps >= 50
                            }
                            val fpsLabel = when (targetFpsState) {
                                30 -> "$currentFps/30 FPS"
                                45 -> "$currentFps/45 FPS"
                                else -> "$currentFps FPS"
                            }
                            Surface(
                                shape = RoundedCornerShape(50),
                                color = GothamMidnight.copy(alpha = 0.72f),
                                border = BorderStroke(1.dp, GothamGoldBorder)
                            ) {
                                Text(
                                    text = fpsLabel,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (fpsHealthy) StatusSuccess else GothamGold,
                                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                )
                            }
                        }
                        IconButton(
                            onClick = {
                                if (engineRunning) LibretroNative.setPaused(true)
                                showMenu = true
                            },
                            modifier = Modifier
                                .background(GothamMidnight.copy(alpha = 0.72f), RoundedCornerShape(50))
                                .testTag("emulation_menu_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Menu,
                                contentDescription = stringResource(R.string.cd_menu),
                                tint = GothamGold
                            )
                        }
                    }

                    if (showMenu) {
                        AlertDialog(
                            onDismissRequest = {
                                showMenu = false
                                if (engineRunning) LibretroNative.setPaused(false)
                            },
                            containerColor = GothamSurfaceElevated,
                            title = {
                                Text(
                                    text = gameTitle,
                                    color = GothamGold,
                                    fontWeight = FontWeight.Bold
                                )
                            },
                            text = {
                                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(checked = showPad, onCheckedChange = { showPad = it })
                                        Text("Tampilkan Tombol Sentuh", color = GothamTextPrimary)
                                    }
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(checked = showFps, onCheckedChange = { showFps = it })
                                        Text("Tampilkan FPS Overlay", color = GothamTextPrimary)
                                    }
                                    Text(
                                        text = "Target FPS:",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = GothamGold,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        val fpsChipColors = FilterChipDefaults.filterChipColors(
                                            selectedContainerColor = GothamGoldContainer,
                                            selectedLabelColor = GothamGold,
                                            containerColor = GothamMidnight,
                                            labelColor = GothamTextSecondary
                                        )
                                        listOf(0 to "Auto", 30 to "30", 45 to "45", 60 to "60").forEach { (fps, label) ->
                                            FilterChip(
                                                selected = targetFpsState == fps,
                                                onClick = {
                                                    targetFpsState = fps
                                                    activeTargetFps = fps
                                                    activeDisplayHz = lockDisplayToTargetHz(fps)
                                                    activeSurfaceHolder?.let { applySurfaceFrameRate(it, fps) }
                                                    if (engineRunning) {
                                                        LibretroNative.setTargetFps(fps, activeDisplayHz)
                                                    }
                                                    lifecycleScope.launch {
                                                        repo.saveTargetFps(fps)
                                                    }
                                                },
                                                label = { Text(label) },
                                                colors = fpsChipColors,
                                                modifier = Modifier.testTag("ingame_fps_$fps")
                                            )
                                        }
                                    }
                                    if (engineRunning) {
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            OutlinedButton(
                                                onClick = {
                                                    val ok = LibretroNative.saveState(saveStateFile.absolutePath)
                                                    Toast.makeText(
                                                        this@EmulationActivity,
                                                        if (ok) "State tersimpan!" else "Gagal menyimpan state",
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                },
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Icon(Icons.Rounded.Save, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text(stringResource(R.string.action_save_state))
                                            }
                                            OutlinedButton(
                                                onClick = {
                                                    val ok = LibretroNative.loadState(saveStateFile.absolutePath)
                                                    Toast.makeText(
                                                        this@EmulationActivity,
                                                        if (ok) "State dimuat!" else "Belum ada save state",
                                                        Toast.LENGTH_SHORT
                                                    ).show()
                                                },
                                                modifier = Modifier.weight(1f)
                                            ) {
                                                Icon(Icons.Rounded.Restore, contentDescription = null, modifier = Modifier.size(16.dp))
                                                Spacer(Modifier.width(4.dp))
                                                Text(stringResource(R.string.action_load_state))
                                            }
                                        }
                                        OutlinedButton(
                                            onClick = {
                                                LibretroNative.resetGame()
                                                showMenu = false
                                                LibretroNative.setPaused(false)
                                            },
                                            modifier = Modifier.fillMaxWidth()
                                        ) {
                                            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text(stringResource(R.string.action_reset_game))
                                        }
                                    } else {
                                        Text(
                                            text = "Catatan: Save State, Load State, dan Reset aktif otomatis setelah APK dibangun via GitHub Actions.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = GothamTextMuted
                                        )
                                    }
                                }
                            },
                            confirmButton = {
                                Button(
                                    onClick = {
                                        showMenu = false
                                        if (engineRunning) LibretroNative.setPaused(false)
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = GothamGold, contentColor = GothamNavy)
                                ) {
                                    Text(stringResource(R.string.action_resume))
                                }
                            },
                            dismissButton = {
                                OutlinedButton(onClick = { finish() }) {
                                    Text(stringResource(R.string.action_exit_launcher), color = GothamTextSecondary)
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.hide(WindowInsetsCompat.Type.systemBars())
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_BUTTON_MODE) {
            onMenuToggleRequested?.invoke()
            return true
        }
        val retroId = mapKeyToRetroId(keyCode)
        if (retroId >= 0) {
            if (engineRunning) LibretroNative.setButton(retroId, true)
            else onInputPreviewUpdate?.invoke("Gamepad tombol ID $retroId: DITEKAN")
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean {
        val retroId = mapKeyToRetroId(keyCode)
        if (retroId >= 0) {
            if (engineRunning) LibretroNative.setButton(retroId, false)
            else onInputPreviewUpdate?.invoke("Gamepad tombol ID $retroId: DILEPAS")
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onGenericMotionEvent(event: MotionEvent): Boolean {
        if ((event.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK &&
            event.action == MotionEvent.ACTION_MOVE
        ) {
            val lx = deadzone(event.getAxisValue(MotionEvent.AXIS_X))
            val ly = deadzone(event.getAxisValue(MotionEvent.AXIS_Y))
            val ax = (lx * 32767f).roundToInt()
            val ay = (ly * 32767f).roundToInt()

            val hatX = event.getAxisValue(MotionEvent.AXIS_HAT_X)
            val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)

            if (engineRunning) {
                LibretroNative.setAnalog(ax, ay)
                LibretroNative.setButton(LibretroNative.BTN_LEFT, hatX < -0.5f)
                LibretroNative.setButton(LibretroNative.BTN_RIGHT, hatX > 0.5f)
                LibretroNative.setButton(LibretroNative.BTN_UP, hatY < -0.5f)
                LibretroNative.setButton(LibretroNative.BTN_DOWN, hatY > 0.5f)
            } else {
                onInputPreviewUpdate?.invoke("Gamepad Analog: X=%.2f Y=%.2f".format(lx, ly))
            }
            return true
        }
        return super.onGenericMotionEvent(event)
    }

    private fun parseResolution(resolution: String): Pair<Int, Int> {
        val parts = resolution.lowercase().split('x')
        val w = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: 480
        val h = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 272
        return w.coerceIn(480, 1920) to h.coerceIn(272, 1088)
    }

    private fun deadzone(v: Float): Float = if (abs(v) < 0.08f) 0f else v.coerceIn(-1f, 1f)

    private fun mapKeyToRetroId(keyCode: Int): Int = when (keyCode) {
        KeyEvent.KEYCODE_BUTTON_A -> LibretroNative.BTN_CROSS
        KeyEvent.KEYCODE_BUTTON_X -> LibretroNative.BTN_SQUARE
        KeyEvent.KEYCODE_BUTTON_SELECT -> LibretroNative.BTN_SELECT
        KeyEvent.KEYCODE_BUTTON_START -> LibretroNative.BTN_START
        KeyEvent.KEYCODE_DPAD_UP -> LibretroNative.BTN_UP
        KeyEvent.KEYCODE_DPAD_DOWN -> LibretroNative.BTN_DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> LibretroNative.BTN_LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> LibretroNative.BTN_RIGHT
        KeyEvent.KEYCODE_BUTTON_B -> LibretroNative.BTN_CIRCLE
        KeyEvent.KEYCODE_BUTTON_Y -> LibretroNative.BTN_TRIANGLE
        KeyEvent.KEYCODE_BUTTON_L1 -> LibretroNative.BTN_L
        KeyEvent.KEYCODE_BUTTON_R1 -> LibretroNative.BTN_R
        KeyEvent.KEYCODE_BUTTON_L2 -> LibretroNative.BTN_L2
        KeyEvent.KEYCODE_BUTTON_R2 -> LibretroNative.BTN_R2
        else -> -1
    }

    override fun onPause() {
        super.onPause()
        if (engineRunning) LibretroNative.setPaused(true)
        glView?.onPause()
    }

    private fun applySurfaceFrameRate(holder: SurfaceHolder, targetFps: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                val desiredRate = when (targetFps) {
                    30 -> 30f
                    45 -> 45f
                    else -> 60f
                }
                holder.surface.setFrameRate(
                    desiredRate,
                    Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE
                )
            } catch (_: Throwable) {}
        }
    }

    private fun lockDisplayToTargetHz(targetFps: Int): Float {
        var resolvedHz = 60f
        try {
            val lp = window.attributes
            val dm = getSystemService(DisplayManager::class.java)
            val disp = dm?.getDisplay(Display.DEFAULT_DISPLAY)
            if (disp != null) {
                val curMode = disp.mode
                resolvedHz = curMode.refreshRate
                val sameResModes = disp.supportedModes
                    .filter { it.physicalWidth == curMode.physicalWidth && it.physicalHeight == curMode.physicalHeight }
                val desiredMode = if (targetFps == 45) {
                    // Prefer 90Hz for exact 2:1 45 FPS cadence, else fall back to closest 60Hz
                    sameResModes.firstOrNull { it.refreshRate in 85f..95f }
                        ?: sameResModes.minByOrNull { abs(it.refreshRate - 60f) }
                } else {
                    sameResModes.minByOrNull { abs(it.refreshRate - 60f) }
                }
                if (desiredMode != null) {
                    lp.preferredDisplayModeId = desiredMode.modeId
                    lp.preferredRefreshRate = desiredMode.refreshRate
                } else {
                    lp.preferredRefreshRate = 60f
                }
            } else {
                lp.preferredRefreshRate = 60f
            }
            window.attributes = lp
        } catch (_: Throwable) {}
        return resolvedHz
    }

    override fun onResume() {
        super.onResume()
        hideSystemBars()
        activeDisplayHz = lockDisplayToTargetHz(activeTargetFps)
        if (engineRunning) {
            LibretroNative.setTargetFps(activeTargetFps, activeDisplayHz)
        }
        glView?.onResume()
        if (engineRunning) LibretroNative.setPaused(false)
    }

    override fun onDestroy() {
        displayManager?.unregisterDisplayListener(displayListener)
        displayManager = null
        super.onDestroy()
        if (engineRunning) {
            LibretroNative.shutdown()
            engineRunning = false
        }
    }
}
