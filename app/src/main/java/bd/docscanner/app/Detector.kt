package bd.docscanner.app

import android.graphics.Bitmap
import org.opencv.android.Utils
import org.opencv.core.*
import org.opencv.dnn.Dnn
import org.opencv.dnn.Net
import org.opencv.imgproc.Imgproc
import kotlin.math.*

/**
 * Document-border detector. Several independent "masks" (edges of grey and of each colour channel,
 * Otsu both ways, paper-likelihood, background-colour distance) each propose polygons; every
 * polygon is scored by shape, edge support, side contrast and area; the best (outermost among the
 * near-best) wins and its four sides are re-fitted to the real edge pixels (Huber line fit).
 */
object Detector {
    var ctx: android.content.Context? = null
    private var net: Net? = null
    private var netFailed = false

    /** Learned corner detector (DocAligner heatmap model, ONNX, run with OpenCV DNN). Returns ordered corners in `s` pixels. */
    private fun ml(s: Mat): Array<DoubleArray>? {
        if (netFailed) return null
        try {
            if (net == null) {
                val bytes = ctx!!.assets.open("docalign.onnx").use { it.readBytes() }
                net = Dnn.readNetFromONNX(MatOfByte(*bytes))
            }
            val w = s.cols(); val h = s.rows()
            val bgr = Mat(); Imgproc.cvtColor(s, bgr, Imgproc.COLOR_RGB2BGR)
            val blob = Dnn.blobFromImage(bgr, 1.0 / 255.0, Size(256.0, 256.0), Scalar(0.0, 0.0, 0.0), false, false)
            bgr.release()
            net!!.setInput(blob)
            val out = net!!.forward()
            val hh = out.size(2); val ww = out.size(3)
            val all = FloatArray(4 * hh * ww); out.get(0, 0, all)
            val pts = Array(4) { DoubleArray(2) }
            for (k in 0..3) {
                val m = Mat(hh, ww, CvType.CV_32F); m.put(0, 0, all.copyOfRange(k * hh * ww, (k + 1) * hh * ww))
                val big = Mat(); Imgproc.resize(m, big, Size(w.toDouble(), h.toDouble()))
                val bin = Mat(); Imgproc.threshold(big, bin, 0.3, 255.0, Imgproc.THRESH_BINARY)
                val b8 = Mat(); bin.convertTo(b8, CvType.CV_8U)
                val cs = ArrayList<MatOfPoint>()
                Imgproc.findContours(b8, cs, Mat(), Imgproc.RETR_EXTERNAL, Imgproc.CHAIN_APPROX_SIMPLE)
                m.release(); big.release(); bin.release()
                val c = cs.maxByOrNull { Imgproc.contourArea(it) } ?: return null
                val mo = Imgproc.moments(c)
                if (mo.m00 <= 0.0) return null
                pts[k][0] = mo.m10 / mo.m00; pts[k][1] = mo.m01 / mo.m00
                b8.release()
            }
            return pts
        } catch (e: Throwable) { netFailed = true; return null }
    }


