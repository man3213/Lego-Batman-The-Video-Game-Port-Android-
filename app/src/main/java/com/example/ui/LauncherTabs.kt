package com.example.ui

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.BatteryChargingFull
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Gamepad
import androidx.compose.material.icons.rounded.Hd
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Speed
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material.icons.rounded.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.DeviceHardwareProfile
import com.example.data.DeviceTier
import com.example.data.DriverEntry
import com.example.data.GamepadDeviceInfo
import com.example.data.GamepadLiveState
import com.example.data.GraphicsSettings
import com.example.data.ImportedGame
import com.example.ui.theme.GothamGold
import com.example.ui.theme.GothamGoldBorder
import com.example.ui.theme.GothamGoldContainer
import com.example.ui.theme.GothamNavy
import com.example.ui.theme.GothamOutline
import com.example.ui.theme.GothamSurface
import com.example.ui.theme.GothamSurfaceElevated
import com.example.ui.theme.GothamTextMuted
import com.example.ui.theme.GothamTextPrimary
import com.example.ui.theme.GothamTextSecondary
import com.example.ui.theme.StatusError
import com.example.ui.theme.StatusInfo
import com.example.ui.theme.StatusSuccess
import com.example.ui.theme.StatusWarning
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun GamesTab(
    uiState: LauncherUiState,
    onAddGame: () -> Unit,
    onSearchChange: (String) -> Unit,
    onPlay: (ImportedGame) -> Unit,
    onDelete: (ImportedGame) -> Unit,
    onMigrateGame: (ImportedGame) -> Unit,
    onPreviewPad: () -> Unit
) {
    var gameToDelete by remember { mutableStateOf<ImportedGame?>(null) }

    val filteredGames = remember(uiState.games, uiState.searchQuery) {
        if (uiState.searchQuery.isBlank()) uiState.games
        else uiState.games.filter {
            it.displayTitle.contains(uiState.searchQuery, ignoreCase = true) ||
                it.name.contains(uiState.searchQuery, ignoreCase = true)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            EngineStatusBanner(status = uiState.engineStatus)
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Button(
                    onClick = onAddGame,
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp)
                        .testTag("add_game_button"),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = GothamGold,
                        contentColor = GothamNavy
                    )
                ) {
                    Icon(Icons.Rounded.Add, contentDescription = null)
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.action_add_game),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                StatusPill(label = "PORT KHUSUS", color = GothamGold)
                Text(
                    text = "Terkunci ke LEGO Batman PSP (ULUS-10380 / ULES-01151)",
                    style = MaterialTheme.typography.labelSmall,
                    color = GothamTextMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        if (uiState.importProgress != null) {
            item {
                GothamCard(borderColor = GothamGoldBorder) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(
                            text = uiState.importLabel,
                            style = MaterialTheme.typography.bodySmall,
                            color = GothamTextPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "${uiState.importProgress}%",
                            style = MaterialTheme.typography.labelSmall,
                            color = GothamGold
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    LinearProgressIndicator(
                        progress = { (uiState.importProgress / 100f).coerceIn(0f, 1f) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                            .clip(RoundedCornerShape(4.dp)),
                        color = GothamGold,
                        trackColor = GothamOutline.copy(alpha = 0.4f)
                    )
                }
            }
        }

        if (uiState.games.size >= 2) {
            item {
                OutlinedTextField(
                    value = uiState.searchQuery,
                    onValueChange = onSearchChange,
                    placeholder = { Text("Cari game PSP...") },
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = GothamGold,
                        unfocusedBorderColor = GothamOutline,
                        focusedContainerColor = GothamSurface.copy(alpha = 0.85f),
                        unfocusedContainerColor = GothamSurface.copy(alpha = 0.75f)
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("search_games_input")
                )
            }
        }

        if (filteredGames.isEmpty()) {
            item {
                GothamCard(borderColor = GothamGoldBorder) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Image(
                            painter = painterResource(R.drawable.img_game_cover),
                            contentDescription = stringResource(R.string.cd_game_cover),
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .width(84.dp)
                                .height(112.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .border(1.dp, GothamGoldBorder, RoundedCornerShape(12.dp))
                        )
                        Spacer(Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Icon(
                                imageVector = Icons.Rounded.SportsEsports,
                                contentDescription = null,
                                tint = GothamGold,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = stringResource(R.string.empty_games_title),
                                style = MaterialTheme.typography.titleMedium,
                                color = GothamGold
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                text = stringResource(R.string.empty_games_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = GothamTextSecondary
                            )
                            Spacer(Modifier.height(10.dp))
                            OutlinedButton(
                                onClick = onPreviewPad,
                                shape = RoundedCornerShape(10.dp),
                                border = BorderStroke(1.dp, GothamGoldBorder),
                                modifier = Modifier.testTag("preview_emulation_button")
                            ) {
                                Text("Uji Layar Emulasi & Kontrol", color = GothamGold, fontSize = MaterialTheme.typography.labelLarge.fontSize)
                            }
                        }
                    }
                }
            }
        } else {
            items(filteredGames, key = { it.path }) { game ->
                GameRowCard(
                    game = game,
                    onPlay = { onPlay(game) },
                    onDeleteRequest = { gameToDelete = game },
                    onMigrate = { onMigrateGame(game) }
                )
            }
        }

        item { Spacer(Modifier.height(12.dp)) }
    }

    gameToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { gameToDelete = null },
            containerColor = GothamSurfaceElevated,
            title = { Text("Hapus Game?", color = GothamGold) },
            text = {
                Text(
                    "File '${target.name}' dan save state terkait akan dihapus dari penyimpanan aplikasi.",
                    color = GothamTextSecondary
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        onDelete(target)
                        gameToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = StatusError, contentColor = GothamNavy)
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { gameToDelete = null }) {
                    Text(stringResource(R.string.action_cancel), color = GothamTextSecondary)
                }
            }
        )
    }
}

