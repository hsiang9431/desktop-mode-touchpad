# Android Desktop Touchpad

A Samsung DeX-style phone trackpad for **Android Desktop Mode** on connected external displays — requiring **no Root, no ADB, and no Shizuku**.

The **primary purpose** of this app is to provide a responsive, full-gesture **trackpad and desktop pointer** for Android Desktop Mode. An on-phone Gboard text-input relay is also included as an **optional convenience feature** when a physical keyboard is not at hand.

> **Note**: Everything in this repository (source code, resources, icons, and documentation) was generated with **Gemini 4 Carbon**.

---

## Features

### Desktop Trackpad & Pointer (Core Feature)
- **Android 14+ Full AOSP Vector Cursor Set**: Automatically detects connected secondary displays (`DisplayManager`) and renders the complete 25-icon AOSP desktop vector cursor set (`WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY`) via `CursorOverlayManager`, dynamically switching across arrow, hand, text/vertical-text I-beams, grab/grabbing hands, copy/alias/no-drop badges, help, animated wait spinner, cell/crosshair, zoom in/out, all-scroll, context menu, stylus handwriting, spot hover/touch/anchor, and horizontal/vertical/diagonal freeform window resize cursors with exact AOSP hotspot alignment.
- **Multi-Touch Gestures, Action Bar & Persistent Options**:
  - **1-finger move & tap**: DeX-style velocity-accelerated pointer movement and left-click on the external screen, with an adjustable **Pointer Sensitivity** slider (`0.5×`–`3.5×`).
  - **Hold-to-Drag (Release-Locked)**: Engage drag via **tap & hold** on the touchpad (configurable **Tap & Hold Delay** slider from `200 ms`–`600 ms`) or holding the **Click / Drag** button. Continuous stroke chaining (`StrokeDescription.continueStroke`) and drag-owner tracking ensure dragging only ends when every finger holding the drag lifts.
  - **2-finger scroll (Release-Locked)**: Continuous stroke-chained vertical & horizontal scrolling with a **Natural Scrolling** toggle that stays active until every finger lifts from the touchpad.
  - **2-finger pinch to zoom**: Smooth continuous zoom in/out centered at the external cursor position.
  - **2-finger tap / Right Click**: Secondary / right click at the cursor position via 2-finger tap or the **Right Click** button.
  - **External-Only Navigation & 3-Finger Gestures**: **Back** and **Home** buttons plus **3-finger tap** (Back), **3-finger swipe down** (Home), and **3-finger swipe up** (App Switcher) target only the external display without minimizing the phone touchpad app. Includes a **3-Finger Gestures** toggle in **Options**, with all preferences persisted via `SharedPreferences`.
  - **Continuous 90° Touchpad Rotation**: Tap the header rotate button to step continuously through `0°` → `90°` → `180°` → `270°` → `0°` clockwise (persisted across launches), remapping pointer movement, drag, two-finger scroll, three-finger swipes, and the centered touchpad hint while locking the phone window to portrait so OS auto-rotation never fights your chosen grip (e.g., holding the phone sideways or upside down to route the USB-C cable away from your hand).
- **OLED Dim Theme**: Pure-black low-luminance OLED interface with quick **Center**, **Options**, and **Rotate 90°** controls in the status header and `FLAG_KEEP_SCREEN_ON` active while an external display is connected.
- **Plug-and-Play Display Lifecycle & Lock-Screen Safe Cleanup**:
  - Supports opening the app **before or after** connecting a USB-C / HDMI / wireless display (gracefully handling HDMI/DisplayPort link-training blanking and Mirror → Desktop display transitions).
  - Never sets `WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE` on `MainActivity`'s phone window (which on Pixel / Android 15+ can corrupt `WindowManagerService` / `InputDispatcher` Keyguard transitions and leave the lock screen unresponsive to touch until reboot). Instead, `MainActivity` keeps standard window focusability, suspends desktop overlays/accessibility flags immediately on screen-off or Keyguard lock, and cleanly closes via `finishAndRemoveTask()` when unplugged.
  - **Accepted Tradeoff**: Because `MainActivity` remains focusable on a single-global-focus Android system (`config_perDisplayFocusEnabled = false`), touching the phone trackpad shifts global window focus to the phone while moving the cursor—causing external windows to appear unfocused (dimmed titlebars, hidden text carets, or auto-closing focus-sensitive popups/menus, and routing physical keyboard input to the phone until you click back into the external window). This minor focus shift is accepted to guarantee 100% reliable phone lock-screen stability.