    /** A page that runs past the photo edge gets a too-small quad: push each side outwards while the strip beyond it still
     *  looks like paper (similar brightness, no edge between), up to the image border. */
    private fun growToPaper(q0: Array<DoubleArray>, gb: ByteArray, w: Int, h: Int): Array<DoubleArray> {
        val cx = q0.sumOf { it[0] } / 4; val cy = q0.sumOf { it[1] } / 4
        val lines = ArrayList<DoubleArray>()   // px, py, dx, dy
        for (i in 0..3) {
            val a = q0[i]; val b = q0[(i + 1) % 4]
            val len = hypot(b[0] - a[0], b[1] - a[1]); val dx = (b[0] - a[0]) / len; val dy = (b[1] - a[1]) / len
            var nx = -dy; var ny = dx
            if (nx * ((a[0] + b[0]) / 2 - cx) + ny * ((a[1] + b[1]) / 2 - cy) < 0) { nx = -nx; ny = -ny }
            fun med(o: Double): Double? {
                val v = ArrayList<Int>()
                for (k in 0 until 40) {
                    val t = 0.15 + 0.7 * k / 39.0
                    for (th in 0..8 step 2) {
                        val x = (a[0] + (b[0] - a[0]) * t + nx * (o + th)).roundToInt()
                        val y = (a[1] + (b[1] - a[1]) * t + ny * (o + th)).roundToInt()
                        if (x < 0 || y < 0 || x >= w || y >= h) return null
                        v.add(gb[y * w + x].toInt() and 255)
                    }
                }
                v.sort(); return v[v.size / 2].toDouble()
            }
            val ref: Double? = med(-12.0) ?: med(-6.0)
            var o = 0.0
            if (ref != null) {
                var prev: Double = ref
                val lim = 0.5 * max(w, h)
                while (o < lim) {
                    val m = med(o + 3.0)
                    if (m == null) { o += 3.0; break }
                    if (abs(m - ref) > 0.15 * ref + 10 || abs(m - prev) > 6) break
                    prev = m; o += 3.0
                }
            }
            lines.add(doubleArrayOf(a[0] + nx * o, a[1] + ny * o, dx, dy))
        }
        val res = Array(4) { DoubleArray(2) }
        for (i in 0..3) {
            val l1 = lines[(i + 3) % 4]; val l2 = lines[i]
            val det = l1[2] * (-l2[3]) - (-l2[2]) * l1[3]
            if (abs(det) < 1e-6) { res[i][0] = q0[i][0]; res[i][1] = q0[i][1]; continue }
            val rx = l2[0] - l1[0]; val ry = l2[1] - l1[1]
            val t = (rx * (-l2[3]) - (-l2[2]) * ry) / det
            res[i][0] = (l1[0] + l1[2] * t).coerceIn(0.0, w - 1.0); res[i][1] = (l1[1] + l1[3] * t).coerceIn(0.0, h - 1.0)
        }
        return res
    }

    private fun plausible(q: Array<DoubleArray>, w: Int, h: Int): Boolean {
        val a = polyArea(q) / (w * h)
        if (a < 0.10 || a > 0.995 || !convex(q)) return false
        var ang = 0.0
        for (i in 0..3) {
            val p = q[i]; val x = q[(i + 3) % 4]; val y = q[(i + 1) % 4]
            val ax = x[0] - p[0]; val ay = x[1] - p[1]; val bx = y[0] - p[0]; val by = y[1] - p[1]
            ang += abs((ax * bx + ay * by) / (hypot(ax, ay) * hypot(bx, by) + 1e-6))
        }
        return ang / 4 < 0.45
    }

    private class Cand(val score: Double, val area: Double, val q: Array<DoubleArray>)

    fun detect(bmp: Bitmap, work: Int = 700): List<Float>? = detectAll(bmp, work).firstOrNull()

