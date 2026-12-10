package app.yosei.pad.input

import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import app.yosei.pad.protocol.YoseiWire
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.hypot

enum class TouchMode {
    TRACKPAD,     // Default per Yosei iOS spec §5.5 & §8.6
    DIRECT,
    LAPTOP_SPLIT  // Optional tablet split mode: upper Mac screen + lower Mac keyboard & trackpad
}

enum class PinchTarget {
    MAC_APP,  // Default per §8.8: send pinch/magnify to Mac App
    VIEWPORT  // Local zoom of the streamed Mac canvas
}

/**
 * Full Yosei iOS Gesture & Touch Engine implementing every gesture in §6 & §8.6–§8.8:
 * - Trackpad (default) & Direct Touch dual modes
 * - Touch-and-hold "Pointer Lift" visual/haptic state:
 *     - Hold until pointer lifts + release -> Right Click (if holdForSecondaryClick enabled)
 *     - Hold + move -> Left-button drag / text selection
 *     - Hand-off Drag (接力拖拽): while dragging, add a 2nd finger to seamlessly continue dragging
 *       until ALL fingers lift!
 * - Trackpad 2nd-finger assist (§6.3): while moving with 1 finger, tap 2nd finger = click/double-click,
 *   hold 2nd finger = right-click
 * - 2-finger tap vs 2-finger double-tap (Smart Zoom) with 220ms delay disambiguation (§6.4)
 * - 2-finger drag = scroll (with configurable naturalScrolling & scrollSpeed)
 * - Pinch = Mac App magnify OR local viewport zoom (configurable; keyboard trackpad forces Mac App)
 * - 3-finger single tap = Middle Click (button=2)
 * - 3-finger double tap = Toggle Viewport Zoom + Minimap (§4.4 & §6.1)
 * - 3-finger swipe up/down/left/right = Mission Control / App Exposé / Fullscreen Spaces
 * - 4-finger tap = Show/Hide top & bottom controls (§6.1)
 * - 4-finger swipe left/right = Switch Mac App (⌘Tab / ⌘⇧Tab)
 * - Stylus (S-Pen / USI): hover, pressure, tilt, azimuth, barrel right-click
 */
