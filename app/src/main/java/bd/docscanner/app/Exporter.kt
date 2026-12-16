package bd.docscanner.app

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.os.CancellationSignal
import android.os.ParcelFileDescriptor
import android.print.PageRange
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.OutputStream
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.max
import kotlin.math.min

object Exporter {

    fun shareDir(ctx: Context) = File(ctx.cacheDir, "share").also { it.mkdirs() }

    fun safeName(n: String): String =
        n.replace(Regex("[\\\\/:*?\"<>|\\n\\r\\t]"), "_").trim().ifBlank { "document" }.take(80)

    // ---------------------------------------------------------------- PDF

    internal class Out(val os: OutputStream) {
        var pos = 0L
        val offs = HashMap<Int, Long>()
        fun w(s: String) = w(s.toByteArray(Charsets.ISO_8859_1))
        fun w(b: ByteArray) { os.write(b); pos += b.size }
        fun begin(id: Int) { offs[id] = pos; w("$id 0 obj\n") }
        fun end() = w("endobj\n")
    }

    internal class PageSpec(
        val jpg: ByteArray, val pw: Int, val ph: Int,
        val boxX: Float, val boxY: Float, val boxW: Float, val boxH: Float,
        val pageW: Float, val pageH: Float,
        val words: List<Ocr.Word>, val ocrW: Int, val ocrH: Int
    )

    private fun f2(v: Float) = String.format(java.util.Locale.US, "%.2f", v)

    /** Builds a PDF from the finished page images. Blocking. */
    fun exportPdf(
        ctx: Context, doc: DocM, pageIds: List<String>?, o: ExportOpts, ocrLang: String,
        out: File, progress: (Int, Int) -> Unit = { _, _ -> }
    ): File {
        val pages = doc.pages.filter { pageIds == null || it.id in pageIds }
        val specs = ArrayList<PageSpec>()
        val charMap = LinkedHashMap<Char, Int>()
        pages.forEachIndexed { idx, p ->
            progress(idx, pages.size)
            val bmp = ImageEngine.loadBitmap(Repo.finalFile(doc.id, p), o.quality.side) ?: return@forEachIndexed
            val bos = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, o.quality.jpg, bos)
            val bw = bmp.width; val bh = bmp.height
            val landscape = bw > bh
            var pageW: Float; var pageH: Float
            if (o.size == PageSize.FIT) {
                pageW = bw * 72f / 150f; pageH = bh * 72f / 150f
            } else {
                pageW = if (landscape) o.size.h else o.size.w
                pageH = if (landscape) o.size.w else o.size.h
            }
            val m = when (o.margin) { 1 -> 18f; 2 -> 42f; else -> 0f }
            val availW = pageW - 2 * m; val availH = pageH - 2 * m
            val s = min(availW / bw, availH / bh)
            val dw = bw * s; val dh = bh * s
            val dx = (pageW - dw) / 2; val dy = (pageH - dh) / 2
            var words: List<Ocr.Word> = emptyList()
            if (o.searchable) {
                val r = runCatching { Ocr.recognize(bmp, ocrLang, true) }.getOrNull()
                if (r != null) {
                    words = r.words
                    words.forEach { w -> w.text.forEach { ch -> if (!charMap.containsKey(ch)) charMap[ch] = charMap.size + 1 } }
                }
            }
            specs.add(PageSpec(bos.toByteArray(), bw, bh, dx, dy, dw, dh, pageW, pageH, words, bw, bh))
            bmp.recycle()
        }
        progress(pages.size, pages.size)

