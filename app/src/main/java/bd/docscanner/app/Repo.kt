package bd.docscanner.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.*
import kotlin.math.max

object Repo {
    private lateinit var ctx: Context
    private val _docs = MutableStateFlow<List<DocM>>(emptyList())
    val docs: StateFlow<List<DocM>> = _docs.asStateFlow()
    private val _folders = MutableStateFlow<List<FolderM>>(emptyList())
    val folders: StateFlow<List<FolderM>> = _folders.asStateFlow()

    val root get() = File(ctx.filesDir, "docs").also { it.mkdirs() }
    val sigDir get() = File(ctx.filesDir, "signatures").also { it.mkdirs() }
    private val indexFile get() = File(ctx.filesDir, "index.json")

    fun init(c: Context) {
        ctx = c.applicationContext
        load()
    }

    // ------------------------------------------------------------ persistence

    private fun load() {
        runCatching {
            if (!indexFile.exists()) return
            val o = JSONObject(indexFile.readText())
            val da = o.optJSONArray("docs") ?: JSONArray()
            val fa = o.optJSONArray("folders") ?: JSONArray()
            _docs.value = List(da.length()) { DocM.from(da.getJSONObject(it)) }
            _folders.value = List(fa.length()) { FolderM(fa.getJSONObject(it).getString("id"), fa.getJSONObject(it).getString("n")) }
        }
        // purge trash older than 30 days
        val limit = System.currentTimeMillis() - 30L * 24 * 3600 * 1000
        _docs.value.filter { it.trashedAt in 1 until limit }.forEach { deleteForever(it.id) }
    }

    @Synchronized
    private fun persist() {
        val o = JSONObject()
        o.put("docs", JSONArray(_docs.value.map { it.toJson() }))
        o.put("folders", JSONArray(_folders.value.map { JSONObject().put("id", it.id).put("n", it.name) }))
        val tmp = File(indexFile.path + ".tmp")
        tmp.writeText(o.toString())
        tmp.renameTo(indexFile)
    }

    private fun mutate(f: (List<DocM>) -> List<DocM>) {
        synchronized(this) { _docs.value = f(_docs.value); persist() }
    }

    fun doc(id: String): DocM? = _docs.value.firstOrNull { it.id == id }

    // ------------------------------------------------------------------ files

    fun dir(docId: String) = File(root, docId).also { it.mkdirs() }
    fun origFile(docId: String, pageId: String) = File(dir(docId), "${pageId}_o.jpg")
    fun finalFile(docId: String, p: PageM) = File(dir(docId), "${p.id}_f${p.ver}.jpg")
    fun thumbFile(docId: String, p: PageM) = File(dir(docId), "${p.id}_t${p.ver}.jpg")
    private fun ocrFile(docId: String, pageId: String) = File(dir(docId), "$pageId.txt")

    fun newId() = UUID.randomUUID().toString().replace("-", "").take(14)

    fun defaultName(prefix: String = "Scan"): String =
        prefix + " " + SimpleDateFormat("yyyy-MM-dd HH.mm.ss", Locale.US).format(Date())

    // ------------------------------------------------------------------- docs

    fun createDoc(name: String = defaultName(), folder: String = ""): DocM {
        val d = DocM(newId(), name, folder)
        mutate { it + d }
        dir(d.id)
        return d
    }

    /** Adds a captured/imported bitmap as a new page and renders it. Blocking. */
    fun addPage(docId: String, source: Bitmap, quad: List<Float>, filter: Filt, rot: Int = 0): PageM {
        val p = PageM(newId(), quad, rot, filter)
        ImageEngine.saveJpeg(ImageEngine.scaleDown(source, 3200), origFile(docId, p.id), 93)
        writeRender(docId, p)
        mutate { l -> l.map { if (it.id == docId) it.copy(pages = it.pages + p, modified = System.currentTimeMillis()) else it } }
        return p
    }

