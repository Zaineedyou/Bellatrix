package com.bellatrixos.wayland

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.AttributeSet
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.hypot
import kotlin.math.roundToInt

private const val WHEEL_STEP = 15f

/**
 * Routes pointer input over a Linux window's view to its surfaces. Mouse input
 * is forwarded as-is. Touch is mapped for a phone: tap = left click, long
 * press = right click, drag = scroll; clients with wl_touch (foot, GTK) get
 * real touch. A tap on the text-cursor row (a terminal's prompt) also calls
 * [onCursorTap], after the program gets the event.
 *
 * Fingers are tracked each on their own: a game touch overlay needs several
 * at once (the stick held down while a second finger jumps, or while a third
 * turns the camera), and wl_touch clients identify them by pointer id.
 */
class LinuxWindowInputView(
    context: Context,
    private val wm: WindowViewManager,
    private val window: XdgToplevel,
) : View(context) {
    var onCursorTap: () -> Unit = {}

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop
    private val longPressMs = ViewConfiguration.getLongPressTimeout().toLong()
    private val handler = Handler(Looper.getMainLooper())
    private var mouseButtons = 0

    /** One finger down: where it started, what it hit, and how it has moved. */
    private inner class PointerState(
        val id: Int,
        val hit: SurfaceHit,
        val touchClient: Boolean,
        var startX: Float,
        var startY: Float,
        var lastX: Float,
        var lastY: Float,
        val downAt: Long,
    ) {
        var scrolling = false
        var longPressed = false
        var moved = false

        val longPress =
            Runnable {
                longPressed = true
                wm.click(hit, BTN_RIGHT)
            }
    }

    private val pointers = mutableMapOf<Int, PointerState>()

    init {
        isClickable = true
        isFocusable = false
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.isFromSource(InputDevice.SOURCE_MOUSE)) return mouse(event)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                startPointer(event, event.actionIndex)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (pointers.isEmpty()) return false
                for (index in 0 until event.pointerCount) {
                    val state = pointers[event.getPointerId(index)] ?: continue
                    movePointer(state, event.getX(index), event.getY(index))
                }
                return true
            }

            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP -> {
                finishPointer(event, event.actionIndex, cancelled = false)
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                pointers.values.toList().forEach { finishState(it, event, cancelled = true) }
                pointers.clear()
                return true
            }

            else -> return false
        }
    }

    private fun startPointer(
        event: MotionEvent,
        index: Int,
    ) {
        val id = event.getPointerId(index)
        if (id in pointers) return
        val x = event.getX(index)
        val y = event.getY(index)
        val h = window.renderer?.hitTest(x, y) ?: return
        if (!wm.onPress(window, h)) return
        val state =
            PointerState(
                id = id,
                hit = h,
                touchClient = wm.wantsTouch(h.surface),
                startX = x,
                startY = y,
                lastX = x,
                lastY = y,
                downAt = event.eventTime,
            )
        pointers[id] = state
        if (state.touchClient) {
            wm.touchDown(h, id)
        } else {
            handler.postDelayed(state.longPress, longPressMs)
        }
    }

    private fun movePointer(
        state: PointerState,
        x: Float,
        y: Float,
    ) {
        val h = state.hit
        if (state.touchClient) {
            if (hypot(x - state.startX, y - state.startY) > touchSlop) state.moved = true
            wm.touchMotion(state.id, h.x + (x - state.startX) / h.scale, h.y + (y - state.startY) / h.scale)
        } else {
            if (!state.scrolling && !state.longPressed && hypot(x - state.startX, y - state.startY) > touchSlop) {
                state.scrolling = true
                handler.removeCallbacks(state.longPress)
                wm.pointerMove(h)
            }
            if (state.scrolling) wm.scroll(-(x - state.lastX) / h.scale, -(y - state.lastY) / h.scale, AXIS_SOURCE_FINGER, 0)
        }
        state.lastX = x
        state.lastY = y
    }

    private fun finishPointer(
        event: MotionEvent,
        index: Int,
        cancelled: Boolean,
    ) {
        val state = pointers[event.getPointerId(index)] ?: return
        finishState(state, event, cancelled)
        pointers.remove(state.id)
    }

    private fun finishState(
        state: PointerState,
        event: MotionEvent,
        cancelled: Boolean,
    ) {
        handler.removeCallbacks(state.longPress)
        val h = state.hit
        if (state.touchClient) {
            wm.touchUp(state.id)
            if (!cancelled && !state.moved && event.eventTime - state.downAt < longPressMs && wm.onTextCursorRow(h)) onCursorTap()
        } else {
            if (state.scrolling) {
                wm.scrollStop()
            } else if (!cancelled && !state.longPressed) {
                wm.click(h, BTN_LEFT)
                if (wm.onTextCursorRow(h)) onCursorTap()
            }
        }
    }

    private fun mouse(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_SCROLL -> {
                val dx = event.getAxisValue(MotionEvent.AXIS_HSCROLL) * WHEEL_STEP
                val dy = event.getAxisValue(MotionEvent.AXIS_VSCROLL) * WHEEL_STEP
                wm.scroll(dx, dy, AXIS_SOURCE_WHEEL, dy.roundToInt())
                return true
            }

            MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_MOVE -> {
                val h = window.renderer?.hitTest(event.x, event.y)
                if (mouseButtons == 0 || wm.server.input.pointerFocus == h?.surface) wm.pointerMove(h)
                return true
            }

            MotionEvent.ACTION_BUTTON_PRESS, MotionEvent.ACTION_BUTTON_RELEASE -> {
                val h = window.renderer?.hitTest(event.x, event.y)
                val buttons = mouseMask(event.buttonState)
                val pressed = event.actionMasked == MotionEvent.ACTION_BUTTON_PRESS
                if (pressed && mouseButtons == 0 && (h == null || !wm.onPress(window, h))) return true
                wm.pointerMove(h)
                for ((bit, code) in MOUSE_BUTTONS) {
                    val was = mouseButtons and bit != 0
                    val pressedNow = buttons and bit != 0
                    if (!was && pressedNow) wm.pointerButton(code, true)
                    if (was && !pressedNow) wm.pointerButton(code, false)
                }
                mouseButtons = buttons
                return true
            }

            MotionEvent.ACTION_UP -> {
                mouseButtons = 0
                return true
            }

            else -> return false
        }
    }

    private fun mouseMask(state: Int) =
        (if (state and MotionEvent.BUTTON_PRIMARY != 0) 1 else 0) or
            (if (state and MotionEvent.BUTTON_SECONDARY != 0) 2 else 0) or
            (if (state and MotionEvent.BUTTON_TERTIARY != 0) 4 else 0)

    private companion object {
        val MOUSE_BUTTONS = listOf(1 to BTN_LEFT, 2 to BTN_RIGHT, 4 to BTN_MIDDLE)
    }
}