    /** Ranked, mutually distinct border proposals (best first); each is 8 normalised numbers TL,TR,BR,BL. */
    fun detectAll(bmp: Bitmap, work: Int = 700): List<List<Float>> {
        val rgba = Mat(); Utils.bitmapToMat(bmp, rgba)
        val rgb = Mat(); Imgproc.cvtColor(rgba, rgb, Imgproc.COLOR_RGBA2RGB); rgba.release()
        val sc = work.toDouble() / max(rgb.cols(), rgb.rows())
        val s = Mat()
        if (sc < 1.0) Imgproc.resize(rgb, s, Size(), sc, sc, Imgproc.INTER_AREA) else rgb.copyTo(s)
        rgb.release()
        val w = s.cols(); val h = s.rows()
        val gray = Mat(); Imgproc.cvtColor(s, gray, Imgproc.COLOR_RGB2GRAY)
        Imgproc.GaussianBlur(gray, gray, Size(5.0, 5.0), 0.0)
        val masks = buildMasks(s, gray)
        val gf = Mat(); gray.convertTo(gf, CvType.CV_32F)
        val gxM = Mat(); val gyM = Mat()
        Imgproc.Sobel(gf, gxM, CvType.CV_32F, 1, 0, 3); Imgproc.Sobel(gf, gyM, CvType.CV_32F, 0, 1, 3)
        val gx = FloatArray(w * h); val gy = FloatArray(w * h)
        gxM.get(0, 0, gx); gyM.get(0, 0, gy)
        for (i in gx.indices) { gx[i] /= 8f; gy[i] /= 8f }
        val gB = Mat(); Imgproc.blur(gray, gB, Size(7.0, 7.0))
        val gArr = ByteArray(w * h); gray.get(0, 0, gArr)
        val bArr = ByteArray(w * h); gB.get(0, 0, bArr)

        val cands = ArrayList<Cand>()
        val loose = ArrayList<Cand>()
        for (m in masks) {
            val cs = ArrayList<MatOfPoint>()
            Imgproc.findContours(m.clone(), cs, Mat(), Imgproc.RETR_LIST, Imgproc.CHAIN_APPROX_SIMPLE)
            for (c in cs.sortedByDescending { Imgproc.contourArea(it) }.take(5)) {
                if (Imgproc.contourArea(c) < 0.06 * w * h) break
                val q = order(poly4(c))
                loose.add(Cand(0.0, polyArea(q), q))
                val sco = score(q, gArr, bArr, gx, gy, w, h)
                if (sco > 0) cands.add(Cand(sco, polyArea(q), q))
            }
            m.release()
        }
        gray.release(); gf.release(); gxM.release(); gyM.release(); gB.release()
        val ordered = ArrayList<Cand>()
        if (cands.isNotEmpty()) {
            val top = cands.maxOf { it.score }
            ordered.add(cands.filter { it.score >= top - 0.6 }.maxByOrNull { it.area }!!)
            ordered.addAll(cands.sortedByDescending { it.score })
        }
        ordered.addAll(loose.filter { it.area < 0.995 * w * h }.sortedByDescending { it.area })
        val diag = hypot(w.toDouble(), h.toDouble())
        val out = ArrayList<Array<DoubleArray>>()
        fun add(r0: Array<DoubleArray>, ref: Boolean, grow: Boolean = true) {
            val r1 = order(if (ref) refine(r0, gx, gy, w, h) else r0)
            val r = if (grow) order(growToPaper(r1, bArr, w, h)) else r1
            val dup = out.any { o -> (0..3).all { hypot(o[it][0] - r[it][0], o[it][1] - r[it][1]) < 0.03 * diag } }
            if (!dup) out.add(r)
        }
        val mlq = ml(s)
        if (mlq != null && plausible(mlq, w, h)) add(mlq, false)
        for (c in ordered) { if (out.size >= 8) break; add(c.q, true) }
        // always offer something: evenly inset frames
        for (f in doubleArrayOf(0.02, 0.06, 0.12, 0.2)) {
            if (out.size >= 10) break
            val x0 = w * f; val y0 = h * f; val x1 = w * (1 - f); val y1 = h * (1 - f)
            add(arrayOf(doubleArrayOf(x0, y0), doubleArrayOf(x1, y0), doubleArrayOf(x1, y1), doubleArrayOf(x0, y1)), false, false)
        }
        s.release()
        // never cut the text: grow every proposal ~2.5% outward from its centre (a sliver of table is better than lost words)
        return out.map { q ->
            val cx = q.sumOf { it[0] } / 4; val cy = q.sumOf { it[1] } / 4
            q.flatMap { listOf(((cx + (it[0] - cx) * 1.025) / w).toFloat().coerceIn(0f, 1f), ((cy + (it[1] - cy) * 1.025) / h).toFloat().coerceIn(0f, 1f)) }
        }
    }

    private fun kernel(n: Int) = Imgproc.getStructuringElement(Imgproc.MORPH_RECT, Size(n.toDouble(), n.toDouble()))

    private fun median(m: Mat): Double {
        val a = ByteArray(m.rows() * m.cols()); m.get(0, 0, a)
        val hist = IntArray(256); for (b in a) hist[b.toInt() and 255]++
        var acc = 0; val half = a.size / 2
        for (i in 0..255) { acc += hist[i]; if (acc >= half) return i.toDouble() }
        return 127.0
    }

    private fun cannyAuto(g: Mat, lo: Double, hi: Double): Mat {
        val m = median(g); val e = Mat(); Imgproc.Canny(g, e, lo * m, hi * m)
        Imgproc.morphologyEx(e, e, Imgproc.MORPH_CLOSE, kernel(9)); return e
    }

