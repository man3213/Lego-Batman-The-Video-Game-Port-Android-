package com.example.data

import android.app.ActivityManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.OpenableColumns
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.nativebridge.LibretroNative
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

private val Context.dataStore by preferencesDataStore("lego_batman_psp_prefs")

data class GraphicsSettings(
    val resolution: String = "480x272", // Default 1x smooth + bisa dinaikkan ke 2x HD / 3x FHD di tab Grafik
    val frameskip: String = "auto",     // "0", "1", "2", "auto"
    val targetFps: Int = 0,             // 0=Auto (Sesuaikan), 30, 45, 60
    val aspectMode: Int = 0,            // 0=16:9 PSP, 1=4:3, 2=Full
    val renderingMode: String = "Buffered rendering",
    val linearFilter: Boolean = true,
    val hardwareTransform: Boolean = true,
    val vertexCache: Boolean = true,
    val fastMemory: Boolean = true,
    val disableSlowEffects: Boolean = true,
    val lazyTextureCaching: Boolean = true,
    val softwareSkinning: Boolean = true,
    val cacheIsoInRam: Boolean = false,
    val showFps: Boolean = true,
    val activeDriverName: String = DEFAULT_DRIVER_NAME,
    val showVirtualPad: Boolean = true,
    val padOpacity: Float = 0.72f,
    val padScale: Float = 1.0f,
    val hapticFeedback: Boolean = true
) {
    companion object {
        const val DEFAULT_DRIVER_NAME = "System GPU (Default)"
        private const val LEGACY_MALI_DEFAULT = "System Mali-G57 (Default)"

        fun isBuiltInDriverName(name: String): Boolean {
            return name == DEFAULT_DRIVER_NAME ||
                name == LEGACY_MALI_DEFAULT ||
                (name.startsWith("System ") && name.endsWith(" (Default)"))
        }
    }
}

data class ImportedGame(
    val name: String,
    val displayTitle: String,
    val extension: String,
    val path: String,
    val sizeBytes: Long,
    val lastPlayedMs: Long = 0L,
    val hasSaveState: Boolean = false,
    val isSlowStorage: Boolean = false
) {
    val sizeMb: Long get() = (sizeBytes / (1024L * 1024L)).coerceAtLeast(1L)
}

data class DriverEntry(
    val name: String,
    val isBuiltIn: Boolean,
    val sizeBytes: Long = 0L,
    val path: String? = null
)

data class EngineStatus(
    val bridgeLoaded: Boolean,
    val corePresent: Boolean,
    val assetsReady: Boolean,
    val glesVersion: String,
    val supportedAbis: String,
    val coreSizeMb: Float,
    val gpuName: String = "GPU Sistem",
    val gpuVendor: String = "",
    val isAdreno: Boolean = false,
    val bridgeError: String? = null
) {
    val isPlayable: Boolean get() = bridgeLoaded && corePresent
}

data class GamepadDeviceInfo(
    val id: Int,
    val name: String,
    val vendorId: Int,
    val productId: Int
)

data class GamepadLiveState(
    val pressedButtons: Set<String> = emptySet(),
    val analogX: Float = 0f,
    val analogY: Float = 0f,
    val hatX: Float = 0f,
    val hatY: Float = 0f
)

sealed interface ImportResult {
    data class Success(val fileName: String, val sizeBytes: Long) : ImportResult
    data class Error(val message: String) : ImportResult
}

class LauncherRepository(private val context: Context) {

    private object Keys {
        val RESOLUTION = stringPreferencesKey("resolution")
        val FRAMESKIP = stringPreferencesKey("frameskip")
        val TARGET_FPS = intPreferencesKey("target_fps")
        val ASPECT = intPreferencesKey("aspect")
        val RENDERING_MODE = stringPreferencesKey("rendering_mode")
        val FILTER = booleanPreferencesKey("linear_filter")
        val HW_TRANSFORM = booleanPreferencesKey("hw_transform")
        val VERTEX_CACHE = booleanPreferencesKey("vertex_cache")
        val FAST_MEMORY = booleanPreferencesKey("fast_memory")
        val DISABLE_SLOW_EFFECTS = booleanPreferencesKey("disable_slow_effects")
        val LAZY_TEX_CACHE = booleanPreferencesKey("lazy_tex_cache")
        val SW_SKINNING = booleanPreferencesKey("sw_skinning")
        val CACHE_ISO = booleanPreferencesKey("cache_iso")
        val SHOW_FPS = booleanPreferencesKey("show_fps")
        val DRIVER = stringPreferencesKey("driver_name")
        val VIRTUAL_PAD = booleanPreferencesKey("virtual_pad")
        val PAD_OPACITY = floatPreferencesKey("pad_opacity")
        val PAD_SCALE = floatPreferencesKey("pad_scale")
        val HAPTIC = booleanPreferencesKey("haptic_feedback")
        fun lastPlayedKey(name: String) = longPreferencesKey("last_played_${name.hashCode()}")
    }

