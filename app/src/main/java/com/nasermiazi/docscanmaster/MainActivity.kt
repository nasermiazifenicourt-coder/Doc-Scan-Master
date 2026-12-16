package com.nasermiazi.docscanmaster

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed class Screen {
    data object Home : Screen()
    data class Camera(val mode: ScanMode, val docId: String? = null) : Screen()
    data class Crop(val index: Int) : Screen()
    data object Filter : Screen()
    data class DocView(val id: String) : Screen()
    data class PageView(val id: String, val index: Int) : Screen()
    data class Annotate(val id: String, val pageId: String) : Screen()
    data class OcrView(val id: String, val pageId: String? = null) : Screen()
    data object Qr : Screen()
    data object QrMake : Screen()
    data object Trash : Screen()
    data class IdPhoto(val path: String) : Screen()
}

enum class ScanMode { SINGLE, BATCH, ID_CARD, BOOK, OCR }

object Nav {
    val stack = mutableStateListOf<Screen>(Screen.Home)
    fun go(s: Screen) { stack.add(s) }
    fun back() { if (stack.size > 1) stack.removeAt(stack.lastIndex) }
    fun replace(s: Screen) { stack[stack.lastIndex] = s }
    fun home() { while (stack.size > 1) stack.removeAt(stack.lastIndex) }
}

class MainActivity : ComponentActivity() {
    private var locked by mutableStateOf(false)
    private var leftAt = 0L
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Prefs.init(this); Store.init(this); Session.appContext = applicationContext
        PDFBoxResourceLoader.init(applicationContext)
        locked = Prefs.pin.isNotEmpty()
        setContent {
            AppTheme {
                Surface(Modifier.fillMaxSize()) {
                    Box {
                        AppContent()
                        if (locked && Prefs.pin.isNotEmpty()) LockScreen { locked = false }
                        BusyOverlay()
                    }
                }
            }
        }
    }
    override fun onStop() { super.onStop(); leftAt = System.currentTimeMillis() }
    override fun onStart() {
        super.onStart()
        // A grace period, so share sheets and file pickers don't trigger the lock.
        if (leftAt > 0 && System.currentTimeMillis() - leftAt > 60_000 && Prefs.pin.isNotEmpty()) locked = true
    }
}

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val dark = when (Prefs.theme) { "dark" -> true; "light" -> false; else -> isSystemInDarkTheme() }
    val colors = if (dark) darkColorScheme(
        primary = Color(0xFFA5B4FC), onPrimary = Color(0xFF1E1B4B), primaryContainer = Color(0xFF3730A3), onPrimaryContainer = Color(0xFFE0E7FF),
        secondary = Color(0xFFFBBF24), secondaryContainer = Color(0xFF312E81), background = Color(0xFF0F1020), surface = Color(0xFF0F1020),
    ) else lightColorScheme(
        primary = Color(0xFF4F46E5), onPrimary = Color.White, primaryContainer = Color(0xFFE0E7FF), onPrimaryContainer = Color(0xFF1E1B4B),
        secondary = Color(0xFFD97706), secondaryContainer = Color(0xFFE0E7FF), background = Color(0xFFF6F7FB), surface = Color(0xFFF6F7FB),
    )
    MaterialTheme(colors, content = content)
}

/** Long-running work with a spinner and a readable error. */
object Busy {
    var message by mutableStateOf<String?>(null)
    var error by mutableStateOf<String?>(null)
    var result by mutableStateOf<List<File>?>(null)
    private val scope = kotlinx.coroutines.MainScope()
    fun <T> run(msg: String = t("অপেক্ষা করুন…", "Please wait…"), work: suspend () -> T, done: (T) -> Unit = {}) {
        if (message != null) return
        message = msg
        scope.launch {
            val r = try { Result.success(withContext(Dispatchers.Default) { work() }) } catch (e: Throwable) { Result.failure(e) }
            message = null
            r.onSuccess(done).onFailure { error = it.message ?: it.javaClass.simpleName }
        }
    }
}

@Composable
fun BusyOverlay() {
    val c = LocalContext.current
    Busy.message?.let {
        BackHandler {}
        Surface(onClick = {}, modifier = Modifier.fillMaxSize(), color = Color.Black.copy(alpha = .5f)) {
            Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = Color.White)
                Spacer(Modifier.height(16.dp)); Text(it, color = Color.White)
            }
        }
    }
    Busy.error?.let {
        AlertDialog(onDismissRequest = { Busy.error = null },
            confirmButton = { TextButton({ Busy.error = null }) { Text("OK") } },
            title = { Text(t("সমস্যা হয়েছে", "Something went wrong")) }, text = { Text(it) })
    }
    Busy.result?.let { files ->
        AlertDialog(onDismissRequest = { Busy.result = null },
            title = { Text(t("ফাইল তৈরি হয়েছে", "File ready")) },
            text = { Text(files.joinToString("\n") { "${it.name}  (${it.length() / 1024} KB)" }.take(600)) },
            confirmButton = { TextButton({ Busy.result = null; Export.share(c, files) }) { Text(t("শেয়ার", "Share")) } },
            dismissButton = {
                Row {
                    if (files.size == 1 && files[0].extension == "pdf") TextButton({ Export.print(c, files[0]) }) { Text(t("প্রিন্ট", "Print")) }
                    TextButton({
                        Busy.result = null
                        Busy.run(work = { Export.saveToDevice(c, files) }) { Toast.makeText(c, it, Toast.LENGTH_LONG).show() }
                    }) { Text(t("ফোনে সেভ", "Save")) }
                }
            })
    }
}

@Composable
fun AppContent() {
    BackHandler(Nav.stack.size > 1) { Nav.back() }
    when (val s = Nav.stack.last()) {
        Screen.Home -> HomeScreen()
        is Screen.Camera -> CameraScreen(s)
        is Screen.Crop -> CropScreen(s.index)
        Screen.Filter -> FilterScreen()
        is Screen.DocView -> DocScreen(s.id)
        is Screen.PageView -> PageScreen(s.id, s.index)
        is Screen.Annotate -> AnnotateScreen(s.id, s.pageId)
        is Screen.OcrView -> OcrScreen(s.id, s.pageId)
        Screen.Qr -> QrScreen()
        Screen.QrMake -> QrMakeScreen()
        Screen.Trash -> TrashScreen()
        is Screen.IdPhoto -> IdPhotoScreen(s.path)
    }
}
