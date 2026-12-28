package com.muskan.ranobecontrol

import android.content.Context
import java.io.BufferedReader
import java.io.InputStreamReader
import java.net.Inet4Address
import java.net.NetworkInterface
import java.net.ServerSocket
import java.util.concurrent.Executors
import kotlin.random.Random

/**
 * Tiny HTTP server (no dependencies) hosted *inside this app* on port 8765.
 * Open the page from any browser tab — same Wi-Fi, or over the internet via
 * Tailscale / port-forward / tunnel to this phone's IP.
 *   GET  /?k=<token>          control page (open in any browser tab)
 *   GET  /status?k=<token>    {"userscript":bool,"queued":n,"last":"..."}
 *   POST /api/cmd?k=<token>   body: cmd=next|prev|scroll_down|...  (queued + routed)
 *   GET  /api/poll?k=<token>  long-poll used by the Firefox userscript
 *   GET  /ranobe-control.user.js?k=<token>  userscript to install in Violentmonkey
 */
object WebServer {
    const val PORT = 8765
    @Volatile private var server: ServerSocket? = null
    private val queue = java.util.concurrent.ConcurrentLinkedQueue<String>()

    fun enqueue(cmd: Cmd) { queue.add(cmd.name.lowercase()) }
    fun userscriptActive(): Boolean =
        ControlState.userscriptLastSeen > 0 && System.currentTimeMillis() - ControlState.userscriptLastSeen < 15_000
    fun userscriptUrl(): String = "http://127.0.0.1:$PORT/ranobe-control.user.js?k=${ControlState.serverToken}"

    fun localIps(): List<String> = try {
        NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>().map { it.hostAddress }.filterNotNull()
    } catch (_: Exception) { emptyList() }

    fun urls(): List<String> = localIps().map { "http://$it:$PORT/?k=${ControlState.serverToken}" }

    @Synchronized
    fun start(ctx: Context) {
        if (server != null) return
        // Token persists across restarts so the installed userscript stays valid.
        val prefs = ctx.applicationContext.getSharedPreferences("web", Context.MODE_PRIVATE)
        ControlState.serverToken = prefs.getString("token", null)?.takeIf { it.isNotEmpty() }
            ?: (1..8).map { "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"[Random.nextInt(32)] }.joinToString("")
                .also { prefs.edit().putString("token", it).apply() }
        val app = ctx.applicationContext
        val pool = Executors.newCachedThreadPool()
        Thread {
            try {
                val s = ServerSocket(PORT).also { server = it }
                ControlState.serverRunning = true
                while (!s.isClosed) {
                    val sock = s.accept()
                    pool.execute { handle(app, sock) }
                }
            } catch (_: Exception) { }
            ControlState.serverRunning = false
        }.apply { isDaemon = true }.start()
    }