    val settingsFlow: Flow<GraphicsSettings> = context.dataStore.data.map { prefs ->
        GraphicsSettings(
            resolution = prefs[Keys.RESOLUTION] ?: "480x272",
            frameskip = prefs[Keys.FRAMESKIP] ?: "auto",
            targetFps = prefs[Keys.TARGET_FPS] ?: 0,
            aspectMode = prefs[Keys.ASPECT] ?: 0,
            renderingMode = prefs[Keys.RENDERING_MODE] ?: "Buffered rendering",
            linearFilter = prefs[Keys.FILTER] ?: true,
            hardwareTransform = prefs[Keys.HW_TRANSFORM] ?: true,
            vertexCache = prefs[Keys.VERTEX_CACHE] ?: true,
            fastMemory = prefs[Keys.FAST_MEMORY] ?: true,
            disableSlowEffects = prefs[Keys.DISABLE_SLOW_EFFECTS] ?: true,
            lazyTextureCaching = prefs[Keys.LAZY_TEX_CACHE] ?: true,
            softwareSkinning = prefs[Keys.SW_SKINNING] ?: true,
            cacheIsoInRam = prefs[Keys.CACHE_ISO] ?: false,
            showFps = prefs[Keys.SHOW_FPS] ?: true,
            activeDriverName = prefs[Keys.DRIVER] ?: GraphicsSettings.DEFAULT_DRIVER_NAME,
            showVirtualPad = prefs[Keys.VIRTUAL_PAD] ?: true,
            padOpacity = prefs[Keys.PAD_OPACITY] ?: 0.72f,
            padScale = prefs[Keys.PAD_SCALE] ?: 1.0f,
            hapticFeedback = prefs[Keys.HAPTIC] ?: true
        )
    }

    suspend fun saveSettings(s: GraphicsSettings) {
        context.dataStore.edit { p ->
            p[Keys.RESOLUTION] = s.resolution
            p[Keys.FRAMESKIP] = s.frameskip
            p[Keys.TARGET_FPS] = s.targetFps
            p[Keys.ASPECT] = s.aspectMode
            p[Keys.RENDERING_MODE] = s.renderingMode
            p[Keys.FILTER] = s.linearFilter
            p[Keys.HW_TRANSFORM] = s.hardwareTransform
            p[Keys.VERTEX_CACHE] = s.vertexCache
            p[Keys.FAST_MEMORY] = s.fastMemory
            p[Keys.DISABLE_SLOW_EFFECTS] = s.disableSlowEffects
            p[Keys.LAZY_TEX_CACHE] = s.lazyTextureCaching
            p[Keys.SW_SKINNING] = s.softwareSkinning
            p[Keys.CACHE_ISO] = s.cacheIsoInRam
            p[Keys.SHOW_FPS] = s.showFps
            p[Keys.DRIVER] = s.activeDriverName
            p[Keys.VIRTUAL_PAD] = s.showVirtualPad
            p[Keys.PAD_OPACITY] = s.padOpacity
            p[Keys.PAD_SCALE] = s.padScale
            p[Keys.HAPTIC] = s.hapticFeedback
        }
    }

    suspend fun saveTargetFps(targetFps: Int) {
        val safe = if (targetFps in setOf(0, 30, 45, 60)) targetFps else 0
        context.dataStore.edit { p ->
            p[Keys.TARGET_FPS] = safe
        }
    }

    suspend fun markGamePlayed(fileName: String) {
        context.dataStore.edit { p ->
            p[Keys.lastPlayedKey(fileName)] = System.currentTimeMillis()
        }
    }

