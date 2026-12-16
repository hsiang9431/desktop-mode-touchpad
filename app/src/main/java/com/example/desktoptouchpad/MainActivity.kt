package com.example.desktoptouchpad

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.view.Display
import android.view.MotionEvent
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.desktoptouchpad.gesture.GestureController
import com.example.desktoptouchpad.overlay.CursorOverlayManager
import com.example.desktoptouchpad.overlay.ExternalDisplayInfo
import com.example.desktoptouchpad.service.TouchpadAccessibilityService
import com.example.desktoptouchpad.ui.PhoneKeyboardRelayBar
import com.example.desktoptouchpad.ui.ProminentDisclosureDialog
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.delay

private val OledDimColorScheme = darkColorScheme(
    primary = Color(0xFF89B4FA),
    onPrimary = Color(0xFF09090E),
    secondary = Color(0xFF7F849C),
    background = Color.Black,
    surface = Color(0xFF09090E),
    onSurface = Color(0xFF9399B2),
    surfaceVariant = Color(0xFF181825),
    onSurfaceVariant = Color(0xFF6C7086),
    outline = Color(0xFF313244),
)

class MainActivity : ComponentActivity() {

    private val gestureController = GestureController()
    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var displayManager: DisplayManager

    private var canSuppressFocusOnInput: Boolean = false
    private var isTouchDown: Boolean = false
    private var isInputActivityActive: Boolean = false
    private var appliedWindowFocusable: Boolean = true
    private var desiredKeepScreenOn: Boolean = false
    private var isActivityStarted: Boolean = false
    private var isScreenOffReceiverRegistered: Boolean = false

    private val clearInputActivityRunnable: Runnable = Runnable {
        if (isDestroyed || isFinishing) return@Runnable
        if (isTouchDown ||
            TouchpadAccessibilityService.isDragging.value ||
            TouchpadAccessibilityService.instance?.hasActiveContinuousGesture() == true
        ) {
            mainHandler.postDelayed(clearInputActivityRunnable, INPUT_IDLE_CLEAR_DELAY_MS)
            return@Runnable
        }
        isInputActivityActive = false
        syncWindowFlagsIfInteractive()
    }