    private fun buildMasks(s: Mat, g: Mat): List<Mat> {
        val out = ArrayList<Mat>()
        val k5 = kernel(5)
        out.add(cannyAuto(g, 0.66, 1.33))
        val e0 = Mat(); Imgproc.Canny(g, e0, 35.0, 110.0); Imgproc.dilate(e0, e0, k5); out.add(e0)
        val chans = ArrayList<Mat>(); Core.split(s, chans)
        for (c in chans) { val b = Mat(); Imgproc.GaussianBlur(c, b, Size(5.0, 5.0), 0.0); out.add(cannyAuto(b, 0.5, 1.2)); b.release(); c.release() }
        for (inv in intArrayOf(0, 1)) {
            val t = Mat(); Imgproc.threshold(g, t, 0.0, 255.0, (if (inv == 1) Imgproc.THRESH_BINARY_INV else Imgproc.THRESH_BINARY) or Imgproc.THRESH_OTSU)
            Imgproc.morphologyEx(t, t, Imgproc.MORPH_CLOSE, k5); out.add(t)
        }
        // paper likelihood: bright and unsaturated
        val hsv = Mat(); Imgproc.cvtColor(s, hsv, Imgproc.COLOR_RGB2HSV)
        val hc = ArrayList<Mat>(); Core.split(hsv, hc)
        val pl = Mat(); Core.addWeighted(hc[2], 1.0, hc[1], -0.6, 0.0, pl)
        Imgproc.GaussianBlur(pl, pl, Size(5.0, 5.0), 0.0)
        val tp = Mat(); Imgproc.threshold(pl, tp, 0.0, 255.0, Imgproc.THRESH_BINARY or Imgproc.THRESH_OTSU)
        Imgproc.morphologyEx(tp, tp, Imgproc.MORPH_CLOSE, k5); out.add(tp)
        hsv.release(); hc.forEach { it.release() }; pl.release()
        // distance from the border-ring colour (the "table")
        val lab = Mat(); Imgproc.cvtColor(s, lab, Imgproc.COLOR_RGB2Lab)
        val w = s.cols(); val h = s.rows(); val b = max(4, h / 40)
        val px = ByteArray(w * h * 3); lab.get(0, 0, px)
        val mu = DoubleArray(3); var n = 0
        for (y in 0 until h) for (x in 0 until w) if (y < b || y >= h - b || x < b || x >= w - b) {
            val i = (y * w + x) * 3; for (c in 0..2) mu[c] += (px[i + c].toInt() and 255).toDouble(); n++
        }
        for (c in 0..2) mu[c] /= n
        val dist = ByteArray(w * h)
        for (i in 0 until w * h) {
            var d = 0.0
            for (c in 0..2) { val v = (px[i * 3 + c].toInt() and 255) - mu[c]; d += v * v }
            dist[i] = min(255.0, sqrt(d)).toInt().toByte()
        }
        val dm = Mat(h, w, CvType.CV_8U); dm.put(0, 0, dist)
        for (th in doubleArrayOf(12.0, 20.0, 30.0, 45.0)) {
            val t = Mat(); Imgproc.threshold(dm, t, th, 255.0, Imgproc.THRESH_BINARY)
            Imgproc.morphologyEx(t, t, Imgproc.MORPH_CLOSE, k5); out.add(t)
        }
        lab.release(); dm.release()
        return out
    }

    private fun poly4(c: MatOfPoint): Array<DoubleArray> {
        val hull = MatOfInt(); Imgproc.convexHull(c, hull)
        val cp = c.toArray(); val hp = hull.toArray().map { cp[it] }
        val h2f = MatOfPoint2f(*hp.toTypedArray())
        val per = Imgproc.arcLength(h2f, true)
        for (eps in doubleArrayOf(0.01, 0.015, 0.02, 0.03, 0.04, 0.06)) {
            val ap = MatOfPoint2f(); Imgproc.approxPolyDP(h2f, ap, eps * per, true)
            val a = ap.toArray()
            if (a.size == 4) return a.map { doubleArrayOf(it.x, it.y) }.toTypedArray()
            if (a.size < 4) break
        }
        val r = Imgproc.minAreaRect(h2f); val pts = arrayOfNulls<Point>(4); r.points(pts)
        return pts.map { doubleArrayOf(it!!.x, it.y) }.toTypedArray()
    }

