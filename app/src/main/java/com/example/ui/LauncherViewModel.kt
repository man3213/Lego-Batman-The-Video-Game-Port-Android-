package com.example.ui

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.DeviceHardwareProfile
import com.example.data.DeviceProfileDetector
import com.example.data.DeviceTier
import com.example.data.DriverEntry
import com.example.data.EngineStatus
import com.example.data.GamepadDeviceInfo
import com.example.data.GraphicsSettings
import com.example.data.ImportResult
import com.example.data.ImportedGame
import com.example.data.LauncherRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class LauncherUiState(
    val selectedTab: Int = 0,
    val games: List<ImportedGame> = emptyList(),
    val drivers: List<DriverEntry> = emptyList(),
    val engineStatus: EngineStatus = EngineStatus(
        bridgeLoaded = false,
        corePresent = false,
        assetsReady = false,
        glesVersion = "3.0",
        supportedAbis = "arm64-v8a",
        coreSizeMb = 0f
    ),
    val searchQuery: String = "",
    val importProgress: Int? = null,
    val importLabel: String = "",
    val savesUsageKb: Long = 0L,
    val connectedPads: List<GamepadDeviceInfo> = emptyList(),
    val statusMessage: String? = null,
    val deviceProfile: DeviceHardwareProfile = DeviceHardwareProfile(
        tier = DeviceTier.BALANCED,
        totalRamGb = 6f,
        cpuCores = 8,
        is64Bit = true,
        glesMajor = 3,
        glesVersion = "3.0",
        socHint = "unknown",
        recommendedFboWidth = 1440,
        recommendedFboHeight = 816,
        summary = "Mendeteksi spesifikasi perangkat..."
    )
)

class LauncherViewModel(private val repo: LauncherRepository) : ViewModel() {