    private val serviceUnplugCallback: () -> Unit = {
        onExternalDisplayDisconnected()
    }

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) {
            if (CursorOverlayManager.hasConnectedExternalDisplay(displayManager)) {
                syncWindowFlagsIfInteractive()
            }
        }

        override fun onDisplayRemoved(displayId: Int) {
            if (displayId != Display.DEFAULT_DISPLAY &&
                !CursorOverlayManager.hasConnectedExternalDisplay(displayManager)
            ) {
                onExternalDisplayDisconnected()
            }
        }

        override fun onDisplayChanged(displayId: Int) {
            if (CursorOverlayManager.hasConnectedExternalDisplay(displayManager)) {
                syncWindowFlagsIfInteractive()
            }
        }
    }

    private val screenOffReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF) {
                // Guarantee phone window focusability and soft keyboard showMode are restored
                // immediately as the screen turns off so Keyguard/lockscreen is never blocked.
                restoreNormalPhoneWindowFlags()
                TouchpadAccessibilityService.setMainActivityStarted(false)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        isActivityStarted = true
        TouchpadAccessibilityService.setMainActivityStarted(true)
        syncWindowFlagsIfInteractive()
    }

    override fun onResume() {
        super.onResume()
        syncWindowFlagsIfInteractive()
    }

    override fun onPause() {
        val powerManager = getSystemService(PowerManager::class.java)
        val keyguardManager = getSystemService(KeyguardManager::class.java)
        if (powerManager?.isInteractive == false || keyguardManager?.isKeyguardLocked == true) {
            restoreNormalPhoneWindowFlags()
            TouchpadAccessibilityService.setMainActivityStarted(false)
        }
        super.onPause()
    }

    override fun onStop() {
        isActivityStarted = false
        restoreNormalPhoneWindowFlags()
        if (!isChangingConfigurations) {
            TouchpadAccessibilityService.setMainActivityStarted(false)
        }
        super.onStop()
    }

    override fun onDestroy() {
        mainHandler.removeCallbacks(clearInputActivityRunnable)
        if (::displayManager.isInitialized) {
            runCatching { displayManager.unregisterDisplayListener(displayListener) }
        }
        if (isScreenOffReceiverRegistered) {
            isScreenOffReceiverRegistered = false
            runCatching { unregisterReceiver(screenOffReceiver) }
        }
        if (TouchpadAccessibilityService.onExternalDisplayUnpluggedListener === serviceUnplugCallback) {
            TouchpadAccessibilityService.onExternalDisplayUnpluggedListener = null
        }
        restoreNormalPhoneWindowFlags()
        super.onDestroy()
    }

    override fun dispatchTouchEvent(ev: MotionEvent?): Boolean {
        when (ev?.actionMasked) {
            MotionEvent.ACTION_DOWN,
            MotionEvent.ACTION_POINTER_DOWN,
            MotionEvent.ACTION_MOVE,
            -> {
                isTouchDown = true
                TouchpadAccessibilityService.instance?.setTouchActive(true)
                onActiveInputDetected()
            }
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL,
            -> {
                isTouchDown = false
                TouchpadAccessibilityService.instance?.setTouchActive(false)
                scheduleClearInputActivityIfNeeded()
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent?): Boolean {
        when (ev?.actionMasked) {
            MotionEvent.ACTION_SCROLL,
            MotionEvent.ACTION_BUTTON_PRESS,
            MotionEvent.ACTION_BUTTON_RELEASE,
            MotionEvent.ACTION_HOVER_MOVE,
            -> {
                TouchpadAccessibilityService.instance?.notifyCursorUserActivity()
                onActiveInputDetected()
                if (!isTouchDown) {
                    scheduleClearInputActivityIfNeeded()
                }
            }
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        gestureController.attachContext(this)

        displayManager = getSystemService(DisplayManager::class.java)
        displayManager.registerDisplayListener(displayListener, mainHandler)
        TouchpadAccessibilityService.onExternalDisplayUnpluggedListener = serviceUnplugCallback

        registerReceiver(screenOffReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
        isScreenOffReceiverRegistered = true

        setContent {
            MaterialTheme(colorScheme = OledDimColorScheme) {
                TouchpadScreen(
                    gestureController = gestureController,
                    onSetKeepScreenOn = { keepOn ->
                        desiredKeepScreenOn = keepOn
                        applyKeepScreenOn(keepOn)
                    },
                    onSetAllowNonFocusableOnInput = { allowed ->
                        canSuppressFocusOnInput = allowed
                        if (!allowed) {
                            clearInputActivityState()
                        } else if (isTouchDown) {
                            mainHandler.removeCallbacks(clearInputActivityRunnable)
                            isInputActivityActive = true
                        }
                        if (isActivityStarted) {
                            syncWindowFlagsIfInteractive()
                        }
                    },
                    onOpenSettings = {
                        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    },
                    onSetPortraitOrientationLock = { locked ->
                        runCatching {
                            requestedOrientation = if (locked) {
                                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                            } else {
                                ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                            }
                        }
                    },
                )
            }
        }
    }

    private fun onExternalDisplayDisconnected() {
        if (CursorOverlayManager.hasConnectedExternalDisplay(displayManager)) return
        restoreNormalPhoneWindowFlags()
        runCatching {
            val imm = getSystemService(InputMethodManager::class.java)
            imm?.hideSoftInputFromWindow(window.decorView.windowToken, 0)
        }
        TouchpadAccessibilityService.instance?.dismissKeyboardSession()
        TouchpadAccessibilityService.instance?.syncSoftKeyboardMode()
    }

    private fun onActiveInputDetected() {
        if (!canSuppressFocusOnInput) return
        mainHandler.removeCallbacks(clearInputActivityRunnable)
        if (!isInputActivityActive) {
            isInputActivityActive = true
            syncWindowFlagsIfInteractive()
        }
    }

    private fun scheduleClearInputActivityIfNeeded() {
        if (!isInputActivityActive) return
        mainHandler.removeCallbacks(clearInputActivityRunnable)
        mainHandler.postDelayed(clearInputActivityRunnable, INPUT_IDLE_CLEAR_DELAY_MS)
    }

    private fun clearInputActivityState() {
        isTouchDown = false
        TouchpadAccessibilityService.instance?.setTouchActive(false)
        isInputActivityActive = false
        mainHandler.removeCallbacks(clearInputActivityRunnable)
    }

    private fun applyWindowFocusable(focusable: Boolean) {
        if (appliedWindowFocusable != focusable) {
            appliedWindowFocusable = focusable
            if (focusable) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            } else {
                window.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
            }
        }
    }

    private fun applyKeepScreenOn(keepOn: Boolean) {
        if (keepOn) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun restoreNormalPhoneWindowFlags() {
        clearInputActivityState()
        appliedWindowFocusable = true
        window.clearFlags(
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON,
        )
    }

    private fun syncWindowFlagsIfInteractive() {
        if (!isActivityStarted) return
        val powerManager = getSystemService(PowerManager::class.java)
        val keyguardManager = getSystemService(KeyguardManager::class.java)
        if (powerManager?.isInteractive == false || keyguardManager?.isKeyguardLocked == true) {
            restoreNormalPhoneWindowFlags()
            return
        }
        val shouldWindowBeFocusable = !(canSuppressFocusOnInput && isInputActivityActive)
        applyWindowFocusable(shouldWindowBeFocusable)
        applyKeepScreenOn(desiredKeepScreenOn)
    }

    companion object {
        /** Idle timeout after input ends before clearing FLAG_NOT_FOCUSABLE again. */
        private const val INPUT_IDLE_CLEAR_DELAY_MS = 600L
    }
}

@Composable
fun TouchpadScreen(
    gestureController: GestureController,
    onSetKeepScreenOn: (Boolean) -> Unit,
    onSetAllowNonFocusableOnInput: (Boolean) -> Unit,
    onOpenSettings: () -> Unit,
    onSetPortraitOrientationLock: (Boolean) -> Unit = {},
) {
    val isServiceActive by TouchpadAccessibilityService.isConnected.collectAsState()
    val externalDisplay by TouchpadAccessibilityService.externalDisplay.collectAsState()
    val isDragging by TouchpadAccessibilityService.isDragging.collectAsState()
    val textSession by TouchpadAccessibilityService.textSession.collectAsState()

    var showDisclosure by remember { mutableStateOf(false) }
    var showOptions by remember { mutableStateOf(false) }
    var sensitivity by remember { mutableFloatStateOf(gestureController.sensitivity) }
    var tapHoldDelayMs by remember { mutableLongStateOf(gestureController.tapHoldDelayMs) }
    var naturalScrolling by remember { mutableStateOf(gestureController.naturalScrolling) }
    var threeFingerGesturesEnabled by remember {
        mutableStateOf(gestureController.threeFingerGesturesEnabled)
    }
    var mediaControlEnabled by remember {
        mutableStateOf(gestureController.mediaControlEnabled)
    }
    var isMediaControlActive by remember {
        mutableStateOf(false)
    }
    var autoHideCursorEnabled by remember {
        mutableStateOf(gestureController.autoHideCursorEnabled)
    }
    var autoHideCursorDelaySeconds by remember {
        mutableIntStateOf(gestureController.autoHideCursorDelaySeconds)
    }
    var touchpadRotationDegrees by remember {
        mutableIntStateOf(gestureController.touchpadRotationDegrees)
    }
    var rotateIconTargetDegrees by remember {
        mutableFloatStateOf(gestureController.touchpadRotationDegrees.toFloat())
    }

    val isDesktopReady = isServiceActive && externalDisplay != null
    val activeTextSession = textSession
    val isKeyboardRelayVisible = isDesktopReady && activeTextSession != null

    // Keep FLAG_NOT_FOCUSABLE cleared when idle, and only allow setting it during active touchpad
    // input when Desktop Mode is ready and neither Gboard relay nor a dialog needs phone focus.
    val allowNonFocusableOnInput = isDesktopReady && !isKeyboardRelayVisible && !showDisclosure

    SideEffect {
        onSetAllowNonFocusableOnInput(allowNonFocusableOnInput)
    }

    DisposableEffect(Unit) {
        onDispose {
            onSetAllowNonFocusableOnInput(false)
        }
    }

    DisposableEffect(isDesktopReady) {
        onSetKeepScreenOn(isDesktopReady)
        onDispose { onSetKeepScreenOn(false) }
    }

    val isTouchpadRotated = touchpadRotationDegrees != 0
    DisposableEffect(isTouchpadRotated) {
        onSetPortraitOrientationLock(isTouchpadRotated)
        onDispose {
            if (isTouchpadRotated) {
                onSetPortraitOrientationLock(false)
            }
        }
    }

    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current
    val windowSize = LocalWindowInfo.current.containerSize
    val rootView = LocalView.current

    val nonImeSafeInsets = WindowInsets.systemBars.union(WindowInsets.displayCutout)
    val safeTopDp = with(density) { nonImeSafeInsets.getTop(this).toDp() }
    val safeStartDp = with(density) { nonImeSafeInsets.getLeft(this, layoutDirection).toDp() }
    val safeEndDp = with(density) { nonImeSafeInsets.getRight(this, layoutDirection).toDp() }
    val navBottomPx = nonImeSafeInsets.getBottom(density)
    val liveImeBottomPx = WindowInsets.ime.getBottom(density)
    val minRealKeyboardPx = navBottomPx + with(density) { 80.dp.roundToPx() }

    val fallbackKeyboardBottomPx = remember(windowSize.height, navBottomPx, density) {
        with(density) {
            val estimatedBodyPx = (windowSize.height * 0.34f)
                .roundToInt()
                .coerceIn(260.dp.roundToPx(), 330.dp.roundToPx())
            navBottomPx + estimatedBodyPx
        }
    }

    var reservedImeBottomPx by remember {
        val persisted = gestureController.getCachedKeyboardBottomPx()
        mutableIntStateOf(if (persisted > minRealKeyboardPx) persisted else fallbackKeyboardBottomPx)
    }

    if (liveImeBottomPx > reservedImeBottomPx && liveImeBottomPx > minRealKeyboardPx) {
        reservedImeBottomPx = liveImeBottomPx
        gestureController.setCachedKeyboardBottomPx(liveImeBottomPx)
    }

    LaunchedEffect(liveImeBottomPx) {
        if (liveImeBottomPx > minRealKeyboardPx) {
            delay(180.milliseconds)
            reservedImeBottomPx = liveImeBottomPx
            gestureController.setCachedKeyboardBottomPx(liveImeBottomPx)
        }
    }

    var showPhoneKeyboardAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = Color.Black
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .padding(
                        start = safeStartDp + 12.dp,
                        top = safeTopDp + 8.dp,
                        end = safeEndDp + 12.dp,
                        bottom = 8.dp,
                    )
            ) {
                val compactKeyboardHeight = isKeyboardRelayVisible && maxHeight < 270.dp
                val optionsPanelMaxHeight = (maxHeight * 0.6f).coerceAtLeast(140.dp)

                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    if (!compactKeyboardHeight) {
                        StatusHeaderCard(
                            isServiceActive = isServiceActive,
                            externalDisplay = externalDisplay,
                            showOptions = showOptions,
                            mediaControlEnabled = mediaControlEnabled,
                            isMediaControlActive = isMediaControlActive,
                            touchpadRotationDegrees = touchpadRotationDegrees,
                            rotateIconTargetDegrees = rotateIconTargetDegrees,
                            onEnableServiceClick = { showDisclosure = true },
                            onCenterCursor = { gestureController.onCenterCursor() },
                            onToggleMediaControl = { isMediaControlActive = !isMediaControlActive },
                            onToggleOptions = { showOptions = !showOptions },
                            onRotateTouchpad = {
                                touchpadRotationDegrees = gestureController.rotateTouchpadClockwise()
                                rotateIconTargetDegrees += 90f
                            }
                        )

                        if (showOptions && !isKeyboardRelayVisible) {
                            Spacer(modifier = Modifier.height(8.dp))
                            TouchpadOptionsPanel(
                                modifier = Modifier.heightIn(max = optionsPanelMaxHeight),
                                sensitivity = sensitivity,
                                tapHoldDelayMs = tapHoldDelayMs,
                                naturalScrolling = naturalScrolling,
                                threeFingerGesturesEnabled = threeFingerGesturesEnabled,
                                mediaControlEnabled = mediaControlEnabled,
                                autoHideCursorEnabled = autoHideCursorEnabled,
                                autoHideCursorDelaySeconds = autoHideCursorDelaySeconds,
                                onSensitivityChange = { value ->
                                    sensitivity = value
                                    gestureController.sensitivity = value
                                },
                                onTapHoldDelayChange = { valueMs ->
                                    tapHoldDelayMs = valueMs
                                    gestureController.tapHoldDelayMs = valueMs
                                },
                                onNaturalScrollingChange = { enabled ->
                                    naturalScrolling = enabled
                                    gestureController.naturalScrolling = enabled
                                },
                                onThreeFingerGesturesChange = { enabled ->
                                    threeFingerGesturesEnabled = enabled
                                    gestureController.threeFingerGesturesEnabled = enabled
                                },
                                onMediaControlEnabledChange = { enabled ->
                                    mediaControlEnabled = enabled
                                    gestureController.mediaControlEnabled = enabled
                                    if (!enabled) {
                                        isMediaControlActive = false
                                    }
                                },
                                onAutoHideCursorEnabledChange = { enabled ->
                                    autoHideCursorEnabled = enabled
                                    gestureController.autoHideCursorEnabled = enabled
                                },
                                onAutoHideCursorDelayChange = { seconds ->
                                    autoHideCursorDelaySeconds = seconds
                                    gestureController.autoHideCursorDelaySeconds = seconds
                                }
                            )
                        }

                        Spacer(modifier = Modifier.height(8.dp))
                    }

                    DeXTouchpadSurface(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        gestureController = gestureController,
                        isDesktopReady = isDesktopReady,
                        isDragging = isDragging,
                        threeFingerGesturesEnabled = threeFingerGesturesEnabled,
                        isMediaControlActive = mediaControlEnabled && isMediaControlActive,
                        touchpadRotationDegrees = touchpadRotationDegrees,
                        compactHint = isKeyboardRelayVisible
                    )

                    if (isKeyboardRelayVisible) {
                        Spacer(modifier = Modifier.height(8.dp))
                        PhoneKeyboardRelayBar(
                            session = activeTextSession,
                            oledSaverMode = true,
                            onDismissKeyboard = {
                                gestureController.onDismissKeyboard()
                            },
                            onRegisterShowKeyboard = { action ->
                                showPhoneKeyboardAction = action
                            },
                        )
                    }

                    if (!compactKeyboardHeight) {
                        Spacer(modifier = Modifier.height(8.dp))

                        TrackpadButtonBar(
                            enabled = isDesktopReady,
                            isDragging = isDragging,
                            isKeyboardOpen = isKeyboardRelayVisible,
                            gestureController = gestureController,
                            onPreparePhoneFocusForKeyboard = {
                                onSetAllowNonFocusableOnInput(false)
                            }
                        )
                    }
                }
            }

            if (isKeyboardRelayVisible) {
                val slotHeightPx = maxOf(reservedImeBottomPx, liveImeBottomPx, navBottomPx)
                val slotHeightDp = with(density) { slotHeightPx.toDp() }
                val navBottomDp = with(density) { navBottomPx.toDp() }
                val isKeyboardSlotUncovered =
                    liveImeBottomPx <= navBottomPx + with(density) { 24.dp.roundToPx() }

                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(slotHeightDp)
                        .padding(
                            start = safeStartDp + 12.dp,
                            end = safeEndDp + 12.dp,
                            bottom = navBottomDp + 8.dp,
                        ),
                    contentAlignment = Alignment.Center,
                ) {
                    if (isKeyboardSlotUncovered) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(16.dp))
                                .background(Color(0xFF050508))
                                .border(1.dp, Color(0xFF1E1E2E), RoundedCornerShape(16.dp))
                                .clickable {
                                    onSetAllowNonFocusableOnInput(false)
                                    rootView.performHapticFeedback(
                                        android.view.HapticFeedbackConstants.CLOCK_TICK,
                                    )
                                    showPhoneKeyboardAction?.invoke()
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = stringResource(R.string.keyboard_slot_tap_hint),
                                color = Color(0xFF6C7086),
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
            } else {
                val closedBottomDp = with(density) { maxOf(navBottomPx, liveImeBottomPx).toDp() }
                Spacer(modifier = Modifier.height(closedBottomDp))
            }
        }
    }

    if (showDisclosure) {
        ProminentDisclosureDialog(
            onConfirm = {
                showDisclosure = false
                onOpenSettings()
            },
            onDismiss = {
                showDisclosure = false
            }
        )
    }
}

