package com.muskan.ranobecontrol

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.muskan.ranobecontrol.ui.theme.RanobeControlTheme
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { RanobeControlTheme { Surface(Modifier.fillMaxSize()) { Panel() } } }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Panel() {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1000); tick++ } }
    @Suppress("UNUSED_EXPRESSION") tick // recompose each second -> live status
    val urls = remember(ControlState.serverRunning, ControlState.serverToken) { WebServer.urls() }

    Scaffold(topBar = { CenterAlignedTopAppBar(title = { Text("RanobeControl") }) }) { pad ->
        Column(
            Modifier.padding(pad).padding(16.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Text("Firefox userscript: " + if (WebServer.userscriptActive()) "ON" else "OFF", style = MaterialTheme.typography.titleMedium)
            Text("Web server: " + if (ControlState.serverRunning) "running on :${WebServer.PORT}" else "not running")
            Text("Last command: ${ControlState.lastResult}")
            if (urls.isNotEmpty()) urls.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
            Text(
                "Open that URL in any browser tab (same Wi-Fi, or via Tailscale/port-forward over the internet). " +
                "Its buttons drive Firefox here. Keep the token (?k=…) secret — anyone with it can control this phone's Firefox.",
                style = MaterialTheme.typography.bodySmall
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    WebServer.start(ctx)
                    Toast.makeText(ctx, "Web control starting…", Toast.LENGTH_SHORT).show()
                }) { Text("1. Start web control") }
                Button(onClick = {
                    WebServer.start(ctx)
                    runCatching { ctx.startActivity(CommandBus.firefoxIntent(ctx, WebServer.userscriptUrl())) }
                }) { Text("2. Install userscript in Firefox") }
            }
            Text(
                "Userscript setup: install Tampermonkey (or Violentmonkey) from AMO in Firefox Android, then tap button 2 and confirm " +
                "Install. It runs on ranobes.top chapter pages and polls this phone at 127.0.0.1.",
                style = MaterialTheme.typography.bodySmall
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    if (!Settings.canDrawOverlays(ctx)) ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")))
                    else ctx.startService(Intent(ctx, OverlayService::class.java))
                }) { Text("Floating bubble (overlay)") }
            }
            HorizontalDivider()
            Text("Buttons here — same commands as the web page:", style = MaterialTheme.typography.titleSmall)
            fun cmd(c: Cmd) = CommandBus.dispatch(ctx, c)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { cmd(Cmd.OPEN) }) { Text("Open ranobes.top") }
                Button(onClick = { cmd(Cmd.NEXT) }) { Text("Next »") }
                Button(onClick = { cmd(Cmd.PREV) }) { Text("« Prev") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { cmd(Cmd.SCROLL_DOWN) }) { Text("▼ Scroll") }
                Button(onClick = { cmd(Cmd.SCROLL_UP) }) { Text("▲ Up") }
                Button(onClick = { cmd(Cmd.TOP) }) { Text("Top") }
                Button(onClick = { cmd(Cmd.BOTTOM) }) { Text("Bottom") }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { cmd(Cmd.BACK) }) { Text("← Back") }
                Button(onClick = { cmd(Cmd.RELOAD) }) { Text("⟳ Reload") }
            }
            Text(
                "How it works: another app cannot inject JS into Firefox directly (sandboxed), so the userscript inside " +
                "Firefox polls this app's local server and runs JS in the page. Commands queue until it picks them up.",
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