@Composable
private fun GameRowCard(
    game: ImportedGame,
    onPlay: () -> Unit,
    onDeleteRequest: () -> Unit,
    onMigrate: () -> Unit
) {
    val dateFormat = remember { SimpleDateFormat("dd MMM, HH:mm", Locale.getDefault()) }

    GothamCard(
        borderColor = GothamGoldBorder,
        modifier = Modifier.testTag("game_item_card")
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Image(
                painter = painterResource(R.drawable.img_game_cover),
                contentDescription = stringResource(R.string.cd_game_cover),
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .width(56.dp)
                    .height(74.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .border(1.dp, GothamOutline, RoundedCornerShape(10.dp))
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = game.displayTitle,
                    style = MaterialTheme.typography.titleMedium,
                    color = GothamTextPrimary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(4.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StatusPill(label = game.extension, color = GothamGold)
                    StatusPill(label = "${game.sizeMb} MB", color = StatusInfo)
                    if (game.hasSaveState) {
                        StatusPill(label = "STATE", color = StatusSuccess)
                    }
                    if (game.isSlowStorage) {
                        StatusPill(label = "SLOW", color = StatusWarning)
                    }
                }
                if (game.lastPlayedMs > 0L) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "Terakhir: ${dateFormat.format(Date(game.lastPlayedMs))}",
                        style = MaterialTheme.typography.labelSmall,
                        color = GothamTextMuted
                    )
                }
                if (game.isSlowStorage) {
                    Spacer(Modifier.height(6.dp))
                    OutlinedButton(
                        onClick = onMigrate,
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(1.dp, StatusWarning.copy(alpha = 0.7f)),
                        modifier = Modifier
                            .height(48.dp)
                            .testTag("migrate_game_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Bolt,
                            contentDescription = null,
                            tint = StatusWarning,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(4.dp))
                        Text(
                            text = "Percepat Baca File",
                            color = StatusWarning,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            Spacer(Modifier.width(6.dp))
            Column(horizontalAlignment = Alignment.End) {
                Button(
                    onClick = onPlay,
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = GothamGold, contentColor = GothamNavy),
                    modifier = Modifier
                        .height(48.dp)
                        .testTag("play_game_button")
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(2.dp))
                    Text(stringResource(R.string.action_play), fontWeight = FontWeight.ExtraBold)
                }
                IconButton(
                    onClick = onDeleteRequest,
                    modifier = Modifier.testTag("delete_game_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Delete,
                        contentDescription = stringResource(R.string.action_delete),
                        tint = StatusError,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun GraphicsTab(
    settings: GraphicsSettings,
    deviceProfile: DeviceHardwareProfile,
    savesUsageKb: Long,
    onSave: (GraphicsSettings) -> Unit,
    onApplyPreset: (String) -> Unit,
    onAutoOptimize: () -> Unit,
    onClearSaveStates: () -> Unit
) {
    val chipColors = FilterChipDefaults.filterChipColors(
        selectedContainerColor = GothamGoldContainer,
        selectedLabelColor = GothamGold,
        containerColor = GothamSurfaceElevated,
        labelColor = GothamTextSecondary
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            GothamCard(borderColor = GothamGoldBorder) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Deteksi Otomatis Perangkat",
                        style = MaterialTheme.typography.titleSmall,
                        color = GothamGold
                    )
                    StatusPill(
                        label = deviceProfile.tier.badge,
                        color = when (deviceProfile.tier) {
                            DeviceTier.LOW -> StatusInfo
                            DeviceTier.BALANCED -> GothamGold
                            DeviceTier.HIGH -> StatusSuccess
                        }
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "${deviceProfile.tier.label} • %.1f GB RAM • %d Core • %s • %s • GLES %s".format(
                        deviceProfile.totalRamGb,
                        deviceProfile.cpuCores,
                        if (deviceProfile.is64Bit) "64-bit" else "32-bit",
                        deviceProfile.gpuName,
                        deviceProfile.glesVersion
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = GothamTextPrimary
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = deviceProfile.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = GothamTextSecondary
                )
                Spacer(Modifier.height(10.dp))
                Button(
                    onClick = onAutoOptimize,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("auto_optimize_button"),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = GothamGold,
                        contentColor = GothamNavy
                    )
                ) {
                    Text("Auto-Optimalkan Sesuai HP Ini", style = MaterialTheme.typography.labelLarge)
                }
            }
        }

        item {
            SettingSectionCard(
                title = "Preset Manual (Semua Kelas HP)",
                subtitle = "Hemat (HP ringan) • Optimal (Advan X1 lancar) • Tajam (2x HD / HP flagship)."
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PresetButton(
                        title = "Hemat",
                        sub = "1x Skip FX",
                        icon = Icons.Rounded.BatteryChargingFull,
                        active = settings.resolution == "480x272" && settings.renderingMode == "Skip buffer effects",
                        onClick = { onApplyPreset("battery") },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("preset_battery")
                    )
                    PresetButton(
                        title = "Optimal",
                        sub = "1x Lancar",
                        icon = Icons.Rounded.Speed,
                        active = settings.resolution == "480x272" && settings.renderingMode != "Skip buffer effects",
                        onClick = { onApplyPreset("balanced") },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("preset_balanced")
                    )
                    PresetButton(
                        title = "Tajam",
                        sub = "2x HD",
                        icon = Icons.Rounded.Hd,
                        active = settings.resolution == "960x544" || settings.resolution == "1440x816",
                        onClick = { onApplyPreset("sharp") },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("preset_sharp")
                    )
                }
            }
        }

        item {
            val fpsSubtitle = when (settings.targetFps) {
                30 -> "Terkunci 30 FPS stabil & hemat panas — paling anti drop di tempat ramai."
                45 -> "Seimbang antara halus & ringan (paling presisi di layar 90 Hz / 120 Hz)."
                60 -> "Target 60 FPS penuh dengan auto-frameskip darurat saat adegan berat."
                else -> "Sesuaikan otomatis (Auto): target 60 FPS, turunkan skip saat tempat ramai agar tetap lancar."
            }
            SettingSectionCard(
                title = "Target FPS (Pilihan 30 / 45 / 60)",
                subtitle = fpsSubtitle
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        0 to "Auto (Sesuaikan)",
                        30 to "30 FPS Stabil",
                        45 to "45 FPS Halus",
                        60 to "60 FPS Maks"
                    ).forEach { (fps, label) ->
                        FilterChip(
                            selected = settings.targetFps == fps,
                            onClick = { onSave(settings.copy(targetFps = fps)) },
                            label = { Text(label) },
                            colors = chipColors,
                            modifier = Modifier.testTag("fps_option_$fps")
                        )
                    }
                }
            }
        }

        item {
            SettingSectionCard(
                title = "Resolusi Render Internal",
                subtitle = "1x PSP paling stabil 30–60 FPS di ${deviceProfile.gpuName}; pilih 2x HD jika FPS sudah aman."
            ) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("480x272" to "1x (PSP)", "960x544" to "2x HD", "1440x816" to "3x FHD").forEach { (res, label) ->
                        FilterChip(
                            selected = settings.resolution == res,
                            onClick = { onSave(settings.copy(resolution = res)) },
                            label = { Text(label) },
                            colors = chipColors
                        )
                    }
                }
            }
        }

        item {
            SettingSectionCard(title = "Rasio Layar") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0 to "16:9 PSP", 1 to "4:3 Klasik", 2 to "Penuh").forEach { (mode, label) ->
                        FilterChip(
                            selected = settings.aspectMode == mode,
                            onClick = { onSave(settings.copy(aspectMode = mode)) },
                            label = { Text(label) },
                            colors = chipColors
                        )
                    }
                }
            }
        }

        item {
            SettingSectionCard(title = "Frameskip") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("0" to "Off", "1" to "1 Frame", "2" to "2 Frame", "auto" to "Auto").forEach { (fs, label) ->
                        FilterChip(
                            selected = settings.frameskip == fs,
                            onClick = { onSave(settings.copy(frameskip = fs)) },
                            label = { Text(label) },
                            colors = chipColors
                        )
                    }
                }
            }
        }

        item {
            SettingSectionCard(title = "Mode Rendering") {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("Buffered rendering" to "Buffered (Akurat)", "Skip buffer effects" to "Skip Effects (Cepat)").forEach { (mode, label) ->
                        FilterChip(
                            selected = settings.renderingMode == mode,
                            onClick = { onSave(settings.copy(renderingMode = mode)) },
                            label = { Text(label) },
                            colors = chipColors
                        )
                    }
                }
            }
        }

        item {
            SettingSectionCard(title = "Optimasi Hardware & Tampilan") {
                SettingSwitchRow(
                    title = "Filter Tekstur Bilinear",
                    subtitle = "Haluskan tampilan tekstur saat di-upscale ke 2x/3x.",
                    checked = settings.linearFilter,
                    onCheckedChange = { onSave(settings.copy(linearFilter = it)) }
                )
                SettingSwitchRow(
                    title = "Hardware Transform",
                    subtitle = "Pindahkan kalkulasi geometri 3D ke GPU ${deviceProfile.gpuName}.",
                    checked = settings.hardwareTransform,
                    onCheckedChange = { onSave(settings.copy(hardwareTransform = it)) }
                )
                SettingSwitchRow(
                    title = "Vertex Cache",
                    subtitle = "Mengurangi beban draw-call pada adegan LEGO ramai.",
                    checked = settings.vertexCache,
                    onCheckedChange = { onSave(settings.copy(vertexCache = it)) }
                )
                SettingSwitchRow(
                    title = "Fast Memory (JIT)",
                    subtitle = "Akses memori lebih cepat untuk CPU ARM64.",
                    checked = settings.fastMemory,
                    onCheckedChange = { onSave(settings.copy(fastMemory = it)) }
                )
                SettingSwitchRow(
                    title = "Matikan Efek Berat (Boost FPS)",
                    subtitle = "Lewati efek framebuffer lambat yang bikin FPS drop.",
                    checked = settings.disableSlowEffects,
                    onCheckedChange = { onSave(settings.copy(disableSlowEffects = it)) }
                )
                SettingSwitchRow(
                    title = "Lazy Texture Caching",
                    subtitle = "Hemat bandwidth GPU saat memuat tekstur berulang.",
                    checked = settings.lazyTextureCaching,
                    onCheckedChange = { onSave(settings.copy(lazyTextureCaching = it)) }
                )
                SettingSwitchRow(
                    title = "Software Skinning (LEGO)",
                    subtitle = "Optimasi khusus animasi karakter LEGO agar lebih ringan.",
                    checked = settings.softwareSkinning,
                    onCheckedChange = { onSave(settings.copy(softwareSkinning = it)) }
                )
                SettingSwitchRow(
                    title = "Cache ISO di RAM (Cepat, RAM ≥ 5 GB)",
                    subtitle = "Kurangi lag loading & audio putus saat baca file game.",
                    checked = settings.cacheIsoInRam,
                    onCheckedChange = { onSave(settings.copy(cacheIsoInRam = it)) }
                )
                SettingSwitchRow(
                    title = "Tampilkan FPS Overlay",
                    subtitle = "Pantau kestabilan frame rate di pojok layar saat bermain.",
                    checked = settings.showFps,
                    onCheckedChange = { onSave(settings.copy(showFps = it)) }
                )
            }
        }

        item {
            SettingSectionCard(
                title = "Penyimpanan Save & State",
                subtitle = "Total terpakai: $savesUsageKb KB"
            ) {
                OutlinedButton(
                    onClick = onClearSaveStates,
                    shape = RoundedCornerShape(10.dp),
                    border = BorderStroke(1.dp, StatusError.copy(alpha = 0.55f)),
                    modifier = Modifier.testTag("clear_states_button")
                ) {
                    Icon(Icons.Rounded.Delete, contentDescription = null, tint = StatusError, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Bersihkan Semua Save State", color = StatusError)
                }
            }
        }

        item { Spacer(Modifier.height(12.dp)) }
    }
}