    private fun writeRender(docId: String, p: PageM) {
        val bmp = ImageEngine.render(origFile(docId, p.id), p, 2400, sigDir) ?: return
        ImageEngine.saveJpeg(bmp, finalFile(docId, p), 90)
        ImageEngine.saveJpeg(ImageEngine.scaleDown(bmp, 360), thumbFile(docId, p), 80)
    }

    /** Change page parameters and (optionally) re-render. Blocking. */
    fun updatePage(docId: String, pageId: String, rerender: Boolean = true, f: (PageM) -> PageM) {
        val old = doc(docId)?.pages?.firstOrNull { it.id == pageId } ?: return
        var np = f(old)
        if (rerender) {
            np = np.copy(ver = old.ver + 1)
            writeRender(docId, np)
        }
        mutate { l ->
            l.map { d ->
                if (d.id != docId) d
                else d.copy(pages = d.pages.map { if (it.id == pageId) np else it }, modified = System.currentTimeMillis())
            }
        }
        if (rerender) {
            finalFile(docId, old).delete(); thumbFile(docId, old).delete()
        }
    }

    fun updateAllPages(docId: String, f: (PageM) -> PageM) {
        doc(docId)?.pages?.forEach { updatePage(docId, it.id, true, f) }
    }

    fun deletePage(docId: String, pageId: String) {
        val d = doc(docId) ?: return
        val p = d.pages.firstOrNull { it.id == pageId } ?: return
        origFile(docId, pageId).delete(); finalFile(docId, p).delete(); thumbFile(docId, p).delete(); ocrFile(docId, pageId).delete()
        mutate { l -> l.map { if (it.id == docId) it.copy(pages = it.pages.filter { x -> x.id != pageId }, modified = System.currentTimeMillis()) else it } }
    }

    fun setPageOrder(docId: String, order: List<String>) {
        mutate { l ->
            l.map { d ->
                if (d.id != docId) d
                else d.copy(pages = order.mapNotNull { id -> d.pages.firstOrNull { it.id == id } }, modified = System.currentTimeMillis())
            }
        }
    }

    fun rename(docId: String, name: String) = mutate { l -> l.map { if (it.id == docId) it.copy(name = name.ifBlank { it.name }, modified = System.currentTimeMillis()) else it } }
    fun setStar(docId: String, v: Boolean) = mutate { l -> l.map { if (it.id == docId) it.copy(starred = v) else it } }
    fun setLock(docId: String, v: Boolean) = mutate { l -> l.map { if (it.id == docId) it.copy(locked = v) else it } }
    fun moveToFolder(docIds: Set<String>, folder: String) = mutate { l -> l.map { if (it.id in docIds) it.copy(folder = folder) else it } }

    fun trash(docIds: Set<String>) = mutate { l -> l.map { if (it.id in docIds) it.copy(trashedAt = System.currentTimeMillis()) else it } }
    fun restore(docIds: Set<String>) = mutate { l -> l.map { if (it.id in docIds) it.copy(trashedAt = 0) else it } }
    fun deleteForever(docId: String) {
        File(root, docId).deleteRecursively()
        mutate { l -> l.filter { it.id != docId } }
    }
    fun emptyTrash() = _docs.value.filter { it.trashedAt > 0 }.forEach { deleteForever(it.id) }

    // ---------------------------------------------------------------- folders

    fun addFolder(name: String): FolderM {
        val f = FolderM(newId(), name.trim())
        synchronized(this) { _folders.value = _folders.value + f; persist() }
        return f
    }
    fun renameFolder(id: String, name: String) = synchronized(this) {
        _folders.value = _folders.value.map { if (it.id == id) it.copy(name = name.trim()) else it }; persist()
    }
    fun deleteFolder(id: String) {
        synchronized(this) { _folders.value = _folders.value.filter { it.id != id }; persist() }
        mutate { l -> l.map { if (it.folder == id) it.copy(folder = "") else it } }
    }

    // ------------------------------------------------------- copy / merge ops

