package com.example.desktoptouchpad.gesture

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioManager
import android.os.SystemClock
import android.view.KeyEvent
import androidx.core.content.edit
import com.example.desktoptouchpad.service.TouchpadAccessibilityService
import kotlin.math.hypot
import kotlin.math.pow

class GestureController {

    private var appContext: Context? = null
    private var prefs: SharedPreferences? = null

    var sensitivity: Float = DEFAULT_SENSITIVITY
        set(value) {
            field = value
            prefs?.edit { putFloat(KEY_SENSITIVITY, value) }
        }

    var tapHoldDelayMs: Long = DEFAULT_TAP_HOLD_DELAY_MS
        set(value) {
            field = value.coerceIn(MIN_TAP_HOLD_DELAY_MS, MAX_TAP_HOLD_DELAY_MS)
            prefs?.edit { putLong(KEY_TAP_HOLD_DELAY_MS, field) }
        }

    var naturalScrolling: Boolean = DEFAULT_NATURAL_SCROLLING
        set(value) {
            field = value
            prefs?.edit { putBoolean(KEY_NATURAL_SCROLLING, value) }
        }

    var threeFingerGesturesEnabled: Boolean = DEFAULT_THREE_FINGER_GESTURES
        set(value) {
            field = value
            prefs?.edit { putBoolean(KEY_THREE_FINGER_GESTURES, value) }
        }

    var mediaControlEnabled: Boolean = DEFAULT_MEDIA_CONTROL_ENABLED
        set(value) {
            field = value
            prefs?.edit { putBoolean(KEY_MEDIA_CONTROL_ENABLED, value) }
        }

    var touchpadRotationDegrees: Int = DEFAULT_TOUCHPAD_ROTATION_DEGREES
        set(value) {
            val normalized = normalizeRotationDegrees(value)
            field = normalized
            prefs?.edit { putInt(KEY_TOUCHPAD_ROTATION_DEGREES, normalized) }
        }

    var autoHideCursorEnabled: Boolean = DEFAULT_AUTO_HIDE_CURSOR
        set(value) {
            field = value
            prefs?.edit { putBoolean(KEY_AUTO_HIDE_CURSOR, value) }
            TouchpadAccessibilityService.instance?.updateCursorAutoHideConfig(
                enabled = field,
                delaySeconds = autoHideCursorDelaySeconds,
            )
        }

    var autoHideCursorDelaySeconds: Int = DEFAULT_AUTO_HIDE_CURSOR_DELAY_SECONDS
        set(value) {
            val clamped = value.coerceIn(
                MIN_AUTO_HIDE_CURSOR_DELAY_SECONDS,
                MAX_AUTO_HIDE_CURSOR_DELAY_SECONDS,
            )
            field = clamped
            prefs?.edit { putInt(KEY_AUTO_HIDE_CURSOR_DELAY_SECONDS, clamped) }
            TouchpadAccessibilityService.instance?.updateCursorAutoHideConfig(
                enabled = autoHideCursorEnabled,
                delaySeconds = field,
            )
        }

    fun rotateTouchpadClockwise(): Int {
        val next = normalizeRotationDegrees(touchpadRotationDegrees + 90)
        touchpadRotationDegrees = next
        return next
    }

    fun attachContext(context: Context) {
        val applicationContext = context.applicationContext
        appContext = applicationContext
        val sp = applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = sp
        sensitivity = sp.getFloat(KEY_SENSITIVITY, DEFAULT_SENSITIVITY)
        tapHoldDelayMs = sp.getLong(KEY_TAP_HOLD_DELAY_MS, DEFAULT_TAP_HOLD_DELAY_MS)
            .coerceIn(MIN_TAP_HOLD_DELAY_MS, MAX_TAP_HOLD_DELAY_MS)
        naturalScrolling = sp.getBoolean(KEY_NATURAL_SCROLLING, DEFAULT_NATURAL_SCROLLING)
        threeFingerGesturesEnabled =
            sp.getBoolean(KEY_THREE_FINGER_GESTURES, DEFAULT_THREE_FINGER_GESTURES)
        mediaControlEnabled =
            sp.getBoolean(KEY_MEDIA_CONTROL_ENABLED, DEFAULT_MEDIA_CONTROL_ENABLED)
        touchpadRotationDegrees = if (sp.contains(KEY_TOUCHPAD_ROTATION_DEGREES)) {
            normalizeRotationDegrees(
                sp.getInt(KEY_TOUCHPAD_ROTATION_DEGREES, DEFAULT_TOUCHPAD_ROTATION_DEGREES),
            )
        } else if (sp.getBoolean(KEY_LEGACY_TOUCHPAD_LANDSCAPE, false)) {
            90
        } else {
            DEFAULT_TOUCHPAD_ROTATION_DEGREES
        }
        autoHideCursorDelaySeconds = sp.getInt(
            KEY_AUTO_HIDE_CURSOR_DELAY_SECONDS,
            DEFAULT_AUTO_HIDE_CURSOR_DELAY_SECONDS,
        ).coerceIn(MIN_AUTO_HIDE_CURSOR_DELAY_SECONDS, MAX_AUTO_HIDE_CURSOR_DELAY_SECONDS)
        autoHideCursorEnabled = sp.getBoolean(KEY_AUTO_HIDE_CURSOR, DEFAULT_AUTO_HIDE_CURSOR)
    }