    private fun order(p: Array<DoubleArray>): Array<DoubleArray> {
        val sum = p.map { it[0] + it[1] }; val diff = p.map { it[1] - it[0] }
        return arrayOf(p[sum.indexOf(sum.min())], p[diff.indexOf(diff.min())], p[sum.indexOf(sum.max())], p[diff.indexOf(diff.max())])
    }

    private fun polyArea(q: Array<DoubleArray>): Double {
        var a = 0.0
        for (i in 0..3) { val j = (i + 1) % 4; a += q[i][0] * q[j][1] - q[j][0] * q[i][1] }
        return abs(a) / 2
    }

    private fun convex(q: Array<DoubleArray>): Boolean {
        var sign = 0
        for (i in 0..3) {
            val a = q[i]; val b = q[(i + 1) % 4]; val c = q[(i + 2) % 4]
            val cr = (b[0] - a[0]) * (c[1] - b[1]) - (b[1] - a[1]) * (c[0] - b[0])
            val sg = if (cr > 0) 1 else -1
            if (sign == 0) sign = sg else if (sg != sign) return false
        }
        return true
    }

    private fun pct(vals: ArrayList<Int>, p: Double): Double {
        if (vals.isEmpty()) return 0.0
        vals.sort(); return vals[min(vals.size - 1, (p * (vals.size - 1)).toInt())].toDouble()
    }

    private fun score(q: Array<DoubleArray>, g: ByteArray, gb: ByteArray, gx: FloatArray, gy: FloatArray, w: Int, h: Int): Double {
        val area = (w * h).toDouble(); val qa = polyArea(q)
        if (qa < 0.15 * area || qa > 0.985 * area || !convex(q)) return -1.0
        var ang = 0.0
        for (i in 0..3) {
            val p = q[i]; val a = q[(i + 3) % 4]; val b = q[(i + 1) % 4]
            val ax = a[0] - p[0]; val ay = a[1] - p[1]; val bx = b[0] - p[0]; val by = b[1] - p[1]
            ang += abs((ax * bx + ay * by) / (hypot(ax, ay) * hypot(bx, by) + 1e-6))
        }
        ang /= 4
        if (ang > 0.35) return -1.0
        val nb = q.count { it[0] < 4 || it[1] < 4 || it[0] > w - 5 || it[1] > h - 5 }
        if (nb >= 4) return -1.0
        var supSum = 0.0; var supMin = 1e9; var conMin = 1e9
        for (i in 0..3) {
            val a = q[i]; val b = q[(i + 1) % 4]
            val len = hypot(b[0] - a[0], b[1] - a[1]); val n = len.toInt()
            if (n < 10) return -1.0
            val dx = -(b[1] - a[1]) / len; val dy = (b[0] - a[0]) / len
            var best = 0.0
            for (off in intArrayOf(-2, 0, 2)) {
                var acc = 0.0
                for (k in 0 until n) {
                    val t = 0.05 + 0.9 * k / n
                    val x = (a[0] + (b[0] - a[0]) * t + dx * off).roundToInt().coerceIn(0, w - 1)
                    val y = (a[1] + (b[1] - a[1]) * t + dy * off).roundToInt().coerceIn(0, h - 1)
                    acc += abs(gx[y * w + x] * dx + gy[y * w + x] * dy)
                }
                best = max(best, acc / n)
            }
            val sup = best / 60.0; supSum += sup; supMin = min(supMin, sup)
            val vi = ArrayList<Double>(); val vo = ArrayList<Double>()
            for (k in 0 until n) {
                val t = 0.05 + 0.9 * k / n
                val cx = a[0] + (b[0] - a[0]) * t; val cy = a[1] + (b[1] - a[1]) * t
                vi.add((gb[(cy + dy * 7).roundToInt().coerceIn(0, h - 1) * w + (cx + dx * 7).roundToInt().coerceIn(0, w - 1)].toInt() and 255).toDouble())
                vo.add((gb[(cy - dy * 7).roundToInt().coerceIn(0, h - 1) * w + (cx - dx * 7).roundToInt().coerceIn(0, w - 1)].toInt() and 255).toDouble())
            }
            vi.sort(); vo.sort()
            conMin = min(conMin, abs(vi[vi.size / 2] - vo[vo.size / 2]))
        }
        // paper (80th percentile) inside vs in the 25-px band just outside
        val ins = ArrayList<Int>(); val band = ArrayList<Int>()
        val poly = MatOfPoint2f(*q.map { Point(it[0], it[1]) }.toTypedArray())
        val bb = Imgproc.boundingRect(MatOfPoint(*q.map { Point(it[0], it[1]) }.toTypedArray()))
        val x0 = max(0, bb.x - 16); val x1 = min(w - 1, bb.x + bb.width + 16)
        val y0 = max(0, bb.y - 16); val y1 = min(h - 1, bb.y + bb.height + 16)
        var yy = y0
        while (yy <= y1) {
            var xx = x0
            while (xx <= x1) {
                val d = Imgproc.pointPolygonTest(poly, Point(xx.toDouble(), yy.toDouble()), true)
                val v = g[yy * w + xx].toInt() and 255
                if (d > 5) ins.add(v) else if (d < -3 && d > -16) band.add(v)
                xx += 3
            }
            yy += 3
        }
        val contrast = if (ins.isNotEmpty() && band.isNotEmpty()) abs(pct(ins, 0.8) - pct(band, 0.8)) / 20 else 0.0
        return 0.5 * ln(qa / area + 0.2) + 1.0 * min(supSum / 4, 1.5) + 1.5 * min(supMin, 1.0) +
            3.0 * min(contrast, 1.0) + 2.5 * min(conMin / 25.0, 1.0) - 2 * ang - 1.2 * nb
    }

