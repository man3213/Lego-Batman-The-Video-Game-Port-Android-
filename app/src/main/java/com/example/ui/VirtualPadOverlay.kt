package com.example.ui

import android.view.MotionEvent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInteropFilter
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.nativebridge.LibretroNative
import com.example.ui.theme.GothamGold
import com.example.ui.theme.GothamNavy
import com.example.ui.theme.GothamTextPrimary
import com.example.ui.theme.PspCircle
import com.example.ui.theme.PspCross
import com.example.ui.theme.PspSquare
import com.example.ui.theme.PspTriangle
import kotlin.math.roundToInt
import kotlin.math.sqrt

@Composable
fun VirtualPadOverlay(
    opacity: Float = 0.72f,
    scale: Float = 1.0f,
    hapticEnabled: Boolean = true,
    onButton: (Int, Boolean) -> Unit,
    onAnalog: (Int, Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val clampedOpacity = opacity.coerceIn(0.25f, 1.0f)
    val clampedScale = scale.coerceIn(0.75f, 1.25f)
    val faceSize = (54f * clampedScale).coerceAtLeast(48f).dp
    val dpadW = (48f * clampedScale).coerceAtLeast(48f).dp
    val dpadH = (48f * clampedScale).coerceAtLeast(48f).dp
    val analogSize = (108f * clampedScale).coerceAtLeast(88f).dp

    Box(
        modifier = modifier
            .fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 16.dp, vertical = 10.dp)
            .alpha(clampedOpacity)
    ) {
        // L & R Shoulder Triggers
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            PadButton(
                label = "L",
                id = LibretroNative.BTN_L,
                width = (88f * clampedScale).coerceAtLeast(64f).dp,
                height = 48.dp,
                accentColor = GothamGold,
                hapticEnabled = hapticEnabled,
                onButton = onButton,
                modifier = Modifier.testTag("vpad_l")
            )
            PadButton(
                label = "R",
                id = LibretroNative.BTN_R,
                width = (88f * clampedScale).coerceAtLeast(64f).dp,
                height = 48.dp,
                accentColor = GothamGold,
                hapticEnabled = hapticEnabled,
                onButton = onButton,
                modifier = Modifier.testTag("vpad_r")
            )
        }

        // Bottom Left: D-Pad + Dynamic Analog Stick
        Column(
            modifier = Modifier.align(Alignment.BottomStart),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                PadButton(
                    label = "▲",
                    id = LibretroNative.BTN_UP,
                    width = dpadW,
                    height = dpadH,
                    accentColor = GothamGold,
                    hapticEnabled = hapticEnabled,
                    onButton = onButton
                )
                Row(horizontalArrangement = Arrangement.spacedBy((36f * clampedScale).coerceAtLeast(24f).dp)) {
                    PadButton(
                        label = "◀",
                        id = LibretroNative.BTN_LEFT,
                        width = dpadW,
                        height = dpadH,
                        accentColor = GothamGold,
                        hapticEnabled = hapticEnabled,
                        onButton = onButton
                    )
                    PadButton(
                        label = "▶",
                        id = LibretroNative.BTN_RIGHT,
                        width = dpadW,
                        height = dpadH,
                        accentColor = GothamGold,
                        hapticEnabled = hapticEnabled,
                        onButton = onButton
                    )
                }
                PadButton(
                    label = "▼",
                    id = LibretroNative.BTN_DOWN,
                    width = dpadW,
                    height = dpadH,
                    accentColor = GothamGold,
                    hapticEnabled = hapticEnabled,
                    onButton = onButton
                )
            }

            VirtualAnalogStick(
                size = analogSize,
                onAnalog = onAnalog
            )
        }

        // Bottom Center: SELECT & START
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(bottom = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            PadButton(
                label = "SELECT",
                id = LibretroNative.BTN_SELECT,
                width = 82.dp,
                height = 48.dp,
                accentColor = GothamGold,
                fontSize = 11,
                hapticEnabled = hapticEnabled,
                onButton = onButton
            )
            PadButton(
                label = "START",
                id = LibretroNative.BTN_START,
                width = 82.dp,
                height = 48.dp,
                accentColor = GothamGold,
                fontSize = 11,
                hapticEnabled = hapticEnabled,
                onButton = onButton
            )
        }

        // Bottom Right: Color-coded PSP Face Buttons
        Column(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(bottom = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            PadButton(
                label = "△",
                id = LibretroNative.BTN_TRIANGLE,
                width = faceSize,
                height = faceSize,
                accentColor = PspTriangle,
                isCircle = true,
                fontSize = 18,
                hapticEnabled = hapticEnabled,
                onButton = onButton
            )
            Spacer(Modifier.height(2.dp))
            Row(horizontalArrangement = Arrangement.spacedBy((40f * clampedScale).coerceAtLeast(28f).dp)) {
                PadButton(
                    label = "□",
                    id = LibretroNative.BTN_SQUARE,
                    width = faceSize,
                    height = faceSize,
                    accentColor = PspSquare,
                    isCircle = true,
                    fontSize = 18,
                    hapticEnabled = hapticEnabled,
                    onButton = onButton
                )
                PadButton(
                    label = "○",
                    id = LibretroNative.BTN_CIRCLE,
                    width = faceSize,
                    height = faceSize,
                    accentColor = PspCircle,
                    isCircle = true,
                    fontSize = 18,
                    hapticEnabled = hapticEnabled,
                    onButton = onButton
                )
            }
            Spacer(Modifier.height(2.dp))
            PadButton(
                label = "✕",
                id = LibretroNative.BTN_CROSS,
                width = faceSize,
                height = faceSize,
                accentColor = PspCross,
                isCircle = true,
                fontSize = 18,
                hapticEnabled = hapticEnabled,
                onButton = onButton
            )
        }
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun PadButton(
    label: String,
    id: Int,
    width: Dp,
    height: Dp,
    accentColor: Color,
    hapticEnabled: Boolean,
    onButton: (Int, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    isCircle: Boolean = false,
    fontSize: Int = 14
) {
    var pressed by remember { mutableStateOf(false) }
    var activePointerId by remember { mutableIntStateOf(MotionEvent.INVALID_POINTER_ID) }
    val haptics = LocalHapticFeedback.current
    val shape = if (isCircle) CircleShape else RoundedCornerShape(12.dp)

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier
            .size(width, height)
            .clip(shape)
            .background(
                if (pressed) accentColor.copy(alpha = 0.72f)
                else GothamNavy.copy(alpha = 0.62f)
            )
            .border(
                width = if (pressed) 2.dp else 1.5.dp,
                color = if (pressed) GothamTextPrimary else accentColor.copy(alpha = 0.85f),
                shape = shape
            )
            .pointerInteropFilter { event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                        val idx = event.actionIndex
                        if (activePointerId == MotionEvent.INVALID_POINTER_ID) {
                            activePointerId = event.getPointerId(idx)
                            pressed = true
                            if (hapticEnabled) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            }
                            onButton(id, true)
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                        val idx = event.actionIndex
                        if (event.getPointerId(idx) == activePointerId) {
                            activePointerId = MotionEvent.INVALID_POINTER_ID
                            pressed = false
                            onButton(id, false)
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        if (activePointerId != MotionEvent.INVALID_POINTER_ID) {
                            activePointerId = MotionEvent.INVALID_POINTER_ID
                            pressed = false
                            onButton(id, false)
                        }
                    }
                }
                true
            }
    ) {
        Text(
            text = label,
            color = if (pressed) GothamNavy else GothamTextPrimary,
            fontSize = fontSize.sp,
            fontWeight = FontWeight.ExtraBold
        )
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun VirtualAnalogStick(
    size: Dp,
    onAnalog: (Int, Int) -> Unit
) {
    val density = LocalDensity.current
    var centerPx by remember { mutableFloatStateOf(0f) }
    var knobX by remember { mutableFloatStateOf(0f) }
    var knobY by remember { mutableFloatStateOf(0f) }
    var activePointerId by remember { mutableIntStateOf(MotionEvent.INVALID_POINTER_ID) }
    val knobSize = size * 0.42f
    val maxTravelPx = with(density) { (size - knobSize).toPx() * 0.5f }.coerceAtLeast(16f)

    Box(
        contentAlignment = Alignment.Center,
        modifier = Modifier
            .size(size)
            .clip(CircleShape)
            .background(GothamNavy.copy(alpha = 0.52f))
            .border(1.5.dp, GothamGold.copy(alpha = 0.72f), CircleShape)
            .onSizeChanged { measured ->
                centerPx = minOf(measured.width, measured.height) / 2f
            }
            .pointerInteropFilter { ev ->
                when (ev.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                        val idx = ev.actionIndex
                        if (activePointerId == MotionEvent.INVALID_POINTER_ID) {
                            activePointerId = ev.getPointerId(idx)
                            val cx = if (centerPx > 0f) centerPx else maxTravelPx * 1.5f
                            val dx = ev.getX(idx) - cx
                            val dy = ev.getY(idx) - cx
                            val dist = sqrt(dx * dx + dy * dy).coerceAtLeast(1f)
                            val clamped = dist.coerceAtMost(maxTravelPx)
                            knobX = (dx / dist) * clamped
                            knobY = (dy / dist) * clamped
                            val ax = ((knobX / maxTravelPx) * 32767f).roundToInt().coerceIn(-32767, 32767)
                            val ay = ((knobY / maxTravelPx) * 32767f).roundToInt().coerceIn(-32767, 32767)
                            onAnalog(ax, ay)
                        }
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val idx = ev.findPointerIndex(activePointerId)
                        if (idx >= 0) {
                            val cx = if (centerPx > 0f) centerPx else maxTravelPx * 1.5f
                            val dx = ev.getX(idx) - cx
                            val dy = ev.getY(idx) - cx
                            val dist = sqrt(dx * dx + dy * dy).coerceAtLeast(1f)
                            val clamped = dist.coerceAtMost(maxTravelPx)
                            knobX = (dx / dist) * clamped
                            knobY = (dy / dist) * clamped
                            val ax = ((knobX / maxTravelPx) * 32767f).roundToInt().coerceIn(-32767, 32767)
                            val ay = ((knobY / maxTravelPx) * 32767f).roundToInt().coerceIn(-32767, 32767)
                            onAnalog(ax, ay)
                        }
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                        val idx = ev.actionIndex
                        if (ev.getPointerId(idx) == activePointerId) {
                            activePointerId = MotionEvent.INVALID_POINTER_ID
                            knobX = 0f
                            knobY = 0f
                            onAnalog(0, 0)
                        }
                    }
                    MotionEvent.ACTION_CANCEL -> {
                        activePointerId = MotionEvent.INVALID_POINTER_ID
                        knobX = 0f
                        knobY = 0f
                        onAnalog(0, 0)
                    }
                }
                true
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val c = Offset(this.size.width / 2f, this.size.height / 2f)
            drawCircle(color = GothamGold.copy(alpha = 0.25f), radius = this.size.minDimension * 0.25f, center = c)
        }
        Box(
            modifier = Modifier
                .offset { IntOffset(knobX.roundToInt(), knobY.roundToInt()) }
                .size(knobSize)
                .clip(CircleShape)
                .background(GothamGold.copy(alpha = 0.85f))
                .border(2.dp, GothamTextPrimary.copy(alpha = 0.85f), CircleShape)
        )
    }
}
