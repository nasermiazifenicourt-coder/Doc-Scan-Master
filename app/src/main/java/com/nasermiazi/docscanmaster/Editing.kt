@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.nasermiazi.docscanmaster

import android.graphics.Bitmap
import android.graphics.Canvas as ACanvas
import android.graphics.Color as AColor
import android.graphics.Paint
import android.graphics.RectF
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.hypot
import kotlin.math.min

class Pending(val file: File, quad: FloatArray, edit: Edit = Edit()) {
    var quad by mutableStateOf(quad)
    var edit by mutableStateOf(edit)
}

object Session {
    var owner: Any? = null
    var mode by mutableStateOf(ScanMode.SINGLE)
    var docId: String? = null
    /** When set, the session re-edits this existing page in place. */
    var editing: Page? = null
    var fromCamera = false
    val pages = mutableStateListOf<Pending>()
    fun start(m: ScanMode, doc: String?) { mode = m; docId = doc; editing = null; fromCamera = false; pages.clear() }

    fun finish() {
        val items = pages.toList(); val m = mode; val target = docId; val re = editing
        val c = appContext ?: return
        Busy.run(t("তৈরি হচ্ছে…", "Processing…"), work = {
            if (re != null && target != null) {
                val np = re.copy(quad = items[0].quad, edit = items[0].edit, ocr = "")
                Img.render(target, np)
                Store.update(target) { d -> d.copy(pages = d.pages.map { if (it.id == np.id) np else it }) }
                target
            } else {
                val id = target ?: Store.create().id
                try {
                    fun cooked(p: Pending) = Img.apply(Img.warp(Img.load(p.file, 3200), p.quad), p.edit)
                    val plain = Edit(filter = "original")
                    when (m) {
                        ScanMode.ID_CARD -> Img.addPage(id, Img.tempJpeg(c, Img.idSheet(items.map { cooked(it) })), FULL_QUAD.copyOf(), plain)
                        ScanMode.BOOK -> items.forEach { p ->
                            val b = cooked(p)
                            if (b.width > b.height) {
                                Img.addPage(id, Img.tempJpeg(c, Bitmap.createBitmap(b, 0, 0, b.width / 2, b.height)), FULL_QUAD.copyOf(), plain)
                                Img.addPage(id, Img.tempJpeg(c, Bitmap.createBitmap(b, b.width / 2, 0, b.width - b.width / 2, b.height)), FULL_QUAD.copyOf(), plain)
                            } else Img.addPage(id, Img.tempJpeg(c, b), FULL_QUAD.copyOf(), plain)
                        }
                        else -> items.forEach { Img.addPage(id, it.file, it.quad, it.edit) }
                    }
                } catch (e: Throwable) { if (target == null) Store.deleteForever(id); throw e }
                id
            }
        }) { id ->
            items.forEach { it.file.takeIf { f -> f.path.startsWith(c.cacheDir.path) }?.delete() }
            Nav.home(); owner = null; pages.clear()
            Nav.go(Screen.DocView(id))
            if (m == ScanMode.OCR && re == null) Nav.go(Screen.OcrView(id))
        }
    }
    var appContext: android.content.Context? = null
}