@Composable
private fun StatusHeaderCard(
    isServiceActive: Boolean,
    externalDisplay: ExternalDisplayInfo?,
    showOptions: Boolean,
    mediaControlEnabled: Boolean,
    isMediaControlActive: Boolean,
    touchpadRotationDegrees: Int,
    rotateIconTargetDegrees: Float,
    onEnableServiceClick: () -> Unit,
    onCenterCursor: () -> Unit,
    onToggleMediaControl: () -> Unit,
    onToggleOptions: () -> Unit,
    onRotateTouchpad: () -> Unit
) {
    val isDesktopReady = isServiceActive && externalDisplay != null

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF09090E)),
        border = BorderStroke(1.dp, Color(0xFF1E1E2E))
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp)
                ) {
                    val statusText = when {
                        isServiceActive && externalDisplay != null -> stringResource(
                            R.string.service_status_active,
                            externalDisplay.name,
                            externalDisplay.width,
                            externalDisplay.height
                        )
                        isServiceActive -> stringResource(R.string.service_status_waiting_display)
                        else -> stringResource(R.string.service_status_inactive)
                    }
                    val statusColor = when {
                        isServiceActive && externalDisplay != null -> Color(0xFF6C7086)
                        isServiceActive -> Color(0xFFA6997A)
                        else -> Color(0xFFB86B82)
                    }

                    Text(
                        text = statusText,
                        fontSize = 12.sp,
                        color = statusColor,
                        fontWeight = FontWeight.Medium
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (mediaControlEnabled) {
                        SmallControlChip(
                            label = stringResource(R.string.btn_media_control),
                            active = isMediaControlActive,
                            enabled = true,
                            onClick = onToggleMediaControl
                        )
                    } else {
                        SmallControlChip(
                            label = stringResource(R.string.btn_center_cursor),
                            active = false,
                            enabled = isDesktopReady,
                            onClick = onCenterCursor
                        )
                    }
                    SmallControlChip(
                        label = stringResource(R.string.btn_settings),
                        active = showOptions,
                        enabled = true,
                        onClick = onToggleOptions
                    )
                    SmallIconControlChip(
                        iconRes = R.drawable.ic_rotate_touchpad,
                        contentDescription = stringResource(R.string.btn_rotate_touchpad),
                        active = touchpadRotationDegrees != 0,
                        iconRotationDegrees = rotateIconTargetDegrees,
                        onClick = onRotateTouchpad
                    )
                }
            }

            if (!isServiceActive) {
                Spacer(modifier = Modifier.height(10.dp))
                Button(
                    onClick = onEnableServiceClick,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF89B4FA))
                ) {
                    Text(
                        text = stringResource(R.string.enable_service_btn),
                        color = Color(0xFF09090E),
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
        }
    }
}

