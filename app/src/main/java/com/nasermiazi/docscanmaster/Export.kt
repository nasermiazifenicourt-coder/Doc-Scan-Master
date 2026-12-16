package com.nasermiazi.docscanmaster

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.googlecode.tesseract.android.TessBaseAPI
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlin.math.max
import kotlin.math.min

fun safeName(s: String) = s.replace(Regex("[\\\\/:*?\"<>|\\n]"), "_").trim().ifEmpty { "scan" }.take(80)

object Export {
    private fun outFile(c: Context, name: String, ext: String): File {
        val dir = File(c.cacheDir, "share/${UUID.randomUUID()}").apply { mkdirs() }
        return File(dir, "${safeName(name)}.$ext")
    }
    private fun temp(c: Context, uri: Uri): File {
        val f = File.createTempFile("in", ".pdf", c.cacheDir)
        c.contentResolver.openInputStream(uri)!!.use { i -> f.outputStream().use { i.copyTo(it) } }
        return f
    }
    private fun PDDocument.protect(password: String) {
        if (password.isEmpty()) return
        protect(StandardProtectionPolicy(password, password, AccessPermission()).apply { encryptionKeyLength = 128 })
    }
    private fun PDDocument.addImage(b: Bitmap, q: Int, size: String) {
        val img = JPEGFactory.createFromStream(this, ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, q, it) }.toByteArray().inputStream())
        var box = when (size) {
            "Letter" -> PDRectangle.LETTER
            "Legal" -> PDRectangle.LEGAL
            "A4" -> PDRectangle.A4
            else -> PDRectangle(b.width * 72f / 200, b.height * 72f / 200)
        }
        if (size != "Fit" && b.width > b.height) box = PDRectangle(box.height, box.width)
        val page = PDPage(box); addPage(page)
        val k = min(box.width / b.width, box.height / b.height)
        val w = b.width * k; val h = b.height * k
        PDPageContentStream(this, page).use { it.drawImage(img, (box.width - w) / 2, (box.height - h) / 2, w, h) }
    }

    fun pdf(c: Context, d: Doc, size: String, q: Int, password: String): File {
        val f = outFile(c, d.name, "pdf")
        PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { doc ->
            d.pages.forEach { p -> val b = Img.load(Store.out(d.id, p), if (q < 60) 1600 else 3200); doc.addImage(b, q, size); b.recycle() }
            doc.protect(password); doc.save(f)
        }
        return f
    }
    fun jpgs(c: Context, d: Doc): List<File> = d.pages.mapIndexed { i, p ->
        outFile(c, "${d.name} ${i + 1}", "jpg").also { Store.out(d.id, p).copyTo(it, true) }
    }
    fun longImage(c: Context, d: Doc): File {
        val w = 1080
        val heights = d.pages.map { p ->
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(Store.out(d.id, p).path, o)
            w * o.outHeight / o.outWidth
        }
        val scale = min(1f, 30000f / heights.sum())
        val out = Bitmap.createBitmap((w * scale).toInt(), (heights.sum() * scale).toInt(), Bitmap.Config.RGB_565)
        val cv = Canvas(out); cv.drawColor(Color.WHITE)
        var y = 0f
        d.pages.forEachIndexed { i, p ->
            val b = Img.load(Store.out(d.id, p), 1600)
            cv.drawBitmap(b, null, RectF(0f, y, w * scale, y + heights[i] * scale), null)
            y += heights[i] * scale; b.recycle()
        }
        return outFile(c, d.name, "jpg").also { Img.save(out, it, 85) }
    }
    fun text(c: Context, name: String, s: String) = outFile(c, name, "txt").also { it.writeText(s) }
    fun docx(c: Context, name: String, s: String): File {
        val f = outFile(c, name, "docx")
        fun esc(x: String) = x.filter { it == '\t' || it >= ' ' }.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        val body = s.lines().joinToString("") { "<w:p><w:r><w:t xml:space=\"preserve\">${esc(it)}</w:t></w:r></w:p>" }
        ZipOutputStream(f.outputStream()).use { z ->
            fun add(path: String, x: String) { z.putNextEntry(ZipEntry(path)); z.write(("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>$x").toByteArray()); z.closeEntry() }
            add("[Content_Types].xml", "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\"><Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/><Default Extension=\"xml\" ContentType=\"application/xml\"/><Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/></Types>")
            add("_rels/.rels", "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\"><Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/></Relationships>")
            add("word/document.xml", "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>$body</w:body></w:document>")
        }
        return f
    }

    fun share(c: Context, files: List<File>) {
        val uris = ArrayList(files.map { FileProvider.getUriForFile(c, "${c.packageName}.files", it) })
        val mime = when (files.first().extension) {
            "pdf" -> "application/pdf"; "jpg" -> "image/jpeg"; "txt" -> "text/plain"
            "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document"; else -> "*/*"
        }
        val i = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        i.type = mime
        i.clipData = android.content.ClipData.newRawUri(null, uris[0]).apply { uris.drop(1).forEach { addItem(android.content.ClipData.Item(it)) } }
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        c.startActivity(Intent.createChooser(i, t("শেয়ার করুন", "Share")))
    }

    /** Saves to Downloads/DocScanMaster (or Pictures/DocScanMaster for images). */
    fun saveToDevice(c: Context, files: List<File>): String {
        for (f in files) {
            val img = f.extension == "jpg"
            val top = if (img) Environment.DIRECTORY_PICTURES else Environment.DIRECTORY_DOWNLOADS
            if (Build.VERSION.SDK_INT >= 29) {
                val coll = if (img) MediaStore.Images.Media.EXTERNAL_CONTENT_URI else MediaStore.Downloads.EXTERNAL_CONTENT_URI
                val uri = c.contentResolver.insert(coll, ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, f.name)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "$top/DocScanMaster")
                }) ?: error("MediaStore insert failed")
                c.contentResolver.openOutputStream(uri)!!.use { o -> f.inputStream().use { it.copyTo(o) } }
            } else {
                @Suppress("DEPRECATION")
                val dir = File(Environment.getExternalStoragePublicDirectory(top), "DocScanMaster").apply { mkdirs() }
                f.copyTo(File(dir, f.name), true)
            }
        }
        return t("সেভ হয়েছে: ", "Saved to: ") + (if (files.first().extension == "jpg") "Pictures" else "Download") + "/DocScanMaster"
    }

    fun print(c: Context, f: File) {
        val pm = c.getSystemService(Context.PRINT_SERVICE) as PrintManager
        pm.print(f.nameWithoutExtension, object : PrintDocumentAdapter() {
            override fun onLayout(o: PrintAttributes?, n: PrintAttributes?, s: CancellationSignal?, cb: LayoutResultCallback, b: Bundle?) =
                cb.onLayoutFinished(PrintDocumentInfo.Builder(f.name).setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT).build(), true)
            override fun onWrite(p: Array<out PageRange>?, dest: ParcelFileDescriptor, s: CancellationSignal?, cb: WriteResultCallback) {
                FileInputStream(f).use { i -> FileOutputStream(dest.fileDescriptor).use { i.copyTo(it) } }
                cb.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
            }
        }, null)
    }

    // ---- PDF tools ----
    private fun render(f: File, maxSide: Int, each: (Int, Bitmap) -> Unit) {
        PdfRenderer(ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY)).use { r ->
            for (i in 0 until r.pageCount) r.openPage(i).use { p ->
                val k = maxSide.toFloat() / max(p.width, p.height)
                val b = Bitmap.createBitmap((p.width * k).toInt(), (p.height * k).toInt(), Bitmap.Config.ARGB_8888)
                b.eraseColor(Color.WHITE)
                p.render(b, null, null, PdfRenderer.Page.RENDER_MODE_FOR_PRINT)
                each(i, b); b.recycle()
            }
        }
    }
    fun importPdf(c: Context, uri: Uri): String {
        val f = temp(c, uri)
        val d = Store.create()
        try {
            val pages = mutableListOf<Page>()
            render(f, 2400) { _, b ->
                val p = Page(edit = Edit(filter = "original"))
                Img.save(b, Store.orig(d.id, p)); Store.orig(d.id, p).copyTo(Store.out(d.id, p), true)
                pages += p
            }
            Store.save(d.copy(pages = pages))
        } catch (e: Throwable) { Store.deleteForever(d.id); throw e } finally { f.delete() }
        return d.id
    }
    fun pdfToImages(c: Context, uri: Uri): List<File> {
        val f = temp(c, uri); val out = mutableListOf<File>()
        try { render(f, 2400) { i, b -> out += outFile(c, "page ${i + 1}", "jpg").also { Img.save(b, it) } } } finally { f.delete() }
        return out
    }
    fun merge(c: Context, uris: List<Uri>): File {
        val out = outFile(c, "Merged", "pdf"); val ins = uris.map { temp(c, it) }
        try {
            val m = PDFMergerUtility(); ins.forEach { m.addSource(it) }
            m.destinationFileName = out.path; m.mergeDocuments(MemoryUsageSetting.setupTempFileOnly())
        } finally { ins.forEach { it.delete() } }
        return out
    }
    fun parseRanges(s: String, count: Int): List<Int> {
        val norm = s.map { if (it in '০'..'৯') '0' + (it - '০') else it }.joinToString("")
        return norm.split(",").filter { it.isNotBlank() }.flatMap { part ->
            val b = part.split("-").map { it.trim().toInt() }
            (b.first()..b.last()).toList()
        }.also { l -> require(l.isNotEmpty() && l.all { it in 1..count }) { t("পৃষ্ঠা নম্বর ১ থেকে $count এর মধ্যে দিন", "Pages must be between 1 and $count") } }
    }
    fun split(c: Context, uri: Uri, ranges: String): File {
        val f = temp(c, uri); val out = outFile(c, "Split", "pdf")
        try {
            PDDocument.load(f).use { src ->
                PDDocument().use { dst -> parseRanges(ranges, src.numberOfPages).forEach { dst.importPage(src.getPage(it - 1)) }; dst.save(out) }
            }
        } finally { f.delete() }
        return out
    }
    fun compress(c: Context, uri: Uri): File {
        val f = temp(c, uri); val out = outFile(c, "Compressed", "pdf")
        try {
            PDDocument(MemoryUsageSetting.setupTempFileOnly()).use { dst ->
                render(f, 1400) { _, b -> dst.addImage(b, 55, "Fit") }; dst.save(out)
            }
        } finally { f.delete() }
        return out
    }
    fun lock(c: Context, uri: Uri, password: String): File {
        val f = temp(c, uri); val out = outFile(c, "Locked", "pdf")
        try { PDDocument.load(f).use { it.protect(password); it.save(out) } } finally { f.delete() }
        return out
    }
    fun unlock(c: Context, uri: Uri, password: String): File {
        val f = temp(c, uri); val out = outFile(c, "Unlocked", "pdf")
        try { PDDocument.load(f, password).use { it.isAllSecurityToBeRemoved = true; it.save(out) } } finally { f.delete() }
        return out
    }

    // ---- backup ----
    fun backup(c: Context, uri: Uri) {
        val root = Store.rootDir()
        ZipOutputStream(c.contentResolver.openOutputStream(uri, "wt")!!.buffered()).use { z ->
            root.walkTopDown().filter { it.isFile }.forEach { f ->
                z.putNextEntry(ZipEntry(f.relativeTo(root).path)); f.inputStream().use { it.copyTo(z) }; z.closeEntry()
            }
        }
    }
    fun restore(c: Context, uri: Uri) {
        val root = Store.rootDir(); val base = root.canonicalPath + File.separator
        ZipInputStream(c.contentResolver.openInputStream(uri)!!.buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val f = File(root, e.name)
                if (e.isDirectory || !f.canonicalPath.startsWith(base)) continue
                f.parentFile?.mkdirs(); f.outputStream().use { z.copyTo(it) }
            }
        }
        Store.reload()
    }
}

object Ocr {
    @Synchronized fun read(c: Context, files: List<File>, lang: String): String {
        val dir = File(c.filesDir, "tess/tessdata").apply { mkdirs() }
        for (l in listOf("ben", "eng")) {
            val f = File(dir, "$l.traineddata")
            if (!f.exists() || f.length() == 0L) {
                val tmp = File(dir, "$l.tmp")
                c.assets.open("tessdata/$l.traineddata").use { i -> tmp.outputStream().use { i.copyTo(it) } }
                tmp.renameTo(f)
            }
        }
        val api = TessBaseAPI()
        check(api.init(dir.parent!!, lang)) { "OCR init failed" }
        try {
            return files.joinToString("\n\n") { f ->
                val b = Img.load(f, 2400); api.setImage(b)
                val s = api.utF8Text.orEmpty().trim(); b.recycle(); s
            }
        } finally { api.recycle() }
    }
}