@Composable
fun CropScreen(index: Int) {
    val p = Session.pages.getOrNull(index) ?: run { LaunchedEffect(Unit) { Nav.back() }; return }
    val bmp by produceState<ImageBitmap?>(null, p.file) { value = withContext(Dispatchers.IO) { Img.load(p.file, 1400).asImageBitmap() } }
    var q by remember(index) { mutableStateOf(p.quad.copyOf()) }
    var drag by remember { mutableIntStateOf(-1) }
    fun discard() {
        if (Session.fromCamera) Session.pages.removeAt(index)
        Nav.back()
    }
    BackHandler { discard() }
    fun next() {
        p.quad = q
        when {
            Nav.stack.getOrNull(Nav.stack.lastIndex - 1) == Screen.Filter -> Nav.back()
            Session.fromCamera && (Session.mode == ScanMode.BATCH || Session.mode == ScanMode.BOOK) -> Nav.back()
            Session.fromCamera && Session.mode == ScanMode.ID_CARD && Session.pages.size < 2 -> Nav.back()
            !Session.fromCamera && index < Session.pages.lastIndex -> Nav.replace(Screen.Crop(index + 1))
            else -> Nav.replace(Screen.Filter)
        }
    }
    Column(Modifier.fillMaxSize().background(Color(0xFF101014)).systemBarsPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ discard() }) { Icon(Icons.Filled.Close, null, tint = Color.White) }
            Text(t("বর্ডার ঠিক করুন", "Adjust borders") + "  ${index + 1}/${Session.pages.size}", color = Color.White, fontSize = 16.sp)
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(20.dp)) {
            val b = bmp
            if (b == null) CircularProgressIndicator(Modifier.align(Alignment.Center)) else {
                val cw = constraints.maxWidth.toFloat(); val ch = constraints.maxHeight.toFloat()
                val k = min(cw / b.width, ch / b.height)
                val w = b.width * k; val h = b.height * k
                val r = Rect(Offset((cw - w) / 2, (ch - h) / 2), androidx.compose.ui.geometry.Size(w, h))
                fun pt(i: Int) = Offset(r.left + q[i * 2] * w, r.top + q[i * 2 + 1] * h)
                Canvas(Modifier.fillMaxSize().pointerInput(r) {
                    detectDragGestures(
                        onDragStart = { pos ->
                            // 0..3 = corners, 4..7 = edge midpoints
                            val cand = (0..7).map { i -> i to (if (i < 4) pt(i) else (pt(i - 4) + pt((i - 3) % 4)) / 2f) }
                            drag = cand.minBy { (_, o) -> hypot(o.x - pos.x, o.y - pos.y) }.first
                        },
                        onDragEnd = { drag = -1 }, onDragCancel = { drag = -1 },
                    ) { change, d ->
                        change.consume()
                        val n = q.copyOf()
                        fun move(i: Int) { n[i * 2] = (n[i * 2] + d.x / w).coerceIn(0f, 1f); n[i * 2 + 1] = (n[i * 2 + 1] + d.y / h).coerceIn(0f, 1f) }
                        if (drag in 0..3) move(drag) else if (drag >= 4) { move(drag - 4); move((drag - 3) % 4) }
                        q = n
                    }
                }) {
                    drawImage(b, dstOffset = IntOffset(r.left.toInt(), r.top.toInt()), dstSize = IntSize(w.toInt(), h.toInt()))
                    val path = Path().apply { moveTo(pt(0).x, pt(0).y); for (i in 1..3) lineTo(pt(i).x, pt(i).y); close() }
                    drawPath(path, Color(0xFFF59E0B).copy(alpha = .12f))
                    drawPath(path, Color(0xFFF59E0B), style = Stroke(2.dp.toPx()))
                    for (i in 0..3) {
                        drawCircle(Color.White, 12.dp.toPx(), pt(i)); drawCircle(Color(0xFF4F46E5), 9.dp.toPx(), pt(i))
                        drawCircle(Color.White, 7.dp.toPx(), (pt(i) + pt((i + 1) % 4)) / 2f)
                    }
                    if (drag >= 0) {
                        val f = if (drag < 4) pt(drag) else (pt(drag - 4) + pt((drag - 3) % 4)) / 2f
                        val rad = 62.dp.toPx()
                        val cen = Offset(if (f.x < size.width / 2) size.width - rad else rad, rad)
                        val lens = Path().apply { addOval(Rect(cen, rad)) }
                        clipPath(lens) {
                            drawCircle(Color.Black, rad, cen)
                            val zoom = 2.5f
                            val left = cen.x - (f.x - r.left) * zoom; val top = cen.y - (f.y - r.top) * zoom
                            drawImage(b, dstOffset = IntOffset(left.toInt(), top.toInt()), dstSize = IntSize((w * zoom).toInt(), (h * zoom).toInt()))
                        }
                        drawCircle(Color.White, rad, cen, style = Stroke(2.dp.toPx()))
                        drawLine(Color(0xFFF59E0B), cen - Offset(20f, 0f), cen + Offset(20f, 0f), 2f)
                        drawLine(Color(0xFFF59E0B), cen - Offset(0f, 20f), cen + Offset(0f, 20f), 2f)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(12.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
            TextButton({ Busy.run(work = { Img.detect(p.file) }) { q = it } }) { Text(t("অটো", "Auto"), color = Color.White) }
            TextButton({ q = FULL_QUAD.copyOf() }) { Text(t("পুরো ছবি", "Full"), color = Color.White) }
            if (Session.fromCamera) TextButton({ discard() }) { Text(t("আবার তুলুন", "Retake"), color = Color.White) }
            Button({ next() }, enabled = bmp != null) { Text(t("পরবর্তী", "Next")) }
        }
    }
}

@Composable
fun FilterScreen() {
    val pages = Session.pages
    if (pages.isEmpty()) return
    val pager = rememberPagerState { pages.size }
    val cur = pages[pager.currentPage.coerceAtMost(pages.lastIndex)]
    var sliders by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(Color(0xFF101014)).systemBarsPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ Nav.back() }) { Icon(Icons.Filled.Close, null, tint = Color.White) }
            Text("${pager.currentPage + 1}/${pages.size}", color = Color.White, modifier = Modifier.weight(1f))
            IconButton({ Nav.go(Screen.Crop(pager.currentPage)); Session.fromCamera = false }) { Icon(Icons.Filled.Crop, t("ক্রপ", "Crop"), tint = Color.White) }
            IconButton({ cur.edit = cur.edit.copy(rotation = (cur.edit.rotation + 90) % 360) }) { Icon(Icons.AutoMirrored.Filled.RotateRight, t("ঘোরান", "Rotate"), tint = Color.White) }
            IconButton({ sliders = !sliders }) { Icon(Icons.Filled.Tune, t("অ্যাডজাস্ট", "Adjust"), tint = if (sliders) Color(0xFFF59E0B) else Color.White) }
            Button({ Session.finish() }, Modifier.padding(end = 10.dp)) { Text(t("সেভ", "Save")) }
        }
        HorizontalPager(pager, Modifier.weight(1f)) { i ->
            val p = pages[i]
            val img by produceState<ImageBitmap?>(null, p.file, p.quad, p.edit) {
                value = withContext(Dispatchers.Default) { Img.apply(Img.warp(Img.load(p.file, 1200), p.quad), p.edit).asImageBitmap() }
            }
            Box(Modifier.fillMaxSize().padding(12.dp), Alignment.Center) {
                img?.let { Image(it, null, Modifier.fillMaxSize()) } ?: CircularProgressIndicator()
            }
        }
        if (sliders) Column(Modifier.padding(horizontal = 20.dp)) {
            Text(t("উজ্জ্বলতা", "Brightness"), color = Color.White, fontSize = 12.sp)
            var b by remember(cur) { mutableFloatStateOf(cur.edit.brightness) }
            Slider(b, { b = it }, valueRange = -100f..100f, onValueChangeFinished = { cur.edit = cur.edit.copy(brightness = b) })
            Text(t("কনট্রাস্ট", "Contrast"), color = Color.White, fontSize = 12.sp)
            var k by remember(cur) { mutableFloatStateOf(cur.edit.contrast) }
            Slider(k, { k = it }, valueRange = .5f..2f, onValueChangeFinished = { cur.edit = cur.edit.copy(contrast = k) })
        }
        LazyRow(Modifier.padding(vertical = 8.dp), contentPadding = PaddingValues(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(Img.filters) { (key, label) ->
                FilterChip(cur.edit.filter == key, { cur.edit = cur.edit.copy(filter = key) }, { Text(label) },
                    colors = FilterChipDefaults.filterChipColors(labelColor = Color.White, selectedContainerColor = Color(0xFF4F46E5), selectedLabelColor = Color.White))
            }
        }
        if (pages.size > 1) TextButton({ val e = cur.edit; pages.forEach { it.edit = e.copy(rotation = it.edit.rotation) } }, Modifier.align(Alignment.CenterHorizontally)) {
            Text(t("সব পৃষ্ঠায় প্রয়োগ করুন", "Apply to all pages"), color = Color(0xFFF59E0B))
        }
    }
}