@Composable
private fun PresetButton(
    title: String,
    sub: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    active: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        modifier = modifier,
        shape = RoundedCornerShape(12.dp),
        color = if (active) GothamGoldContainer else GothamSurfaceElevated,
        border = BorderStroke(1.dp, if (active) GothamGold else GothamOutline)
    ) {
        Column(
            modifier = Modifier.padding(vertical = 10.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = if (active) GothamGold else GothamTextSecondary,
                modifier = Modifier.size(20.dp)
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = title,
                style = MaterialTheme.typography.labelLarge,
                color = if (active) GothamGold else GothamTextPrimary
            )
            Text(
                text = sub,
                style = MaterialTheme.typography.labelSmall,
                color = GothamTextMuted
            )
        }
    }
}

@Composable
fun DriversTab(
    uiState: LauncherUiState,
    activeDriver: String,
    onImportDriver: () -> Unit,
    onSelectDriver: (String) -> Unit,
    onDeleteDriver: (DriverEntry) -> Unit
) {
    var driverToDelete by remember { mutableStateOf<DriverEntry?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            MaliWarningCard(
                gpuName = uiState.engineStatus.gpuName,
                gpuVendor = uiState.engineStatus.gpuVendor,
                isAdreno = uiState.engineStatus.isAdreno,
                glesVersion = uiState.engineStatus.glesVersion
            )
        }

        item {
            SettingSectionCard(title = "Info Hardware Perangkat") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Model", style = MaterialTheme.typography.bodySmall, color = GothamTextMuted)
                    Text("${Build.MANUFACTURER} ${Build.MODEL}", style = MaterialTheme.typography.labelSmall, color = GothamTextPrimary)
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("GPU Asli", style = MaterialTheme.typography.bodySmall, color = GothamTextMuted)
                    Text(
                        text = uiState.engineStatus.gpuName,
                        style = MaterialTheme.typography.labelSmall,
                        color = GothamGold,
                        fontWeight = FontWeight.Bold
                    )
                }
                if (uiState.engineStatus.gpuVendor.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Vendor GPU", style = MaterialTheme.typography.bodySmall, color = GothamTextMuted)
                        Text(uiState.engineStatus.gpuVendor, style = MaterialTheme.typography.labelSmall, color = GothamTextPrimary)
                    }
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Chipset / Board", style = MaterialTheme.typography.bodySmall, color = GothamTextMuted)
                    Text("${Build.HARDWARE} / ${Build.BOARD}", style = MaterialTheme.typography.labelSmall, color = GothamTextPrimary)
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("ABI", style = MaterialTheme.typography.bodySmall, color = GothamTextMuted)
                    Text(uiState.engineStatus.supportedAbis, style = MaterialTheme.typography.labelSmall, color = GothamGold)
                }
                Spacer(Modifier.height(4.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("OpenGL ES", style = MaterialTheme.typography.bodySmall, color = GothamTextMuted)
                    Text(uiState.engineStatus.glesVersion, style = MaterialTheme.typography.labelSmall, color = StatusSuccess)
                }
            }
        }

        item {
            Button(
                onClick = onImportDriver,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp)
                    .testTag("import_driver_button"),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = GothamGold, contentColor = GothamNavy)
            ) {
                Icon(Icons.Rounded.UploadFile, contentDescription = null)
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.action_import_driver))
            }
        }

        items(uiState.drivers, key = { it.name }) { driver ->
            val selected = if (driver.isBuiltIn) {
                GraphicsSettings.isBuiltInDriverName(activeDriver)
            } else {
                driver.name == activeDriver
            }
            val builtInDesc = buildString {
                append("Driver bawaan sistem")
                if (uiState.engineStatus.gpuVendor.isNotBlank()) {
                    append(" (${uiState.engineStatus.gpuVendor})")
                }
                append(" — stabil untuk OpenGL ES ${uiState.engineStatus.glesVersion}")
            }
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onSelectDriver(driver.name) },
                shape = RoundedCornerShape(14.dp),
                color = if (selected) GothamGoldContainer.copy(alpha = 0.85f) else GothamSurface.copy(alpha = 0.88f),
                border = BorderStroke(1.dp, if (selected) GothamGold else GothamOutline)
            ) {
                Row(
                    modifier = Modifier.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    RadioButton(selected = selected, onClick = { onSelectDriver(driver.name) })
                    Spacer(Modifier.width(6.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = driver.name,
                            style = MaterialTheme.typography.bodyMedium,
                            color = GothamTextPrimary,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (driver.isBuiltIn) builtInDesc
                            else "Custom driver • ${driver.sizeBytes / 1024L} KB",
                            style = MaterialTheme.typography.bodySmall,
                            color = GothamTextMuted
                        )
                    }
                    if (!driver.isBuiltIn) {
                        IconButton(onClick = { driverToDelete = driver }) {
                            Icon(
                                Icons.Rounded.Delete,
                                contentDescription = stringResource(R.string.action_delete),
                                tint = StatusError,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    } else {
                        Icon(
                            Icons.Rounded.Memory,
                            contentDescription = null,
                            tint = GothamGold,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }

        item { Spacer(Modifier.height(12.dp)) }
    }

    driverToDelete?.let { target ->
        AlertDialog(
            onDismissRequest = { driverToDelete = null },
            containerColor = GothamSurfaceElevated,
            title = { Text("Hapus Driver?", color = GothamGold) },
            text = { Text("Hapus file driver '${target.name}'?", color = GothamTextSecondary) },
            confirmButton = {
                Button(
                    onClick = {
                        onDeleteDriver(target)
                        driverToDelete = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = StatusError, contentColor = GothamNavy)
                ) {
                    Text(stringResource(R.string.action_delete))
                }
            },
            dismissButton = {
                TextButton(onClick = { driverToDelete = null }) {
                    Text(stringResource(R.string.action_cancel), color = GothamTextSecondary)
                }
            }
        )
    }
}

@Composable
fun GamepadTab(
    connectedPads: List<GamepadDeviceInfo>,
    liveState: GamepadLiveState,
    settings: GraphicsSettings,
    onSave: (GraphicsSettings) -> Unit
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            SettingSectionCard(title = "Status Controller Bluetooth / USB") {
                if (connectedPads.isEmpty()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Rounded.Gamepad,
                            contentDescription = null,
                            tint = GothamTextMuted,
                            modifier = Modifier.size(28.dp)
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = "Belum ada gamepad terhubung. Pasangkan controller Bluetooth di Pengaturan HP — otomatis terbaca tanpa izin tambahan.",
                            style = MaterialTheme.typography.bodySmall,
                            color = GothamTextSecondary
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        connectedPads.forEach { pad ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(StatusSuccess.copy(alpha = 0.12f))
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                StatusPill(label = "AKTIF", color = StatusSuccess)
                                Spacer(Modifier.width(8.dp))
                                Column {
                                    Text(
                                        text = pad.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = GothamTextPrimary,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "VID:%04X PID:%04X".format(pad.vendorId, pad.productId),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = GothamTextMuted
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            LiveGamepadTesterCard(liveState = liveState)
        }

        item {
            SettingSectionCard(title = "Kontrol Sentuh PSP di Layar") {
                SettingSwitchRow(
                    title = "Tampilkan Virtual Gamepad",
                    subtitle = if (settings.showVirtualPad) "Aktif saat bermain" else "Sembunyikan (khusus controller Bluetooth)",
                    checked = settings.showVirtualPad,
                    onCheckedChange = { onSave(settings.copy(showVirtualPad = it)) }
                )
                SettingSwitchRow(
                    title = "Getaran Sentuh (Haptic)",
                    subtitle = "Getaran halus saat menekan tombol virtual.",
                    checked = settings.hapticFeedback,
                    onCheckedChange = { onSave(settings.copy(hapticFeedback = it)) }
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "Transparansi Tombol: ${(settings.padOpacity * 100).toInt()}%",
                    style = MaterialTheme.typography.bodySmall,
                    color = GothamTextSecondary
                )
                Slider(
                    value = settings.padOpacity,
                    onValueChange = { onSave(settings.copy(padOpacity = it)) },
                    valueRange = 0.25f..1.0f,
                    colors = SliderDefaults.colors(thumbColor = GothamGold, activeTrackColor = GothamGold)
                )
                Text(
                    text = "Ukuran Tombol: ${(settings.padScale * 100).toInt()}%",
                    style = MaterialTheme.typography.bodySmall,
                    color = GothamTextSecondary
                )
                Slider(
                    value = settings.padScale,
                    onValueChange = { onSave(settings.copy(padScale = it)) },
                    valueRange = 0.75f..1.25f,
                    colors = SliderDefaults.colors(thumbColor = GothamGold, activeTrackColor = GothamGold)
                )
            }
        }

        item {
            SettingSectionCard(title = "Mapping Tombol Otomatis (PSP)") {
                val mappings = listOf(
                    "Analog Kiri / D-Pad" to "Gerak Karakter",
                    "A / Cross" to "Lompat (✕)",
                    "B / Circle" to "Batarang / Aksi (○)",
                    "X / Square" to "Pukul / Bangun (□)",
                    "Y / Triangle" to "Ganti Karakter (△)",
                    "L1 / R1" to "L / R Trigger",
                    "Select / Start" to "Menu / Pause",
                    "Tombol Home / Mode" to "Buka Menu Emulator"
                )
                Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    mappings.forEach { (hw, psp) ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(hw, style = MaterialTheme.typography.bodySmall, color = GothamGold)
                            Text(psp, style = MaterialTheme.typography.bodySmall, color = GothamTextSecondary)
                        }
                    }
                }
            }
        }

        item { Spacer(Modifier.height(12.dp)) }
    }
}
