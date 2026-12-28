package com.muskan.ranobecontrol

import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.IBinder
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout

/** Floating bubble over Firefox with the same commands as the web page. */
class OverlayService : Service() {
    private var wm: WindowManager? = null
    private var panel: View? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        if (!android.provider.Settings.canDrawOverlays(this)) { stopSelf(); return }
        wm = getSystemService("window") as WindowManager // Context.WINDOW_MANAGER_SERVICE, removed in API 37 stubs
        val ctx = this
        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.argb(220, 20, 20, 20))
        }
        fun btn(label: String, cmd: Cmd) = Button(ctx).apply {
            text = label; textSize = 15f
            setOnClickListener { CommandBus.dispatch(ctx, cmd) }
        }.also { box.addView(it) }
        // Drag handle: first row drags the panel; buttons below remain clickable.
        val handle = Button(ctx).apply { text = "⠿ drag"; textSize = 12f }
        box.addView(handle)
        btn("▼", Cmd.SCROLL_DOWN); btn("▲", Cmd.SCROLL_UP)
        btn("Next »", Cmd.NEXT); btn("« Prev", Cmd.PREV)
        btn("⟳", Cmd.RELOAD); btn("✕", Cmd.BACK)

        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.END; x = 8; y = 120 }
        var ox = 0; var oy = 0
        handle.setOnTouchListener { _, ev ->
            when (ev.action) {
                MotionEvent.ACTION_DOWN -> { ox = ev.rawX.toInt(); oy = ev.rawY.toInt(); true }
                MotionEvent.ACTION_MOVE -> { lp.x += (ev.rawX - ox).toInt() * -1; lp.y += (ev.rawY - oy).toInt(); ox = ev.rawX.toInt(); oy = ev.rawY.toInt(); wm?.updateViewLayout(box, lp); true }
                else -> false
            }
        }
        panel = box
        runCatching { wm?.addView(box, lp) }
    }

    override fun onDestroy() { panel?.let { runCatching { wm?.removeView(it) } }; super.onDestroy() }
}
