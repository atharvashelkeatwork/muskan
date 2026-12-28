package com.muskan.ranobecontrol

import android.content.Context
import android.content.Intent
import android.net.Uri

/** Shared state read by the web page (/status) and the in-app panel. */
object ControlState {
    @Volatile var serverRunning = false
    @Volatile var serverToken = ""
    @Volatile var lastResult = "idle"
    @Volatile var userscriptLastSeen = 0L
}

enum class Cmd { OPEN, NEXT, PREV, SCROLL_DOWN, SCROLL_UP, TOP, BOTTOM, BACK, RELOAD }

object CommandBus {
    const val FIREFOX_PACKAGES = "org.mozilla.firefox"

    fun firefoxIntent(ctx: Context, url: String = "https://ranobes.top"): Intent {
        val i = Intent(Intent.ACTION_VIEW, Uri.parse(url))
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (ctx.packageManager.getLaunchIntentForPackage(FIREFOX_PACKAGES) != null) i.setPackage(FIREFOX_PACKAGES)
        return i
    }

    /** Entry point for web page, overlay and in-app buttons: queue for the Firefox userscript (its only executor). */
    fun dispatch(ctx: Context, cmd: Cmd, url: String = "https://ranobes.top") {
        val app = ctx.applicationContext
        WebServer.enqueue(cmd)
        ControlState.lastResult = "queued for userscript: $cmd"
        if (cmd == Cmd.OPEN) runCatching { app.startActivity(firefoxIntent(app, url)) }
    }
}