@Composable
private fun SmallControlChip(
    label: String,
    active: Boolean,
    enabled: Boolean,
    onClick: () -> Unit
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
        modifier = Modifier.height(32.dp),
        border = BorderStroke(
            1.dp,
            when {
                active -> Color(0xFF89B4FA)
                enabled -> Color(0xFF313244)
                else -> Color(0xFF1E1E2E)
            }
        ),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (active) Color(0x2689B4FA) else Color.Transparent,
            disabledContainerColor = Color.Transparent
        )
    ) {
        Text(
            text = label,
            fontSize = 11.sp,
            color = when {
                active -> Color(0xFF89B4FA)
                enabled -> Color(0xFF7F849C)
                else -> Color(0xFF45475A)
            }
        )
    }
}

@Composable
private fun SmallIconControlChip(
    iconRes: Int,
    contentDescription: String,
    active: Boolean,
    iconRotationDegrees: Float = 0f,
    onClick: () -> Unit
) {
    val animatedRotation by animateFloatAsState(
        targetValue = iconRotationDegrees,
        label = "rotateChipIcon"
    )
    OutlinedButton(
        onClick = onClick,
        contentPadding = PaddingValues(0.dp),
        modifier = Modifier.size(32.dp),
        border = BorderStroke(
            1.dp,
            if (active) Color(0xFF89B4FA) else Color(0xFF313244)
        ),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = if (active) Color(0x2689B4FA) else Color.Transparent
        )
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = contentDescription,
            modifier = Modifier
                .size(16.dp)
                .graphicsLayer { rotationZ = animatedRotation },
            tint = if (active) Color(0xFF89B4FA) else Color(0xFF7F849C)
        )
    }
}

@Composable
private fun TouchpadOptionsPanel(
    modifier: Modifier = Modifier,
    sensitivity: Float,
    tapHoldDelayMs: Long,
    naturalScrolling: Boolean,
    threeFingerGesturesEnabled: Boolean,
    mediaControlEnabled: Boolean,
    autoHideCursorEnabled: Boolean,
    autoHideCursorDelaySeconds: Int,
    onSensitivityChange: (Float) -> Unit,
    onTapHoldDelayChange: (Long) -> Unit,
    onNaturalScrollingChange: (Boolean) -> Unit,
    onThreeFingerGesturesChange: (Boolean) -> Unit,
    onMediaControlEnabledChange: (Boolean) -> Unit,
    onAutoHideCursorEnabledChange: (Boolean) -> Unit,
    onAutoHideCursorDelayChange: (Int) -> Unit
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Color(0xFF09090E)),
        border = BorderStroke(1.dp, Color(0xFF1E1E2E))
    ) {
        Column(
            modifier = Modifier
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.label_sensitivity),
                    color = Color(0xFF9399B2),
                    fontSize = 13.sp
                )
                Text(
                    text = "${"%.1f".format(sensitivity)}x",
                    color = Color(0xFF89B4FA),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            val sensitivitySliderState = rememberSliderState(
                value = sensitivity,
                trackRange = 0.6f..3.5f
            )
            Slider(
                state = sensitivitySliderState,
                onValueChange = { value ->
                    sensitivitySliderState.value = value
                    onSensitivityChange(value)
                }
            )

            Spacer(modifier = Modifier.height(2.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.label_tap_hold_delay),
                    color = Color(0xFF9399B2),
                    fontSize = 13.sp
                )
                Text(
                    text = "$tapHoldDelayMs ms",
                    color = Color(0xFF89B4FA),
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
            val tapHoldSliderState = rememberSliderState(
                value = tapHoldDelayMs.toFloat(),
                trackRange = GestureController.MIN_TAP_HOLD_DELAY_MS.toFloat()..
                    GestureController.MAX_TAP_HOLD_DELAY_MS.toFloat()
            )
            Slider(
                state = tapHoldSliderState,
                onValueChange = { rawValue ->
                    tapHoldSliderState.value = rawValue
                    val steppedMs = ((rawValue / 10f).roundToLong() * 10L).coerceIn(
                        GestureController.MIN_TAP_HOLD_DELAY_MS,
                        GestureController.MAX_TAP_HOLD_DELAY_MS
                    )
                    onTapHoldDelayChange(steppedMs)
                }
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.label_natural_scroll),
                    color = Color(0xFF9399B2),
                    fontSize = 13.sp
                )
                Switch(
                    checked = naturalScrolling,
                    onCheckedChange = onNaturalScrollingChange
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.label_three_finger_gestures),
                    color = Color(0xFF9399B2),
                    fontSize = 13.sp
                )
                Switch(
                    checked = threeFingerGesturesEnabled,
                    onCheckedChange = onThreeFingerGesturesChange
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.label_media_control_mode),
                    color = Color(0xFF9399B2),
                    fontSize = 13.sp
                )
                Switch(
                    checked = mediaControlEnabled,
                    onCheckedChange = onMediaControlEnabledChange
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.label_auto_hide_cursor),
                    color = Color(0xFF9399B2),
                    fontSize = 13.sp
                )
                Switch(
                    checked = autoHideCursorEnabled,
                    onCheckedChange = onAutoHideCursorEnabledChange
                )
            }

            if (autoHideCursorEnabled) {
                Spacer(modifier = Modifier.height(2.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.label_auto_hide_delay),
                        color = Color(0xFF9399B2),
                        fontSize = 13.sp
                    )
                    Text(
                        text = "$autoHideCursorDelaySeconds s",
                        color = Color(0xFF89B4FA),
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                val autoHideDelaySliderState = rememberSliderState(
                    value = autoHideCursorDelaySeconds.toFloat(),
                    steps = GestureController.MAX_AUTO_HIDE_CURSOR_DELAY_SECONDS -
                        GestureController.MIN_AUTO_HIDE_CURSOR_DELAY_SECONDS - 1,
                    trackRange = GestureController.MIN_AUTO_HIDE_CURSOR_DELAY_SECONDS.toFloat()..
                        GestureController.MAX_AUTO_HIDE_CURSOR_DELAY_SECONDS.toFloat()
                )
                Slider(
                    state = autoHideDelaySliderState,
                    onValueChange = { rawValue ->
                        autoHideDelaySliderState.value = rawValue
                        val seconds = rawValue.roundToInt().coerceIn(
                            GestureController.MIN_AUTO_HIDE_CURSOR_DELAY_SECONDS,
                            GestureController.MAX_AUTO_HIDE_CURSOR_DELAY_SECONDS
                        )
                        onAutoHideCursorDelayChange(seconds)
                    }
                )
            }
        }
    }
}

private fun rotateTouchpadDelta(delta: Offset, rotationDegrees: Int): Offset {
    return when (GestureController.normalizeRotationDegrees(rotationDegrees)) {
        90 -> Offset(x = delta.y, y = -delta.x)
        180 -> Offset(x = -delta.x, y = -delta.y)
        270 -> Offset(x = -delta.y, y = delta.x)
        else -> delta
    }
}

private fun Modifier.rotateTouchpadLayout(rotationDegrees: Int): Modifier =
    layout { measurable, constraints ->
        val normalized = GestureController.normalizeRotationDegrees(rotationDegrees)
        val swapDimensions = normalized == 90 || normalized == 270
        val childConstraints = if (swapDimensions) {
            Constraints(
                minWidth = constraints.minHeight,
                maxWidth = constraints.maxHeight,
                minHeight = constraints.minWidth,
                maxHeight = constraints.maxWidth
            )
        } else {
            constraints
        }
        val placeable = measurable.measure(childConstraints)
        if (swapDimensions) {
            layout(placeable.height, placeable.width) {
                placeable.placeWithLayer(
                    x = (placeable.height - placeable.width) / 2,
                    y = (placeable.width - placeable.height) / 2
                ) {
                    rotationZ = normalized.toFloat()
                }
            }
        } else {
            layout(placeable.width, placeable.height) {
                if (normalized == 0) {
                    placeable.place(0, 0)
                } else {
                    placeable.placeWithLayer(0, 0) {
                        rotationZ = normalized.toFloat()
                    }
                }
            }
        }
    }

private enum class TwoFingerGestureMode {
    NONE,
    SCROLL,
    PINCH,
}

private enum class MediaControlButton {
    VOLUME_UP,
    VOLUME_DOWN,
    PREVIOUS,
    NEXT,
    PLAY_PAUSE,
}