    private fun handle(ctx: Context, sock: java.net.Socket) {
        try {
            val reader = BufferedReader(InputStreamReader(sock.getInputStream()))
            val first = reader.readLine() ?: return sock.close()
            var line: String?; var body = ""
            val headers = mutableMapOf<String, String>()
            while (reader.readLine().also { line = it } != null && line!!.isNotEmpty()) {
                val p = line!!.split(":", limit = 2); if (p.size == 2) headers[p[0].lowercase().trim()] = p[1].trim()
            }
            val len = headers["content-length"]?.toIntOrNull() ?: 0
            if (len > 0) { val buf = CharArray(len); var read = 0; while (read < len) { val n = reader.read(buf, read, len - read); if (n < 0) break; read += n }; body = String(buf, 0, read) }
            val parts = first.split(" ")
            val method = parts.getOrNull(0) ?: "GET"
            val rawPath = parts.getOrNull(1) ?: "/"
            val path = rawPath.substringBefore("?")
            val query = rawPath.substringAfter("?", "").split("&").mapNotNull {
                val kv = it.split("=", limit = 2); if (kv.size == 2) kv[0] to java.net.URLDecoder.decode(kv[1], "UTF-8") else null
            }.toMap()
            val token = query["k"] ?: headers["x-token"] ?: ""
            val authed = token == ControlState.serverToken && token.isNotEmpty()

            fun respond(code: Int, type: String, payload: String) {
                val bytes = payload.toByteArray(Charsets.UTF_8)
                sock.getOutputStream().write(
                    ("HTTP/1.1 $code OK\r\nContent-Type: $type\r\nContent-Length: ${bytes.size}\r\n" +
                     "Access-Control-Allow-Origin: *\r\nAccess-Control-Allow-Headers: x-token,content-type\r\n" +
                     "Access-Control-Allow-Methods: GET,POST,OPTIONS\r\nConnection: close\r\n\r\n").toByteArray()
                )
                sock.getOutputStream().write(bytes); sock.getOutputStream().flush()
            }
            when {
                method == "OPTIONS" -> respond(204, "text/plain", "")
                // Loopback-only: lets the GitHub-Pages copy of the userscript (which can't embed the
                // token) learn it. LAN/internet callers get 403 — checked against the socket peer.
                path == "/api/token" -> if (sock.inetAddress?.isLoopbackAddress == true)
                    respond(200, "application/json", """{"token":"${ControlState.serverToken}"}""")
                    else respond(403, "application/json", """{"error":"loopback only"}""")
                !authed -> respond(403, "text/html", "<h2>403 — wrong/missing token</h2><p>Open the exact URL shown in the RanobeControl app (it ends with ?k=…).</p>")
                path == "/" || path == "/index.html" -> respond(200, "text/html; charset=utf-8", page(token))
                path == "/ranobe-control.user.js" -> respond(200, "text/javascript; charset=utf-8", userscript(token))
                path == "/status" -> respond(200, "application/json",
                    """{"userscript":${userscriptActive()},"queued":${queue.size},"server":${ControlState.serverRunning},"last":"${ControlState.lastResult.replace("\"", "'")}"}""")
                path == "/api/poll" -> {
                    ControlState.userscriptLastSeen = System.currentTimeMillis()
                    var next: String? = null
                    val deadline = System.currentTimeMillis() + 25_000
                    while (System.currentTimeMillis() < deadline && next == null) {
                        next = queue.poll()
                        if (next == null) Thread.sleep(200)
                    }
                    ControlState.userscriptLastSeen = System.currentTimeMillis()
                    respond(200, "application/json", """{"cmd":${if (next == null) "null" else "\"$next\""}}""")
                }
                path == "/api/cmd" && method == "POST" -> {
                    val cmdName = Regex("""cmd=([a-z_]+)""").find(body)?.groupValues?.get(1) ?: query["cmd"] ?: ""
                    val cmd = runCatching { Cmd.valueOf(cmdName.uppercase()) }.getOrNull()
                    if (cmd == null) respond(400, "application/json", """{"error":"unknown cmd $cmdName"}""")
                    else { CommandBus.dispatch(ctx, cmd); respond(200, "application/json", """{"ok":true,"cmd":"$cmdName"}""") }
                }
                else -> respond(404, "text/plain", "not found: $path")
            }
        } catch (_: Exception) { } finally { runCatching { sock.close() } }
    }

    private fun page(token: String) = """<!doctype html><html><head><meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1"><title>RanobeControl</title>
<style>body{font-family:system-ui;margin:16px;background:#111;color:#eee}button{font-size:20px;padding:16px 20px;margin:6px;border:0;border-radius:12px;background:#2a6;color:#fff}button:active{opacity:.6}#st{opacity:.8;margin:12px 0}</style></head><body>
<h2>RanobeControl — ranobes.top in Firefox</h2><div id="st">…</div>
<button onclick="cmd('open')">Open ranobes.top</button><br>
<button onclick="cmd('scroll_down')">▼ Scroll</button>
<button onclick="cmd('scroll_up')">▲ Up</button>
<button onclick="cmd('top')">⤒ Top</button>
<button onclick="cmd('bottom')">⤓ Bottom</button><br>
<button onclick="cmd('next')">Next chapter »</button>
<button onclick="cmd('prev')">« Prev chapter</button><br>
<button onclick="cmd('back')">← Back</button>
<button onclick="cmd('reload')">⟳ Reload</button>
<script>const K='$token';sessionStorage.k=K;
async function poll(){try{const r=await(await fetch('/status?k='+K)).json();document.getElementById('st').textContent='userscript in Firefox: '+(r.userscript?'ON':'OFF — install it (see app)')+' | queued: '+r.queued+' | last: '+r.last}catch(e){document.getElementById('st').textContent='server unreachable'}}
async function cmd(c){await fetch('/api/cmd?k='+K,{method:'POST',body:'cmd='+c});setTimeout(poll,1200)}
poll();setInterval(poll,3000);</script></body></html>"""

