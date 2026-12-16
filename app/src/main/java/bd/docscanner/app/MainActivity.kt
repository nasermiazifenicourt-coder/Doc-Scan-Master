package bd.docscanner.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

class MainActivity : ComponentActivity() {
    private val vm: AppVM by viewModels()
    private var stoppedAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) handleIncoming(intent)
        setContent {
            AppTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Root(vm)
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncoming(intent)
    }

    override fun onStop() { super.onStop(); stoppedAt = System.currentTimeMillis() }
    override fun onStart() {
        super.onStart()
        if (stoppedAt > 0 && Prefs.hasPin && System.currentTimeMillis() - stoppedAt > 30_000) vm.unlocked = false
    }

    private fun handleIncoming(i: Intent?) {
        i ?: return
        val uris = ArrayList<Uri>()
        when (i.action) {
            Intent.ACTION_SEND -> @Suppress("DEPRECATION") (i.getParcelableExtra<Uri>(Intent.EXTRA_STREAM))?.let { uris.add(it) }
            Intent.ACTION_SEND_MULTIPLE -> @Suppress("DEPRECATION") i.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)?.let { uris.addAll(it) }
            else -> return
        }
        if (uris.isEmpty()) return
        val pdf = contentResolver.getType(uris[0]) == "application/pdf"
        if (!pdf) vm.importAndReview(uris, null, 3)
        else vm.work(tr("Importing...", "ইমপোর্ট হচ্ছে..."), { Repo.importPdfs(uris, null) }, { d -> vm.push(Screen.Doc(d.id)) })
    }
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = when (Prefs.theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val cs = if (dark) darkColorScheme(
        primary = Color(0xFF4DD0E1), onPrimary = Color(0xFF00363B), primaryContainer = Color(0xFF004F56),
        secondary = Color(0xFFFFCA28), background = Color(0xFF101416), surface = Color(0xFF101416)
    ) else lightColorScheme(
        primary = Color(0xFF0E7C86), onPrimary = Color.White, primaryContainer = Color(0xFFCDEFF2),
        secondary = Color(0xFFF59E0B), background = Color(0xFFF6F8F9), surface = Color(0xFFFFFFFF)
    )
    MaterialTheme(colorScheme = cs, content = content)
}

@Composable
fun Root(vm: AppVM) {
    BackHandler(enabled = vm.stack.size > 1) { vm.pop() }
    Box(Modifier.fillMaxSize()) {
        when (val s = vm.stack.last()) {
            Screen.Home -> HomeScreen(vm)
            is Screen.Camera -> CameraScreen(vm, s.mode, s.docId)
            is Screen.Crop -> CropScreen(vm, s.docId, s.pageId, s.fromCamera, s.src, s.queue)
            is Screen.Doc -> DocScreen(vm, s)
            Screen.Settings -> SettingsScreen(vm)
            Screen.Trash -> TrashScreen(vm)
        }
        vm.busy?.let { msg ->
            Box(Modifier.fillMaxSize().then(Modifier), contentAlignment = Alignment.Center) {
                Surface(color = Color(0xCC000000), modifier = Modifier.fillMaxSize().pointerInput(Unit) { detectTapGestures { } }) {}
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = Color.White, modifier = Modifier.size(44.dp))
                    Text(msg, color = Color.White, modifier = Modifier.padding(top = 14.dp))
                    if (vm.progress.isNotEmpty()) Text(vm.progress, color = Color.White.copy(alpha = .8f))
                }
            }
        }
        if (!vm.unlocked && Prefs.hasPin) {
            PinScreen(onOk = { vm.unlocked = true })
        }
    }
}