private const val MEDIA_WHEEL_MAX_RADIUS_DP = 112f
private const val MEDIA_WHEEL_MIN_MARGIN_DP = 16f
private const val MEDIA_WHEEL_INNER_RADIUS_RATIO = 0.36f

private fun computeMediaWheelOuterRadiusPx(
    widthPx: Float,
    heightPx: Float,
    maxRadiusPx: Float,
    minMarginPx: Float,
): Float {
    val minSide = minOf(widthPx, heightPx)
    return ((minSide * 0.5f) - minMarginPx).coerceAtMost(maxRadiusPx).coerceAtLeast(0f)
}

private fun hitTestMediaButton(
    touchPos: Offset,
    widthPx: Float,
    heightPx: Float,
    outerRadiusPx: Float,
    rotationDegrees: Int,
): MediaControlButton? {
    if (outerRadiusPx <= 0f) return null
    val center = Offset(widthPx * 0.5f, heightPx * 0.5f)
    val deltaFromCenter = touchPos - center
    val dist = hypot(deltaFromCenter.x, deltaFromCenter.y)
    if (dist > outerRadiusPx) return null

    val innerRadiusPx = outerRadiusPx * MEDIA_WHEEL_INNER_RADIUS_RATIO
    if (dist <= innerRadiusPx) {
        return MediaControlButton.PLAY_PAUSE
    }

    val local = rotateTouchpadDelta(deltaFromCenter, rotationDegrees)
    return if (abs(local.y) >= abs(local.x)) {
        if (local.y < 0f) MediaControlButton.VOLUME_UP else MediaControlButton.VOLUME_DOWN
    } else {
        if (local.x < 0f) MediaControlButton.PREVIOUS else MediaControlButton.NEXT
    }
}