    // Internal filesDir bypasses Android 11+ MediaProvider FUSE overhead for 3x-10x faster ISO reads!
    fun getGamesDir(): File = File(context.filesDir, "games").apply { mkdirs() }
    private fun getLegacyExternalGamesDir(): File? = context.getExternalFilesDir(null)?.let { File(it, "games") }
    fun getDriversDir(): File = File(context.filesDir, "drivers").apply { mkdirs() }
    fun getSystemDir(): File = File(context.filesDir, "system").apply { mkdirs() }
    fun getSavesDir(): File = File(context.filesDir, "saves").apply { mkdirs() }
    fun getStatesDir(): File = File(context.filesDir, "states").apply { mkdirs() }

    fun getSaveStateFile(gameFileName: String): File {
        val safeBase = gameFileName.substringBeforeLast('.').replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(getStatesDir(), "$safeBase.slot0.state")
    }

    suspend fun listImportedGames(): List<ImportedGame> {
        val prefs = context.dataStore.data.first()
        val supported = setOf("iso", "cso", "pbp", "chd")
        val fastDir = getGamesDir()
        val legacyDir = getLegacyExternalGamesDir()
        val allDirs = buildList {
            add(fastDir to false)
            if (legacyDir != null && legacyDir.exists() && legacyDir.absolutePath != fastDir.absolutePath) {
                add(legacyDir to true)
            }
        }
        return allDirs.flatMap { (dir, isSlow) ->
            dir.listFiles()
                ?.filter { file ->
                    file.isFile &&
                        file.extension.lowercase() in supported &&
                        LegoBatmanValidator.isLegoBatmanFile(file, file.name)
                }
                ?.map { file ->
                    val rawBase = file.nameWithoutExtension
                        .replace('_', ' ')
                        .replace('.', ' ')
                        .trim()
                    val display = if (rawBase.isNotEmpty()) rawBase else file.name
                    val lastPlayed = prefs[Keys.lastPlayedKey(file.name)] ?: 0L
                    val hasState = getSaveStateFile(file.name).let { it.exists() && it.length() > 0L }
                    ImportedGame(
                        name = file.name,
                        displayTitle = display,
                        extension = file.extension.uppercase(),
                        path = file.absolutePath,
                        sizeBytes = file.length(),
                        lastPlayedMs = lastPlayed,
                        hasSaveState = hasState,
                        isSlowStorage = isSlow
                    )
                }
                ?: emptyList()
        }.sortedWith(compareByDescending<ImportedGame> { it.lastPlayedMs }.thenBy { it.displayTitle.lowercase() })
    }

    fun migrateGameToFastStorage(game: ImportedGame, onProgress: (Int) -> Unit): ImportResult {
        if (!game.isSlowStorage) return ImportResult.Success(game.name, game.sizeBytes)
        val src = File(game.path)
        if (!src.exists()) return ImportResult.Error("File game tidak ditemukan.")
        val check = LegoBatmanValidator.validateFile(src, game.name)
        if (check is LegoBatmanCheck.Rejected) {
            return ImportResult.Error(check.reason)
        }
        return try {
            val destDir = getGamesDir()
            val uniqueName = resolveUniqueFileName(destDir, src.name)
            val tempFile = File(destDir, "$uniqueName.part")
            val finalFile = File(destDir, uniqueName)
            val total = src.length().coerceAtLeast(1L)
            var copied = 0L
            src.inputStream().use { ins ->
                BufferedOutputStream(FileOutputStream(tempFile), 1024 * 1024).use { outs ->
                    val buf = ByteArray(1024 * 1024)
                    var lastReport = -1
                    while (true) {
                        val read = ins.read(buf)
                        if (read <= 0) break
                        outs.write(buf, 0, read)
                        copied += read
                        val pct = ((copied * 100L) / total).toInt().coerceIn(0, 100)
                        if (pct != lastReport) {
                            lastReport = pct
                            onProgress(pct)
                        }
                    }
                    outs.flush()
                }
            }
            if (!tempFile.renameTo(finalFile)) {
                tempFile.copyTo(finalFile, overwrite = true)
                tempFile.delete()
            }
            src.delete()
            onProgress(100)
            ImportResult.Success(finalFile.name, finalFile.length())
        } catch (e: Exception) {
            ImportResult.Error("Gagal memindahkan file: ${e.localizedMessage ?: "error"}")
        }
    }