        out.outputStream().buffered().use { os -> writePdf(os, specs, charMap, doc.name, o.pageNumbers, o.password) }
        return out
    }

    // ---- PDF AES-128 (V4/R4) encryption helpers -------------------------------------------------
    private val PAD = byteArrayOf(
        0x28, 0xBF.toByte(), 0x4E, 0x5E, 0x4E, 0x75, 0x8A.toByte(), 0x41, 0x64, 0x00, 0x4E, 0x56, 0xFF.toByte(), 0xFA.toByte(), 0x01, 0x08,
        0x2E, 0x2E, 0x00, 0xB6.toByte(), 0xD0.toByte(), 0x68, 0x3E, 0x80.toByte(), 0x2F, 0x0C, 0xA9.toByte(), 0xFE.toByte(), 0x64, 0x53, 0x69, 0x7A
    )

    private fun padPw(pw: String): ByteArray {
        val b = pw.toByteArray(Charsets.ISO_8859_1).take(32).toByteArray()
        return (b + PAD).copyOf(32)
    }

    private fun rc4(key: ByteArray, data: ByteArray): ByteArray {
        val s = IntArray(256) { it }
        var j = 0
        for (i in 0 until 256) { j = (j + s[i] + (key[i % key.size].toInt() and 0xFF)) and 0xFF; val t = s[i]; s[i] = s[j]; s[j] = t }
        val out = ByteArray(data.size)
        var a = 0; var b = 0
        for (k in data.indices) {
            a = (a + 1) and 0xFF; b = (b + s[a]) and 0xFF
            val t = s[a]; s[a] = s[b]; s[b] = t
            out[k] = (data[k].toInt() xor s[(s[a] + s[b]) and 0xFF]).toByte()
        }
        return out
    }

    internal class Crypt(userPw: String, val id: ByteArray) {
        val key: ByteArray
        val o: ByteArray
        val u: ByteArray
        val p = -4
        private val rnd = SecureRandom()

        init {
            val md = MessageDigest.getInstance("MD5")
            // owner entry (owner password = user password)
            var h = md.digest(padPw(userPw))
            repeat(50) { h = md.digest(h) }
            val ok = h.copyOf(16)
            var ob = rc4(ok, padPw(userPw))
            for (i in 1..19) ob = rc4(ByteArray(16) { (ok[it].toInt() xor i).toByte() }, ob)
            o = ob
            // encryption key
            md.reset()
            md.update(padPw(userPw)); md.update(o)
            md.update(byteArrayOf(p.toByte(), (p shr 8).toByte(), (p shr 16).toByte(), (p shr 24).toByte()))
            md.update(id)
            var k = md.digest()
            repeat(50) { k = md.digest(k.copyOf(16)) }
            key = k.copyOf(16)
            // user entry
            md.reset(); md.update(PAD); md.update(id)
            var ub = rc4(key, md.digest())
            for (i in 1..19) ub = rc4(ByteArray(16) { (key[it].toInt() xor i).toByte() }, ub)
            u = ub + ByteArray(16)
        }

        fun encrypt(objNum: Int, data: ByteArray): ByteArray {
            val md = MessageDigest.getInstance("MD5")
            md.update(key)
            md.update(byteArrayOf(objNum.toByte(), (objNum shr 8).toByte(), (objNum shr 16).toByte(), 0, 0))
            md.update("sAlT".toByteArray(Charsets.ISO_8859_1))
            val ok = md.digest().copyOf(16)
            val iv = ByteArray(16).also { rnd.nextBytes(it) }
            val c = Cipher.getInstance("AES/CBC/PKCS5Padding")
            c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(ok, "AES"), IvParameterSpec(iv))
            return iv + c.doFinal(data)
        }
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02X".format(it) }

    internal fun writePdf(os: OutputStream, specs: List<PageSpec>, chars: Map<Char, Int>, title: String, pageNumbers: Boolean, password: String) {
        val w = Out(os)
        val fileId = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val crypt = if (password.isNotBlank()) Crypt(password, fileId) else null
        fun stream(id: Int, dict: String, data: ByteArray) {
            val d = crypt?.encrypt(id, data) ?: data
            w.begin(id); w.w("<< $dict /Length ${d.size} >>\nstream\n"); w.w(d); w.w("\nendstream\n"); w.end()
        }
        val n = specs.size
        val base = 9
        w.w("%PDF-1.5\n%âãÏÓ\n")
        w.begin(1); w.w("<< /Type /Catalog /Pages 2 0 R >>\n"); w.end()
        w.begin(2)
        w.w("<< /Type /Pages /Count $n /Kids [" + (0 until n).joinToString(" ") { "${base + 3 * it} 0 R" } + "] >>\n"); w.end()
        w.begin(3); w.w("<< >>\n"); w.end()
        // invisible-text font (Type0, no glyph data) for searchable layer
        w.begin(4)
        w.w("<< /Type /Font /Subtype /Type0 /BaseFont /GlyphLessFont /Encoding /Identity-H /DescendantFonts [5 0 R] /ToUnicode 6 0 R >>\n"); w.end()
        w.begin(5)
        w.w("<< /Type /Font /Subtype /CIDFontType2 /BaseFont /GlyphLessFont /CIDSystemInfo << /Registry (Adobe) /Ordering (Identity) /Supplement 0 >> /FontDescriptor 7 0 R /DW 500 /CIDToGIDMap /Identity >>\n"); w.end()
        val cmap = StringBuilder()
        cmap.append("/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n/CMapName /Adobe-Identity-UCS def\n/CMapType 2 def\n1 begincodespacerange\n<0000> <FFFF>\nendcodespacerange\n")
        val entries = if (chars.isEmpty()) listOf(' ' to 1) else chars.map { it.key to it.value }
        entries.chunked(100).forEach { chunk ->
            cmap.append("${chunk.size} beginbfchar\n")
            chunk.forEach { (c, id) -> cmap.append(String.format("<%04X> <%04X>\n", id, c.code)) }
            cmap.append("endbfchar\n")
        }
        cmap.append("endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n")
        val cm = cmap.toString().toByteArray(Charsets.ISO_8859_1)
        stream(6, "", cm)
        w.begin(7); w.w("<< /Type /FontDescriptor /FontName /GlyphLessFont /Flags 5 /FontBBox [0 0 500 1000] /ItalicAngle 0 /Ascent 1000 /Descent 0 /CapHeight 1000 /StemV 80 >>\n"); w.end()
        w.begin(8); w.w("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>\n"); w.end()

        specs.forEachIndexed { i, s ->
            val pid = base + 3 * i; val cid = pid + 1; val iid = pid + 2
            w.begin(pid)
            w.w("<< /Type /Page /Parent 2 0 R /MediaBox [0 0 ${f2(s.pageW)} ${f2(s.pageH)}] /Resources << /XObject << /Im0 $iid 0 R >> /Font << /F1 4 0 R /F2 8 0 R >> /ProcSet [/PDF /ImageC] >> /Contents $cid 0 R >>\n")
            w.end()
            val sb = StringBuilder()
            sb.append("q ${f2(s.boxW)} 0 0 ${f2(s.boxH)} ${f2(s.boxX)} ${f2(s.boxY)} cm /Im0 Do Q\n")
            if (s.words.isNotEmpty()) {
                val k = s.boxW / s.ocrW
                sb.append("BT 3 Tr\n")
                for (wd in s.words) {
                    val fs = max(2f, (wd.b - wd.t) * k)
                    val bw = max(1f, (wd.r - wd.l) * k)
                    val natural = wd.text.length * 0.5f * fs
                    val tz = (bw / natural * 100f).coerceIn(10f, 800f)
                    val x = s.boxX + wd.l * k
                    val y = s.boxY + s.boxH - wd.b * k
                    val hex = StringBuilder()
                    wd.text.forEach { ch -> hex.append(String.format("%04X", chars[ch] ?: 1)) }
                    sb.append("/F1 ${f2(fs)} Tf ${f2(tz)} Tz 1 0 0 1 ${f2(x)} ${f2(y)} Tm <$hex> Tj\n")
                }
                sb.append("ET\n")
            }
            if (pageNumbers) {
                val label = "${i + 1}"
                sb.append("BT 0 Tr /F2 9 Tf 100 Tz 0.35 g 1 0 0 1 ${f2(s.pageW / 2 - label.length * 2.5f)} 14 Tm ($label) Tj ET\n")
            }
            val cs = sb.toString().toByteArray(Charsets.ISO_8859_1)
            stream(cid, "", cs)
            stream(iid, "/Type /XObject /Subtype /Image /Width ${s.pw} /Height ${s.ph} /ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode", s.jpg)
        }
        val encId = base + 3 * n
        if (crypt != null) {
            w.begin(encId)
            w.w("<< /Filter /Standard /V 4 /R 4 /Length 128 /CF << /StdCF << /AuthEvent /DocOpen /CFM /AESV2 /Length 16 >> >> /StmF /StdCF /StrF /StdCF /O <${hex(crypt.o)}> /U <${hex(crypt.u)}> /P ${crypt.p} >>\n")
            w.end()
        }
        val maxId = base + 3 * n + (if (crypt != null) 1 else 0)
        val xref = w.pos
        w.w("xref\n0 $maxId\n0000000000 65535 f \n")
        for (id in 1 until maxId) {
            w.w(String.format("%010d 00000 n \n", w.offs[id] ?: 0L))
        }
        w.w("trailer\n<< /Size $maxId /Root 1 0 R /Info 3 0 R /ID [<${hex(fileId)}> <${hex(fileId)}>]" + (if (crypt != null) " /Encrypt $encId 0 R" else "") + " >>\nstartxref\n$xref\n%%EOF\n")
    }

    // ------------------------------------------------------------- images

    fun exportImages(ctx: Context, doc: DocM, pageIds: List<String>?, q: Quality): List<File> {
        val pages = doc.pages.filter { pageIds == null || it.id in pageIds }
        val dir = shareDir(ctx)
        val base = safeName(doc.name)
        return pages.mapIndexedNotNull { i, p ->
            val bmp = ImageEngine.loadBitmap(Repo.finalFile(doc.id, p), q.side) ?: return@mapIndexedNotNull null
            val f = File(dir, "${base}_${i + 1}.jpg")
            ImageEngine.saveJpeg(bmp, f, q.jpg)
            f
        }
    }

    fun saveToGallery(ctx: Context, files: List<File>): Int {
        var n = 0
        for (f in files) {
            val v = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, f.name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                if (Build.VERSION.SDK_INT >= 29) put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/DocScanMaster")
            }
            val uri = ctx.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, v) ?: continue
            ctx.contentResolver.openOutputStream(uri)?.use { o -> f.inputStream().use { it.copyTo(o) } }
            n++
        }
        return n
    }

    // --------------------------------------------------------------- text

    fun collectText(doc: DocM, pageIds: List<String>?): String =
        doc.pages.filter { pageIds == null || it.id in pageIds }
            .joinToString("\n\n") { Repo.getOcr(doc.id, it.id) }.trim()

    fun writeText(ctx: Context, name: String, text: String): File {
        val f = File(shareDir(ctx), safeName(name) + ".txt")
        f.writeText(text, Charsets.UTF_8)
        return f
    }

    private fun xml(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    fun writeDocx(ctx: Context, name: String, text: String): File {
        val f = File(shareDir(ctx), safeName(name) + ".docx")
        ZipOutputStream(f.outputStream().buffered()).use { z ->
            fun put(n: String, c: String) { z.putNextEntry(ZipEntry(n)); z.write(c.toByteArray(Charsets.UTF_8)); z.closeEntry() }
            put("[Content_Types].xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>""")
            put("_rels/.rels", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>""")
            val body = StringBuilder()
            text.split("\n").forEach { line ->
                body.append("<w:p><w:r><w:t xml:space=\"preserve\">").append(xml(line)).append("</w:t></w:r></w:p>")
            }
            put("word/document.xml", """<?xml version="1.0" encoding="UTF-8" standalone="yes"?><w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>$body<w:sectPr><w:pgSz w:w="11906" w:h="16838"/><w:pgMar w:top="1134" w:right="1134" w:bottom="1134" w:left="1134" w:header="708" w:footer="708" w:gutter="0"/></w:sectPr></w:body></w:document>""")
        }
        return f
    }

    // ------------------------------------------------------ share / print

    fun uriFor(ctx: Context, f: File) = FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)

    fun share(ctx: Context, files: List<File>, mime: String) {
        if (files.isEmpty()) return
        val uris = ArrayList(files.map { uriFor(ctx, it) })
        val i = if (uris.size == 1) Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        else Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        i.type = mime
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        ctx.startActivity(Intent.createChooser(i, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun shareText(ctx: Context, text: String) {
        val i = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        ctx.startActivity(Intent.createChooser(i, null).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun printPdf(ctx: Context, pdf: File, jobName: String) {
        val pm = ctx.getSystemService(Context.PRINT_SERVICE) as PrintManager
        pm.print(jobName, object : PrintDocumentAdapter() {
            override fun onLayout(
                oldAttributes: PrintAttributes?, newAttributes: PrintAttributes?, cancellationSignal: CancellationSignal?,
                callback: LayoutResultCallback, extras: Bundle?
            ) {
                if (cancellationSignal?.isCanceled == true) { callback.onLayoutCancelled(); return }
                callback.onLayoutFinished(
                    PrintDocumentInfo.Builder(pdf.name).setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                        .setPageCount(PrintDocumentInfo.PAGE_COUNT_UNKNOWN).build(), true
                )
            }

            override fun onWrite(pages: Array<out PageRange>?, destination: ParcelFileDescriptor, signal: CancellationSignal?, callback: WriteResultCallback) {
                try {
                    pdf.inputStream().use { i -> ParcelFileDescriptor.AutoCloseOutputStream(destination).use { o -> i.copyTo(o) } }
                    callback.onWriteFinished(arrayOf(PageRange.ALL_PAGES))
                } catch (e: Exception) {
                    callback.onWriteFailed(e.message)
                }
            }
        }, null)
    }
}