@Composable
private fun DeXTouchpadSurface(
    modifier: Modifier,
    gestureController: GestureController,
    isDesktopReady: Boolean,
    isDragging: Boolean,
    threeFingerGesturesEnabled: Boolean,
    isMediaControlActive: Boolean,
    touchpadRotationDegrees: Int,
    compactHint: Boolean
) {
    val haptic = LocalHapticFeedback.current
    val view = LocalView.current
    val density = LocalDensity.current
    val currentTouchpadRotationDegrees by rememberUpdatedState(touchpadRotationDegrees)
    val currentIsMediaControlActive by rememberUpdatedState(isMediaControlActive)
    var pressedMediaButton by remember { mutableStateOf<MediaControlButton?>(null) }

    LaunchedEffect(isMediaControlActive) {
        if (!isMediaControlActive) {
            pressedMediaButton = null
        }
    }

    val borderColor = when {
        isDragging -> Color(0xFF89B4FA)
        isDesktopReady -> Color(0xFF181825)
        else -> Color(0xFF313244)
    }

    BoxWithConstraints(
        modifier = modifier
            .clip(RoundedCornerShape(22.dp))
            .background(Color.Black)
            .border(1.5.dp, borderColor, RoundedCornerShape(22.dp))
            .pointerInput(gestureController) {
                val tapSlopPx = 8.dp.toPx()
                val scrollSlopPx = 6.dp.toPx()
                val pinchSlopPx = 12.dp.toPx()
                val minPinchFingerDistPx = 8.dp.toPx()
                val threeFingerSwipeThresholdPx = 44.dp.toPx()
                val multiFingerTapTimeoutMs = 230L
                val maxMediaRadiusPx = MEDIA_WHEEL_MAX_RADIUS_DP.dp.toPx()
                val minMediaMarginPx = MEDIA_WHEEL_MIN_MARGIN_DP.dp.toPx()

                awaitEachGesture {
                    val firstDown = awaitFirstDown(requireUnconsumed = false)
                    val initialPressed = currentEvent.changes.filter { it.pressed }
                    if (initialPressed.isNotEmpty()) {
                        initialPressed.forEach { it.consume() }
                    } else {
                        firstDown.consume()
                    }

                    val downPos = firstDown.position
                    val downTime = firstDown.uptimeMillis
                    val tapHoldDelayMs = gestureController.tapHoldDelayMs
                    val downMediaButton = if (
                        currentIsMediaControlActive &&
                        initialPressed.size <= 1 &&
                        !gestureController.isDragActive
                    ) {
                        val wheelRadiusPx = computeMediaWheelOuterRadiusPx(
                            widthPx = size.width.toFloat(),
                            heightPx = size.height.toFloat(),
                            maxRadiusPx = maxMediaRadiusPx,
                            minMarginPx = minMediaMarginPx,
                        )
                        hitTestMediaButton(
                            touchPos = downPos,
                            widthPx = size.width.toFloat(),
                            heightPx = size.height.toFloat(),
                            outerRadiusPx = wheelRadiusPx,
                            rotationDegrees = currentTouchpadRotationDegrees,
                        )
                    } else {
                        null
                    }
                    pressedMediaButton = downMediaButton

                    var lastEventTime = downTime
                    var maxPointerCount = initialPressed.size.coerceAtLeast(1)
                    var maxSingleFingerDisplacement = 0f
                    var maxTwoFingerPanFromStart = 0f
                    var maxTwoFingerSpanDelta = 0f
                    var totalThreeFingerDistance = 0f
                    var isMovingCursor = false
                    var isTapDragActive = false
                    var dragStartFailed = false
                    var dragPointerId = firstDown.id
                    var twoFingerMode = TwoFingerGestureMode.NONE
                    var pinchPointerId1 = firstDown.id
                    var pinchPointerId2 = firstDown.id
                    var threeFingerSwipeTriggered = false

                    var twoFingerStartCentroid: Offset? = if (initialPressed.size == 2) {
                        Offset(
                            x = (initialPressed[0].position.x + initialPressed[1].position.x) * 0.5f,
                            y = (initialPressed[0].position.y + initialPressed[1].position.y) * 0.5f,
                        )
                    } else {
                        null
                    }
                    var twoFingerStartSpan: Float = if (initialPressed.size == 2) {
                        (initialPressed[0].position - initialPressed[1].position).getDistance()
                    } else {
                        0f
                    }
                    var previousCentroid: Offset? = twoFingerStartCentroid
                    var threeFingerStartCentroid: Offset? = null

                    try {
                        while (true) {
                            val pendingHoldThresholdMs: Long? = when {
                                downMediaButton != null -> null
                                isTapDragActive ||
                                    dragStartFailed ||
                                    gestureController.isDragActive ||
                                    twoFingerMode != TwoFingerGestureMode.NONE -> null
                                maxPointerCount != 1 -> null
                                !isMovingCursor && maxSingleFingerDisplacement <= tapSlopPx -> tapHoldDelayMs
                                else -> null
                            }

                            val event = if (pendingHoldThresholdMs != null) {
                                val elapsed = (SystemClock.uptimeMillis() - downTime).coerceAtLeast(0L)
                                val remaining = pendingHoldThresholdMs - elapsed
                                if (remaining <= 0L) {
                                    null
                                } else {
                                    withTimeoutOrNull(remaining) {
                                        awaitPointerEvent(PointerEventPass.Main)
                                    }
                                }
                            } else {
                                awaitPointerEvent(PointerEventPass.Main)
                            }

                            if (event == null) {
                                // Finger remained stationary past the tap-and-hold threshold; start
                                // drag immediately and keep it active until all fingers lift.
                                if (!gestureController.isDragActive) {
                                    if (gestureController.onDragStart(GestureController.DragOwner.TOUCHPAD)) {
                                        isTapDragActive = true
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    } else {
                                        dragStartFailed = true
                                    }
                                } else {
                                    dragStartFailed = true
                                }
                                continue
                            }

                            val activeChanges = event.changes.filter { it.pressed }

                            if (activeChanges.isEmpty()) {
                                lastEventTime = event.changes.maxOfOrNull { it.uptimeMillis } ?: lastEventTime
                                event.changes.forEach { it.consume() }
                                break
                            }

                            val eventTime = activeChanges.maxOf { it.uptimeMillis }
                            val dtMs = (eventTime - lastEventTime).coerceAtLeast(4L)
                            lastEventTime = eventTime

                            if (isTapDragActive) {
                                // Once dragging, never end until every finger lifts from the touchpad.
                                val tracked = activeChanges.firstOrNull { it.id == dragPointerId }
                                    ?: activeChanges.first().also { dragPointerId = it.id }
                                if (tracked.previousPressed) {
                                    val delta = rotateTouchpadDelta(
                                        tracked.position - tracked.previousPosition,
                                        currentTouchpadRotationDegrees
                                    )
                                    val stepDist = hypot(delta.x, delta.y)
                                    if (stepDist > 0f) {
                                        gestureController.onMove(delta.x, delta.y, dtMs)
                                    }
                                }
                                event.changes.forEach { it.consume() }
                                continue
                            }

                            if (twoFingerMode == TwoFingerGestureMode.SCROLL) {
                                // Once scrolling, never end until every finger lifts from the touchpad.
                                val movingPointers = activeChanges.filter { it.previousPressed }
                                if (movingPointers.isNotEmpty()) {
                                    var sumDx = 0f
                                    var sumDy = 0f
                                    for (change in movingPointers) {
                                        sumDx += change.position.x - change.previousPosition.x
                                        sumDy += change.position.y - change.previousPosition.y
                                    }
                                    val avgDelta = Offset(
                                        x = sumDx / movingPointers.size,
                                        y = sumDy / movingPointers.size
                                    )
                                    val rotatedDelta = rotateTouchpadDelta(
                                        avgDelta,
                                        currentTouchpadRotationDegrees
                                    )
                                    if (hypot(rotatedDelta.x, rotatedDelta.y) > 0f) {
                                        gestureController.onTwoFingerScroll(
                                            rotatedDelta.x,
                                            rotatedDelta.y
                                        )
                                    }
                                }
                                event.changes.forEach { it.consume() }
                                continue
                            }

                            if (twoFingerMode == TwoFingerGestureMode.PINCH) {
                                // Once pinching, keep pinch active until every finger lifts from the touchpad.
                                if (activeChanges.size >= 2) {
                                    var p1 = activeChanges.firstOrNull { it.id == pinchPointerId1 }
                                    var p2 = activeChanges.firstOrNull {
                                        it.id == pinchPointerId2 && it.id != pinchPointerId1
                                    }
                                    if (p1 == null || p2 == null) {
                                        p1 = activeChanges[0]
                                        p2 = activeChanges[1]
                                        pinchPointerId1 = p1.id
                                        pinchPointerId2 = p2.id
                                    }
                                    if (p1.previousPressed && p2.previousPressed) {
                                        val prevSpan = (p1.previousPosition - p2.previousPosition).getDistance()
                                        val currSpan = (p1.position - p2.position).getDistance()
                                        if (prevSpan >= minPinchFingerDistPx && currSpan >= minPinchFingerDistPx) {
                                            val zoomFactor = (currSpan / prevSpan).coerceIn(0.70f, 1.42f)
                                            if (abs(zoomFactor - 1f) > 0.0015f) {
                                                gestureController.onPinchZoom(zoomFactor)
                                            }
                                        }
                                    }
                                }
                                event.changes.forEach { it.consume() }
                                continue
                            }

                            val pointerCount = activeChanges.size
                            if (pointerCount > maxPointerCount) {
                                maxPointerCount = pointerCount
                                previousCentroid = null
                                if (pressedMediaButton != null) {
                                    pressedMediaButton = null
                                }
                            }

                            if (pointerCount == 1 && maxPointerCount == 1) {
                                val change = activeChanges.first()
                                val delta = rotateTouchpadDelta(
                                    change.position - change.previousPosition,
                                    currentTouchpadRotationDegrees
                                )
                                val stepDist = hypot(delta.x, delta.y)
                                val displacementFromDown = hypot(
                                    change.position.x - downPos.x,
                                    change.position.y - downPos.y
                                )
                                if (displacementFromDown > maxSingleFingerDisplacement) {
                                    maxSingleFingerDisplacement = displacementFromDown
                                }

                                val heldDuration = eventTime - downTime

                                if (downMediaButton == null &&
                                    !gestureController.isDragActive &&
                                    !dragStartFailed &&
                                    !isMovingCursor &&
                                    maxSingleFingerDisplacement <= tapSlopPx &&
                                    heldDuration >= tapHoldDelayMs
                                ) {
                                    if (gestureController.onDragStart(GestureController.DragOwner.TOUCHPAD)) {
                                        isTapDragActive = true
                                        dragPointerId = change.id
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    } else {
                                        dragStartFailed = true
                                    }
                                }

                                if (maxSingleFingerDisplacement > tapSlopPx ||
                                    isMovingCursor ||
                                    isTapDragActive ||
                                    gestureController.isDragActive
                                ) {
                                    isMovingCursor = true
                                    if (pressedMediaButton != null) {
                                        pressedMediaButton = null
                                    }
                                    if (stepDist > 0f) {
                                        gestureController.onMove(delta.x, delta.y, dtMs)
                                    }
                                }
                            } else if (pointerCount >= 2 && !gestureController.isDragActive) {
                                if (pressedMediaButton != null) {
                                    pressedMediaButton = null
                                }
                                var sumX = 0f
                                var sumY = 0f
                                for (change in activeChanges) {
                                    sumX += change.position.x
                                    sumY += change.position.y
                                }
                                val currentCentroid = Offset(
                                    x = sumX / pointerCount,
                                    y = sumY / pointerCount
                                )

                                val prev = previousCentroid
                                if (pointerCount == 2 && maxPointerCount == 2) {
                                    val c1 = activeChanges[0]
                                    val c2 = activeChanges[1]
                                    val currentSpan = (c1.position - c2.position).getDistance()
                                    val startCentroid = twoFingerStartCentroid
                                    if (startCentroid == null) {
                                        twoFingerStartCentroid = currentCentroid
                                        twoFingerStartSpan = currentSpan
                                    } else {
                                        val panFromStart = (currentCentroid - startCentroid).getDistance()
                                        val spanDelta = abs(currentSpan - twoFingerStartSpan)
                                        if (panFromStart > maxTwoFingerPanFromStart) {
                                            maxTwoFingerPanFromStart = panFromStart
                                        }
                                        if (spanDelta > maxTwoFingerSpanDelta) {
                                            maxTwoFingerSpanDelta = spanDelta
                                        }

                                        if (spanDelta >= pinchSlopPx &&
                                            currentSpan >= minPinchFingerDistPx &&
                                            spanDelta > panFromStart * 1.15f
                                        ) {
                                            twoFingerMode = TwoFingerGestureMode.PINCH
                                            pinchPointerId1 = c1.id
                                            pinchPointerId2 = c2.id
                                            val prevSpan = if (c1.previousPressed && c2.previousPressed) {
                                                (c1.previousPosition - c2.previousPosition).getDistance()
                                            } else {
                                                twoFingerStartSpan
                                            }
                                            val initialFactor = if (prevSpan >= minPinchFingerDistPx) {
                                                val raw = (currentSpan / prevSpan).coerceIn(0.80f, 1.25f)
                                                if (abs(raw - 1f) > 0.005f) {
                                                    raw
                                                } else if (currentSpan > twoFingerStartSpan) {
                                                    1.03f
                                                } else {
                                                    0.97f
                                                }
                                            } else if (currentSpan > twoFingerStartSpan) {
                                                1.03f
                                            } else {
                                                0.97f
                                            }
                                            gestureController.onPinchStart(initialFactor)
                                        } else if (panFromStart >= scrollSlopPx &&
                                            panFromStart > spanDelta * 0.9f
                                        ) {
                                            twoFingerMode = TwoFingerGestureMode.SCROLL
                                            val initialScrollDelta = rotateTouchpadDelta(
                                                currentCentroid - startCentroid,
                                                currentTouchpadRotationDegrees
                                            )
                                            gestureController.onTwoFingerScrollStart(
                                                initialScrollDelta.x,
                                                initialScrollDelta.y
                                            )
                                        }
                                    }
                                } else if (pointerCount == 3 && maxPointerCount == 3) {
                                    val start3 = threeFingerStartCentroid
                                    if (start3 == null) {
                                        threeFingerStartCentroid = currentCentroid
                                    } else {
                                        if (prev != null) {
                                            val step3 = currentCentroid - prev
                                            totalThreeFingerDistance += hypot(step3.x, step3.y)
                                        }
                                        val totalDelta = rotateTouchpadDelta(
                                            currentCentroid - start3,
                                            currentTouchpadRotationDegrees
                                        )
                                        if (!threeFingerSwipeTriggered &&
                                            abs(totalDelta.y) >= threeFingerSwipeThresholdPx &&
                                            abs(totalDelta.y) > abs(totalDelta.x) * 1.2f
                                        ) {
                                            threeFingerSwipeTriggered = true
                                            val handled = if (totalDelta.y > 0f) {
                                                gestureController.onThreeFingerSwipeDown()
                                            } else {
                                                gestureController.onThreeFingerSwipeUp()
                                            }
                                            if (handled) {
                                                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                            }
                                        }
                                    }
                                }
                                previousCentroid = currentCentroid
                            }

                            event.changes.forEach { it.consume() }
                        }
                    } finally {
                        pressedMediaButton = null
                        if (isTapDragActive) {
                            gestureController.onDragEnd(GestureController.DragOwner.TOUCHPAD)
                        }
                        if (twoFingerMode == TwoFingerGestureMode.SCROLL) {
                            gestureController.onTwoFingerScrollEnd()
                        }
                        if (twoFingerMode == TwoFingerGestureMode.PINCH) {
                            gestureController.onPinchEnd()
                        }
                    }

                    val gestureDuration = (lastEventTime - downTime).coerceAtLeast(0L)

                    if (!isTapDragActive &&
                        twoFingerMode == TwoFingerGestureMode.NONE &&
                        !threeFingerSwipeTriggered &&
                        !gestureController.isDragActive
                    ) {
                        when (maxPointerCount) {
                            1 -> if (!isMovingCursor &&
                                !dragStartFailed &&
                                maxSingleFingerDisplacement <= tapSlopPx
                            ) {
                                if (downMediaButton != null && currentIsMediaControlActive) {
                                    val handled = when (downMediaButton) {
                                        MediaControlButton.VOLUME_UP -> gestureController.onMediaVolumeUp()
                                        MediaControlButton.VOLUME_DOWN -> gestureController.onMediaVolumeDown()
                                        MediaControlButton.PREVIOUS -> gestureController.onMediaPrevious()
                                        MediaControlButton.NEXT -> gestureController.onMediaNext()
                                        MediaControlButton.PLAY_PAUSE -> gestureController.onMediaPlayPause()
                                    }
                                    if (handled) {
                                        view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                                    }
                                } else if (gestureDuration < tapHoldDelayMs) {
                                    if (gestureController.onTap()) {
                                        view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                                    }
                                }
                            }

                            2 -> if (maxTwoFingerPanFromStart <= tapSlopPx * 1.5f &&
                                maxTwoFingerSpanDelta <= pinchSlopPx &&
                                gestureDuration <= multiFingerTapTimeoutMs + 50L
                            ) {
                                if (gestureController.onSecondaryTap()) {
                                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                }
                            }

                            3 -> if (totalThreeFingerDistance <= tapSlopPx * 2.0f &&
                                gestureDuration <= multiFingerTapTimeoutMs + 80L
                            ) {
                                if (gestureController.onThreeFingerTap()) {
                                    view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                                }
                            }
                        }
                    }
                }
            },
        contentAlignment = Alignment.Center
    ) {
        val normalizedRotation = GestureController.normalizeRotationDegrees(touchpadRotationDegrees)
        if (isMediaControlActive) {
            val outerRadiusPx = computeMediaWheelOuterRadiusPx(
                widthPx = constraints.maxWidth.toFloat(),
                heightPx = constraints.maxHeight.toFloat(),
                maxRadiusPx = with(density) { MEDIA_WHEEL_MAX_RADIUS_DP.dp.toPx() },
                minMarginPx = with(density) { MEDIA_WHEEL_MIN_MARGIN_DP.dp.toPx() },
            )
            MediaControlWheel(
                outerRadiusPx = outerRadiusPx,
                rotationDegrees = normalizedRotation,
                pressedButton = pressedMediaButton,
            )
        } else {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = if (normalizedRotation == 90 || normalizedRotation == 270) {
                    Modifier
                        .rotateTouchpadLayout(normalizedRotation)
                        .padding(horizontal = 24.dp, vertical = 16.dp)
                } else {
                    Modifier
                        .rotateTouchpadLayout(normalizedRotation)
                        .padding(horizontal = 24.dp)
                }
            ) {
                Text(
                    text = stringResource(R.string.touchpad_title),
                    color = Color(0xFF45475A),
                    fontSize = if (compactHint) 12.sp else 14.sp,
                    fontWeight = FontWeight.Medium
                )
                if (!compactHint) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = stringResource(
                            if (threeFingerGesturesEnabled) {
                                R.string.touchpad_hint
                            } else {
                                R.string.touchpad_hint_no_three_finger
                            }
                        ),
                        color = Color(0xFF313244),
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                        textAlign = TextAlign.Center
                    )
                }
            }
        }
    }
}

