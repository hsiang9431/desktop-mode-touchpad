# External Display Keyboard Input Architecture

> **Scope**: The primary purpose of `AndroidDesktopTouchpad` is providing a responsive trackpad and pointer for Android Desktop Mode. Phone keyboard input is an **optional convenience feature** for quick text entry without a physical keyboard, operating strictly within standard unprivileged Android Accessibility and IME APIs (no Root, ADB, or Shizuku).

This document explains how `AndroidDesktopTouchpad` relays native phone Gboard text input (all languages, CJK composition, swipe, voice) into text boxes on a connected external display while keeping the external monitor free of onscreen keyboards.

---

## Key Platform Constraints

1. **Single Global Window & IME Focus on Multi-Display Phones (`config_perDisplayFocusEnabled = false`)**
   - On standard Android phones without root/system privileges, only one display window holds global window and `InputMethodManagerService` (IMMS) focus at a time.
   - Typing happens locally in `RelayEditText` on the phone (`Display.DEFAULT_DISPLAY`) with zero external focus changes so Gboard never interrupts multi-character or CJK composition.
   - When an external action (**Insert**, **Insert + Enter**, or external **Clear** / **⌫** when the local draft bar is empty) targets an external surface that does not support direct `AccessibilityNodeInfo.ACTION_SET_TEXT` (such as web `<input>` / `<textarea>` elements in Chrome), focus must move to the external display via an internal tap so `AccessibilityService.InputMethod` (`Api33InputMethodBridge`) can commit onto its `InputConnection`.
   - On Android 16+ Desktop Mode, once an external display gesture moves top display focus away from `Display.DEFAULT_DISPLAY`, Android's `InputMethodManager` hides Gboard on the phone and blocks programmatic `showSoftInput` requests until the user physically touches the phone window again.

2. **`SoftKeyboardController` Global Policy (`InputMethodManagerService`)**
   - `AccessibilityService.SoftKeyboardController.setShowMode(SHOW_MODE_HIDDEN)` sets `Settings.Secure.ACCESSIBILITY_SOFT_KEYBOARD_MODE = 1` (`mA11yRequestingNoSoftKeyboard = true` in `IMMS`).
   - Keeping `SHOW_MODE_HIDDEN` active whenever focus is on (or moving to) the external display guarantees the onscreen soft keyboard never appears on the external monitor.

3. **Gboard Bottom-Left Downward Hide Button**
   - On Android 11+ with edge-to-edge / gesture navigation, tapping the bottom-left downward IME hide arrow hides `WindowInsetsCompat.Type.ime()` via `InputMethodService` / `WindowInsetsController` **without** dispatching `KeyEvent.KEYCODE_BACK` to `View.onKeyPreIme` and while keeping `hasWindowFocus() == true` on `MainActivity`.

4. **Do NOT Set `FLAG_NOT_FOCUSABLE` on `MainActivity`'s Phone Window (Lock-Screen Touch Freeze Hazard & Tradeoff)**
   - It may seem tempting to set `WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE` on `MainActivity`'s window while the phone keyboard is closed (so touching the phone trackpad never steals window focus from the external display) and toggle the flag off when opening Gboard.
   - **Critical Pitfall**: On Pixel / Android 15+ devices, setting or dynamically toggling `FLAG_NOT_FOCUSABLE` on a foreground `Activity` window on `Display.DEFAULT_DISPLAY` corrupts `WindowManagerService` / `InputDispatcher` focus routing and `ShellTransitions` / `KeyguardTransitionHandler` state when locking the phone. After pressing Power to lock, the lock screen can display as unlocked while becoming completely unresponsive to touch input (preventing swipe-up to Pixel Launcher even though hardware power-button actions like double-press Wallet and long-press Power still work), requiring a full device restart to recover.
   - **Guardrail**: `MainActivity` must **never** set or toggle `FLAG_NOT_FOCUSABLE` on its `Activity` window (it only manages `FLAG_KEEP_SCREEN_ON` while interactive and unlocked). `FLAG_NOT_FOCUSABLE` (paired with `FLAG_NOT_TOUCHABLE`) is strictly limited to the passive cursor `TYPE_ACCESSIBILITY_OVERLAY` on the external display (`CursorOverlayManager`), which is blocked from `Display.DEFAULT_DISPLAY` and removed immediately (`removeViewImmediate`) on screen-off or Keyguard lock.
   - **Tradeoff of Keeping `MainActivity` Focusable**:
     - Because `MainActivity` remains a normal focusable window and standard Android phones enforce single global focus (`config_perDisplayFocusEnabled = false`), touching the phone screen to move the cursor shifts global window focus from the external display to `MainActivity` on `Display.DEFAULT_DISPLAY` until the next click/scroll/drag gesture is injected onto the external display.
     - Practical effects while moving the cursor: external freeform window titlebars/borders render in their unfocused state, blinking text carets inside external editors hide while moving the pointer, focus-sensitive dropdowns/context menus on the external display that dismiss on `onWindowFocusChanged(false)` may close as soon as you touch the trackpad, and connected physical keyboard keystrokes route to the focused display until an external click returns focus to the external app.
     - This behavior is deliberately accepted over `FLAG_NOT_FOCUSABLE` so the phone's lock screen and SystemUI touch pipeline can never be wedged.

---

## Core Design

