package br.com.smellsliketech.desktopcontrolremote.ui

import android.app.Activity
import android.content.Context
import android.content.pm.ActivityInfo
import android.text.InputType
import android.view.KeyEvent
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputConnectionWrapper
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DesktopWindows
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Mouse
import androidx.compose.material.icons.filled.OpenWith
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.ZoomIn
import androidx.compose.material.icons.filled.ZoomOut
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import br.com.smellsliketech.desktopcontrolremote.protocol.ClientState
import br.com.smellsliketech.desktopcontrolremote.protocol.RemoteDesktopClient
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

private enum class InputMode { DIRECT_TOUCH, TRACKPAD }

@Composable
fun RemoteControlScreen(
    client: RemoteDesktopClient,
    sessionState: ClientState.Connected,
    onDisconnect: () -> Unit
) {
    val context = LocalContext.current
    val activity = context as? Activity
    val haptic = LocalHapticFeedback.current
    val density = LocalDensity.current
    val configuration = LocalConfiguration.current

    val frame by client.frame.collectAsState()

    var zoom by remember { mutableFloatStateOf(1f) }
    var panX by remember { mutableFloatStateOf(0f) }
    var panY by remember { mutableFloatStateOf(0f) }
    var fillScreen by remember { mutableStateOf(false) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }

    var inputMode by remember { mutableStateOf(InputMode.DIRECT_TOUCH) }
    var dragLock by remember { mutableStateOf(false) }
    var fullscreen by remember { mutableStateOf(true) }
    var hudExpanded by remember { mutableStateOf(true) }
    var showKeyboardBar by remember { mutableStateOf(false) }
    var qualityPreset by remember { mutableStateOf(1) } // 0=Rápida, 1=Balanceada, 2=Alta

    // Sticky modifiers for special keys strip
    var modCtrl by remember { mutableStateOf(false) }
    var modAlt by remember { mutableStateOf(false) }
    var modShift by remember { mutableStateOf(false) }

    // Trackpad virtual cursor position (normalized 0..1)
    var trackpadX by remember { mutableFloatStateOf(0.5f) }
    var trackpadY by remember { mutableFloatStateOf(0.5f) }

    // Visual touch feedback ripple
    var ripplePos by remember { mutableStateOf<Offset?>(null) }
    var rippleColor by remember { mutableStateOf(SltColors.AccentOrange) }

    // Hidden EditText bridge for native Android soft keyboard (manual open only)
    var imeBridgeView by remember { mutableStateOf<RemoteImeEditText?>(null) }

    fun openSoftKeyboard() {
        val view = imeBridgeView ?: return
        showKeyboardBar = true
        view.isFocusable = true
        view.isFocusableInTouchMode = true
        view.requestFocus()
        val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        imm?.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
    }

    fun closeSoftKeyboard() {
        showKeyboardBar = false
        imeBridgeView?.let { view ->
            val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.hideSoftInputFromWindow(view.windowToken, 0)
            view.clearFocus()
            view.isFocusable = false
            view.isFocusableInTouchMode = false
        }
    }

    BackHandler(enabled = showKeyboardBar) {
        closeSoftKeyboard()
    }

    DisposableEffect(Unit) {
        onDispose {
            closeSoftKeyboard()
            activity?.window?.let { window ->
                WindowCompat.getInsetsController(window, window.decorView)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
        }
    }

    // Sync trackpad cursor with live PC cursor updates
    LaunchedEffect(frame?.cursorXNorm, frame?.cursorYNorm) {
        frame?.let {
            if (inputMode == InputMode.DIRECT_TOUCH) {
                trackpadX = it.cursorXNorm
                trackpadY = it.cursorYNorm
            }
        }
    }

    // Auto-clear ripple after short delay
    LaunchedEffect(ripplePos) {
        if (ripplePos != null) {
            delay(220)
            ripplePos = null
        }
    }

    LaunchedEffect(Unit) {
        delay(5_000)
        if (fullscreen) {
            hudExpanded = false
        }
    }

    LaunchedEffect(fullscreen) {
        if (!fullscreen) {
            hudExpanded = true
        }
    }

    // Re-adjust whole PC screen after rotation, monitor switch or display-fit change
    LaunchedEffect(configuration.orientation, sessionState.activeMonitor) {
        zoom = 1f
        panX = 0f
        panY = 0f
    }

    // Close strip and release bridge focus if Android IME is dismissed externally
    LaunchedEffect(showKeyboardBar) {
        if (!showKeyboardBar) return@LaunchedEffect
        var imeWasVisible = false
        while (true) {
            val rootInsets = imeBridgeView?.let { ViewCompat.getRootWindowInsets(it) }
            val imeVisible = rootInsets?.isVisible(WindowInsetsCompat.Type.ime()) == true
            if (imeWasVisible && !imeVisible) {
                closeSoftKeyboard()
                break
            }
            if (imeVisible) imeWasVisible = true
            delay(200)
        }
    }

    // Apply immersive fullscreen mode
    DisposableEffect(fullscreen, activity) {
        val window = activity?.window
        if (window != null) {
            val controller = WindowCompat.getInsetsController(window, window.decorView)
            controller.systemBarsBehavior =
                WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            if (fullscreen) {
                controller.hide(WindowInsetsCompat.Type.systemBars())
            } else {
                controller.show(WindowInsetsCompat.Type.systemBars())
            }
        }
        onDispose {
            if (window != null) {
                WindowCompat.getInsetsController(window, window.decorView)
                    .show(WindowInsetsCompat.Type.systemBars())
            }
            activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }

    fun computeDisplayRect(vw: Float, vh: Float, imgW: Int, imgH: Int): RemoteDisplayRect =
        computeRemoteDisplayRect(vw, vh, imgW, imgH, zoom, panX, panY, fillScreen)

    fun screenToNormalized(pos: Offset): Pair<Double, Double> {
        val f = frame
        val rect = computeDisplayRect(
            canvasSize.width.toFloat(),
            canvasSize.height.toFloat(),
            f?.screenWidth ?: sessionState.screenWidth,
            f?.screenHeight ?: sessionState.screenHeight
        )
        return rect.toNormalized(pos.x, pos.y)
    }

    fun applyZoom(newZoom: Float) {
        zoom = newZoom.coerceIn(1f, 5f)
        if (zoom <= 1.01f) {
            zoom = 1f
            panX = 0f
            panY = 0f
        }
    }

    fun rotateScreen() {
        zoom = 1f
        panX = 0f
        panY = 0f
        activity?.requestedOrientation = nextScreenOrientation(configuration.orientation)
    }

    val topBarReserve = if (hudExpanded) 60.dp else 32.dp

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black)
    ) {
        // Hidden IME EditText capturing all Android virtual keyboard input
        AndroidView(
            modifier = Modifier.size(1.dp),
            factory = { ctx ->
                RemoteImeEditText(
                    context = ctx,
                    onCommitText = { text ->
                        if (modCtrl || modAlt || modShift) {
                            if (text.length == 1) {
                                client.sendSpecialKey(text.uppercase(), ctrl = modCtrl, alt = modAlt, shift = modShift)
                            } else {
                                client.sendText(text)
                            }
                            modCtrl = false
                            modAlt = false
                            modShift = false
                        } else {
                            client.sendText(text)
                        }
                    },
                    onSpecialKey = { key ->
                        client.sendSpecialKey(key, ctrl = modCtrl, alt = modAlt, shift = modShift)
                        modCtrl = false
                        modAlt = false
                        modShift = false
                    }
                ).also { imeBridgeView = it }
            }
        )

        // PC viewport area reserved below HUD and above IME so nothing covers the PC screen
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(if (!fullscreen) Modifier.statusBarsPadding().navigationBarsPadding() else Modifier)
                .padding(top = topBarReserve)
                .imePadding()
                .onSizeChanged { canvasSize = it }
        ) {
            // Interactive Live PC Screen Canvas
            Canvas(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(inputMode, dragLock) {
                        var lastTapTime = 0L
                        var lastTapPos = Offset.Zero

                        awaitEachGesture {
                            val firstDown = awaitFirstDown(requireUnconsumed = false)
                            val downTime = System.currentTimeMillis()
                            val downPos = firstDown.position
                            var moved = false
                            var multiTouchUsed = false
                            var draggingLeft = false
                            var longPressTriggered = false
                            var scrollAccumY = 0f
                            var scrollAccumX = 0f

                            if (inputMode == InputMode.DIRECT_TOUCH && dragLock) {
                                val (nx, ny) = screenToNormalized(downPos)
                                client.sendMouseDown(0, nx, ny)
                                draggingLeft = true
                            }

                            var prevPos = downPos
                            while (true) {
                                val event = awaitPointerEvent()
                                val activePointers = event.changes.filter { it.pressed }

                                if (activePointers.isEmpty()) {
                                    // Gesture ended
                                    val elapsed = System.currentTimeMillis() - downTime
                                    if (draggingLeft) {
                                        val (nx, ny) = screenToNormalized(prevPos)
                                        client.sendMouseUp(0, nx, ny)
                                    } else if (!multiTouchUsed && !longPressTriggered && !moved) {
                                        if (elapsed >= 450L) {
                                            // Long press -> Right click
                                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            rippleColor = SltColors.WarnAmber
                                            ripplePos = downPos
                                            if (inputMode == InputMode.DIRECT_TOUCH) {
                                                val (nx, ny) = screenToNormalized(downPos)
                                                client.sendMouseClick(1, 1, nx, ny)
                                            } else {
                                                client.sendMouseClick(1, 1, trackpadX.toDouble(), trackpadY.toDouble())
                                            }
                                        } else {
                                            // Single or double click
                                            val isDouble = (downTime - lastTapTime) < 300L &&
                                                hypot(downPos.x - lastTapPos.x, downPos.y - lastTapPos.y) < 48f
                                            rippleColor = SltColors.AccentOrange
                                            ripplePos = downPos
                                            if (inputMode == InputMode.DIRECT_TOUCH) {
                                                val (nx, ny) = screenToNormalized(downPos)
                                                client.sendMouseClick(0, if (isDouble) 2 else 1, nx, ny)
                                            } else {
                                                client.sendMouseClick(0, if (isDouble) 2 else 1, trackpadX.toDouble(), trackpadY.toDouble())
                                            }
                                            lastTapTime = if (isDouble) 0L else downTime
                                            lastTapPos = downPos
                                        }
                                    }
                                    break
                                }

                                if (activePointers.size >= 2) {
                                    multiTouchUsed = true
                                    val zoomChange = event.calculateZoom()
                                    val panChange = event.calculatePan()
                                    val centroid = event.calculateCentroid(useCurrent = true)

                                    if (abs(zoomChange - 1f) > 0.015f) {
                                        // Pinch-to-zoom smoothly
                                        applyZoom(zoom * zoomChange)
                                        panX += panChange.x
                                        panY += panChange.y
                                    } else if (zoom > 1.05f || (fillScreen && zoom > 1.001f)) {
                                        // Two-finger pan when zoomed in
                                        panX += panChange.x
                                        panY += panChange.y
                                    } else {
                                        // Two-finger vertical/horizontal scroll on PC
                                        scrollAccumY += panChange.y
                                        scrollAccumX += panChange.x
                                        if (abs(scrollAccumY) >= 18f || abs(scrollAccumX) >= 18f) {
                                            val dy = (scrollAccumY * 2.5f).roundToInt()
                                            val dx = (-scrollAccumX * 2.5f).roundToInt()
                                            val (nx, ny) = screenToNormalized(centroid)
                                            client.sendMouseScroll(dx, dy, nx, ny)
                                            scrollAccumY = 0f
                                            scrollAccumX = 0f
                                        }
                                    }
                                    event.changes.forEach { if (it.positionChanged()) it.consume() }
                                } else if (!multiTouchUsed) {
                                    val p = activePointers.first()
                                    val delta = p.position - prevPos
                                    prevPos = p.position
                                    val totalDist = hypot(p.position.x - downPos.x, p.position.y - downPos.y)
                                    val elapsed = System.currentTimeMillis() - downTime

                                    if (totalDist > 14f) {
                                        moved = true
                                    }

                                    if (!moved && !longPressTriggered && !draggingLeft && elapsed >= 480L) {
                                        // Live long-press triggers right-click immediately with haptic cue
                                        longPressTriggered = true
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                        rippleColor = SltColors.WarnAmber
                                        ripplePos = downPos
                                        if (inputMode == InputMode.DIRECT_TOUCH) {
                                            val (nx, ny) = screenToNormalized(downPos)
                                            client.sendMouseClick(1, 1, nx, ny)
                                        } else {
                                            client.sendMouseClick(1, 1, trackpadX.toDouble(), trackpadY.toDouble())
                                        }
                                    }

                                    if (moved && delta != Offset.Zero) {
                                        if (inputMode == InputMode.TRACKPAD) {
                                            val speed = hypot(delta.x, delta.y)
                                            val accel = if (speed > 18f) 1.7f else 1.15f
                                            val vw = canvasSize.width.coerceAtLeast(1).toFloat()
                                            val vh = canvasSize.height.coerceAtLeast(1).toFloat()
                                            trackpadX = (trackpadX + (delta.x * accel) / vw).coerceIn(0f, 1f)
                                            trackpadY = (trackpadY + (delta.y * accel) / vh).coerceIn(0f, 1f)
                                            client.sendMouseMove(trackpadX.toDouble(), trackpadY.toDouble())
                                        } else if (draggingLeft) {
                                            val (nx, ny) = screenToNormalized(p.position)
                                            client.sendMouseMove(nx, ny)
                                        } else if (zoom > 1.05f) {
                                            // Smooth 1-finger pan when zoomed in (direct touch)
                                            panX += delta.x
                                            panY += delta.y
                                        } else {
                                            // Direct touch move drags cursor smoothly
                                            val (nx, ny) = screenToNormalized(p.position)
                                            client.sendMouseMove(nx, ny)
                                        }
                                        p.consume()
                                    }
                                }
                            }
                        }
                    }
            ) {
                val currentFrame = frame
                if (currentFrame != null) {
                    val rect = computeDisplayRect(
                        size.width,
                        size.height,
                        currentFrame.screenWidth,
                        currentFrame.screenHeight
                    )
                    drawImage(
                        image = currentFrame.bitmap.asImageBitmap(),
                        dstOffset = IntOffset(rect.left.roundToInt(), rect.top.roundToInt()),
                        dstSize = IntSize(rect.width.roundToInt().coerceAtLeast(1), rect.height.roundToInt().coerceAtLeast(1))
                    )
                }

                ripplePos?.let { rp ->
                    drawCircle(
                        color = rippleColor.copy(alpha = 0.45f),
                        radius = 22.dp.toPx(),
                        center = rp
                    )
                }
            }

            // Waiting for first frame overlay
            if (frame == null) {
                Surface(
                    modifier = Modifier.align(Alignment.Center),
                    color = SltColors.BgCard.copy(alpha = 0.92f),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Text(
                        text = "Recebendo tela criptografada de ${sessionState.pcName}…",
                        modifier = Modifier.padding(horizontal = 20.dp, vertical = 14.dp),
                        color = SltColors.TextPrimary,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }

            // Optional semi-transparent shortcut near focused PC text field; never auto-opens
            val currentFrame = frame
            if (currentFrame != null && currentFrame.textFocused && !showKeyboardBar) {
                val rect = computeDisplayRect(
                    canvasSize.width.toFloat(),
                    canvasSize.height.toFloat(),
                    currentFrame.screenWidth,
                    currentFrame.screenHeight
                )
                val btnW = with(density) { 112.dp.toPx() }
                val btnH = with(density) { 38.dp.toPx() }
                val margin = with(density) { 8.dp.toPx() }
                val cursorX = rect.left + currentFrame.cursorXNorm * rect.width
                val cursorY = rect.top + currentFrame.cursorYNorm * rect.height
                var targetX = cursorX + with(density) { 20.dp.toPx() }
                if (targetX + btnW > canvasSize.width - margin) {
                    targetX = cursorX - btnW - with(density) { 20.dp.toPx() }
                }
                val x = targetX.coerceIn(margin, (canvasSize.width - btnW - margin).coerceAtLeast(margin))
                val y = (cursorY - btnH / 2f).coerceIn(margin, (canvasSize.height - btnH - margin).coerceAtLeast(margin))

                Surface(
                    color = SltColors.BgCard.copy(alpha = 0.56f),
                    shape = RoundedCornerShape(19.dp),
                    modifier = Modifier
                        .offset { IntOffset(x.roundToInt(), y.roundToInt()) }
                        .border(1.dp, SltColors.AccentOrange.copy(alpha = 0.55f), RoundedCornerShape(19.dp))
                        .clickable { openSoftKeyboard() }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Filled.Keyboard,
                            contentDescription = null,
                            tint = SltColors.AccentOrange,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = "Teclado",
                            color = SltColors.TextPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }
        }

        // Top Floating Control Bar (collapses to a single thin line)
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .then(if (!fullscreen) Modifier.statusBarsPadding() else Modifier)
                .then(if (hudExpanded) Modifier.padding(horizontal = 8.dp) else Modifier)
        ) {
            if (!hudExpanded) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .width(160.dp)
                        .height(20.dp)
                        .pointerInput(Unit) {
                            val slopPx = viewConfiguration.touchSlop
                            awaitEachGesture {
                                val down = awaitFirstDown(requireUnconsumed = false)
                                var totalDy = 0f
                                while (true) {
                                    val event = awaitPointerEvent()
                                    val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                    if (!change.pressed) break
                                    totalDy += change.positionChange().y
                                    if (totalDy > slopPx) {
                                        hudExpanded = true
                                        break
                                    }
                                }
                            }
                        }
                        .clickable(onClickLabel = "Expandir barra") { hudExpanded = true }
                        .semantics { contentDescription = "Expandir barra" },
                    contentAlignment = Alignment.TopCenter
                ) {
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopCenter)
                            .padding(top = 3.dp)
                            .fillMaxWidth()
                            .height(2.dp)
                            .background(SltColors.AccentOrange.copy(alpha = 0.85f), RoundedCornerShape(2.dp))
                    )
                }

                Surface(
                    color = SltColors.BgCard.copy(alpha = 0.52f),
                    shape = CircleShape,
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 2.dp, end = 6.dp)
                ) {
                    IconButton(onClick = { rotateScreen() }, modifier = Modifier.size(38.dp)) {
                        Icon(
                            imageVector = Icons.Filled.ScreenRotation,
                            contentDescription = "Girar tela",
                            tint = SltColors.AccentOrange,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            } else {
                Surface(
                    color = SltColors.BgCard.copy(alpha = 0.90f),
                    shape = RoundedCornerShape(18.dp),
                    modifier = Modifier.border(1.dp, SltColors.Border, RoundedCornerShape(18.dp))
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 6.dp, vertical = 3.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            HudChip(
                                label = "${sessionState.fps} FPS",
                                active = false,
                                onClick = { }
                            )

                            // Input mode switch (Direct Touch vs Trackpad)
                            HudIconButton(
                                onClick = {
                                    inputMode = if (inputMode == InputMode.DIRECT_TOUCH) InputMode.TRACKPAD else InputMode.DIRECT_TOUCH
                                    dragLock = false
                                },
                                icon = {
                                    Icon(
                                        imageVector = if (inputMode == InputMode.DIRECT_TOUCH) Icons.Filled.TouchApp else Icons.Filled.Mouse,
                                        contentDescription = "Alternar modo Toque/Trackpad",
                                        tint = SltColors.AccentOrange
                                    )
                                }
                            )

                            // Drag lock toggle (for selecting text / moving windows in Direct Touch)
                            if (inputMode == InputMode.DIRECT_TOUCH) {
                                HudIconButton(
                                    onClick = { dragLock = !dragLock },
                                    icon = {
                                        Icon(
                                            imageVector = Icons.Filled.OpenWith,
                                            contentDescription = "Modo arrastar",
                                            tint = if (dragLock) SltColors.OkGreen else SltColors.TextSecondary
                                        )
                                    }
                                )
                            }

                            // Virtual Keyboard toggle (manual only)
                            HudIconButton(
                                onClick = {
                                    if (showKeyboardBar) closeSoftKeyboard() else openSoftKeyboard()
                                },
                                icon = {
                                    Icon(
                                        imageVector = Icons.Filled.Keyboard,
                                        contentDescription = "Teclado virtual",
                                        tint = if (showKeyboardBar) SltColors.AccentOrange else SltColors.TextPrimary
                                    )
                                }
                            )

                            // Zoom controls (- / reset / +)
                            HudIconButton(
                                onClick = { applyZoom(zoom - 0.5f) },
                                icon = { Icon(Icons.Filled.ZoomOut, contentDescription = "Diminuir zoom", tint = SltColors.TextPrimary) }
                            )
                            HudChip(
                                label = "${(zoom * 100).roundToInt()}%",
                                active = zoom > 1.01f,
                                onClick = { applyZoom(1f) }
                            )
                            HudIconButton(
                                onClick = { applyZoom(zoom + 0.5f) },
                                icon = { Icon(Icons.Filled.ZoomIn, contentDescription = "Aumentar zoom", tint = SltColors.TextPrimary) }
                            )
                            HudChip(
                                label = if (fillScreen) "Preencher" else "Tela inteira",
                                active = fillScreen,
                                onClick = {
                                    fillScreen = !fillScreen
                                    zoom = 1f
                                    panX = 0f
                                    panY = 0f
                                }
                            )

                            // Fullscreen toggle
                            HudIconButton(
                                onClick = { fullscreen = !fullscreen },
                                icon = {
                                    Icon(
                                        imageVector = if (fullscreen) Icons.Filled.FullscreenExit else Icons.Filled.Fullscreen,
                                        contentDescription = "Tela cheia",
                                        tint = if (fullscreen) SltColors.AccentOrange else SltColors.TextPrimary
                                    )
                                }
                            )

                            // Monitor switcher (if multi-monitor)
                            if (sessionState.monitors.size > 1) {
                                HudIconButton(
                                    onClick = {
                                        val list = sessionState.monitors
                                        val curIdx = list.indexOfFirst { it.id == sessionState.activeMonitor }.coerceAtLeast(0)
                                        val nextMon = list[(curIdx + 1) % list.size]
                                        client.sendStreamConfig(monitor = nextMon.id)
                                    },
                                    icon = { Icon(Icons.Filled.DesktopWindows, contentDescription = "Trocar monitor", tint = SltColors.TextPrimary) }
                                )
                            }

                            // Quality preset cycle (Rápida / Balanceada / Alta)
                            HudIconButton(
                                onClick = {
                                    qualityPreset = (qualityPreset + 1) % 3
                                    when (qualityPreset) {
                                        0 -> client.sendStreamConfig(quality = 50, fps = 30, scale = 0.65)
                                        1 -> client.sendStreamConfig(quality = 72, fps = 24, scale = 0.85)
                                        2 -> client.sendStreamConfig(quality = 88, fps = 20, scale = 1.0)
                                    }
                                },
                                icon = { Icon(Icons.Filled.Tune, contentDescription = "Qualidade do vídeo", tint = SltColors.TextPrimary) }
                            )

                            // Disconnect
                            HudIconButton(
                                onClick = {
                                    closeSoftKeyboard()
                                    onDisconnect()
                                },
                                icon = { Icon(Icons.Filled.Close, contentDescription = "Desconectar", tint = SltColors.DangerRed) }
                            )
                        }

                        // Rotate pinned outside horizontal scroll: always visible when bar is expanded
                        HudIconButton(
                            onClick = { rotateScreen() },
                            icon = {
                                Icon(
                                    imageVector = Icons.Filled.ScreenRotation,
                                    contentDescription = "Girar tela",
                                    tint = SltColors.AccentOrange
                                )
                            }
                        )
                        HudIconButton(
                            onClick = { hudExpanded = false },
                            icon = {
                                Icon(
                                    imageVector = Icons.Filled.KeyboardArrowUp,
                                    contentDescription = "Retrair barra",
                                    tint = SltColors.AccentOrange
                                )
                            }
                        )
                    }
                }
            }
        }

        // Special Keys Strip above soft keyboard
        AnimatedVisibility(
            visible = showKeyboardBar,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .imePadding()
                .then(if (!fullscreen) Modifier.navigationBarsPadding() else Modifier)
        ) {
            Surface(
                color = SltColors.BgCard.copy(alpha = 0.96f),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, SltColors.Border)
            ) {
                Row(
                    modifier = Modifier
                        .horizontalScroll(rememberScrollState())
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    KeyPill("Esc") { client.sendSpecialKey("ESC") }
                    KeyPill("Tab") { client.sendSpecialKey("TAB") }
                    KeyPill("Ctrl", active = modCtrl) { modCtrl = !modCtrl }
                    KeyPill("Alt", active = modAlt) { modAlt = !modAlt }
                    KeyPill("Shift", active = modShift) { modShift = !modShift }
                    KeyPill("Win") { client.sendSpecialKey("WIN") }
                    KeyPill("Copiar") { client.sendKeyCombo("CTRL", "C") }
                    KeyPill("Colar") { client.sendKeyCombo("CTRL", "V") }
                    KeyPill("Desfazer") { client.sendKeyCombo("CTRL", "Z") }
                    KeyPill("Alt+Tab") { client.sendKeyCombo("ALT", "TAB") }
                    KeyPill("←") { client.sendSpecialKey("LEFT", ctrl = modCtrl, alt = modAlt, shift = modShift) }
                    KeyPill("↑") { client.sendSpecialKey("UP", ctrl = modCtrl, alt = modAlt, shift = modShift) }
                    KeyPill("↓") { client.sendSpecialKey("DOWN", ctrl = modCtrl, alt = modAlt, shift = modShift) }
                    KeyPill("→") { client.sendSpecialKey("RIGHT", ctrl = modCtrl, alt = modAlt, shift = modShift) }
                    KeyPill("Del") { client.sendSpecialKey("DEL") }
                    KeyPill("Enter") { client.sendSpecialKey("ENTER") }
                    KeyPill("Fechar ✕") { closeSoftKeyboard() }
                }
            }
        }
    }
}