### Phone Keyboard Relay for External Display (Optional Convenience Feature)
> Designed as a handy bonus feature for quick text entry when using Desktop Mode without a physical keyboard, within unprivileged Android Accessibility / IME boundaries.
- **Full Native Gboard Support**: Type uninterrupted in **any language** (English, CJK composition, emojis, swipe typing, voice dictation, clipboard) on your phone and send directly into your selected text box on the external monitor.
- **Text-Cursor Click & Manual Activation**: Automatically opens on your phone when you click with a text-editing cursor (`TEXT` / `VERTICAL_TEXT` I-beam), or manually anytime via **Keyboard** — without popping up on regular arrow/hand clicks.
- **External Onscreen Keyboard Suppression**: Automatically suppresses the onscreen soft keyboard on the external display (`SoftKeyboardController.SHOW_MODE_HIDDEN`) while letting Gboard run on the phone when requested.
- **Persistent Session Controls & Layout Stability**:
  - **Insert**: Commits your typed text into the selected external text box (appending cleanly across consecutive inserts) while keeping your keyboard session active.
  - **Insert + Enter**: Inserts text, submits Enter/Search on single-line fields (or appends a `\n` newline in multi-line editors), and closes the phone keyboard.
  - **Clear**: Clears unsubmitted draft text in the phone input bar first; when empty, clears all text in the selected external text box.
  - **⌫ (Backspace)**: Deletes draft characters locally or deletes characters inside the external text box when the draft bar is empty.
  - **Fixed Keyboard-Height Offset & "Tap to show Gboard" Slot**: Keeps UI elements anchored at Gboard's height throughout an active text session so buttons never jump when Gboard hides, and shows a clickable **"Tap to show Gboard"** slot whenever Gboard is dismissed by an external focus shift.
  - **Hide / Gboard Downward Arrow**: Closes cleanly via **Insert + Enter**, **Hide**, toggling **Keyboard**, system Back, or Gboard's bottom-left downward hide button (`WindowInsets.isImeVisible`).

> **Note on Multi-Display IME Focus & Workaround**: Because standard Android phones enforce single global IME/window focus across displays (`config_perDisplayFocusEnabled = false`), sending **Insert**, **Clear**, or **⌫** to external editors that require an active `InputConnection` (such as web inputs in Chrome) shifts focus to the external display (`SHOW_MODE_HIDDEN` blocks any external onscreen keyboard) and causes Gboard on the phone to hide until the phone screen is touched again. To prevent UI disruption:
> 1. **Fixed Keyboard Offset**: All touchpad and relay controls remain offset by Gboard's measured height (persisted across sessions and shared across portrait and rotated touchpad modes) so buttons never shift under your thumb when Gboard appears or disappears.
> 2. **"Tap to show Gboard" Slot**: When Gboard hides during an active text session, the reserved keyboard space displays **"Tap to show Gboard"** — tapping anywhere in that slot (or on the relay input bar) gives `MainActivity` a physical touch event on the phone display and immediately brings Gboard back up.

See [`docs/EXTERNAL_KEYBOARD_INPUT.md`](docs/EXTERNAL_KEYBOARD_INPUT.md) for detailed architecture and platform notes.

---

## Project Structure

```text
app/src/main/
├── java/com/example/desktoptouchpad/
│   ├── MainActivity.kt                        # Compose touchpad UI, gesture surface, options & display lifecycle
│   ├── gesture/
│   │   └── GestureController.kt               # Velocity pointer acceleration, drag ownership & persisted settings
│   ├── input/
│   │   ├── ExternalTextBridge.kt              # External text-box targeting, key dispatch & API 33+ InputMethod commit
│   │   └── ExternalTextSession.kt             # Active manual keyboard session state
│   ├── overlay/
│   │   └── CursorOverlayManager.kt            # Secondary display detection & dynamic Android 14 cursor overlay
│   ├── service/
│   │   └── TouchpadAccessibilityService.kt    # Gesture dispatch, external nav, hover cursor inspection & IME host
│   └── ui/
│       ├── PhoneKeyboardRelayBar.kt           # Native EditText Gboard relay bar & IME inset lifecycle
│       └── ProminentDisclosureDialog.kt       # Accessibility permission prominent disclosure
└── res/
    ├── drawable/                              # Android 14 cursor vectors & adaptive launcher icon layers
    └── mipmap-anydpi-v26/                     # Adaptive & monochrome themed launcher icons
```

---

## Build & Install

1. Open the project root in **Android Studio**.
2. Build the APK via the IDE (**Build → Generate App Bundles or APKs → Generate APKs**) or Gradle CLI:
   ```powershell
   .\gradlew.bat :app:assembleDebug
   ```
   Output APK: `app/build/outputs/apk/debug/app-debug.apk`
3. Install on your phone, tap **Enable Accessibility Service**, accept the disclosure, and enable **Desktop Touchpad Service** in Android Accessibility Settings.
4. Connect an external USB-C / HDMI / wireless Desktop Mode display (either before or after launching the app). Unplugging the external display automatically exits the touchpad app.

---

## License

Released under the [MIT License](LICENSE). Everything in this project was generated with **Gemini 4 Carbon**.
