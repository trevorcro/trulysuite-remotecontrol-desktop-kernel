package com.trulysuite.truly_remote_control

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/**
 * Remote control of this phone's screen from the person watching it on a
 * Truly call (the user asked, 2026-10-16): they move a mouse and click on a
 * touchpad on their phone, and this service draws the mouse pointer (an
 * accessibility overlay, which the screen share captures, so they see it
 * too) and performs the taps, drags and scrolls with gestures.
 *
 * It does nothing on its own: it works only after the user turns "Truly
 * Suite Remote Control" on in Android's Accessibility settings, and the
 * app asks this service to act only while a call's screen share is on and
 * the user has tapped Allow for that person (services/remote_control.dart).
 *
 * Copied from All In One (client/android/.../RemoteControlService.kt) into
 * truly_remote_control (the user asked, 2026-10-25: Truly One too); its
 * channel is TrulyRemoteControlPlugin's. Since 2026-10-26 it is in Truly
 * Suite Remote Control alone (the user asked: "create a separate app just
 * for remote control"), and Truly One, which holds the call and the Allow,
 * sends the gestures through [RemoteControlBridge].
 *
 * It reads nothing on the screen: no window content
 * (canRetrieveWindowContent off), no accessibility events
 * (truly_remote_control_service.xml).
 */
class RemoteControlService : AccessibilityService() {
    companion object {
        /** The service while it is on in Accessibility settings. */
        @Volatile
        var instance: RemoteControlService? = null
    }

    private val main = Handler(Looper.getMainLooper())
    private var windows: WindowManager? = null
    private var pointer: PointerView? = null
    private var params: WindowManager.LayoutParams? = null

    override fun onServiceConnected() {
        instance = this
        windows = getSystemService(Context.WINDOW_SERVICE) as WindowManager
    }

