package com.nasermiazi.docscanmaster

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import org.opencv.android.OpenCVLoader
import org.opencv.android.Utils
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import java.io.File
import java.util.UUID
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

object Img {
    val ready by lazy { OpenCVLoader.initLocal() }

    fun load(f: File, maxSide: Int): Bitmap {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(f.path, o)
        var s = 1
        while (max(o.outWidth, o.outHeight) / (s * 2) >= maxSide) s *= 2
        val b = BitmapFactory.decodeFile(f.path, BitmapFactory.Options().apply { inSampleSize = s; inPreferredConfig = Bitmap.Config.ARGB_8888 })
            ?: error("Cannot read image")
        val k = maxSide.toFloat() / max(b.width, b.height)
        return if (k < 1f) Bitmap.createScaledBitmap(b, (b.width * k).toInt(), (b.height * k).toInt(), true) else b
    }
    fun save(b: Bitmap, f: File, q: Int = 92) {
        f.parentFile?.mkdirs()
        f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, q, it) }
    }
    fun rotate(b: Bitmap, deg: Int): Bitmap =
        if (deg % 360 == 0) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postRotate(deg.toFloat()) }, true)

    /** Copies any picked/captured image into the cache as an upright JPEG. */
    fun importToCache(c: Context, uri: Uri): File {
        val raw = File(c.cacheDir, "scan/${UUID.randomUUID()}.tmp").apply { parentFile!!.mkdirs() }
        c.contentResolver.openInputStream(uri)!!.use { i -> raw.outputStream().use { i.copyTo(it) } }
        return normalize(raw)
    }
    fun normalize(raw: File): File {
        val deg = ExifInterface(raw.path).rotationDegrees
        val b = rotate(load(raw, 3200), deg)
        val out = File(raw.parentFile, "${UUID.randomUUID()}.jpg")
        save(b, out, 93); raw.delete()
        return out
    }

    fun detect(f: File): FloatArray {
        if (!ready) return FULL_QUAD.copyOf()
        val b = load(f, 900)
        val src = Mat(); Utils.bitmapToMat(b, src)
        return detectMat(src).also { src.release() }
    }

    fun detectMat(rgba: Mat): FloatArray {
        val k = 500.0 / max(rgba.cols(), rgba.rows())
        val small = Mat()
        Imgproc.resize(rgba, small, Size(rgba.cols() * k, rgba.rows() * k), 0.0, 0.0, Imgproc.INTER_AREA)
        val gray = Mat(); Imgproc.cvtColor(small, gray, Imgproc.COLOR_RGBA2GRAY)
        Imgproc.GaussianBlur(gray, gray, Size(5.0, 5.0), 0.0)
        val total = (small.cols() * small.rows()).toDouble()
        var best: List<Point>? = null
        var bestArea = total * 0.12
        val kernel = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(3.0, 3.0))
        val masks = mutableListOf<Mat>()
        for ((lo, hi) in listOf(30.0 to 100.0, 60.0 to 180.0, 10.0 to 50.0)) {
            val e = Mat(); Imgproc.Canny(gray, e, lo, hi); Imgproc.dilate(e, e, kernel); masks += e
        }
        Mat().also { Imgproc.threshold(gray, it, 0.0, 255.0, Imgproc.THRESH_BINARY + Imgproc.THRESH_OTSU); masks += it }
        val channels = mutableListOf<Mat>()
        val rgb = Mat(); Imgproc.cvtColor(small, rgb, Imgproc.COLOR_RGBA2RGB)
        val hsv = Mat(); Imgproc.cvtColor(rgb, hsv, Imgproc.COLOR_RGB2HSV); Core.split(hsv, channels)
        Mat().also {
            Imgproc.GaussianBlur(channels[1], it, Size(5.0, 5.0), 0.0)
            Imgproc.threshold(it, it, 0.0, 255.0, Imgproc.THRESH_BINARY_INV + Imgproc.THRESH_OTSU); masks += it
        }
        for (m in masks) {
            val cs = ArrayList<MatOfPoint>()
            Imgproc.findContours(m, cs, Mat(), Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE)
            for (c in cs) {
                if (Imgproc.contourArea(c) < bestArea * 0.8) continue
                val hi = MatOfInt(); Imgproc.convexHull(c, hi)
                val pts = c.toArray()
                val hull = MatOfPoint2f(*hi.toArray().map { pts[it] }.toTypedArray())
                val peri = Imgproc.arcLength(hull, true)
                for (eps in listOf(0.015, 0.02, 0.03, 0.045)) {
                    val ap = MatOfPoint2f(); Imgproc.approxPolyDP(hull, ap, eps * peri, true)
                    val q = ap.toList()
                    if (q.size == 4) {
                        val area = Imgproc.contourArea(ap)
                        if (area > bestArea && area < total * 0.985 && saneAngles(q)) { bestArea = area; best = q }
                        break
                    }
                }
            }
            m.release()
        }
        val w = small.cols().toFloat(); val h = small.rows().toFloat()
        listOf(small, gray, rgb, hsv).forEach { it.release() }; channels.forEach { it.release() }
        val q = best ?: return FULL_QUAD.copyOf()
        val o = order(q)
        return FloatArray(8) { i -> val p = o[i / 2]; if (i % 2 == 0) (p.x.toFloat() / w).coerceIn(0f, 1f) else (p.y.toFloat() / h).coerceIn(0f, 1f) }
    }

    private fun order(q: List<Point>): List<Point> {
        val cx = q.sumOf { it.x } / 4; val cy = q.sumOf { it.y } / 4
        val s = q.sortedBy { Math.atan2(it.y - cy, it.x - cx) }
        val start = s.indices.minBy { s[it].x + s[it].y }
        return List(4) { s[(start + it) % 4] }
    }
    private fun saneAngles(q: List<Point>): Boolean = (0..3).all { i ->
        val a = q[(i + 3) % 4]; val b = q[i]; val c = q[(i + 1) % 4]
        val cos = ((a.x - b.x) * (c.x - b.x) + (a.y - b.y) * (c.y - b.y)) / (hypot(a.x - b.x, a.y - b.y) * hypot(c.x - b.x, c.y - b.y) + 1e-6)
        kotlin.math.abs(cos) < 0.65
    }

    fun warp(b: Bitmap, quad: FloatArray): Bitmap {
        if (quad.contentEquals(FULL_QUAD) || !ready) return b
        val p = List(4) { Point(quad[it * 2].toDouble() * b.width, quad[it * 2 + 1].toDouble() * b.height) }
        fun d(a: Int, c: Int) = hypot(p[a].x - p[c].x, p[a].y - p[c].y)
        val w = max(d(0, 1), d(3, 2)).toInt().coerceAtLeast(16); val h = max(d(0, 3), d(1, 2)).toInt().coerceAtLeast(16)
        val src = Mat(); Utils.bitmapToMat(b, src)
        val m = Imgproc.getPerspectiveTransform(MatOfPoint2f(*p.toTypedArray()),
            MatOfPoint2f(Point(0.0, 0.0), Point(w.toDouble(), 0.0), Point(w.toDouble(), h.toDouble()), Point(0.0, h.toDouble())))
        val dst = Mat()
        Imgproc.warpPerspective(src, dst, m, Size(w.toDouble(), h.toDouble()), Imgproc.INTER_CUBIC, Core.BORDER_REPLICATE)
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); Utils.matToBitmap(dst, out)
        listOf(src, dst, m).forEach { it.release() }
        return out
    }

    val filters get() = listOf(
        "original" to t("আসল", "Original"), "auto" to t("অটো", "Auto"), "magic" to t("ম্যাজিক কালার", "Magic color"),
        "noshadow" to t("ছায়া মুক্ত", "No shadow"), "lighten" to t("উজ্জ্বল", "Lighten"),
        "gray" to t("গ্রে", "Grayscale"), "bw" to t("সাদা-কালো", "B&W"), "eco" to t("কালি সাশ্রয়", "Ink saver"),
    )

    private fun flatten(ch: Mat) {
        // Estimate paper illumination on a small copy, then divide it out.
        val sm = Mat()
        val k = 320.0 / max(ch.cols(), ch.rows())
        Imgproc.resize(ch, sm, Size(ch.cols() * k, ch.rows() * k), 0.0, 0.0, Imgproc.INTER_AREA)
        Imgproc.dilate(sm, sm, Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(7.0, 7.0)))
        Imgproc.medianBlur(sm, sm, 21)
        val bg = Mat(); Imgproc.resize(sm, bg, ch.size(), 0.0, 0.0, Imgproc.INTER_LINEAR)
        Core.divide(ch, bg, ch, 255.0)
        sm.release(); bg.release()
    }

    fun apply(b: Bitmap, e: Edit): Bitmap {
        if (!ready) return rotate(b, e.rotation)
        val rgba = Mat(); Utils.bitmapToMat(b, rgba)
        val m = Mat(); Imgproc.cvtColor(rgba, m, Imgproc.COLOR_RGBA2RGB); rgba.release()
        when (e.filter) {
            "auto" -> m.convertTo(m, -1, 1.18, -8.0)
            "lighten" -> m.convertTo(m, -1, 1.12, 28.0)
            "magic" -> {
                val ch = mutableListOf<Mat>(); Core.split(m, ch); ch.forEach { flatten(it) }
                Core.merge(ch, m); ch.forEach { it.release() }
                m.convertTo(m, -1, 1.35, -75.0)
            }
            "noshadow" -> {
                val ch = mutableListOf<Mat>(); Core.split(m, ch); ch.forEach { flatten(it) }
                Core.merge(ch, m); ch.forEach { it.release() }
            }
            "gray", "bw", "eco" -> {
                val g = Mat(); Imgproc.cvtColor(m, g, Imgproc.COLOR_RGB2GRAY)
                if (e.filter != "gray") {
                    flatten(g)
                    val blk = (min(g.cols(), g.rows()) / 24) or 1
                    Imgproc.adaptiveThreshold(g, g, 255.0, Imgproc.ADAPTIVE_THRESH_MEAN_C, Imgproc.THRESH_BINARY, max(blk, 15), 14.0)
                    if (e.filter == "eco") g.convertTo(g, -1, 0.55, 115.0)
                }
                Imgproc.cvtColor(g, m, Imgproc.COLOR_GRAY2RGB); g.release()
            }
        }
        if (e.brightness != 0f || e.contrast != 1f) m.convertTo(m, -1, e.contrast.toDouble(), 128.0 * (1 - e.contrast) + e.brightness)
        val out = Bitmap.createBitmap(m.cols(), m.rows(), Bitmap.Config.ARGB_8888); Utils.matToBitmap(m, out); m.release()
        return rotate(out, e.rotation)
    }

    fun render(docId: String, p: Page) {
        val b = apply(warp(load(Store.orig(docId, p), 3200), p.quad), p.edit)
        save(b, Store.out(docId, p))
    }

    /** Stores a source image as a new page of the document and renders it. */
    fun addPage(docId: String, src: File, quad: FloatArray, e: Edit): Page {
        val p = Page(quad = quad, edit = e)
        src.copyTo(Store.orig(docId, p), true)
        render(docId, p)
        Store.update(docId) { it.copy(pages = it.pages + p) }
        return p
    }

    /** Both sides of an ID card on one A4 sheet. */
    fun idSheet(cards: List<Bitmap>): Bitmap {
        val out = Bitmap.createBitmap(1654, 2339, Bitmap.Config.ARGB_8888)
        val c = Canvas(out); c.drawColor(Color.WHITE)
        val w = 1011f
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        val hs = cards.map { w * it.height / it.width }
        val gap = 120f
        val scale = min(1f, 2100f / (hs.sum() + gap * (cards.size - 1)))
        var y = (2339f - (hs.sum() + gap * (cards.size - 1)) * scale) / 2
        cards.forEachIndexed { i, b ->
            val ww = w * scale; val hh = hs[i] * scale
            c.drawBitmap(b, null, RectF((1654 - ww) / 2, y, (1654 + ww) / 2, y + hh), paint)
            y += hh + gap * scale
        }
        return out
    }

    fun tempJpeg(c: Context, b: Bitmap): File =
        File(c.cacheDir, "scan/${UUID.randomUUID()}.jpg").also { save(b, it, 93) }
}