@Composable
private fun MediaControlWheel(
    outerRadiusPx: Float,
    rotationDegrees: Int,
    pressedButton: MediaControlButton?,
) {
    if (outerRadiusPx <= 0f) return
    val density = LocalDensity.current
    val outerRadiusDp = with(density) { outerRadiusPx.toDp() }
    val diameterDp = outerRadiusDp * 2f
    val ringMidRadiusDp = outerRadiusDp * ((1f + MEDIA_WHEEL_INNER_RADIUS_RATIO) * 0.5f)
    val iconSizeDp = (outerRadiusDp * 0.22f).coerceIn(16.dp, 26.dp)
    val centerIconSizeDp = (outerRadiusDp * 0.24f).coerceIn(18.dp, 28.dp)

    val activeTint = Color(0xFF89B4FA)
    val idleTint = Color(0xFF7F849C)

    Box(
        modifier = Modifier
            .size(diameterDp)
            .graphicsLayer { rotationZ = rotationDegrees.toFloat() },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val strokePx = 1.5.dp.toPx()
            val dividerStrokePx = 1.2.dp.toPx()
            val rOuter = (size.minDimension * 0.5f) - (strokePx * 0.5f)
            if (rOuter <= 0f) return@Canvas
            val rInner = rOuter * MEDIA_WHEEL_INNER_RADIUS_RATIO
            val center = Offset(size.width * 0.5f, size.height * 0.5f)

            drawCircle(
                color = Color(0xFF07070C),
                radius = rOuter,
                center = center,
            )

            val sectorStartAngle: Float? = when (pressedButton) {
                MediaControlButton.VOLUME_UP -> -135f
                MediaControlButton.NEXT -> -45f
                MediaControlButton.VOLUME_DOWN -> 45f
                MediaControlButton.PREVIOUS -> 135f
                else -> null
            }

            val sectorPath = if (sectorStartAngle != null) {
                val outerRect = Rect(center = center, radius = rOuter)
                val innerRect = Rect(center = center, radius = rInner)
                Path().apply {
                    arcTo(
                        rect = outerRect,
                        startAngleDegrees = sectorStartAngle,
                        sweepAngleDegrees = 90f,
                        forceMoveTo = true,
                    )
                    arcTo(
                        rect = innerRect,
                        startAngleDegrees = sectorStartAngle + 90f,
                        sweepAngleDegrees = -90f,
                        forceMoveTo = false,
                    )
                    close()
                }
            } else {
                null
            }

            if (sectorPath != null) {
                drawPath(path = sectorPath, color = Color(0x2689B4FA))
            }

            val isCenterPressed = pressedButton == MediaControlButton.PLAY_PAUSE
            drawCircle(
                color = if (isCenterPressed) Color(0x2689B4FA) else Color(0xFF0C0C14),
                radius = rInner,
                center = center,
            )

            val diag = 0.70710677f
            val signs = arrayOf(
                1f to 1f,
                -1f to 1f,
                -1f to -1f,
                1f to -1f,
            )
            for ((sx, sy) in signs) {
                drawLine(
                    color = Color(0xFF1E1E2E),
                    start = Offset(center.x + sx * diag * rInner, center.y + sy * diag * rInner),
                    end = Offset(center.x + sx * diag * rOuter, center.y + sy * diag * rOuter),
                    strokeWidth = dividerStrokePx,
                )
            }

            drawCircle(
                color = Color(0xFF232436),
                radius = rOuter,
                center = center,
                style = Stroke(width = strokePx),
            )

            if (sectorPath != null) {
                drawPath(
                    path = sectorPath,
                    color = Color(0xFF89B4FA),
                    style = Stroke(width = strokePx),
                )
            }

            drawCircle(
                color = if (isCenterPressed) Color(0xFF89B4FA) else Color(0xFF282A3E),
                radius = rInner,
                center = center,
                style = Stroke(width = strokePx),
            )
        }

        Icon(
            painter = painterResource(R.drawable.ic_media_volume_up),
            contentDescription = stringResource(R.string.cd_volume_up),
            modifier = Modifier
                .offset(y = -ringMidRadiusDp)
                .size(iconSizeDp),
            tint = if (pressedButton == MediaControlButton.VOLUME_UP) activeTint else idleTint,
        )
        Icon(
            painter = painterResource(R.drawable.ic_media_volume_down),
            contentDescription = stringResource(R.string.cd_volume_down),
            modifier = Modifier
                .offset(y = ringMidRadiusDp)
                .size(iconSizeDp),
            tint = if (pressedButton == MediaControlButton.VOLUME_DOWN) activeTint else idleTint,
        )
        Icon(
            painter = painterResource(R.drawable.ic_media_previous),
            contentDescription = stringResource(R.string.cd_media_previous),
            modifier = Modifier
                .offset(x = -ringMidRadiusDp)
                .size(iconSizeDp),
            tint = if (pressedButton == MediaControlButton.PREVIOUS) activeTint else idleTint,
        )
        Icon(
            painter = painterResource(R.drawable.ic_media_next),
            contentDescription = stringResource(R.string.cd_media_next),
            modifier = Modifier
                .offset(x = ringMidRadiusDp)
                .size(iconSizeDp),
            tint = if (pressedButton == MediaControlButton.NEXT) activeTint else idleTint,
        )
        Icon(
            painter = painterResource(R.drawable.ic_media_play_pause),
            contentDescription = stringResource(R.string.cd_media_play_pause),
            modifier = Modifier.size(centerIconSizeDp),
            tint = if (pressedButton == MediaControlButton.PLAY_PAUSE) activeTint else idleTint,
        )
    }
}