    /** Runs inside Firefox (Tampermonkey / Violentmonkey / Greasemonkey) on ranobes.top. Selectors from a real chapter dump:
     *  nav bars are `.rd-nav` (top `.rd-nav--top`, bottom `.rd-nav block`), Next is `a#next` /
     *  bottom-bar `a[rel=next]`, Prev is `a#prev` / `a[rel=prev]`, chapter text is `#arrticle`.
     *  Note: site may swap chapters in place (reader-nav.js) without reload — poll loop survives that. */
    private fun userscript(token: String) = """// ==UserScript==
// @name         RanobeControl
// @namespace   ranobecontrol
// @match       *://ranobes.top/*
// @run-at      document-idle
// @grant       GM_xmlhttpRequest
// @grant       GM.xmlHttpRequest
// @connect     127.0.0.1
// @connect     localhost
// ==/UserScript==
(function () {
  'use strict';
  var BASE = 'http://127.0.0.1:8765', K = '$token';
  function findNav(dir) {
    // Real ranobes.top markup (verified from chapter dump): .rd-nav bars, a#next / a#prev,
    // bottom bar carries rel=next|prev. Prefer bottom bar (rel), then top bar (id), then text.
    var sels = dir > 0 ? ['.rd-nav a[rel~=next]', 'a#next'] : ['.rd-nav a[rel~=prev]', 'a#prev'];
    for (var i = 0; i < sels.length; i++) { var el = document.querySelector(sels[i]); if (el) return el; }
    var links = Array.prototype.slice.call(document.querySelectorAll('.rd-nav a[href]'));
    return links.find(function (a) {
      var t = (a.textContent || '').trim().toLowerCase();
      return dir > 0 ? /^next\b/.test(t) : /^(prev|previous)\b/.test(t);
    });
  }
  function run(c) {
    var page = window.innerHeight * 0.85, el;
    switch (c) {
      case 'scroll_down': window.scrollBy(0, page); break;
      case 'scroll_up': window.scrollBy(0, -page); break;
      case 'top': window.scrollTo(0, 0); break;
      case 'bottom': window.scrollTo(0, document.body.scrollHeight); break;
      case 'next': el = findNav(1); if (el) el.click(); else window.scrollTo(0, document.body.scrollHeight); break;
      case 'prev': el = findNav(-1); if (el) el.click(); else window.scrollTo(0, 0); break;
      case 'back': history.back(); break;
      case 'reload': location.reload(); break;
      case 'open': location.href = 'https://ranobes.top/'; break;
    }
  }
  function gmGet(url, done, err) {
    if (typeof GM_xmlhttpRequest === 'function') {           // Tampermonkey / Violentmonkey
      GM_xmlhttpRequest({ method: 'GET', url: url, timeout: 30000,
        onload: function (r) { done(r.responseText); }, onerror: err });
    } else if (typeof GM !== 'undefined' && GM.xmlHttpRequest) {  // Greasemonkey 4+ (Promise API)
      GM.xmlHttpRequest({ method: 'GET', url: url }).then(function (r) { done(r.responseText); }).catch(err);
    } else {
      fetch(url).then(function (r) { return r.text(); }).then(done).catch(err);
    }
  }
  // App-served copy embeds K. GitHub-Pages copy has K='' and fetches it from the app (loopback-only endpoint).
  function ensureToken(next) {
    if (K) return next();
    gmGet(BASE + '/api/token', function (txt) {
      try { K = JSON.parse(txt).token || ''; } catch (e) {}
      if (K) next(); else setTimeout(function () { ensureToken(next); }, 2000);
    }, function () { setTimeout(function () { ensureToken(next); }, 2000); });
  }
  function poll() {
    ensureToken(function () {
      gmGet(BASE + '/api/poll?k=' + K, function (txt) {
        try { var c = JSON.parse(txt).cmd; if (c) run(c); } catch (e) {}
        setTimeout(poll, 300);
      }, function () { K = ''; setTimeout(poll, 2000); });
    });
  }
  poll();
})();
"""
}