    fun onMove(dx: Float, dy: Float, dtMillis: Long = 16L) {
        val service = TouchpadAccessibilityService.instance ?: return
        val dt = dtMillis.coerceIn(4L, 64L).toFloat()
        val velocityPxPerMs = hypot(dx, dy) / dt

        // DeX-style pointer acceleration: sub-pixel precision when slow, fast sweep across 1080p/4K monitors
        val accelerationGain = 0.85f + (velocityPxPerMs * 0.85f).coerceAtMost(2.15f)
        val multiplier = sensitivity * accelerationGain

        service.moveCursor(dx * multiplier, dy * multiplier)
    }

    fun onTap(): Boolean {
        val service = TouchpadAccessibilityService.instance ?: return false
        val (x, y) = service.getCursorPosition()
        return service.performTap(x, y)
    }

    fun onSecondaryTap(): Boolean {
        val service = TouchpadAccessibilityService.instance ?: return false
        val (x, y) = service.getCursorPosition()
        return service.performContextClick(x, y)
    }

    fun onThreeFingerTap(): Boolean {
        if (!threeFingerGesturesEnabled) return false
        val service = TouchpadAccessibilityService.instance ?: return false
        return service.performBack()
    }

    fun onThreeFingerSwipeDown(): Boolean {
        if (!threeFingerGesturesEnabled) return false
        val service = TouchpadAccessibilityService.instance ?: return false
        return service.performHome()
    }

    fun onThreeFingerSwipeUp(): Boolean {
        if (!threeFingerGesturesEnabled) return false
        val service = TouchpadAccessibilityService.instance ?: return false
        return service.performAppSwitch()
    }

    /** Identifies which touch surface is holding the injected drag pointer down. */
    enum class DragOwner { TOUCHPAD, CLICK_BUTTON }

    private val dragOwners = mutableSetOf<DragOwner>()

    val isDragActive: Boolean
        get() = TouchpadAccessibilityService.instance?.isDragActive() == true

    fun onDragStart(owner: DragOwner): Boolean {
        val service = TouchpadAccessibilityService.instance ?: return false
        if (!service.isDragActive()) {
            dragOwners.clear()
        }
        if (!service.startDrag()) return false
        dragOwners += owner
        return true
    }

    fun onDragEnd(owner: DragOwner) {
        if (!dragOwners.remove(owner)) return
        if (dragOwners.isEmpty()) {
            TouchpadAccessibilityService.instance?.endDrag()
        }
    }

    private fun scaleScrollDelta(scrollDx: Float, scrollDy: Float): Pair<Float, Float> {
        val direction = if (naturalScrolling) 1.0f else -1.0f
        val scrollGain = 1.75f * direction
        return Pair(scrollDx * scrollGain, scrollDy * scrollGain)
    }

    fun onTwoFingerScrollStart(initialScrollDx: Float = 0f, initialScrollDy: Float = 0f): Boolean {
        val service = TouchpadAccessibilityService.instance ?: return false
        val (dx, dy) = scaleScrollDelta(initialScrollDx, initialScrollDy)
        return service.startScroll(dx, dy)
    }

    fun onTwoFingerScroll(scrollDx: Float, scrollDy: Float) {
        val service = TouchpadAccessibilityService.instance ?: return
        val (dx, dy) = scaleScrollDelta(scrollDx, scrollDy)
        service.enqueueScroll(dx, dy)
    }

    fun onTwoFingerScrollEnd() {
        TouchpadAccessibilityService.instance?.endScroll()
    }

    private fun applyPinchGain(zoomFactor: Float): Float {
        val clamped = zoomFactor.coerceIn(0.5f, 2.0f)
        return clamped.pow(PINCH_ZOOM_EXPONENT)
    }

    fun onPinchStart(initialZoomFactor: Float = 1f): Boolean {
        val service = TouchpadAccessibilityService.instance ?: return false
        return service.startPinch(applyPinchGain(initialZoomFactor))
    }

    fun onPinchZoom(zoomFactor: Float) {
        val service = TouchpadAccessibilityService.instance ?: return
        service.enqueuePinchZoom(applyPinchGain(zoomFactor))
    }