@Composable
private fun TrackpadButtonBar(
    enabled: Boolean,
    isDragging: Boolean,
    isKeyboardOpen: Boolean,
    gestureController: GestureController,
    onPreparePhoneFocusForKeyboard: () -> Unit
) {
    val haptic = LocalHapticFeedback.current
    val view = LocalView.current

    val buttonBg = Color(0xFF09090E)
    val buttonBorder = Color(0xFF1E1E2E)
    val textColor = if (enabled) Color(0xFF6C7086) else Color(0xFF313244)

    val keyboardBg = if (enabled && isKeyboardOpen) Color(0x2689B4FA) else buttonBg
    val keyboardBorder = if (enabled && isKeyboardOpen) Color(0xFF89B4FA) else buttonBorder
    val keyboardTextColor = if (enabled && isKeyboardOpen) Color(0xFF89B4FA) else textColor

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(50.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            modifier = Modifier
                .weight(1.22f)
                .fillMaxSize()
                .clip(RoundedCornerShape(14.dp))
                .background(if (isDragging) Color(0x2689B4FA) else buttonBg)
                .border(
                    1.dp,
                    if (isDragging) Color(0xFF89B4FA) else buttonBorder,
                    RoundedCornerShape(14.dp)
                )
                .pointerInput(enabled, gestureController) {
                    if (!enabled) return@pointerInput
                    val holdThresholdMs = 180L
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        down.consume()
                        val downTime = down.uptimeMillis
                        var holdDragStarted = false
                        var upTime = downTime

                        try {
                            while (true) {
                                val elapsed = (SystemClock.uptimeMillis() - downTime).coerceAtLeast(0L)
                                val remaining = holdThresholdMs - elapsed
                                if (remaining <= 0L) {
                                    if (gestureController.onDragStart(GestureController.DragOwner.CLICK_BUTTON)) {
                                        holdDragStarted = true
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    }
                                    break
                                }

                                val event = withTimeoutOrNull(remaining) {
                                    awaitPointerEvent(PointerEventPass.Main)
                                }
                                if (event == null) {
                                    if (gestureController.onDragStart(GestureController.DragOwner.CLICK_BUTTON)) {
                                        holdDragStarted = true
                                        haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                    }
                                    break
                                }

                                val pressed = event.changes.filter { it.pressed }
                                if (pressed.isEmpty()) {
                                    upTime = event.changes.maxOfOrNull { it.uptimeMillis } ?: upTime
                                    event.changes.forEach { it.consume() }
                                    if (upTime - downTime < holdThresholdMs) {
                                        if (gestureController.onTap()) {
                                            view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                                        }
                                    }
                                    return@awaitEachGesture
                                }

                                upTime = pressed.maxOf { it.uptimeMillis }
                                event.changes.forEach { it.consume() }
                            }

                            while (true) {
                                val event = awaitPointerEvent(PointerEventPass.Main)
                                val pressed = event.changes.filter { it.pressed }
                                event.changes.forEach { it.consume() }
                                if (pressed.isEmpty()) break
                            }
                        } finally {
                            if (holdDragStarted) {
                                gestureController.onDragEnd(GestureController.DragOwner.CLICK_BUTTON)
                            }
                        }
                    }
                },
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = stringResource(R.string.btn_left_click),
                color = textColor,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 1
            )
        }

        TrackpadActionButton(
            modifier = Modifier.weight(1.08f),
            label = stringResource(R.string.btn_right_click),
            enabled = enabled,
            backgroundColor = buttonBg,
            borderColor = buttonBorder,
            textColor = textColor,
            onClick = {
                if (gestureController.onSecondaryTap()) {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                }
            }
        )

        TrackpadActionButton(
            modifier = Modifier.weight(0.96f),
            label = stringResource(R.string.btn_keyboard),
            enabled = enabled,
            backgroundColor = keyboardBg,
            borderColor = keyboardBorder,
            textColor = keyboardTextColor,
            onClick = {
                if (isKeyboardOpen) {
                    gestureController.onDismissKeyboard()
                    view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                } else {
                    onPreparePhoneFocusForKeyboard()
                    if (gestureController.onRequestKeyboard()) {
                        view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                    }
                }
            }
        )

        TrackpadActionButton(
            modifier = Modifier.weight(0.72f),
            label = stringResource(R.string.btn_back),
            enabled = enabled,
            backgroundColor = buttonBg,
            borderColor = buttonBorder,
            textColor = textColor,
            onClick = {
                if (gestureController.onBack()) {
                    view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                }
            }
        )

        TrackpadActionButton(
            modifier = Modifier.weight(0.72f),
            label = stringResource(R.string.btn_home),
            enabled = enabled,
            backgroundColor = buttonBg,
            borderColor = buttonBorder,
            textColor = textColor,
            onClick = {
                if (gestureController.onHome()) {
                    view.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
                }
            }
        )
    }
}

@Composable
private fun TrackpadActionButton(
    modifier: Modifier,
    label: String,
    enabled: Boolean,
    backgroundColor: Color,
    borderColor: Color,
    textColor: Color,
    onClick: () -> Unit
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.fillMaxSize(),
        shape = RoundedCornerShape(14.dp),
        contentPadding = PaddingValues(horizontal = 4.dp),
        border = BorderStroke(1.dp, borderColor),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = backgroundColor,
            disabledContainerColor = backgroundColor
        )
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1
        )
    }
}