    fun listDrivers(): List<DriverEntry> {
        val gpu = GpuInfoDetector.detect()
        val builtIn = DriverEntry(
            name = gpu.defaultDriverLabel,
            isBuiltIn = true
        )
        val custom = getDriversDir().listFiles()
            ?.filter { it.isFile && it.extension.lowercase() in setOf("zip", "adpkg") }
            ?.sortedBy { it.name.lowercase() }
            ?.map {
                DriverEntry(
                    name = it.name,
                    isBuiltIn = false,
                    sizeBytes = it.length(),
                    path = it.absolutePath
                )
            }
            ?: emptyList()
        return listOf(builtIn) + custom
    }

    fun deleteGame(game: ImportedGame): Boolean {
        val stateFile = getSaveStateFile(game.name)
        if (stateFile.exists()) stateFile.delete()
        return File(game.path).delete()
    }

    fun deleteDriver(driver: DriverEntry): Boolean {
        if (driver.isBuiltIn || driver.path == null) return false
        return File(driver.path).delete()
    }

    fun getSavesUsageBytes(): Long {
        val saves = getSavesDir().walkTopDown().filter { it.isFile }.sumOf { it.length() }
        val states = getStatesDir().walkTopDown().filter { it.isFile }.sumOf { it.length() }
        return saves + states
    }

    fun clearAllSaveStates() {
        getStatesDir().listFiles()?.forEach { if (it.isFile) it.delete() }
    }

    fun detectDeviceProfile(): DeviceHardwareProfile = DeviceProfileDetector.detect(context)

    fun inspectEngineStatus(): EngineStatus {
        val coreFile = File(context.applicationInfo.nativeLibraryDir, "libppsspp_libretro.so")
        val atlasFile = File(getSystemDir(), "PPSSPP/ppge_atlas.zim")
        val am = context.getSystemService(ActivityManager::class.java)
        val cfgGlesVer = am?.deviceConfigurationInfo?.glEsVersion ?: "3.0"
        val cfgMajor = if ((am?.deviceConfigurationInfo?.reqGlEsVersion ?: 0x00020000) >= 0x00030000) 3 else 2
        val gpu = GpuInfoDetector.detect(fallbackGlesMajor = cfgMajor, fallbackGlesVersion = cfgGlesVer)
        val abis = Build.SUPPORTED_ABIS.joinToString(", ")
        return EngineStatus(
            bridgeLoaded = LibretroNative.isBridgeAvailable,
            corePresent = coreFile.exists() && coreFile.length() > 0L,
            assetsReady = atlasFile.exists(),
            glesVersion = if (gpu.detected) gpu.shortGlesVersion else cfgGlesVer,
            supportedAbis = abis,
            coreSizeMb = if (coreFile.exists()) coreFile.length() / (1024f * 1024f) else 0f,
            gpuName = gpu.renderer,
            gpuVendor = gpu.vendor,
            isAdreno = gpu.isAdreno,
            bridgeError = LibretroNative.loadError
        )
    }