    private fun copyPageInto(srcDoc: String, p: PageM, dstDoc: String): PageM {
        val np = p.copy(id = newId(), ver = 0)
        origFile(srcDoc, p.id).copyTo(origFile(dstDoc, np.id), true)
        finalFile(srcDoc, p).copyTo(finalFile(dstDoc, np), true)
        thumbFile(srcDoc, p).copyTo(thumbFile(dstDoc, np), true)
        val t = ocrFile(srcDoc, p.id)
        if (t.exists()) t.copyTo(ocrFile(dstDoc, np.id), true)
        return np
    }

    fun mergeDocs(ids: List<String>, name: String): DocM {
        val nd = createDoc(name)
        val pages = ids.mapNotNull { doc(it) }.flatMap { d -> d.pages.map { copyPageInto(d.id, it, nd.id) } }
        mutate { l -> l.map { if (it.id == nd.id) it.copy(pages = pages) else it } }
        return doc(nd.id)!!
    }

    fun extractPages(docId: String, pageIds: Set<String>, name: String): DocM {
        val nd = createDoc(name)
        val src = doc(docId)!!
        val pages = src.pages.filter { it.id in pageIds }.map { copyPageInto(docId, it, nd.id) }
        mutate { l -> l.map { if (it.id == nd.id) it.copy(pages = pages) else it } }
        return doc(nd.id)!!
    }

    fun duplicate(docId: String): DocM? {
        val d = doc(docId) ?: return null
        return mergeDocs(listOf(docId), d.name + " (copy)")
    }

    // --------------------------------------------------------------- OCR text

    fun getOcr(docId: String, pageId: String): String = ocrFile(docId, pageId).takeIf { it.exists() }?.readText() ?: ""
    fun setOcr(docId: String, pageId: String, text: String) {
        ocrFile(docId, pageId).writeText(text)
        mutate { l -> l.map { d -> if (d.id != docId) d else d.copy(pages = d.pages.map { if (it.id == pageId) it.copy(hasOcr = text.isNotBlank()) else it }) } }
    }

    fun searchText(docId: String, q: String): Boolean {
        val d = doc(docId) ?: return false
        return d.pages.any { it.hasOcr && getOcr(docId, it.id).contains(q, ignoreCase = true) }
    }

    // ----------------------------------------------------------------- import

    fun importImages(uris: List<Uri>, docId: String?, filter: Filt, autoCrop: Boolean): DocM {
        val d = docId?.let { doc(it) } ?: createDoc()
        for (u in uris) {
            val tmp = File(ctx.cacheDir, "imp_${newId()}.jpg")
            runCatching {
                ctx.contentResolver.openInputStream(u)?.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                val bmp = ImageEngine.loadBitmap(tmp, 3200)
                if (bmp != null) {
                    val q = if (autoCrop) ImageEngine.detectQuad(bmp) ?: FULL_QUAD else FULL_QUAD
                    addPage(d.id, bmp, q, filter)
                }
            }
            tmp.delete()
        }
        return doc(d.id)!!
    }

    /** Renders every PDF page to an image page. */
    fun importPdfs(uris: List<Uri>, docId: String?, onProgress: (Int) -> Unit = {}): DocM {
        val d = docId?.let { doc(it) } ?: createDoc(defaultName("PDF"))
        var n = 0
        for (u in uris) {
            val tmp = File(ctx.cacheDir, "imp_${newId()}.pdf")
            runCatching {
                ctx.contentResolver.openInputStream(u)?.use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
                val pfd = ParcelFileDescriptor.open(tmp, ParcelFileDescriptor.MODE_READ_ONLY)
                val r = PdfRenderer(pfd)
                for (i in 0 until r.pageCount) {
                    val pg = r.openPage(i)
                    val scale = 2000f / max(pg.width, pg.height)
                    val bmp = Bitmap.createBitmap((pg.width * scale).toInt().coerceAtLeast(1), (pg.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                    Canvas(bmp).drawColor(Color.WHITE)
                    pg.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    pg.close()
                    addPage(d.id, bmp, FULL_QUAD, Filt.ORIGINAL)
                    bmp.recycle()
                    onProgress(++n)
                }
                r.close(); pfd.close()
            }
            tmp.delete()
        }
        return doc(d.id)!!
    }
}