@Composable
private fun HudIconButton(onClick: () -> Unit, icon: @Composable () -> Unit) {
    IconButton(onClick = onClick, modifier = Modifier.size(40.dp)) {
        Box(modifier = Modifier.size(21.dp), contentAlignment = Alignment.Center) {
            icon()
        }
    }
}

@Composable
private fun HudChip(label: String, active: Boolean, onClick: () -> Unit) {
    Surface(
        color = if (active) SltColors.AccentOrange else SltColors.BgCardAlt,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
            color = if (active) SltColors.BgDeep else SltColors.TextPrimary,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold
        )
    }
}

@Composable
private fun KeyPill(label: String, active: Boolean = false, onClick: () -> Unit) {
    Surface(
        color = if (active) SltColors.AccentOrange else SltColors.BgCardAlt,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier
            .border(1.dp, if (active) SltColors.AccentOrange else SltColors.Border, RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
    ) {
        Text(
            text = label,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
            color = if (active) SltColors.BgDeep else SltColors.TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold
        )
    }
}

private class RemoteImeEditText(
    context: Context,
    private val onCommitText: (String) -> Unit,
    private val onSpecialKey: (String) -> Unit
) : EditText(context) {

    init {
        isFocusable = false
        isFocusableInTouchMode = false
        alpha = 0f
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_ACTION_NONE
    }

    override fun onCreateInputConnection(outAttrs: EditorInfo): InputConnection {
        outAttrs.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        outAttrs.imeOptions = EditorInfo.IME_FLAG_NO_FULLSCREEN or EditorInfo.IME_ACTION_NONE
        val base = super.onCreateInputConnection(outAttrs)
        return object : InputConnectionWrapper(base, true) {
            override fun commitText(text: CharSequence?, newCursorPosition: Int): Boolean {
                val str = text?.toString().orEmpty()
                if (str.isNotEmpty()) {
                    onCommitText(str)
                }
                return true
            }

            override fun deleteSurroundingText(beforeLength: Int, afterLength: Int): Boolean {
                repeat(beforeLength.coerceAtLeast(1)) {
                    onSpecialKey("BACKSPACE")
                }
                return true
            }

            override fun sendKeyEvent(event: KeyEvent): Boolean {
                if (event.action == KeyEvent.ACTION_DOWN) {
                    when (event.keyCode) {
                        KeyEvent.KEYCODE_DEL -> {
                            onSpecialKey("BACKSPACE")
                            return true
                        }
                        KeyEvent.KEYCODE_ENTER -> {
                            onSpecialKey("ENTER")
                            return true
                        }
                        KeyEvent.KEYCODE_TAB -> {
                            onSpecialKey("TAB")
                            return true
                        }
                        else -> {
                            val ch = event.unicodeChar
                            if (ch != 0) {
                                onCommitText(ch.toChar().toString())
                                return true
                            }
                        }
                    }
                }
                return super.sendKeyEvent(event)
            }
        }
    }
}