    val settings: StateFlow<GraphicsSettings> = repo.settingsFlow.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = GraphicsSettings()
    )

    private val _uiState = MutableStateFlow(LauncherUiState())
    val uiState: StateFlow<LauncherUiState> = _uiState.asStateFlow()

    init {
        refreshAll()
    }

    fun refreshAll() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repo.ensurePpssppSystemAssets() }
            val games = withContext(Dispatchers.IO) { repo.listImportedGames() }
            val drivers = withContext(Dispatchers.IO) { repo.listDrivers() }
            val engine = withContext(Dispatchers.IO) { repo.inspectEngineStatus() }
            val savesKb = withContext(Dispatchers.IO) { repo.getSavesUsageBytes() / 1024L }
            val profile = withContext(Dispatchers.IO) { repo.detectDeviceProfile() }
            _uiState.update {
                it.copy(
                    games = games,
                    drivers = drivers,
                    engineStatus = engine,
                    savesUsageKb = savesKb,
                    deviceProfile = profile
                )
            }
        }
    }

    fun autoOptimizeForDevice() {
        val profile = _uiState.value.deviceProfile
        val optimized = profile.recommendedSettings(settings.value)
        saveSettings(optimized)
        _uiState.update {
            it.copy(statusMessage = "Auto-optimasi ${profile.tier.badge} diterapkan")
        }
    }

    fun selectTab(index: Int) {
        _uiState.update { it.copy(selectedTab = index) }
    }

    fun updateSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun updateConnectedPads(pads: List<GamepadDeviceInfo>) {
        _uiState.update { it.copy(connectedPads = pads) }
    }

    fun clearMessage() {
        _uiState.update { it.copy(statusMessage = null) }
    }

    fun saveSettings(updated: GraphicsSettings) {
        viewModelScope.launch { repo.saveSettings(updated) }
    }

    fun applyGraphicsPreset(preset: String) {
        val current = settings.value
        val ramGb = _uiState.value.deviceProfile.totalRamGb
        val updated = when (preset) {
            "battery" -> current.copy(
                resolution = "480x272",
                frameskip = "auto",
                targetFps = 30,
                renderingMode = "Skip buffer effects",
                linearFilter = false,
                hardwareTransform = true,
                vertexCache = true,
                fastMemory = true,
                disableSlowEffects = true,
                lazyTextureCaching = true,
                softwareSkinning = true,
                cacheIsoInRam = false
            )
            "sharp" -> current.copy(
                resolution = "960x544",
                frameskip = "auto",
                targetFps = 60,
                renderingMode = "Buffered rendering",
                linearFilter = true,
                hardwareTransform = true,
                vertexCache = true,
                fastMemory = true,
                disableSlowEffects = false,
                lazyTextureCaching = true,
                softwareSkinning = true,
                cacheIsoInRam = ramGb >= 5.0f
            )
            else -> current.copy( // balanced (Advan X1 / Helio G100 / Mali-G57 optimal)
                resolution = "480x272",
                frameskip = "auto",
                targetFps = 0,
                renderingMode = "Buffered rendering",
                linearFilter = true,
                hardwareTransform = true,
                vertexCache = true,
                fastMemory = true,
                disableSlowEffects = true,
                lazyTextureCaching = true,
                softwareSkinning = true,
                cacheIsoInRam = ramGb >= 5.5f
            )
        }
        saveSettings(updated)
        val label = when (preset) {
            "battery" -> "Preset Hemat (30 FPS Stabil) diterapkan"
            "sharp" -> "Preset Tajam (2x HD • 60 FPS) diterapkan"
            else -> "Preset Optimal Lancar (Auto FPS) diterapkan"
        }
        _uiState.update { it.copy(statusMessage = label) }
    }

    fun importGame(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(importProgress = 0, importLabel = "Menyalin file game PSP...") }
            val result = withContext(Dispatchers.IO) {
                repo.importGameFromUri(uri) { pct ->
                    _uiState.update { it.copy(importProgress = pct) }
                }
            }
            val games = withContext(Dispatchers.IO) { repo.listImportedGames() }
            val msg = when (result) {
                is ImportResult.Success -> "Berhasil menambahkan ${result.fileName}"
                is ImportResult.Error -> result.message
            }
            _uiState.update {
                it.copy(
                    importProgress = null,
                    importLabel = "",
                    games = games,
                    statusMessage = msg
                )
            }
        }
    }

    fun migrateGame(game: ImportedGame) {
        if (!game.isSlowStorage) return
        viewModelScope.launch {
            _uiState.update { it.copy(importProgress = 0, importLabel = "Memindahkan ke penyimpanan cepat...") }
            val result = withContext(Dispatchers.IO) {
                repo.migrateGameToFastStorage(game) { pct ->
                    _uiState.update { it.copy(importProgress = pct) }
                }
            }
            val games = withContext(Dispatchers.IO) { repo.listImportedGames() }
            val msg = when (result) {
                is ImportResult.Success -> "${game.displayTitle} dipindah ke storage cepat!"
                is ImportResult.Error -> result.message
            }
            _uiState.update {
                it.copy(
                    importProgress = null,
                    importLabel = "",
                    games = games,
                    statusMessage = msg
                )
            }
        }
    }

    fun deleteGame(game: ImportedGame) {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repo.deleteGame(game) }
            val games = withContext(Dispatchers.IO) { repo.listImportedGames() }
            val savesKb = withContext(Dispatchers.IO) { repo.getSavesUsageBytes() / 1024L }
            _uiState.update {
                it.copy(
                    games = games,
                    savesUsageKb = savesKb,
                    statusMessage = "Game ${game.displayTitle} dihapus"
                )
            }
        }
    }

    fun markGamePlayed(fileName: String) {
        viewModelScope.launch {
            repo.markGamePlayed(fileName)
        }
    }

    fun importDriver(uri: Uri) {
        viewModelScope.launch {
            _uiState.update { it.copy(importProgress = 0, importLabel = "Mengimpor custom driver...") }
            val result = withContext(Dispatchers.IO) {
                repo.importDriverFromUri(uri) { pct ->
                    _uiState.update { it.copy(importProgress = pct) }
                }
            }
            val drivers = withContext(Dispatchers.IO) { repo.listDrivers() }
            val msg = when (result) {
                is ImportResult.Success -> {
                    repo.saveSettings(settings.value.copy(activeDriverName = result.fileName))
                    "Driver diimpor & dipilih: ${result.fileName}"
                }
                is ImportResult.Error -> result.message
            }
            _uiState.update {
                it.copy(
                    importProgress = null,
                    importLabel = "",
                    drivers = drivers,
                    statusMessage = msg
                )
            }
        }
    }

    fun selectDriver(name: String) {
        val normalized = if (GraphicsSettings.isBuiltInDriverName(name)) {
            GraphicsSettings.DEFAULT_DRIVER_NAME
        } else {
            name
        }
        saveSettings(settings.value.copy(activeDriverName = normalized))
    }

    fun deleteDriver(driver: DriverEntry) {
        viewModelScope.launch {
            val wasActive = settings.value.activeDriverName == driver.name
            withContext(Dispatchers.IO) { repo.deleteDriver(driver) }
            if (wasActive) {
                repo.saveSettings(settings.value.copy(activeDriverName = GraphicsSettings.DEFAULT_DRIVER_NAME))
            }
            val drivers = withContext(Dispatchers.IO) { repo.listDrivers() }
            _uiState.update {
                it.copy(
                    drivers = drivers,
                    statusMessage = "Driver ${driver.name} dihapus"
                )
            }
        }
    }

    fun clearAllSaveStates() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { repo.clearAllSaveStates() }
            refreshAll()
            _uiState.update { it.copy(statusMessage = "Semua save state telah dibersihkan") }
        }
    }

    class Factory(private val repo: LauncherRepository) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return LauncherViewModel(repo) as T
        }
    }
}
