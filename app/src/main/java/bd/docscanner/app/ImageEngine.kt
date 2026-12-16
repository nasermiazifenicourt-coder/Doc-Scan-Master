package bd.docscanner.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import androidx.exifinterface.media.ExifInterface
import org.opencv.android.Utils
import org.opencv.core.*
import org.opencv.imgproc.Imgproc
import java.io.File
import kotlin.math.*

object ImageEngine {

    // ---------------------------------------------------------------- loading

    /** Decode a file honouring EXIF rotation and limiting the longest side. */
    fun loadBitmap(file: File, maxSide: Int): Bitmap? {
        if (!file.exists()) return null
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, o)
        if (o.outWidth <= 0) return null
        var sample = 1
        while (max(o.outWidth, o.outHeight) / (sample * 2) >= maxSide) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample; inPreferredConfig = Bitmap.Config.ARGB_8888 }
        var bmp = BitmapFactory.decodeFile(file.path, opts) ?: return null
        val orient = runCatching {
            ExifInterface(file.path).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val m = Matrix()
        when (orient) {
            ExifInterface.ORIENTATION_ROTATE_90 -> m.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> m.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> m.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> m.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> m.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { m.postRotate(90f); m.postScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { m.postRotate(270f); m.postScale(-1f, 1f) }
        }
        if (!m.isIdentity) bmp = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
        val big = max(bmp.width, bmp.height)
        if (big > maxSide) {
            val s = maxSide.toFloat() / big
            bmp = Bitmap.createScaledBitmap(bmp, (bmp.width * s).roundToInt(), (bmp.height * s).roundToInt(), true)
        }
        return bmp
    }

    fun scaleDown(b: Bitmap, maxSide: Int): Bitmap {
        val big = max(b.width, b.height)
        if (big <= maxSide) return b
        val s = maxSide.toFloat() / big
        return Bitmap.createScaledBitmap(b, max(1, (b.width * s).roundToInt()), max(1, (b.height * s).roundToInt()), true)
    }

    private fun toRgb(b: Bitmap): Mat {
        val rgba = Mat()
        Utils.bitmapToMat(b, rgba)
        val rgb = Mat()
        Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB)
        rgba.release()
        return rgb
    }

    private fun toBitmap(rgb: Mat): Bitmap {
        val rgba = Mat()
        Imgproc.cvtColor(rgb, rgba, Imgproc.COLOR_RGB2RGBA)
        val bmp = Bitmap.createBitmap(rgba.cols(), rgba.rows(), Bitmap.Config.ARGB_8888)
        Utils.matToBitmap(rgba, bmp)
        rgba.release()
        return bmp
    }

    // -------------------------------------------------------------- detection

    /** Returns 8 normalised numbers (TL,TR,BR,BL) or null when no page was found. */
    fun detectQuad(bmp: Bitmap, work: Int = 700): List<Float>? = Detector.detect(bmp, work)

    fun orderPoints(p: Array<Point>): Array<Point> {
        val sum = p.map { it.x + it.y }
        val diff = p.map { it.y - it.x }
        val tl = p[sum.indexOf(sum.min())]
        val br = p[sum.indexOf(sum.max())]
        val tr = p[diff.indexOf(diff.min())]
        val bl = p[diff.indexOf(diff.max())]
        return arrayOf(tl, tr, br, bl)
    }

    // ------------------------------------------------------------------- warp

    fun warp(src: Bitmap, quad: List<Float>, cap: Int = 2400): Bitmap {
        val full = quad.size != 8 || quad == FULL_QUAD
        if (full) return scaleDown(src, cap)
        val sw = src.width.toDouble(); val sh = src.height.toDouble()
        val p = Array(4) { Point(quad[it * 2] * sw, quad[it * 2 + 1] * sh) }
        val wTop = hypot(p[1].x - p[0].x, p[1].y - p[0].y)
        val wBot = hypot(p[2].x - p[3].x, p[2].y - p[3].y)
        val hL = hypot(p[3].x - p[0].x, p[3].y - p[0].y)
        val hR = hypot(p[2].x - p[1].x, p[2].y - p[1].y)
        var w = max(wTop, wBot); var h = max(hL, hR)
        if (w < 8 || h < 8) return scaleDown(src, cap)
        val s = min(1.0, cap / max(w, h))
        w *= s; h *= s
        val srcPts = MatOfPoint2f(*p)
        val dstPts = MatOfPoint2f(Point(0.0, 0.0), Point(w, 0.0), Point(w, h), Point(0.0, h))
        val m = Imgproc.getPerspectiveTransform(srcPts, dstPts)
        val rgb = toRgb(src)
        val out = Mat()
        Imgproc.warpPerspective(rgb, out, m, Size(w, h), Imgproc.INTER_CUBIC, Core.BORDER_REPLICATE)
        val res = toBitmap(out)
        rgb.release(); out.release(); m.release()
        return res
    }

    fun rotate(b: Bitmap, deg: Int): Bitmap {
        val d = ((deg % 360) + 360) % 360
        if (d == 0) return b
        val m = Matrix().apply { postRotate(d.toFloat()) }
        return Bitmap.createBitmap(b, 0, 0, b.width, b.height, m, true)
    }

    // ---------------------------------------------------------------- filters

    private fun lut(f: (Int) -> Double): Mat {
        val m = Mat(1, 256, CvType.CV_8UC1)
        val a = ByteArray(256) { f(it).roundToInt().coerceIn(0, 255).toByte() }
        m.put(0, 0, a)
        return m
    }

    private fun levels(rgb: Mat, black: Int, white: Int, gamma: Double): Mat {
        val l = lut { x ->
            val t = ((x - black).toDouble() / (white - black)).coerceIn(0.0, 1.0)
            255.0 * t.pow(gamma)
        }
        val out = Mat()
        Core.LUT(rgb, l, out)
        l.release()
        return out
    }

    /** Divides by a blurred background so shadows disappear and paper turns white. */
    private fun flatten(rgb: Mat): Mat {
        val w = rgb.cols(); val h = rgb.rows()
        val sc = 300.0 / max(w, h)
        val small = Mat()
        Imgproc.resize(rgb, small, Size(), sc, sc, Imgproc.INTER_AREA)
        val k = Imgproc.getStructuringElement(Imgproc.MORPH_ELLIPSE, Size(9.0, 9.0))
        Imgproc.dilate(small, small, k)
        Imgproc.medianBlur(small, small, 9)
        Imgproc.GaussianBlur(small, small, Size(11.0, 11.0), 0.0)
        val bg = Mat()
        Imgproc.resize(small, bg, Size(w.toDouble(), h.toDouble()), 0.0, 0.0, Imgproc.INTER_LINEAR)
        Core.max(bg, Scalar(1.0, 1.0, 1.0), bg)
        val out = Mat()
        Core.divide(rgb, bg, out, 255.0)
        small.release(); bg.release(); k.release()
        return out
    }

    private fun sharpen(rgb: Mat, amount: Double): Mat {
        if (amount <= 0.01) return rgb
        val blur = Mat()
        Imgproc.GaussianBlur(rgb, blur, Size(0.0, 0.0), 2.2)
        val out = Mat()
        Core.addWeighted(rgb, 1.0 + amount, blur, -amount, 0.0, out)
        blur.release(); rgb.release()
        return out
    }

    fun applyFilter(src: Bitmap, f: Filt, p: PageM): Bitmap {
        var m = toRgb(src)
        if (p.denoise) {
            val d = Mat()
            Imgproc.bilateralFilter(m, d, 7, 40.0, 40.0)
            m.release(); m = d
        }
        m = when (f) {
            Filt.ORIGINAL -> m
            Filt.AUTO -> {
                val a = flatten(m); m.release()
                val b = levels(a, 12, 245, 1.12); a.release()
                sharpen(b, 0.35)
            }
            Filt.MAGIC -> {
                val a = flatten(m); m.release()
                val b = levels(a, 40, 232, 1.45); a.release()
                sharpen(b, 0.7)
            }
            Filt.LIGHTEN -> {
                val b = levels(m, 0, 235, 0.72); m.release()
                b
            }
            Filt.NO_SHADOW -> {
                val a = flatten(m); m.release()
                val b = levels(a, 0, 250, 1.0); a.release()
                b
            }
            Filt.GRAY -> {
                val g = Mat(); Imgproc.cvtColor(m, g, Imgproc.COLOR_RGB2GRAY)
                val o = Mat(); Imgproc.cvtColor(g, o, Imgproc.COLOR_GRAY2RGB)
                m.release(); g.release()
                levels(o, 0, 245, 1.0)
            }
            Filt.BW -> {
                val a = flatten(m); m.release()
                val g = Mat(); Imgproc.cvtColor(a, g, Imgproc.COLOR_RGB2GRAY); a.release()
                Imgproc.GaussianBlur(g, g, Size(3.0, 3.0), 0.0)
                var block = (max(g.cols(), g.rows()) / 45)
                if (block % 2 == 0) block++
                block = block.coerceIn(21, 81)
                val bw = Mat()
                Imgproc.adaptiveThreshold(g, bw, 255.0, Imgproc.ADAPTIVE_THRESH_GAUSSIAN_C, Imgproc.THRESH_BINARY, block, 14.0)
                val o = Mat(); Imgproc.cvtColor(bw, o, Imgproc.COLOR_GRAY2RGB)
                g.release(); bw.release()
                o
            }
            Filt.BW_SOFT -> {
                val a = flatten(m); m.release()
                val g = Mat(); Imgproc.cvtColor(a, g, Imgproc.COLOR_RGB2GRAY); a.release()
                val o = Mat(); Imgproc.cvtColor(g, o, Imgproc.COLOR_GRAY2RGB); g.release()
                val r = levels(o, 70, 215, 1.0); o.release()
                sharpen(r, 0.5)
            }
        }
        // manual adjustments
        if (p.bright != 0 || abs(p.contrast - 1f) > 0.01f) {
            val a = p.contrast.toDouble()
            val beta = 128.0 * (1.0 - a) + p.bright
            val o = Mat()
            m.convertTo(o, -1, a, beta)
            m.release(); m = o
        }
        if (p.sharp > 0.01f) m = sharpen(m, p.sharp.toDouble())
        val bmp = toBitmap(m)
        m.release()
        return bmp
    }

    // ------------------------------------------------------------ annotations

    fun drawAnnots(base: Bitmap, annots: List<Annot>, sigDir: File): Bitmap {
        if (annots.isEmpty()) return base
        val bmp = base.copy(Bitmap.Config.ARGB_8888, true)
        val c = Canvas(bmp)
        val bw = bmp.width.toFloat(); val bh = bmp.height.toFloat()
        for (a in annots) {
            val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = a.color; alpha = (a.alpha * 255).toInt() }
            when (a.type) {
                "ink", "hl" -> {
                    if (a.pts.size < 4) {
                        if (a.pts.size == 2) {
                            paint.style = Paint.Style.FILL
                            c.drawCircle(a.pts[0] * bw, a.pts[1] * bh, a.w * bw / 2, paint)
                        }
                    } else {
                        paint.style = Paint.Style.STROKE
                        paint.strokeWidth = a.w * bw
                        paint.strokeCap = if (a.type == "hl") Paint.Cap.SQUARE else Paint.Cap.ROUND
                        paint.strokeJoin = Paint.Join.ROUND
                        val path = Path()
                        path.moveTo(a.pts[0] * bw, a.pts[1] * bh)
                        var i = 2
                        while (i + 1 < a.pts.size) { path.lineTo(a.pts[i] * bw, a.pts[i + 1] * bh); i += 2 }
                        c.drawPath(path, paint)
                    }
                }
                "text" -> {
                    paint.textSize = a.w * bw
                    var yy = a.y * bh + paint.textSize
                    for (line in a.text.split("\n")) { c.drawText(line, a.x * bw, yy, paint); yy += paint.textSize * 1.2f }
                }
                "stamp" -> {
                    paint.textSize = a.w * bw
                    paint.style = Paint.Style.FILL
                    val tw = paint.measureText(a.text)
                    val pad = paint.textSize * 0.4f
                    c.save(); c.rotate(-8f, a.x * bw, a.y * bh)
                    c.drawText(a.text, a.x * bw, a.y * bh + paint.textSize, paint)
                    paint.style = Paint.Style.STROKE; paint.strokeWidth = paint.textSize * 0.1f
                    c.drawRoundRect(a.x * bw - pad, a.y * bh - pad / 2, a.x * bw + tw + pad, a.y * bh + paint.textSize * 1.35f + pad / 2, pad, pad, paint)
                    c.restore()
                }
                "wm" -> {
                    paint.textSize = a.w * bw
                    paint.textAlign = Paint.Align.CENTER
                    c.save(); c.rotate(-32f, bw / 2, bh / 2)
                    c.drawText(a.text, bw / 2, bh / 2 + paint.textSize / 3, paint)
                    c.restore()
                }
                "sig" -> {
                    val f = File(sigDir, a.file)
                    val sb = BitmapFactory.decodeFile(f.path)
                    if (sb != null) {
                        val dw = a.w * bw
                        val dh = dw * sb.height / sb.width
                        c.drawBitmap(sb, null, RectF(a.x * bw, a.y * bh, a.x * bw + dw, a.y * bh + dh), paint)
                        sb.recycle()
                    }
                }
            }
        }
        return bmp
    }

    // ---------------------------------------------------------------- render

    /** Complete pipeline: original -> perspective -> rotation -> filter/adjust -> markups. */
    fun render(orig: File, p: PageM, maxSide: Int, sigDir: File, withAnnots: Boolean = true): Bitmap? {
        val src = loadBitmap(orig, if (maxSide >= 2400) 3400 else maxSide * 2) ?: return null
        val warped = warp(src, p.quad, maxSide)
        val rotated = rotate(warped, p.rot)
        val filtered = applyFilter(rotated, p.filter, p)
        return if (withAnnots) drawAnnots(filtered, p.annots, sigDir) else filtered
    }

    fun saveJpeg(b: Bitmap, f: File, q: Int = 92) {
        f.parentFile?.mkdirs()
        f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, q, it) }
    }
}