    private fun refine(q: Array<DoubleArray>, gx: FloatArray, gy: FloatArray, w: Int, h: Int): Array<DoubleArray> {
        val lines = ArrayList<DoubleArray>()
        for (i in 0..3) {
            val a = q[i]; val b = q[(i + 1) % 4]
            val len = hypot(b[0] - a[0], b[1] - a[1]); val n = max(len.toInt(), 8)
            val dx = -(b[1] - a[1]) / len; val dy = (b[0] - a[0]) / len
            val pts = ArrayList<Point>()
            for (k in 0 until n) {
                val t = 0.08 + 0.84 * k / n
                val px = a[0] + (b[0] - a[0]) * t; val py = a[1] + (b[1] - a[1]) * t
                var bv = 0.0; var bp: Point? = null
                for (off in -8..8) {
                    val x = (px + dx * off).roundToInt(); val y = (py + dy * off).roundToInt()
                    if (x in 0 until w && y in 0 until h) {
                        val v = abs(gx[y * w + x] * dx + gy[y * w + x] * dy)
                        if (v > bv) { bv = v; bp = Point(x.toDouble(), y.toDouble()) }
                    }
                }
                if (bp != null && bv > 20) pts.add(bp)
            }
            if (pts.size < max(8.0, 0.3 * n)) return q
            val l = Mat(); Imgproc.fitLine(MatOfPoint2f(*pts.toTypedArray()), l, Imgproc.DIST_HUBER, 0.0, 0.01, 0.01)
            val v = FloatArray(4); l.get(0, 0, v); l.release()
            lines.add(doubleArrayOf(v[0].toDouble(), v[1].toDouble(), v[2].toDouble(), v[3].toDouble()))
        }
        val res = Array(4) { DoubleArray(2) }
        for (i in 0..3) {
            val l1 = lines[(i + 3) % 4]; val l2 = lines[i]
            val det = l1[0] * (-l2[1]) - (-l2[0]) * l1[1]
            if (abs(det) < 1e-3) return q
            val rx = l2[2] - l1[2]; val ry = l2[3] - l1[3]
            val t = (rx * (-l2[1]) - (-l2[0]) * ry) / det
            res[i][0] = l1[2] + l1[0] * t; res[i][1] = l1[3] + l1[1] * t
        }
        var maxd = 0.0
        for (i in 0..3) maxd = max(maxd, hypot(res[i][0] - q[i][0], res[i][1] - q[i][1]))
        return if (maxd > 0.05 * max(w, h)) q else res
    }
}