    fun getFileName(uri: Uri): String {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (c.moveToFirst() && idx >= 0) {
                val n = c.getString(idx)
                if (!n.isNullOrBlank()) return n
            }
        }
        return "game_${System.currentTimeMillis()}.iso"
    }

    fun importGameFromUri(uri: Uri, onProgress: (Int) -> Unit): ImportResult {
        val rawName = sanitizeFileName(getFileName(uri))
        val ext = rawName.substringAfterLast('.', "").lowercase()
        if (ext !in setOf("iso", "cso", "pbp", "chd")) {
            return ImportResult.Error("Diblokir: Format .$ext tidak didukung. Pilih file LEGO Batman (.iso / .cso).")
        }
        // Fast zero-copy pre-flight header check when SAF provider supports seeking
        val preCheck = tryPreFlightCheck(uri, rawName)
        if (preCheck is LegoBatmanCheck.Rejected && (preCheck.detectedId != null || preCheck.detectedTitle != null)) {
            return ImportResult.Error(preCheck.reason)
        }
        // Copy to .part, then strictly verify disc header before exposing to library
        return copyUriToDir(uri, getGamesDir(), rawName, onProgress, validateLegoBatman = true)
    }

    private fun tryPreFlightCheck(uri: Uri, rawName: String): LegoBatmanCheck {
        return try {
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
                if (afd.startOffset == 0L && afd.length > 64L) {
                    FileInputStream(afd.fileDescriptor).use { fis ->
                        LegoBatmanValidator.validateChannel(fis.channel, afd.length, rawName)
                    }
                } else {
                    LegoBatmanCheck.Unknown
                }
            } ?: LegoBatmanCheck.Unknown
        } catch (_: Exception) {
            LegoBatmanCheck.Unknown
        }
    }

    fun importDriverFromUri(uri: Uri, onProgress: (Int) -> Unit = {}): ImportResult {
        val rawName = sanitizeFileName(getFileName(uri))
        val ext = rawName.substringAfterLast('.', "").lowercase()
        if (ext !in setOf("zip", "adpkg")) {
            return ImportResult.Error("Format driver .$ext tidak didukung. Pilih file .zip atau .adpkg.")
        }
        return copyUriToDir(uri, getDriversDir(), rawName, onProgress, validateLegoBatman = false)
    }

    private fun copyUriToDir(
        uri: Uri,
        destDir: File,
        fileName: String,
        onProgress: (Int) -> Unit,
        validateLegoBatman: Boolean
    ): ImportResult {
        var tempFile: File? = null
        return try {
            val uniqueName = resolveUniqueFileName(destDir, fileName)
            val part = File(destDir, "$uniqueName.part")
            tempFile = part
            val finalFile = File(destDir, uniqueName)
            val total = try {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
            } catch (_: Exception) {
                -1L
            }
            val input = context.contentResolver.openInputStream(uri)
                ?: return ImportResult.Error("Tidak dapat membuka file yang dipilih.")
            var copied = 0L
            input.use { ins ->
                BufferedOutputStream(FileOutputStream(part), 1024 * 1024).use { outs ->
                    val buf = ByteArray(1024 * 1024)
                    var lastReport = -1
                    while (true) {
                        val read = ins.read(buf)
                        if (read <= 0) break
                        outs.write(buf, 0, read)
                        copied += read
                        if (total > 0) {
                            val pct = ((copied * 100L) / total).toInt().coerceIn(0, 100)
                            if (pct != lastReport) {
                                lastReport = pct
                                onProgress(pct)
                            }
                        }
                    }
                    outs.flush()
                }
            }
            if (validateLegoBatman) {
                val check = LegoBatmanValidator.validateFile(part, fileName)
                if (check !is LegoBatmanCheck.Valid) {
                    part.delete()
                    val reason = (check as? LegoBatmanCheck.Rejected)?.reason
                        ?: "Diblokir: Port ini khusus LEGO Batman: The Videogame (ULUS-10380 / ULES-01151)."
                    return ImportResult.Error(reason)
                }
            }
            if (!part.renameTo(finalFile)) {
                part.copyTo(finalFile, overwrite = true)
                part.delete()
            }
            tempFile = null
            onProgress(100)
            ImportResult.Success(finalFile.name, finalFile.length())
        } catch (e: Exception) {
            tempFile?.delete()
            ImportResult.Error("Gagal menyalin file: ${e.localizedMessage ?: "error tidak diketahui"}")
        }
    }

    private fun sanitizeFileName(name: String): String {
        return name.replace(Regex("[\\\\/:*?\"<>|]"), "_").trim().ifEmpty { "file_${System.currentTimeMillis()}" }
    }

    private fun resolveUniqueFileName(dir: File, fileName: String): String {
        var candidate = fileName
        if (!File(dir, candidate).exists()) return candidate
        val base = fileName.substringBeforeLast('.', fileName)
        val ext = fileName.substringAfterLast('.', "")
        var idx = 1
        while (File(dir, candidate).exists()) {
            candidate = if (ext.isNotEmpty()) "${base}_$idx.$ext" else "${base}_$idx"
            idx++
        }
        return candidate
    }

    fun ensurePpssppSystemAssets(): Boolean {
        val destRoot = File(getSystemDir(), "PPSSPP")
        if (File(destRoot, "ppge_atlas.zim").exists()) return true
        return try {
            val topEntries = context.assets.list("system/PPSSPP") ?: return false
            if (topEntries.isEmpty()) return false
            copyAssetFolder("system/PPSSPP", destRoot)
            File(destRoot, "ppge_atlas.zim").exists()
        } catch (_: Exception) {
            false
        }
    }

    private fun copyAssetFolder(assetPath: String, destDir: File) {
        val list = context.assets.list(assetPath) ?: return
        if (list.isEmpty()) {
            destDir.parentFile?.mkdirs()
            context.assets.open(assetPath).use { input ->
                FileOutputStream(destDir).use { output -> input.copyTo(output) }
            }
        } else {
            destDir.mkdirs()
            for (child in list) {
                copyAssetFolder("$assetPath/$child", File(destDir, child))
            }
        }
    }
}
