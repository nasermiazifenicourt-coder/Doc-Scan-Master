package bd.docscanner.app

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.opencv.android.OpenCVLoader
import java.security.MessageDigest

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        Repo.init(this)
        Ocr.init(this)
        OpenCVLoader.initLocal()
        Detector.ctx = this
    }
}

/** Bilingual helper: Bengali is the default language. */
fun tr(en: String, bn: String): String = if (Prefs.lang == "bn") bn else en

object Prefs {
    private lateinit var sp: SharedPreferences
    var lang by mutableStateOf("bn")
    var theme by mutableStateOf("system")
    var defFilter by mutableStateOf(Filt.AUTO)
    var defSize by mutableStateOf(PageSize.A4)
    var defQuality by mutableStateOf(Quality.HIGH)
    var autoCapture by mutableStateOf(false)
    var autoCrop by mutableStateOf(true)
    var cropAfter by mutableStateOf(true)
    var grid by mutableStateOf(false)
    var ocrLang by mutableStateOf("ben+eng")
    var gridView by mutableStateOf(true)
    var sort by mutableIntStateOf(0)
    var pinHash by mutableStateOf("")

    val hasPin get() = pinHash.isNotEmpty()

    fun init(c: Context) {
        sp = c.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        lang = sp.getString("lang", "bn")!!
        theme = sp.getString("theme", "system")!!
        defFilter = runCatching { Filt.valueOf(sp.getString("filter", "AUTO")!!) }.getOrDefault(Filt.AUTO)
        defSize = runCatching { PageSize.valueOf(sp.getString("size", "A4")!!) }.getOrDefault(PageSize.A4)
        defQuality = runCatching { Quality.valueOf(sp.getString("quality", "HIGH")!!) }.getOrDefault(Quality.HIGH)
        autoCapture = sp.getBoolean("autoCapture", false)
        autoCrop = sp.getBoolean("autoCrop", true)
        cropAfter = sp.getBoolean("cropAfterV3", true)
        grid = sp.getBoolean("grid", false)
        ocrLang = sp.getString("ocrLang", "ben+eng")!!
        gridView = sp.getBoolean("gridView", true)
        sort = sp.getInt("sort", 0)
        pinHash = sp.getString("pin", "")!!
    }

    fun save() {
        sp.edit().putString("lang", lang).putString("theme", theme).putString("filter", defFilter.name)
            .putString("size", defSize.name).putString("quality", defQuality.name)
            .putBoolean("autoCapture", autoCapture).putBoolean("autoCrop", autoCrop).putBoolean("cropAfterV3", cropAfter)
            .putBoolean("grid", grid).putString("ocrLang", ocrLang).putBoolean("gridView", gridView)
            .putInt("sort", sort).putString("pin", pinHash).apply()
    }

    private fun hash(pin: String): String =
        MessageDigest.getInstance("SHA-256").digest(("ds-salt-$pin").toByteArray()).joinToString("") { "%02x".format(it) }

    fun setPin(pin: String) { pinHash = if (pin.isEmpty()) "" else hash(pin); save() }
    fun checkPin(pin: String) = hash(pin) == pinHash
}

enum class ScanMode(val en: String, val bn: String) {
    SINGLE("Single", "একক"),
    BATCH("Batch", "ব্যাচ"),
    ID_CARD("ID card", "আইডি কার্ড"),
    PASSPORT("Passport", "পাসপোর্ট"),
    BOOK("Book", "বই"),
    TEXT("Text (OCR)", "টেক্সট"),
    QR("QR code", "কিউআর")
}

sealed interface Screen {
    data object Home : Screen
    data class Camera(val mode: ScanMode, val docId: String?) : Screen
    data class Crop(val docId: String, val pageId: String, val fromCamera: Boolean, val src: Int = 0, val queue: List<String> = emptyList()) : Screen
    data class Doc(val docId: String, val ocr: Boolean = false, val export: String = "") : Screen
    data object Settings : Screen
    data object Trash : Screen
}

class AppVM(app: Application) : AndroidViewModel(app) {
    val stack = mutableStateListOf<Screen>(Screen.Home)
    var busy by mutableStateOf<String?>(null)
    var progress by mutableStateOf("")
    var unlocked by mutableStateOf(!Prefs.hasPin)
    var homeTab by mutableIntStateOf(0)

    fun push(s: Screen) { stack.add(s) }
    fun pop(): Boolean { if (stack.size > 1) { stack.removeAt(stack.size - 1); return true }; return false }
    /** Import images, then walk through a crop preview (auto border + correction) for every new page.
     *  src: 1 camera/existing doc, 0 camera/new doc, 2 doc screen, 3 home. */
    fun importAndReview(uris: List<android.net.Uri>, docId: String?, src: Int, onDoc: (String) -> Unit = {}) {
        work(tr("Importing...", "ইমপোর্ট হচ্ছে..."), {
            val before = docId?.let { Repo.doc(it)?.pages?.map { p -> p.id } } ?: emptyList()
            val d = Repo.importImages(uris, docId, Prefs.defFilter, true)
            Pair(d.id, d.pages.map { it.id }.filter { it !in before })
        }, { r ->
            onDoc(r.first)
            if (r.second.isNotEmpty()) push(Screen.Crop(r.first, r.second[0], true, src, r.second.drop(1)))
            else if (src == 3) push(Screen.Doc(r.first))
        })
    }

    fun replaceTop(s: Screen) { if (stack.size > 1) stack.removeAt(stack.size - 1); stack.add(s) }

    fun toast(msg: String) = Toast.makeText(getApplication(), msg, Toast.LENGTH_SHORT).show()

    /** Run heavy work off the main thread behind a progress overlay. */
    fun <T> work(msg: String, block: () -> T, done: (T) -> Unit = {}) {
        viewModelScope.launch {
            busy = msg; progress = ""
            try {
                val r = withContext(Dispatchers.Default) { block() }
                busy = null
                done(r)
            } catch (e: Throwable) {
                busy = null
                toast(tr("Error: ", "ত্রুটি: ") + (e.message ?: e.javaClass.simpleName))
            }
        }
    }

    /** Silent background work (no overlay). */
    fun <T> quiet(block: () -> T, done: (T) -> Unit = {}) {
        viewModelScope.launch {
            try { val r = withContext(Dispatchers.Default) { block() }; done(r) }
            catch (e: Throwable) { toast(tr("Error: ", "ত্রুটি: ") + (e.message ?: "")) }
        }
    }
}
