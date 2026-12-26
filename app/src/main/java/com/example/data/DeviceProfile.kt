package com.example.data

import android.app.ActivityManager
import android.content.Context
import android.os.Build

enum class DeviceTier(val label: String, val badge: String) {
    LOW(
        label = "Ringan (Di Bawah Advan X1)",
        badge = "LOW • 1x PSP"
    ),
    BALANCED(
        label = "Seimbang (Setara Advan X1 / Helio G100)",
        badge = "MID • 2x HD"
    ),
    HIGH(
        label = "Performa Tinggi (Di Atas Advan X1)",
        badge = "HIGH • 3x FHD"
    )
}

data class DeviceHardwareProfile(
    val tier: DeviceTier,
    val totalRamGb: Float,
    val cpuCores: Int,
    val is64Bit: Boolean,
    val glesMajor: Int,
    val glesVersion: String,
    val gpuName: String = "GPU Sistem",
    val gpuVendor: String = "",
    val isAdreno: Boolean = false,
    val socHint: String,
    val recommendedFboWidth: Int,
    val recommendedFboHeight: Int,
    val summary: String
) {
    fun recommendedSettings(current: GraphicsSettings = GraphicsSettings()): GraphicsSettings {
        return when (tier) {
            DeviceTier.LOW -> current.copy(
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
                cacheIsoInRam = false,
                showFps = true
            )
            DeviceTier.BALANCED -> current.copy(
                resolution = "480x272", // 1x native with crisp bilinear gives locked 30-60 FPS on Helio G100 / Mali-G57!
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
                cacheIsoInRam = totalRamGb >= 5.5f,
                showFps = true
            )
            DeviceTier.HIGH -> current.copy(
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
                cacheIsoInRam = true,
                showFps = true
            )
        }
    }
}

object DeviceProfileDetector {

    fun detect(context: Context): DeviceHardwareProfile {
        val am = context.getSystemService(ActivityManager::class.java)
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val ramGb = (memInfo.totalMem.toDouble() / (1024.0 * 1024.0 * 1024.0)).toFloat().coerceAtLeast(1.0f)
        val cores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val is64Bit = Build.SUPPORTED_64_BIT_ABIS.isNotEmpty()
        val reqGles = am?.deviceConfigurationInfo?.reqGlEsVersion ?: 0x00020000
        val cfgGlesMajor = if (reqGles >= 0x00030000) 3 else 2
        val cfgGlesStr = am?.deviceConfigurationInfo?.glEsVersion ?: "$cfgGlesMajor.0"
        val gpuInfo = GpuInfoDetector.detect(
            fallbackGlesMajor = cfgGlesMajor,
            fallbackGlesVersion = cfgGlesStr
        )
        val glesMajor = if (gpuInfo.detected) gpuInfo.glesMajor else cfgGlesMajor
        val glesStr = if (gpuInfo.detected) gpuInfo.shortGlesVersion else cfgGlesStr
        val socHint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MODEL.ifBlank { Build.HARDWARE }
        } else {
            Build.HARDWARE
        }
        val lowerSoc = socHint.lowercase()

        val looksFlagship = ramGb >= 9.5f ||
            lowerSoc.contains("sm8") ||
            lowerSoc.contains("sm7475") ||
            lowerSoc.contains("sm7550") ||
            lowerSoc.contains("mt69") ||
            lowerSoc.contains("mt689") ||
            lowerSoc.contains("dimensity 8") ||
            lowerSoc.contains("dimensity 9") ||
            lowerSoc.contains("tensor")

        val looksLowEnd = !is64Bit ||
            glesMajor < 3 ||
            ramGb <= 4.3f ||
            cores <= 4 ||
            lowerSoc.contains("mt6761") ||
            lowerSoc.contains("mt6762") ||
            lowerSoc.contains("mt6765") ||
            lowerSoc.contains("t606") ||
            lowerSoc.contains("t612") ||
            lowerSoc.contains("sc9863")

        val tier = when {
            looksLowEnd -> DeviceTier.LOW
            looksFlagship -> DeviceTier.HIGH
            else -> DeviceTier.BALANCED
        }

        val (fboW, fboH) = when (tier) {
            DeviceTier.LOW -> 960 to 544
            DeviceTier.BALANCED -> 1440 to 816
            DeviceTier.HIGH -> 1920 to 1088
        }

        val summary = when (tier) {
            DeviceTier.LOW -> "Mode ringan (${gpuInfo.renderer}): 1x PSP, Auto Frameskip, Skip Effects, Lazy Textures & FBO hemat RAM."
            DeviceTier.BALANCED -> "Mode cepat (${gpuInfo.renderer}): Auto Frameskip, Lazy Textures, Skip Slow Effects & ISO Fast Read."
            DeviceTier.HIGH -> "Mode performa tinggi (${gpuInfo.renderer}): 2x–3x HD, Cache ISO di RAM, tekstur halus & framebuffer penuh."
        }

        return DeviceHardwareProfile(
            tier = tier,
            totalRamGb = ramGb,
            cpuCores = cores,
            is64Bit = is64Bit,
            glesMajor = glesMajor,
            glesVersion = glesStr,
            gpuName = gpuInfo.renderer,
            gpuVendor = gpuInfo.vendor,
            isAdreno = gpuInfo.isAdreno,
            socHint = socHint,
            recommendedFboWidth = fboW,
            recommendedFboHeight = fboH,
            summary = summary
        )
    }
}
