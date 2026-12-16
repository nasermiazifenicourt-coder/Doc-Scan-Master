package bd.docscanner.app

import android.content.Context
import android.graphics.Bitmap
import com.googlecode.tesseract.android.TessBaseAPI
import java.io.File

object Ocr {
    data class Word(val text: String, val l: Int, val t: Int, val r: Int, val b: Int)
    data class Result(val text: String, val words: List<Word>, val w: Int, val h: Int)

    private lateinit var ctx: Context
    private val lock = Any()

    fun init(c: Context) { ctx = c.applicationContext }

    private fun dataRoot() = File(ctx.filesDir, "tess")

    @Synchronized
    private fun ensureData() {
        val td = File(dataRoot(), "tessdata").also { it.mkdirs() }
        for (l in listOf("eng", "ben")) {
            val f = File(td, "$l.traineddata")
            val asset = "tessdata/$l.traineddata"
            val size = ctx.assets.openFd(asset).use { it.length }
            if (!f.exists() || f.length() != size) {
                ctx.assets.open(asset).use { i -> f.outputStream().use { o -> i.copyTo(o) } }
            }
        }
    }

    /** lang: "eng", "ben" or "ben+eng". Blocking – call from a background thread. */
    fun recognize(bmp: Bitmap, lang: String, withWords: Boolean = false): Result {
        ensureData()
        synchronized(lock) {
            val api = TessBaseAPI()
            try {
                if (!api.init(dataRoot().path, lang)) return Result("", emptyList(), bmp.width, bmp.height)
                api.pageSegMode = TessBaseAPI.PageSegMode.PSM_AUTO
                api.setImage(bmp)
                val text = api.utF8Text ?: ""
                val words = ArrayList<Word>()
                if (withWords) {
                    val it = api.resultIterator
                    if (it != null) {
                        it.begin()
                        do {
                            val t = it.getUTF8Text(TessBaseAPI.PageIteratorLevel.RIL_WORD)
                            val r = it.getBoundingRect(TessBaseAPI.PageIteratorLevel.RIL_WORD)
                            if (!t.isNullOrBlank() && r != null) words.add(Word(t.trim(), r.left, r.top, r.right, r.bottom))
                        } while (it.next(TessBaseAPI.PageIteratorLevel.RIL_WORD))
                        it.delete()
                    }
                }
                return Result(text.trim(), words, bmp.width, bmp.height)
            } finally {
                api.recycle()
            }
        }
    }
}