// ---------- ID / passport photo ----------

private data class PhotoSize(val label: String, val wmm: Float, val hmm: Float)

@Composable
fun IdPhotoScreen(path: String) {
    val sizes = remember { listOf(PhotoSize("Passport 45×55", 45f, 55f), PhotoSize("Stamp 20×25", 20f, 25f), PhotoSize("US 51×51", 51f, 51f), PhotoSize("35×45", 35f, 45f)) }
    var sel by remember { mutableStateOf(sizes[0]) }
    val src = remember(path) { Img.load(File(path), 1800) }
    val img = remember(src) { src.asImageBitmap() }
    var zoom by remember { mutableFloatStateOf(1f) }
    var cx by remember { mutableFloatStateOf(.5f) }
    var cy by remember { mutableFloatStateOf(.5f) }
    val ratio = sel.wmm / sel.hmm
    val baseW = min(src.width.toFloat(), src.height * ratio)
    val cw = baseW / zoom; val ch = cw / ratio
    val left = (cx * src.width - cw / 2).coerceIn(0f, src.width - cw); val top = (cy * src.height - ch / 2).coerceIn(0f, src.height - ch)
    fun make() {
        val s = sel; val l = left; val tp = top; val w0 = cw; val h0 = ch
        Busy.run(work = {
            val dpmm = 300 / 25.4f
            val pw = s.wmm * dpmm; val ph = s.hmm * dpmm; val gap = 24f
            val sheet = Bitmap.createBitmap(2480, 3508, Bitmap.Config.ARGB_8888)
            val c = ACanvas(sheet); c.drawColor(AColor.WHITE)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            val border = Paint().apply { style = Paint.Style.STROKE; color = AColor.LTGRAY; strokeWidth = 2f }
            val crop = android.graphics.Rect(l.toInt(), tp.toInt(), (l + w0).toInt(), (tp + h0).toInt())
            val cols = 4
            for (row in 0 until 2) for (col in 0 until cols) {
                val x = (2480 - cols * pw - (cols - 1) * gap) / 2 + col * (pw + gap); val y = 120 + row * (ph + gap)
                val dst = RectF(x, y, x + pw, y + ph)
                c.drawBitmap(src, crop, dst, paint); c.drawRect(dst, border)
            }
            val d = Store.create(t("পাসপোর্ট ছবি", "ID photo"))
            Img.addPage(d.id, Img.tempJpeg(Session.appContext!!, sheet), FULL_QUAD.copyOf(), Edit(filter = "original"))
            d.id
        }) { id -> Nav.replace(Screen.DocView(id)) }
    }
    Scaffold(topBar = { TopBar(t("পাসপোর্ট ছবি", "ID photo")) }) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(Modifier.weight(1f).aspectRatio(ratio, matchHeightConstraintsFirst = true).clip(RoundedCornerShape(8.dp)).pointerInput(sel, zoom) {
                detectDragGestures { change, d ->
                    change.consume()
                    cx = (cx - d.x / size.width * (cw / src.width)).coerceIn(cw / 2 / src.width, 1 - cw / 2 / src.width)
                    cy = (cy - d.y / size.height * (ch / src.height)).coerceIn(ch / 2 / src.height, 1 - ch / 2 / src.height)
                }
            }) {
                drawImage(img, IntOffset(left.toInt(), top.toInt()), IntSize(cw.toInt(), ch.toInt()), dstSize = IntSize(size.width.toInt(), size.height.toInt()))
            }
            Text(t("টেনে মুখ মাঝখানে আনুন", "Drag to centre the face"), fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
            Slider(zoom, { zoom = it }, valueRange = 1f..4f)
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { items(sizes) { s -> FilterChip(sel == s, { sel = s }, { Text(s.label) }) } }
            Button({ make() }, Modifier.padding(top = 8.dp)) { Text(t("A4 পাতায় ৮ কপি তৈরি করুন", "Make 8 copies on A4")) }
        }
    }
}