class TouchInputController(
    private val sendControl: (JSONObject) -> Unit,
    private val getStickyMods: () -> Long,
    private val isMouseConnected: () -> Boolean = { false },
    private val onEdgeReveal: ((edge: String) -> Unit)? = null,
    private val onToggleControls: (() -> Unit)? = null,
    private val onToggleViewportZoom: (() -> Unit)? = null,
    private val onViewportZoomDelta: ((scaleFactor: Float) -> Unit)? = null,
    private val onPointerLiftChanged: ((lifted: Boolean, x: Double, y: Double) -> Unit)? = null,
    private val onHapticTick: (() -> Unit)? = null,
    private val sendRawInput: ((ByteArray) -> Unit)? = null,
    private val sendUdpInput: ((ByteArray) -> Unit)? = null,
    private val getFrontAppBundleId: (() -> String?)? = null
) {
    var mode: TouchMode = TouchMode.TRACKPAD
    var trackpadSpeed: Double = 1.45
    var scrollSpeed: Double = 1.15
    var naturalScrolling: Boolean = true
    var holdForSecondaryClick: Boolean = true
    var pinchTarget: PinchTarget = PinchTarget.MAC_APP
    var directTouchWhenMouseConnected: Boolean = false

    var cursorX: Double = 0.5
        private set
    var cursorY: Double = 0.5
        private set

    @Volatile private var lastLocalMoveMs: Long = 0L
    private var mouseButtonPressedViaTouch = false
    private var mouseGenericPressedButton: Int? = null

    /**
     * Syncs local trackpad cursor state from Mac's reported cursor position when no touch
     * gesture is active and no recent local move occurred (prevents rubber-banding while
     * eliminating initial-swipe jumps from stale center coordinates).
     */
    fun syncRemoteCursor(x: Double, y: Double, nowMs: Long = System.currentTimeMillis()) {
        if (!x.isFinite() || !y.isFinite()) return
        if (activePointerId != MotionEvent.INVALID_POINTER_ID || isDragging || mouseButtonPressedViaTouch) return
        if (nowMs - lastLocalMoveMs < REMOTE_CURSOR_SYNC_QUIET_MS) return
        cursorX = x.coerceIn(0.0, 1.0)
        cursorY = y.coerceIn(0.0, 1.0)
    }

    private val handler: Handler? by lazy {
        runCatching { Looper.getMainLooper()?.let { Handler(it) } }.getOrNull()
    }
    private var longPressRunnable: Runnable? = null
    private var twoFingerTapRunnable: Runnable? = null
    private var secondFingerHoldRunnable: Runnable? = null

    // Primary single-finger & hand-off drag state
    private var activePointerId: Int = MotionEvent.INVALID_POINTER_ID
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var downTimeMs = 0L
    private var moved = false
    private var pointerLifted = false
    private var isDragging = false
    private var activeButton = 0

    // Trackpad 2nd-finger tap/hold assist (§6.3)
    private var secondFingerAssistActive = false
    private var secondFingerDownMs = 0L
    private var secondFingerHeldRightClick = false

    // Two-finger state + double-tap Smart Zoom delay (§6.4)
    private var twoFingerActive = false
    private var twoFingerMoved = false
    private var lastMidX = 0f
    private var lastMidY = 0f
    private var lastSpan = 0f
    private var magnifying = false
    private var lastTwoFingerTapMs = 0L

    // Three-finger state (middle click, double-tap zoom, swipe Mission Control/Exposé/Spaces)
    private var threeFingerActive = false
    private var threeStartX = 0f
    private var threeStartY = 0f
    private var threeGestureFired = false
    private var threeMoved = false
    private var threeDownMs = 0L
    private var lastThreeFingerTapMs = 0L

    // Four-finger state (tap = toggle controls, swipe L/R = switch Mac App)
    private var fourFingerActive = false
    private var fourStartX = 0f
    private var fourMoved = false
    private var fourGestureFired = false
    private var fourDownMs = 0L

    fun onHoverEvent(event: MotionEvent, viewWidth: Int, viewHeight: Int): Boolean {
        if (viewWidth <= 0 || viewHeight <= 0) return false
        val nx = (event.x / viewWidth).toDouble().coerceIn(0.0, 1.0)
        val ny = (event.y / viewHeight).toDouble().coerceIn(0.0, 1.0)
        val isPen = event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_HOVER_ENTER -> {
                cursorX = nx
                cursorY = ny
                lastLocalMoveMs = System.currentTimeMillis()
                sendPointer(
                    kind = "move",
                    x = nx,
                    y = ny,
                    mods = getStickyMods(),
                    pen = isPen,
                    tilt = if (isPen) event.getAxisValue(MotionEvent.AXIS_TILT).toDouble() else null,
                    azimuth = if (isPen) event.getAxisValue(MotionEvent.AXIS_ORIENTATION).toDouble() else null
                )
                return true
            }
            MotionEvent.ACTION_HOVER_EXIT -> {
                if (isPen) {
                    sendPointer(kind = "away", x = nx, y = ny, pen = true)
                }
                return true
            }
        }
        return false
    }

    fun onGenericMotionEvent(event: MotionEvent, viewWidth: Int, viewHeight: Int): Boolean {
        if (viewWidth <= 0 || viewHeight <= 0) return false
        val nx = (event.x / viewWidth).toDouble().coerceIn(0.0, 1.0)
        val ny = (event.y / viewHeight).toDouble().coerceIn(0.0, 1.0)
        when (event.actionMasked) {
            MotionEvent.ACTION_SCROLL -> {
                val dir = if (naturalScrolling) 1.0 else -1.0
                val dx = event.getAxisValue(MotionEvent.AXIS_HSCROLL).toDouble() * 36.0 * scrollSpeed * dir
                val dy = event.getAxisValue(MotionEvent.AXIS_VSCROLL).toDouble() * 36.0 * scrollSpeed * dir
                sendScroll(nx, ny, dx, dy, "change")
                return true
            }
            MotionEvent.ACTION_BUTTON_PRESS -> {
                // Some Android devices / ColorOS route mouse secondary/tertiary clicks here without ACTION_DOWN.
                if (!mouseButtonPressedViaTouch) {
                    val btn = resolveMouseButton(event.actionButton, event.buttonState)
                    cursorX = nx
                    cursorY = ny
                    lastLocalMoveMs = System.currentTimeMillis()
                    mouseGenericPressedButton = btn
                    sendControl(YoseiWire.buildPointerControl("down", nx, ny, button = btn, mods = getStickyMods()))
                }
                return true
            }
            MotionEvent.ACTION_BUTTON_RELEASE -> {
                val pressed = mouseGenericPressedButton
                if (pressed != null) {
                    cursorX = nx
                    cursorY = ny
                    lastLocalMoveMs = System.currentTimeMillis()
                    mouseGenericPressedButton = null
                    sendControl(YoseiWire.buildPointerControl("up", nx, ny, button = pressed, mods = getStickyMods()))
                    return true
                }
            }
        }
        return false
    }

    internal fun isEffectiveDirectTouch(forceTrackpad: Boolean = false): Boolean =
        !forceTrackpad && (mode == TouchMode.DIRECT || (directTouchWhenMouseConnected && isMouseConnected()))

    fun onTouchEvent(
        event: MotionEvent,
        viewWidth: Int,
        viewHeight: Int,
        forceTrackpad: Boolean = false
    ): Boolean {
        if (viewWidth <= 0 || viewHeight <= 0) return false
        val toolType = event.getToolType(0)
        val isStylus = toolType == MotionEvent.TOOL_TYPE_STYLUS
        val isMouse = toolType == MotionEvent.TOOL_TYPE_MOUSE

        if ((isStylus || isMouse) && !forceTrackpad) {
            return handleStylusOrMouse(event, viewWidth, viewHeight, isStylus)
        }

        val effectiveDirect = isEffectiveDirectTouch(forceTrackpad)
        val pointerCount = event.pointerCount

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancelTimers()
                activePointerId = event.getPointerId(0)
                downX = event.x
                downY = event.y
                lastX = event.x
                lastY = event.y
                downTimeMs = System.currentTimeMillis()
                moved = false
                setPointerLifted(false)
                isDragging = false
                secondFingerAssistActive = false
                secondFingerHeldRightClick = false
                twoFingerActive = false
                twoFingerMoved = false
                threeFingerActive = false
                threeGestureFired = false
                threeMoved = false
                fourFingerActive = false
                fourGestureFired = false
                fourMoved = false
                magnifying = false
                activeButton = 0

                if (effectiveDirect && onEdgeReveal != null) {
                    if (event.y < 18f) onEdgeReveal.invoke("menuBar")
                    else if (event.y > viewHeight - 18f) onEdgeReveal.invoke("dock")
                }

                if (effectiveDirect) {
                    cursorX = (event.x / viewWidth).toDouble().coerceIn(0.0, 1.0)
                    cursorY = (event.y / viewHeight).toDouble().coerceIn(0.0, 1.0)
                    lastLocalMoveMs = System.currentTimeMillis()
                    sendPointer("move", cursorX, cursorY, mods = getStickyMods())
                }

                // Schedule Yosei "Pointer Lift" hold feedback (§8.6)
                val r = Runnable {
                    if (!moved && !twoFingerActive && !threeFingerActive && !fourFingerActive && !isDragging) {
                        setPointerLifted(true)
                        onHapticTick?.invoke()
                    }
                }
                longPressRunnable = r
                handler?.postDelayed(r, HOLD_LIFT_MS)
            }

            MotionEvent.ACTION_POINTER_DOWN -> {
                cancelLongPress()

                // Hand-off Drag (§8.6): if already dragging, adding a 2nd finger seamlessly takes over drag!
                if (isDragging) {
                    val newIdx = event.actionIndex
                    activePointerId = event.getPointerId(newIdx)
                    lastX = event.getX(newIdx)
                    lastY = event.getY(newIdx)
                    return true
                }

                // Trackpad 2nd-finger click/right-click assist while moving with 1 finger (§6.3)
                if (!effectiveDirect && pointerCount == 2 && moved && !twoFingerActive) {
                    secondFingerAssistActive = true
                    secondFingerDownMs = System.currentTimeMillis()
                    secondFingerHeldRightClick = false
                    val holdR = Runnable {
                        if (secondFingerAssistActive) {
                            secondFingerHeldRightClick = true
                            onHapticTick?.invoke()
                            triggerClick(1)
                        }
                    }
                    secondFingerHoldRunnable = holdR
                    handler?.postDelayed(holdR, 340L)
                    return true
                }

                if (pointerCount == 2) {
                    setPointerLifted(false)
                    twoFingerActive = true
                    twoFingerMoved = false
                    lastMidX = (event.getX(0) + event.getX(1)) * 0.5f
                    lastMidY = (event.getY(0) + event.getY(1)) * 0.5f
                    lastSpan = hypot((event.getX(1) - event.getX(0)).toDouble(), (event.getY(1) - event.getY(0)).toDouble()).toFloat()
                    if (effectiveDirect) {
                        cursorX = (lastMidX / viewWidth).toDouble().coerceIn(0.0, 1.0)
                        cursorY = (lastMidY / viewHeight).toDouble().coerceIn(0.0, 1.0)
                        lastLocalMoveMs = System.currentTimeMillis()
                        sendPointer("move", cursorX, cursorY, mods = getStickyMods())
                    }
                    sendControl(YoseiWire.buildScrollControl(cursorX, cursorY, 0.0, 0.0, "begin"))
                } else if (pointerCount == 3) {
                    if (twoFingerActive) {
                        sendControl(YoseiWire.buildScrollControl(cursorX, cursorY, 0.0, 0.0, "end"))
                        twoFingerActive = false
                    }
                    threeFingerActive = true
                    threeGestureFired = false
                    threeMoved = false
                    threeDownMs = System.currentTimeMillis()
                    threeStartX = (event.getX(0) + event.getX(1) + event.getX(2)) / 3f
                    threeStartY = (event.getY(0) + event.getY(1) + event.getY(2)) / 3f
                } else if (pointerCount >= 4) {
                    threeFingerActive = false
                    fourFingerActive = true
                    fourGestureFired = false
                    fourMoved = false
                    fourDownMs = System.currentTimeMillis()
                    fourStartX = (event.getX(0) + event.getX(1) + event.getX(2) + event.getX(3)) / 4f
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (fourFingerActive && pointerCount >= 4 && !fourGestureFired) {
                    val cx = (event.getX(0) + event.getX(1) + event.getX(2) + event.getX(3)) / 4f
                    val dx = cx - fourStartX
                    if (abs(dx) > 25f) fourMoved = true
                    if (abs(dx) > 95f) {
                        fourGestureFired = true
                        onHapticTick?.invoke()
                        // 4-finger swipe L/R -> Switch Mac App (⌘Tab / ⌘⇧Tab)
                        val mods = if (dx > 0) MacKeyMap.MOD_COMMAND else (MacKeyMap.MOD_COMMAND or MacKeyMap.MOD_SHIFT)
                        sendControl(YoseiWire.buildKeyControl(MacKeyMap.KVK_TAB, down = true, mods = mods))
                        sendControl(YoseiWire.buildKeyControl(MacKeyMap.KVK_TAB, down = false, mods = mods))
                    }
                } else if (threeFingerActive && pointerCount >= 3 && !threeGestureFired) {
                    val cx = (event.getX(0) + event.getX(1) + event.getX(2)) / 3f
                    val cy = (event.getY(0) + event.getY(1) + event.getY(2)) / 3f
                    val dx = cx - threeStartX
                    val dy = cy - threeStartY
                    if (hypot(dx.toDouble(), dy.toDouble()) > 22.0) threeMoved = true
                    val threshold = 88f
                    if (abs(dx) > threshold || abs(dy) > threshold) {
                        threeGestureFired = true
                        onHapticTick?.invoke()
                        if (abs(dy) > abs(dx)) {
                            if (dy < 0) {
                                sendControl(YoseiWire.buildMediaControl("missionControl"))
                            } else {
                                val frontBundle = getFrontAppBundleId?.invoke()?.takeIf { it.isNotBlank() }
                                if (frontBundle != null) {
                                    sendControl(YoseiWire.buildExposeControl(frontBundle))
                                } else {
                                    // Fallback when front app bundleId is not yet populated: macOS App Exposé (Ctrl+Down)
                                    sendControl(YoseiWire.buildKeyControl(MacKeyMap.KVK_DOWN_ARROW, down = true, mods = MacKeyMap.MOD_CONTROL))
                                    sendControl(YoseiWire.buildKeyControl(MacKeyMap.KVK_DOWN_ARROW, down = false, mods = MacKeyMap.MOD_CONTROL))
                                }
                            }
                        } else {
                            YoseiWire.buildSpacesSwitchSequence(if (dx > 0) "left" else "right")
                                .forEach { sendControl(it) }
                        }
                    }
                } else if (twoFingerActive && pointerCount >= 2) {
                    val midX = (event.getX(0) + event.getX(1)) * 0.5f
                    val midY = (event.getY(0) + event.getY(1)) * 0.5f
                    val span = hypot((event.getX(1) - event.getX(0)).toDouble(), (event.getY(1) - event.getY(0)).toDouble()).toFloat()
                    val dx = (midX - lastMidX).toDouble()
                    val dy = (midY - lastMidY).toDouble()
                    val dSpan = span - lastSpan

                    if (hypot(dx, dy) > 3.5 || abs(dSpan) > 7f) {
                        twoFingerMoved = true
                    }
                    if (abs(dSpan) > 12f && lastSpan > 40f) {
                        val effectivePinchTarget = if (forceTrackpad) PinchTarget.MAC_APP else pinchTarget
                        if (effectivePinchTarget == PinchTarget.VIEWPORT && onViewportZoomDelta != null) {
                            onViewportZoomDelta.invoke(span / lastSpan)
                        } else {
                            val magDelta = (dSpan / lastSpan).toDouble()
                            sendMagnify(
                                kind = if (!magnifying) "begin" else "change",
                                x = cursorX,
                                y = cursorY,
                                delta = magDelta
                            )
                            magnifying = true
                        }
                    } else if (hypot(dx, dy) > 0.5) {
                        val dir = if (naturalScrolling) 1.0 else -1.0
                        sendScroll(
                            x = cursorX,
                            y = cursorY,
                            dx = dx * scrollSpeed * dir,
                            dy = dy * scrollSpeed * dir,
                            kind = "change"
                        )
                    }
                    lastMidX = midX
                    lastMidY = midY
                    lastSpan = span
                } else if (!twoFingerActive && !threeFingerActive && !fourFingerActive) {
                    val idx = event.findPointerIndex(activePointerId).takeIf { it >= 0 } ?: 0
                    val curX = event.getX(idx)
                    val curY = event.getY(idx)
                    val totalDist = hypot((curX - downX).toDouble(), (curY - downY).toDouble())
                    if (totalDist > 12.0 && !pointerLifted) {
                        moved = true
                        cancelLongPress()
                    }

                    // If pointer was lifted via hold, starting to move transitions seamlessly into drag! (§8.6)
                    if (pointerLifted && !isDragging && hypot((curX - lastX).toDouble(), (curY - lastY).toDouble()) > 6.0) {
                        setPointerLifted(false)
                        isDragging = true
                        activeButton = 0
                        sendControl(YoseiWire.buildPointerControl("down", cursorX, cursorY, button = 0, mods = getStickyMods()))
                    }

                    if (effectiveDirect) {
                        val nx = (curX / viewWidth).toDouble().coerceIn(0.0, 1.0)
                        val ny = (curY / viewHeight).toDouble().coerceIn(0.0, 1.0)
                        if (moved && !isDragging) {
                            val startX = (downX / viewWidth).toDouble().coerceIn(0.0, 1.0)
                            val startY = (downY / viewHeight).toDouble().coerceIn(0.0, 1.0)
                            sendControl(YoseiWire.buildPointerControl("down", startX, startY, button = 0, mods = getStickyMods()))
                            isDragging = true
                        }
                        cursorX = nx
                        cursorY = ny
                        lastLocalMoveMs = System.currentTimeMillis()
                        if (isDragging) {
                            sendPointer("drag", nx, ny, button = 0, mods = getStickyMods())
                        }
                    } else {
                        // Relative trackpad with velocity acceleration
                        val rawDx = (curX - lastX).toDouble()
                        val rawDy = (curY - lastY).toDouble()
                        val speedBoost = (1.0 + (hypot(rawDx, rawDy) / 48.0).coerceAtMost(1.45)) * trackpadSpeed
                        cursorX = (cursorX + (rawDx / viewWidth) * speedBoost).coerceIn(0.0, 1.0)
                        cursorY = (cursorY + (rawDy / viewHeight) * speedBoost).coerceIn(0.0, 1.0)
                        lastLocalMoveMs = System.currentTimeMillis()
                        if (isDragging) {
                            sendPointer("drag", cursorX, cursorY, button = activeButton, mods = getStickyMods())
                        } else {
                            sendPointer("move", cursorX, cursorY, mods = getStickyMods())
                        }
                    }
                    lastX = curX
                    lastY = curY
                }
            }

            MotionEvent.ACTION_POINTER_UP -> {
                // Hand-off Drag: if the active finger lifts while another finger remains, transfer seamlessly!
                if (isDragging && pointerCount >= 2) {
                    val upIdx = event.actionIndex
                    val upId = event.getPointerId(upIdx)
                    if (upId == activePointerId) {
                        val nextIdx = if (upIdx == 0) 1 else 0
                        activePointerId = event.getPointerId(nextIdx)
                        lastX = event.getX(nextIdx)
                        lastY = event.getY(nextIdx)
                    }
                    return true
                }

                // Trackpad 2nd-finger tap assist (§6.3)
                if (secondFingerAssistActive) {
                    cancelSecondFingerHold()
                    if (!secondFingerHeldRightClick && (System.currentTimeMillis() - secondFingerDownMs) < 280L) {
                        onHapticTick?.invoke()
                        triggerClick(0)
                    }
                    // If the primary moving finger lifted before the assist finger, hand off tracking cleanly
                    val upIdx = event.actionIndex
                    if (event.getPointerId(upIdx) == activePointerId && pointerCount >= 2) {
                        val nextIdx = if (upIdx == 0) 1 else 0
                        activePointerId = event.getPointerId(nextIdx)
                        lastX = event.getX(nextIdx)
                        lastY = event.getY(nextIdx)
                    }
                    secondFingerAssistActive = false
                    return true
                }

                if (twoFingerActive && pointerCount == 2) {
                    if (magnifying) {
                        sendControl(YoseiWire.buildMagnifyControl("end", cursorX, cursorY, 0.0))
                        magnifying = false
                    }
                    sendControl(YoseiWire.buildScrollControl(cursorX, cursorY, 0.0, 0.0, "end"))
                    if (!twoFingerMoved && (System.currentTimeMillis() - downTimeMs) < 340L) {
                        handleTwoFingerTapWithSmartZoomDelay()
                    }
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                cancelLongPress()
                cancelSecondFingerHold()

                val now = System.currentTimeMillis()
                if (fourFingerActive) {
                    if (!fourMoved && !fourGestureFired && (now - fourDownMs) < 380L) {
                        onHapticTick?.invoke()
                        onToggleControls?.invoke()
                    }
                    fourFingerActive = false
                } else if (threeFingerActive) {
                    if (!threeMoved && !threeGestureFired && (now - threeDownMs) < 380L) {
                        if (now - lastThreeFingerTapMs < 360L) {
                            // 3-finger double tap -> toggle viewport zoom & minimap (§6.1)
                            lastThreeFingerTapMs = 0L
                            onHapticTick?.invoke()
                            onToggleViewportZoom?.invoke()
                        } else {
                            lastThreeFingerTapMs = now
                            // 3-finger tap -> Middle click (§6.1)
                            onHapticTick?.invoke()
                            triggerClick(2)
                        }
                    }
                    threeFingerActive = false
                } else if (twoFingerActive) {
                    if (magnifying) {
                        sendControl(YoseiWire.buildMagnifyControl("end", cursorX, cursorY, 0.0))
                        magnifying = false
                    }
                    if (event.actionMasked == MotionEvent.ACTION_CANCEL) {
                        sendControl(YoseiWire.buildScrollControl(cursorX, cursorY, 0.0, 0.0, "end"))
                    }
                    twoFingerActive = false
                } else if (isDragging) {
                    sendControl(YoseiWire.buildPointerControl("up", cursorX, cursorY, button = activeButton, mods = getStickyMods()))
                    isDragging = false
                } else if (pointerLifted) {
                    // Released right after Pointer Lift -> Right Click if enabled (§8.6)
                    setPointerLifted(false)
                    if (holdForSecondaryClick && event.actionMasked == MotionEvent.ACTION_UP) {
                        triggerClick(1)
                    }
                } else if (!moved && event.actionMasked == MotionEvent.ACTION_UP) {
                    if (effectiveDirect) {
                        cursorX = (event.x / viewWidth).toDouble().coerceIn(0.0, 1.0)
                        cursorY = (event.y / viewHeight).toDouble().coerceIn(0.0, 1.0)
                    }
                    triggerClick(0)
                }
                activePointerId = MotionEvent.INVALID_POINTER_ID
            }
        }
        return true
    }

    private fun handleTwoFingerTapWithSmartZoomDelay() {
        val now = System.currentTimeMillis()
        if (now - lastTwoFingerTapMs < TWO_FINGER_DOUBLE_TAP_WINDOW_MS) {
            // 2-finger double-tap -> Smart Zoom (§6.4)
            cancelTwoFingerTap()
            lastTwoFingerTapMs = 0L
            onHapticTick?.invoke()
            sendControl(YoseiWire.buildSmartZoomControl(cursorX, cursorY))
        } else {
            lastTwoFingerTapMs = now
            cancelTwoFingerTap()
            val r = Runnable {
                // Confirmed single 2-finger tap -> Right Click
                onHapticTick?.invoke()
                triggerClick(1)
            }
            twoFingerTapRunnable = r
            handler?.postDelayed(r, TWO_FINGER_DOUBLE_TAP_WINDOW_MS)
        }
    }

    fun triggerClick(button: Int) {
        val mods = getStickyMods()
        sendControl(YoseiWire.buildPointerControl("down", cursorX, cursorY, button = button, mods = mods))
        sendControl(YoseiWire.buildPointerControl("up", cursorX, cursorY, button = button, mods = mods))
    }

    private fun setPointerLifted(lifted: Boolean) {
        if (pointerLifted != lifted) {
            pointerLifted = lifted
            onPointerLiftChanged?.invoke(lifted, cursorX, cursorY)
        }
    }

    private fun resolveMouseButton(actionButton: Int, buttonState: Int): Int = when {
        actionButton == MotionEvent.BUTTON_SECONDARY || (buttonState and MotionEvent.BUTTON_SECONDARY) != 0 -> 1
        actionButton == MotionEvent.BUTTON_STYLUS_PRIMARY || (buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY) != 0 -> 1
        actionButton == MotionEvent.BUTTON_TERTIARY || (buttonState and MotionEvent.BUTTON_TERTIARY) != 0 -> 2
        else -> 0
    }

    private fun handleStylusOrMouse(
        event: MotionEvent,
        viewWidth: Int,
        viewHeight: Int,
        isStylus: Boolean
    ): Boolean {
        val nx = (event.x / viewWidth).toDouble().coerceIn(0.0, 1.0)
        val ny = (event.y / viewHeight).toDouble().coerceIn(0.0, 1.0)
        cursorX = nx
        cursorY = ny
        lastLocalMoveMs = System.currentTimeMillis()
        val button = resolveMouseButton(event.actionButton, event.buttonState)
        val pressure = if (isStylus) event.pressure.toDouble().coerceIn(0.0, 1.0) else null
        val tilt = if (isStylus) event.getAxisValue(MotionEvent.AXIS_TILT).toDouble() else null
        val azimuth = if (isStylus) event.getAxisValue(MotionEvent.AXIS_ORIENTATION).toDouble() else null
        val mods = getStickyMods()

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                mouseButtonPressedViaTouch = true
                mouseGenericPressedButton = null
                activeButton = button
                sendControl(YoseiWire.buildPointerControl("down", nx, ny, button, mods, isStylus, pressure, tilt, azimuth))
            }
            MotionEvent.ACTION_MOVE -> {
                sendPointer("drag", nx, ny, activeButton, mods, isStylus, pressure, tilt, azimuth)
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                mouseButtonPressedViaTouch = false
                mouseGenericPressedButton = null
                sendControl(YoseiWire.buildPointerControl("up", nx, ny, activeButton, mods, isStylus, 0.0, tilt, azimuth))
            }
        }
        return true
    }

    private fun sendPointer(
        kind: String,
        x: Double,
        y: Double,
        button: Int = 0,
        mods: Long = 0L,
        pen: Boolean = false,
        pressure: Double? = null,
        tilt: Double? = null,
        azimuth: Double? = null
    ) {
        val raw = if (YoseiWire.isUdpInputEligible(kind, button, pen, pressure)) {
            sendUdpInput ?: sendRawInput
        } else {
            sendRawInput
        }
        if (raw != null) {
            raw(YoseiWire.encodePointerJsonBytes(kind, x, y, button, mods, pen, pressure, tilt, azimuth))
        } else {
            sendControl(YoseiWire.buildPointerControl(kind, x, y, button, mods, pen, pressure, tilt, azimuth))
        }
    }

    private fun sendScroll(x: Double, y: Double, dx: Double, dy: Double, kind: String) {
        val raw = sendRawInput
        if (raw != null) {
            raw(YoseiWire.encodeScrollJsonBytes(x, y, dx, dy, kind))
        } else {
            sendControl(YoseiWire.buildScrollControl(x, y, dx, dy, kind))
        }
    }

    private fun sendMagnify(kind: String, x: Double, y: Double, delta: Double) {
        val raw = sendRawInput
        if (raw != null) {
            raw(YoseiWire.encodeMagnifyJsonBytes(kind, x, y, delta))
        } else {
            sendControl(YoseiWire.buildMagnifyControl(kind, x, y, delta))
        }
    }

    private fun cancelTimers() {
        cancelLongPress()
        cancelSecondFingerHold()
    }

    private fun cancelLongPress() {
        longPressRunnable?.let { handler?.removeCallbacks(it) }
        longPressRunnable = null
    }

    private fun cancelTwoFingerTap() {
        twoFingerTapRunnable?.let { handler?.removeCallbacks(it) }
        twoFingerTapRunnable = null
    }

    private fun cancelSecondFingerHold() {
        secondFingerHoldRunnable?.let { handler?.removeCallbacks(it) }
        secondFingerHoldRunnable = null
    }

    companion object {
        private const val HOLD_LIFT_MS = 360L
        private const val TWO_FINGER_DOUBLE_TAP_WINDOW_MS = 220L
        internal const val REMOTE_CURSOR_SYNC_QUIET_MS = 180L
    }
}