    override fun onUnbind(intent: Intent?): Boolean {
        hideCursor()
        instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        hideCursor()
        instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {}

    override fun onInterrupt() {}

    // ---------------------------------------------------------------- screen

    private fun width(): Int = resources.displayMetrics.widthPixels

    private fun height(): Int = resources.displayMetrics.heightPixels

    private fun px(x: Float) = (x.coerceIn(0f, 1f) * (width() - 1))

    private fun py(y: Float) = (y.coerceIn(0f, 1f) * (height() - 1))

    // ---------------------------------------------------------------- pointer

    /** A white arrow with a black edge, the size of a fingertip. */
    private class PointerView(context: Context) : View(context) {
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; style = Paint.Style.FILL }
        private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK; style = Paint.Style.STROKE; strokeWidth = 3f; strokeJoin = Paint.Join.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            val s = resources.displayMetrics.density * 1.2f
            val path = Path().apply {
                moveTo(2f, 2f)
                lineTo(2f, 22f * s)
                lineTo(6f * s, 17f * s)
                lineTo(10f * s, 26f * s)
                lineTo(14f * s, 24f * s)
                lineTo(10f * s, 15.5f * s)
                lineTo(17f * s, 15.5f * s)
                close()
            }
            canvas.drawPath(path, fill)
            canvas.drawPath(path, edge)
        }
    }

    fun cursor(x: Float, y: Float, visible: Boolean) = main.post {
        if (!visible) {
            hideCursorNow()
            return@post
        }
        val wm = windows ?: return@post
        val view = pointer ?: PointerView(this).also { pointer = it }
        val lp = params ?: WindowManager.LayoutParams(
            (34 * resources.displayMetrics.density).toInt(),
            (34 * resources.displayMetrics.density).toInt(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }.also { params = it }
        lp.x = px(x).toInt()
        lp.y = py(y).toInt()
        try {
            if (view.parent == null) wm.addView(view, lp) else wm.updateViewLayout(view, lp)
        } catch (e: Exception) {
            // The overlay could not be drawn: gestures still work.
        }
    }

    fun hideCursor() {
        main.post { hideCursorNow() }
    }

    private fun hideCursorNow() {
        dragStroke = null
        dragBusy = false
        dragPending = null
        val view = pointer ?: return
        try {
            if (view.parent != null) windows?.removeView(view)
        } catch (e: Exception) {
        }
    }

    // ---------------------------------------------------------------- gestures

    private fun send(stroke: GestureDescription.StrokeDescription, done: (() -> Unit)? = null) {
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, object : GestureResultCallback() {
            override fun onCompleted(g: GestureDescription?) {
                done?.invoke()
            }

            override fun onCancelled(g: GestureDescription?) {
                done?.invoke()
            }
        }, main)
    }

    fun tap(x: Float, y: Float, long: Boolean) {
        val path = Path().apply { moveTo(px(x), py(y)) }
        send(GestureDescription.StrokeDescription(path, 0, if (long) 700 else 60))
    }

    fun swipe(x: Float, y: Float, dx: Float, dy: Float) {
        val path = Path().apply {
            moveTo(px(x), py(y))
            lineTo(px(x + dx), py(y + dy))
        }
        send(GestureDescription.StrokeDescription(path, 0, 260))
    }

    // A drag is one stroke continued in short segments (Android 8 and later);
    // before that the drag is one swipe, made when the button comes up.
    private var dragStroke: GestureDescription.StrokeDescription? = null
    private var dragBusy = false
    private var dragAt = floatArrayOf(0f, 0f)
    private var dragPending: FloatArray? = null
    private var dragEnding = false
    private var dragFrom = floatArrayOf(0f, 0f)

    fun dragStart(x: Float, y: Float) {
        dragFrom = floatArrayOf(x, y)
        dragAt = floatArrayOf(x, y)
        dragPending = null
        dragEnding = false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val path = Path().apply { moveTo(px(x), py(y)) }
        val stroke = GestureDescription.StrokeDescription(path, 0, 40, true)
        dragStroke = stroke
        dragBusy = true
        send(stroke) {
            dragBusy = false
            next()
        }
    }

    fun dragMove(x: Float, y: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        if (dragStroke == null) return
        dragPending = floatArrayOf(x, y)
        if (!dragBusy) next()
    }

    fun dragEnd(x: Float, y: Float) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            swipe(dragFrom[0], dragFrom[1], x - dragFrom[0], y - dragFrom[1])
            return
        }
        if (dragStroke == null) return
        dragPending = floatArrayOf(x, y)
        dragEnding = true
        if (!dragBusy) next()
    }

    /** The next segment of the drag, to where the pointer is now. */
    private fun next() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val last = dragStroke ?: return
        val to = dragPending ?: return
        dragPending = null
        val ending = dragEnding
        val path = Path().apply {
            moveTo(px(dragAt[0]), py(dragAt[1]))
            lineTo(px(to[0]), py(to[1]))
        }
        dragAt = to
        val stroke = last.continueStroke(path, 0, 40, !ending)
        dragStroke = if (ending) null else stroke
        dragBusy = true
        send(stroke) {
            dragBusy = false
            if (!ending) next()
        }
    }

    fun global(action: String) {
        when (action) {
            "back" -> performGlobalAction(GLOBAL_ACTION_BACK)
            "home" -> performGlobalAction(GLOBAL_ACTION_HOME)
            "recents" -> performGlobalAction(GLOBAL_ACTION_RECENTS)
        }
    }

    // ---------------------------------------------------------------- calls

    /**
     * One pointer or gesture call by name, from this app's channel
     * (TrulyRemoteControlPlugin) or from Truly One through
     * [RemoteControlBridge] (2026-10-26): `cursor` {x, y, visible}, `tap`
     * {x, y, long}, `down` / `move` / `up` {x, y}, `swipe` {x, y, dx, dy},
     * `global` {action}, `release`. False for a name it does not know.
     */
    fun perform(
        method: String,
        num: (String) -> Double?,
        flag: (String) -> Boolean?,
        text: (String) -> String?,
    ): Boolean {
        val x = (num("x") ?: 0.5).toFloat()
        val y = (num("y") ?: 0.5).toFloat()
        when (method) {
            "cursor" -> cursor(x, y, flag("visible") != false)
            "tap" -> tap(x, y, flag("long") == true)
            "down" -> dragStart(x, y)
            "move" -> dragMove(x, y)
            "up" -> dragEnd(x, y)
            "swipe" -> swipe(x, y, (num("dx") ?: 0.0).toFloat(), (num("dy") ?: 0.0).toFloat())
            "global" -> global(text("action") ?: "")
            "release" -> hideCursor()
            else -> return false
        }
        return true
    }
}