### 1. Text-Cursor Click & Manual Keyboard Activation
- Tapping on the external display (`TouchpadAccessibilityService.performTap`) records `(displayId, x, y)` in `ExternalTextBridge.onBeforeExternalTap` while keeping `SHOW_MODE_HIDDEN` active during the tap so no external onscreen keyboard flashes.
- If the pointer is a text-editing cursor (`CursorStyle.TEXT` or `CursorStyle.VERTICAL_TEXT`), `ExternalTextBridge.scheduleAutoOpenAfterExternalTap` automatically opens the phone keyboard session once the external tap lands; otherwise, regular arrow/hand clicks never auto-open the phone keyboard.
- The phone keyboard session can also be opened or closed manually at any time via **Keyboard** (`ExternalTextBridge.openManualKeyboard` / `dismissKeyboardSession`), and **Insert + Enter** automatically closes the session after submitting.

### 2. External Onscreen Keyboard Suppression (`SoftKeyboardController`)
- **When External Display Holds Focus or Keyboard Session is Closed**:
  - `SoftKeyboardController.showMode` is locked to **`SHOW_MODE_HIDDEN`** (enforced via `OnShowModeChangedListener`) before any external tap/gesture is dispatched so clicking text fields on the external display never pops up an onscreen keyboard on the external monitor.
- **When Phone Keyboard Relay Owns Focus (`textSession != null`)**:
  - Once `MainActivity` on `Display.DEFAULT_DISPLAY` owns focus (`onPhoneActivityRefocused` / `onPhoneDisplayTouchedByUser`), `SoftKeyboardController.showMode` switches to **`SHOW_MODE_AUTO`** so Gboard can display on the phone, and immediately returns to `SHOW_MODE_HIDDEN` whenever focus shifts back to the external display or the session closes.
- **Lifecycle & Lock-Screen Cleanup**:
  - When the screen turns off, Keyguard locks, `MainActivity` stops (`onStop`), the external display disconnects, or `TouchpadAccessibilityService` unbinds, the desktop session suspends cleanly and `SHOW_MODE_AUTO` is restored so lock-screen transitions and normal phone apps are unaffected.

### 3. Direct Node Action + API 33+ `InputMethod` Commit
- **Direct Node Path (`ExternalTextBridge.tryDirectAccessibilityNodeAction`)**:
  - Performs `ACTION_SET_TEXT`, `ACTION_SET_SELECTION`, and `ACTION_IME_ENTER` (or `\n` on `node.isMultiLine == true`) directly on native Android `EditText` accessibility nodes without shifting focus away from the phone, keeping Gboard open uninterrupted.
- **`AccessibilityService.InputMethod` Fallback Path (`Api33InputMethodBridge`)**:
  - Used for web views, canvases, terminals, and masked password fields where direct `ACTION_SET_TEXT` is unavailable. Re-focuses the selected external coordinates under `SHOW_MODE_HIDDEN`, commits via `AccessibilityInputConnection.commitText` / `deleteSurroundingText` / `performEditorAction` (with `getSurroundingText` protection against `selectAllOnFocus` overwriting existing text and end-of-text caret placement across consecutive **Insert** calls), and keeps the phone text session active.

### 4. Mitigation for Gboard Hiding on External Fallback Commits
Because Android Desktop Mode can prevent Gboard from reopening purely in software after an external `InputConnection` tap steals top display focus, `TouchpadScreen` (`MainActivity.kt`) and `PhoneKeyboardRelayBar` implement a two-part UI workaround:
- **Fixed Keyboard-Height Layout Offset**:
  - Instead of applying dynamic `WindowInsets.ime` padding via `safeDrawingPadding()`, `TouchpadScreen` reserves a constant bottom slot of `maxOf(reservedImeBottomPx, liveImeBottomPx, navBottomPx)` for the entire duration of an active keyboard session (`isKeyboardRelayVisible == true`).
  - Once Gboard opens, its settled portrait pixel height (`WindowInsets.ime.getBottom`) is recorded and persisted in `SharedPreferences` (`ime_bottom_px` in `GestureController`), and reused across default (`0°`) and rotated (`90°` / `180°` / `270°`) touchpad modes (since non-zero touchpad rotations lock the window to portrait and still use portrait Gboard).
  - As a result, `DeXTouchpadSurface`, `PhoneKeyboardRelayBar`, and `TrackpadButtonBar` do not move by a single pixel when Gboard shows or disappears, allowing repeated taps on **⌫**, **Clear**, or **Insert** without UI elements jumping under the user's fingers.
- **"Tap to show Gboard" Empty-Slot Hint & One-Tap Reopen**:
  - Whenever Gboard is not covering the reserved bottom slot (`liveImeBottomPx <= navBottomPx + 24.dp`), the empty keyboard slot renders a clickable OLED-themed card labeled **"Tap to show Gboard"** (`R.string.keyboard_slot_tap_hint`).
  - Tapping anywhere in that slot delivers a real hardware touch event to `MainActivity` on `Display.DEFAULT_DISPLAY` (satisfying Android's `InputDispatcher` / `WindowManagerService` focus requirement) and synchronously invokes `onRegisterShowKeyboard` in `PhoneKeyboardRelayBar` (`rebindEditTextFocusAndShowIme`), immediately bringing Gboard back up into the reserved slot.

### 5. Dismissing via Gboard's Downward Arrow
- `PhoneKeyboardRelayBar` observes `WindowInsets.isImeVisible` alongside `RelayEditText.hasWindowFocus()`, `lostWindowFocusWhileImeOpen`, `pendingShowSoftInputOnWindowFocus`, and `isExternalFocusTransitionActive()`.
- Once Gboard has become visible in the session, if `WindowInsets.isImeVisible` transitions to `false` while `MainActivity` still continuously holds window focus (distinguishing an intentional tap on Gboard's downward hide arrow from an external-commit focus shift), the session automatically dismisses `PhoneKeyboardRelayBar`, removes the reserved keyboard offset, and re-engages `SHOW_MODE_HIDDEN` for the external display.