    fun onPinchEnd() {
        TouchpadAccessibilityService.instance?.endPinch()
    }

    fun onBack(): Boolean = TouchpadAccessibilityService.instance?.performBack() ?: false

    fun onHome(): Boolean = TouchpadAccessibilityService.instance?.performHome() ?: false

    fun onCenterCursor() {
        TouchpadAccessibilityService.instance?.centerCursor()
    }

    fun onMediaVolumeUp(): Boolean = adjustMusicVolume(AudioManager.ADJUST_RAISE)

    fun onMediaVolumeDown(): Boolean = adjustMusicVolume(AudioManager.ADJUST_LOWER)

    fun onMediaPrevious(): Boolean = dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PREVIOUS)

    fun onMediaNext(): Boolean = dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_NEXT)

    fun onMediaPlayPause(): Boolean = dispatchMediaKey(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)

    private fun adjustMusicVolume(direction: Int): Boolean {
        val audioManager = appContext?.getSystemService(AudioManager::class.java) ?: return false
        return runCatching {
            audioManager.adjustStreamVolume(
                AudioManager.STREAM_MUSIC,
                direction,
                AudioManager.FLAG_SHOW_UI,
            )
            true
        }.getOrDefault(defaultValue = false)
    }

    private fun dispatchMediaKey(keyCode: Int): Boolean {
        val audioManager = appContext?.getSystemService(AudioManager::class.java) ?: return false
        return runCatching {
            val now = SystemClock.uptimeMillis()
            audioManager.dispatchMediaKeyEvent(
                KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0),
            )
            audioManager.dispatchMediaKeyEvent(
                KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0),
            )
            true
        }.getOrDefault(defaultValue = false)
    }

    fun onRequestKeyboard(): Boolean {
        return TouchpadAccessibilityService.instance?.requestManualKeyboard() ?: false
    }

    fun onDismissKeyboard() {
        TouchpadAccessibilityService.instance?.dismissKeyboardSession()
    }

    fun getCachedKeyboardBottomPx(): Int {
        return prefs?.getInt(KEY_IME_BOTTOM_PX, 0) ?: 0
    }

    fun setCachedKeyboardBottomPx(bottomPx: Int) {
        if (bottomPx <= 0) return
        if (prefs?.getInt(KEY_IME_BOTTOM_PX, 0) == bottomPx) return
        prefs?.edit { putInt(KEY_IME_BOTTOM_PX, bottomPx) }
    }

    companion object {
        internal const val PREFS_NAME = "touchpad_prefs"
        private const val KEY_SENSITIVITY = "sensitivity"
        private const val KEY_TAP_HOLD_DELAY_MS = "tap_hold_delay_ms"
        private const val KEY_NATURAL_SCROLLING = "natural_scrolling"
        private const val KEY_THREE_FINGER_GESTURES = "three_finger_gestures"
        private const val KEY_MEDIA_CONTROL_ENABLED = "media_control_enabled"
        private const val KEY_TOUCHPAD_ROTATION_DEGREES = "touchpad_rotation_degrees"
        private const val KEY_LEGACY_TOUCHPAD_LANDSCAPE = "touchpad_landscape"
        private const val KEY_IME_BOTTOM_PX = "ime_bottom_px"
        internal const val KEY_AUTO_HIDE_CURSOR = "auto_hide_cursor"
        internal const val KEY_AUTO_HIDE_CURSOR_DELAY_SECONDS = "auto_hide_cursor_delay_seconds"
        private const val PINCH_ZOOM_EXPONENT = 1.25f

        const val DEFAULT_SENSITIVITY = 1.6f
        const val DEFAULT_TAP_HOLD_DELAY_MS = 350L
        const val MIN_TAP_HOLD_DELAY_MS = 200L
        const val MAX_TAP_HOLD_DELAY_MS = 600L
        const val DEFAULT_NATURAL_SCROLLING = true
        const val DEFAULT_THREE_FINGER_GESTURES = true
        const val DEFAULT_MEDIA_CONTROL_ENABLED = false
        const val DEFAULT_TOUCHPAD_ROTATION_DEGREES = 0
        const val DEFAULT_AUTO_HIDE_CURSOR = false
        const val DEFAULT_AUTO_HIDE_CURSOR_DELAY_SECONDS = 5
        const val MIN_AUTO_HIDE_CURSOR_DELAY_SECONDS = 1
        const val MAX_AUTO_HIDE_CURSOR_DELAY_SECONDS = 15

        fun normalizeRotationDegrees(degrees: Int): Int {
            val mod = ((degrees % 360) + 360) % 360
            return (mod / 90) * 90
        }
    }
}
