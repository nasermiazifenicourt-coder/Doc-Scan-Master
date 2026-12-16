@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.nasermiazi.docscanmaster

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas as ACanvas
import android.graphics.Paint
import android.graphics.RectF
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.automirrored.outlined.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import kotlin.math.hypot
import kotlin.math.min

@Composable
fun DocScreen(id: String) {
    val c = LocalContext.current
    val d = Store.get(id) ?: run { LaunchedEffect(Unit) { Nav.back() }; return }
    var menu by remember { mutableStateOf(false) }
    var addMenu by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var export by remember { mutableStateOf(false) }
    var mark by remember { mutableStateOf(false) }
    val pick = rememberImagePicker(id)
    Scaffold(topBar = {
        TopBar(d.name) {
            IconButton({ rename = true }) { Icon(Icons.Outlined.Edit, t("নাম বদলান", "Rename")) }
            Box {
                IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, null) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem({ Text(t("লম্বা ছবি (এক ছবিতে সব)", "Long image")) }, { menu = false; if (d.pages.isNotEmpty()) Busy.run(work = { Export.longImage(c, d) }) { Busy.result = listOf(it) } })
                    DropdownMenuItem({ Text(t("ওয়াটারমার্ক", "Watermark")) }, { menu = false; mark = true })
                    DropdownMenuItem({ Text(t("লেখা বের করুন (OCR)", "Extract text (OCR)")) }, { menu = false; Nav.go(Screen.OcrView(id)) })
                    DropdownMenuItem({ Text(t("প্রিন্ট", "Print")) }, { menu = false; if (d.pages.isNotEmpty()) Busy.run(work = { Export.pdf(c, d, Prefs.pageSize, Prefs.quality, "") }) { Export.print(c, it) } })
                    DropdownMenuItem({ Text(t("মুছুন", "Delete")) }, { menu = false; Store.update(id) { it.copy(trashed = true) }; Nav.back() })
                }
            }
        }
    }, bottomBar = {
        Row(Modifier.navigationBarsPadding().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.weight(1f)) {
                OutlinedButton({ addMenu = true }, Modifier.fillMaxWidth()) { Icon(Icons.Filled.Add, null); Text(t(" পৃষ্ঠা যোগ", " Add page")) }
                DropdownMenu(addMenu, { addMenu = false }) {
                    DropdownMenuItem({ Text(t("ক্যামেরা থেকে", "From camera")) }, { addMenu = false; Nav.go(Screen.Camera(ScanMode.BATCH, id)) }, leadingIcon = { Icon(Icons.Outlined.PhotoCamera, null) })
                    DropdownMenuItem({ Text(t("গ্যালারি থেকে", "From gallery")) }, { addMenu = false; pick() }, leadingIcon = { Icon(Icons.Outlined.PhotoLibrary, null) })
                }
            }
            Button({ export = true }, Modifier.weight(1f), enabled = d.pages.isNotEmpty()) { Icon(Icons.Filled.IosShare, null); Text(t(" শেয়ার / PDF", " Share / PDF")) }
        }
    }) { pad ->
        if (d.pages.isEmpty()) Box(Modifier.padding(pad)) { Empty(t("এই ডকুমেন্টে কোনো পৃষ্ঠা নেই", "This document has no pages")) }
        LazyVerticalGrid(GridCells.Fixed(2), Modifier.padding(pad), contentPadding = PaddingValues(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            itemsIndexed(d.pages, key = { _, p -> p.id }) { i, p ->
                fun move(to: Int) = Store.update(id) { x -> x.copy(pages = x.pages.toMutableList().apply { add(to, removeAt(i)) }) }
                Column(Modifier.clip(RoundedCornerShape(14.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).clickable { Nav.go(Screen.PageView(id, i)) }.padding(6.dp)) {
                    FileImage(Store.out(id, p), Modifier.fillMaxWidth().aspectRatio(.75f).clip(RoundedCornerShape(10.dp)), 500)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton({ move(i - 1) }, enabled = i > 0) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowLeft, t("আগে", "Move earlier")) }
                        Text("${i + 1}", Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                        IconButton({ move(i + 1) }, enabled = i < d.pages.lastIndex) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, t("পরে", "Move later")) }
                    }
                }
            }
        }
    }
    if (rename) TextDialog(t("নাম বদলান", "Rename"), d.name, onDismiss = { rename = false }) { n -> Store.update(id) { it.copy(name = n) } }
    if (mark) TextDialog(t("ওয়াটারমার্কের লেখা", "Watermark text"), onDismiss = { mark = false }) { txt ->
        Busy.run(work = { d.pages.forEach { p -> bake(id, p) { cv, w, h -> watermark(cv, w, h, txt) } } })
    }
    if (export) ExportSheet(d) { export = false }
}

/** Draws onto the rendered page and makes the result the page's new source image. */
fun bake(docId: String, p: Page, draw: (ACanvas, Int, Int) -> Unit) {
    val src = Img.load(Store.out(docId, p), 3200)
    val b = src.copy(Bitmap.Config.ARGB_8888, true)
    draw(ACanvas(b), b.width, b.height)
    val np = Page(edit = Edit(filter = "original"))
    Img.save(b, Store.orig(docId, np)); Img.save(b, Store.out(docId, np))
    Store.update(docId) { d -> d.copy(pages = d.pages.map { if (it.id == p.id) np else it }) }
    Store.orig(docId, p).delete(); Store.out(docId, p).delete()
}

fun watermark(cv: ACanvas, w: Int, h: Int, text: String) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = android.graphics.Color.argb(70, 120, 120, 120); textSize = w / 16f }
    val step = paint.measureText(text) + w * .12f
    cv.save(); cv.rotate(-30f, w / 2f, h / 2f)
    var y = -h * .5f
    var row = 0
    while (y < h * 1.5f) {
        var x = -w * .6f - (row % 2) * step / 2
        while (x < w * 1.6f) { cv.drawText(text, x, y, paint); x += step }
        y += w * .28f; row++
    }
    cv.restore()
}

@Composable
fun ExportSheet(d: Doc, onDismiss: () -> Unit) {
    val c = LocalContext.current
    var size by remember { mutableStateOf(Prefs.pageSize) }
    var q by remember { mutableIntStateOf(Prefs.quality) }
    var pass by remember { mutableStateOf("") }
    ModalBottomSheet(onDismiss) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(t("এক্সপোর্ট", "Export"), fontSize = 20.sp)
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("A4", "Legal", "Letter", "Fit").forEach { s -> FilterChip(size == s, { size = s }, { Text(if (s == "Fit") t("ছবির মাপে", "Fit") else s) }) }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(95 to t("হাই", "High"), 85 to t("মাঝারি", "Medium"), 55 to t("ছোট ফাইল", "Small")).forEach { (v, l) -> FilterChip(q == v, { q = v }, { Text(l) }) }
            }
            OutlinedTextField(pass, { pass = it }, Modifier.fillMaxWidth(), singleLine = true, visualTransformation = PasswordVisualTransformation(),
                label = { Text(t("পাসওয়ার্ড (ঐচ্ছিক)", "Password (optional)")) })
            Button({ onDismiss(); Busy.run(work = { Export.pdf(c, d, size, q, pass) }) { Busy.result = listOf(it) } }, Modifier.fillMaxWidth()) { Text(t("PDF তৈরি করুন", "Create PDF")) }
            OutlinedButton({ onDismiss(); Busy.run(work = { Export.jpgs(c, d) }) { Busy.result = it } }, Modifier.fillMaxWidth()) { Text(t("ছবি (JPG)", "Images (JPG)")) }
            OutlinedButton({ onDismiss(); Busy.run(work = { Export.longImage(c, d) }) { Busy.result = listOf(it) } }, Modifier.fillMaxWidth()) { Text(t("লম্বা ছবি", "Long image")) }
            OutlinedButton({ onDismiss(); Nav.go(Screen.OcrView(d.id)) }, Modifier.fillMaxWidth()) { Text(t("Word / TXT (OCR দিয়ে)", "Word / TXT (via OCR)")) }
        }
    }
}

@Composable
fun PageScreen(id: String, start: Int) {
    val c = LocalContext.current
    val d = Store.get(id)
    if (d == null || d.pages.isEmpty()) { LaunchedEffect(Unit) { Nav.back() }; return }
    val pager = rememberPagerState(start.coerceIn(0, d.pages.lastIndex)) { d.pages.size }
    var confirm by remember { mutableStateOf(false) }
    val page = d.pages[pager.currentPage.coerceIn(0, d.pages.lastIndex)]
    Column(Modifier.fillMaxSize().background(Color(0xFF101014)).systemBarsPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ Nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null, tint = Color.White) }
            Text("${pager.currentPage + 1}/${d.pages.size}", color = Color.White)
        }
        HorizontalPager(pager, Modifier.weight(1f), key = { d.pages.getOrNull(it)?.id ?: it }) { i ->
            var scale by remember { mutableFloatStateOf(1f) }
            var off by remember { mutableStateOf(Offset.Zero) }
            FileImage(d.pages.getOrNull(i)?.let { Store.out(id, it) }, Modifier.fillMaxSize()
                .pointerInput(Unit) { detectTapGestures(onDoubleTap = { if (scale > 1f) { scale = 1f; off = Offset.Zero } else scale = 2.5f }) }
                .then(if (scale > 1f) Modifier.pointerInput(Unit) {
                    detectTransformGestures { _, pan, z, _ -> scale = (scale * z).coerceIn(1f, 5f); off = if (scale == 1f) Offset.Zero else off + pan * scale }
                } else Modifier)
                .graphicsLayer(scaleX = scale, scaleY = scale, translationX = off.x, translationY = off.y),
                2400, androidx.compose.ui.layout.ContentScale.Fit)
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.SpaceEvenly) {
            @Composable fun action(icon: ImageVector, label: String, f: () -> Unit) =
                Column(Modifier.clip(RoundedCornerShape(12.dp)).clickable(onClick = f).padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Icon(icon, label, tint = Color.White); Text(label, color = Color.White, fontSize = 10.sp)
                }
            action(Icons.Outlined.Crop, t("ক্রপ/ফিল্টার", "Crop/Filter")) {
                Session.start(ScanMode.SINGLE, id); Session.editing = page
                val f = File(c.cacheDir, "scan/${UUID.randomUUID()}.jpg")
                Store.orig(id, page).copyTo(f, true)
                Session.pages.add(Pending(f, page.quad.copyOf(), page.edit)); Nav.go(Screen.Crop(0))
            }
            action(Icons.Outlined.Draw, t("সই/মার্কআপ", "Sign/Markup")) { Nav.go(Screen.Annotate(id, page.id)) }
            action(Icons.Outlined.TextFields, "OCR") { Nav.go(Screen.OcrView(id, page.id)) }
            action(Icons.Outlined.Share, t("শেয়ার", "Share")) {
                Export.share(c, listOf(File(c.cacheDir, "share/page/${safeName(d.name)} ${pager.currentPage + 1}.jpg").also { Store.out(id, page).copyTo(it, true) }))
            }
            action(Icons.Outlined.Delete, t("মুছুন", "Delete")) { confirm = true }
        }
    }
    if (confirm) AlertDialog({ confirm = false }, title = { Text(t("এই পৃষ্ঠা মুছবেন?", "Delete this page?")) },
        text = { Text(t("এটা আর ফেরানো যাবে না।", "This cannot be undone.")) },
        confirmButton = { TextButton({ confirm = false; Store.deletePage(id, page) }) { Text(t("মুছুন", "Delete")) } },
        dismissButton = { TextButton({ confirm = false }) { Text(t("বাতিল", "Cancel")) } })
}

@Composable
fun OcrScreen(id: String, pageId: String?) {
    val c = LocalContext.current
    val clip = LocalClipboardManager.current
    val d = Store.get(id) ?: run { LaunchedEffect(Unit) { Nav.back() }; return }
    val pages = if (pageId == null) d.pages else d.pages.filter { it.id == pageId }
    var lang by remember { mutableStateOf("ben+eng") }
    var text by remember { mutableStateOf(pages.map { it.ocr }.filter { it.isNotBlank() }.joinToString("\n\n")) }
    fun run() {
        Busy.run(t("লেখা পড়া হচ্ছে… একটু সময় লাগবে", "Reading text… this takes a moment"), work = {
            val res = pages.associate { p -> p.id to Ocr.read(c, listOf(Store.out(id, p)), lang) }
            Store.update(id, false) { x -> x.copy(pages = x.pages.map { p -> res[p.id]?.let { p.copy(ocr = it) } ?: p }) }
            res.values.joinToString("\n\n")
        }) { text = it; if (it.isBlank()) Busy.error = t("কোনো লেখা পাওয়া যায়নি", "No text found") }
    }
    Scaffold(topBar = { TopBar(t("লেখা বের করুন", "Extract text")) }) { pad ->
        Column(Modifier.padding(pad).padding(16.dp).fillMaxSize()) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                listOf("ben+eng" to t("বাংলা+ইংরেজি", "Bangla+English"), "ben" to t("বাংলা", "Bangla"), "eng" to "English").forEach { (k, l) -> FilterChip(lang == k, { lang = k }, { Text(l, fontSize = 12.sp) }) }
            }
            Button({ run() }, Modifier.fillMaxWidth(), enabled = pages.isNotEmpty()) { Text(t("OCR চালান", "Run OCR")) }
            OutlinedTextField(text, { text = it }, Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp), placeholder = { Text(t("ফলাফল এখানে আসবে", "Result appears here")) })
            Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly) {
                TextButton({ clip.setText(AnnotatedString(text)); Toast.makeText(c, t("কপি হয়েছে", "Copied"), Toast.LENGTH_SHORT).show() }, enabled = text.isNotBlank()) { Text(t("কপি", "Copy")) }
                TextButton({ Busy.result = listOf(Export.text(c, d.name, text)) }, enabled = text.isNotBlank()) { Text("TXT") }
                TextButton({ Busy.result = listOf(Export.docx(c, d.name, text)) }, enabled = text.isNotBlank()) { Text("Word") }
            }
        }
    }
}

// ---------- signature + markup ----------

private sealed class Mark {
    data class Line(val pts: List<Offset>, val color: Int, val width: Float) : Mark()
    class Stamp(val bmp: Bitmap, x: Float, y: Float, w: Float) : Mark() {
        var x by mutableFloatStateOf(x); var y by mutableFloatStateOf(y); var w by mutableFloatStateOf(w)
    }
}

private fun drawMarks(cv: ACanvas, w: Int, h: Int, marks: List<Mark>) {
    val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    for (m in marks) when (m) {
        is Mark.Line -> {
            val lp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = m.color; style = Paint.Style.STROKE; strokeWidth = m.width * w; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND }
            val path = android.graphics.Path()
            m.pts.forEachIndexed { i, o -> if (i == 0) path.moveTo(o.x * w, o.y * h) else path.lineTo(o.x * w, o.y * h) }
            if (m.pts.size == 1) path.lineTo(m.pts[0].x * w + .5f, m.pts[0].y * h)
            cv.drawPath(path, lp)
        }
        is Mark.Stamp -> {
            val sw = m.w * w; val sh = sw * m.bmp.height / m.bmp.width
            cv.drawBitmap(m.bmp, null, RectF(m.x * w, m.y * h, m.x * w + sw, m.y * h + sh), p)
        }
    }
}

private fun textBitmap(s: String, color: Int): Bitmap {
    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color; textSize = 96f }
    val fm = p.fontMetrics
    val b = Bitmap.createBitmap(p.measureText(s).toInt() + 16, (fm.bottom - fm.top).toInt() + 8, Bitmap.Config.ARGB_8888)
    ACanvas(b).drawText(s, 8f, -fm.top + 4, p); return b
}

@Composable
fun AnnotateScreen(id: String, pageId: String) {
    val d = Store.get(id)
    val page = d?.pages?.find { it.id == pageId } ?: run { LaunchedEffect(Unit) { Nav.back() }; return }
    val base = remember(pageId) { Img.load(Store.out(id, page), 1600) }
    val marks = remember { mutableStateListOf<Mark>() }
    var tool by remember { mutableStateOf("pen") }
    var color by remember { mutableIntStateOf(0xFF111827.toInt()) }
    var width by remember { mutableFloatStateOf(.005f) }
    var live by remember { mutableStateOf(listOf<Offset>()) }
    var pad by remember { mutableStateOf(false) }
    var addText by remember { mutableStateOf(false) }
    var sigs by remember { mutableStateOf(Store.sigDir.listFiles().orEmpty().toList()) }
    fun lineFor(pts: List<Offset>) = when (tool) {
        "marker" -> Mark.Line(pts, (color and 0x00FFFFFF) or 0x55000000, width * 5)
        "erase" -> Mark.Line(pts, 0xFFFFFFFF.toInt(), width * 6)
        "redact" -> Mark.Line(pts, 0xFF000000.toInt(), width * 6)
        else -> Mark.Line(pts, color, width)
    }
    fun place(b: Bitmap) { marks.add(Mark.Stamp(b, .3f, .45f, .4f)); tool = "move" }
    BackHandler(pad) { pad = false }
    if (pad) { SignaturePad(onCancel = { pad = false }) { f -> sigs = sigs + f; pad = false; place(BitmapFactory.decodeFile(f.path)) }; return }
    Column(Modifier.fillMaxSize().background(Color(0xFF101014)).systemBarsPadding()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ Nav.back() }) { Icon(Icons.Filled.Close, null, tint = Color.White) }
            Spacer(Modifier.weight(1f))
            IconButton({ marks.removeLastOrNull() }, enabled = marks.isNotEmpty()) { Icon(Icons.AutoMirrored.Filled.Undo, t("আনডু", "Undo"), tint = Color.White) }
            Button({
                val list = marks.toList()
                Busy.run(work = { bake(id, page) { cv, w, h -> drawMarks(cv, w, h, list) } }) { Nav.back() }
            }, Modifier.padding(end = 10.dp), enabled = marks.isNotEmpty()) { Text(t("সেভ", "Save")) }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth(), Alignment.Center) {
            val k = min(constraints.maxWidth.toFloat() / base.width, constraints.maxHeight.toFloat() / base.height)
            val density = androidx.compose.ui.platform.LocalDensity.current
            val img = remember(base) { base.asImageBitmap() }
            Canvas(Modifier.size(with(density) { (base.width * k).toDp() }, with(density) { (base.height * k).toDp() })
                .pointerInput(tool, color, width) {
                    fun n(o: Offset) = Offset(o.x / size.width, o.y / size.height)
                    if (tool == "move") detectTransformGestures { _, pan, zoom, _ ->
                        (marks.lastOrNull { it is Mark.Stamp } as Mark.Stamp?)?.let {
                            it.x += pan.x / size.width; it.y += pan.y / size.height; it.w = (it.w * zoom).coerceIn(.05f, 1.5f)
                        }
                    } else detectDragGestures(
                        onDragStart = { live = listOf(n(it)) },
                        onDragEnd = { if (live.isNotEmpty()) marks.add(lineFor(live)); live = listOf() },
                        onDragCancel = { live = listOf() },
                    ) { ch, _ -> ch.consume(); live = live + n(ch.position) }
                }) {
                drawImage(img, dstSize = IntSize(size.width.toInt(), size.height.toInt()))
                val all = if (live.isEmpty()) marks.toList() else marks + lineFor(live)
                drawIntoCanvas { drawMarks(it.nativeCanvas, size.width.toInt(), size.height.toInt(), all) }
            }
        }
        if (tool == "move") Text(t("এক আঙুলে সরান, দুই আঙুলে ছোট-বড় করুন", "Drag to move, pinch to resize"), color = Color.White, fontSize = 12.sp, modifier = Modifier.align(Alignment.CenterHorizontally))
        if (tool == "sign" && sigs.isNotEmpty()) LazyRow(Modifier.padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            items(sigs) { f ->
                Box {
                    FileSig(f) { place(it) }
                    IconButton({ f.delete(); sigs = sigs - f }, Modifier.align(Alignment.TopEnd).size(24.dp)) { Icon(Icons.Filled.Cancel, t("মুছুন", "Delete"), tint = Color.Red) }
                }
            }
        }
        if (tool == "sign") TextButton({ pad = true }, Modifier.align(Alignment.CenterHorizontally)) { Text(t("+ নতুন সই আঁকুন", "+ Draw new signature"), color = Color(0xFFF59E0B)) }
        if (tool == "pen" || tool == "marker") Row(Modifier.fillMaxWidth(), Arrangement.Center) {
            listOf(0xFF111827, 0xFF1D4ED8, 0xFFDC2626, 0xFF16A34A, 0xFFF59E0B).forEach { v ->
                Box(Modifier.padding(6.dp).size(30.dp).clip(CircleShape).background(Color(v)).border(if (color == v.toInt()) 3.dp else 1.dp, Color.White, CircleShape).clickable { color = v.toInt() })
            }
        }
        if (tool != "move" && tool != "sign") Slider(width, { width = it }, Modifier.padding(horizontal = 24.dp), valueRange = .002f..02f)
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 8.dp), Arrangement.SpaceEvenly) {
            listOf("pen" to t("কলম", "Pen"), "marker" to t("হাইলাইট", "Highlight"), "erase" to t("মুছুন", "Erase"), "redact" to t("ঢাকুন", "Redact"), "sign" to t("সই", "Sign"), "text" to t("লেখা", "Text"), "move" to t("সরান", "Move")).forEach { (key, label) ->
                TextButton({ if (key == "text") addText = true else tool = key }) { Text(label, color = if (tool == key) Color(0xFFF59E0B) else Color.White) }
            }
        }
    }
    if (addText) TextDialog(t("লেখা যোগ করুন", "Add text"), onDismiss = { addText = false }) { place(textBitmap(it, color)) }
}

@Composable
private fun FileSig(f: File, onPick: (Bitmap) -> Unit) {
    val b = remember(f) { BitmapFactory.decodeFile(f.path) } ?: return
    Image(b.asImageBitmap(), null, Modifier.size(140.dp, 70.dp).clip(RoundedCornerShape(10.dp)).background(Color.White).clickable { onPick(b) }.padding(6.dp))
}

@Composable
private fun SignaturePad(onCancel: () -> Unit, onSave: (File) -> Unit) {
    val lines = remember { mutableStateListOf<List<Offset>>() }
    var live by remember { mutableStateOf(listOf<Offset>()) }
    var size by remember { mutableStateOf(IntSize(1, 1)) }
    var color by remember { mutableIntStateOf(0xFF111827.toInt()) }
    Column(Modifier.fillMaxSize().background(Color(0xFF101014)).systemBarsPadding().padding(16.dp)) {
        Text(t("সাদা ঘরে সই করুন", "Sign in the white box"), color = Color.White)
        Spacer(Modifier.height(12.dp))
        Canvas(Modifier.fillMaxWidth().aspectRatio(2f).clip(RoundedCornerShape(12.dp)).background(Color.White).pointerInput(Unit) {
            size = this.size
            fun n(o: Offset) = Offset(o.x / this.size.width, o.y / this.size.height)
            detectDragGestures(onDragStart = { live = listOf(n(it)) }, onDragEnd = { lines.add(live); live = listOf() }) { ch, _ -> ch.consume(); live = live + n(ch.position) }
        }) {
            drawIntoCanvas { cv -> drawMarks(cv.nativeCanvas, this.size.width.toInt(), this.size.height.toInt(), (lines + listOf(live)).filter { it.isNotEmpty() }.map { Mark.Line(it, color, .008f) }) }
        }
        Row(Modifier.padding(top = 12.dp)) {
            listOf(0xFF111827, 0xFF1D4ED8, 0xFFDC2626).forEach { v ->
                Box(Modifier.padding(6.dp).size(32.dp).clip(CircleShape).background(Color(v)).border(if (color == v.toInt()) 3.dp else 1.dp, Color.White, CircleShape).clickable { color = v.toInt() })
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.SpaceEvenly) {
            TextButton(onCancel) { Text(t("বাতিল", "Cancel")) }
            TextButton({ lines.clear() }) { Text(t("পরিষ্কার", "Clear")) }
            Button({
                val b = Bitmap.createBitmap(1000, 500, Bitmap.Config.ARGB_8888)
                drawMarks(ACanvas(b), 1000, 500, lines.map { Mark.Line(it, color, .008f) })
                val f = File(Store.sigDir, "${UUID.randomUUID()}.png")
                f.outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
                onSave(f)
            }, enabled = lines.isNotEmpty()) { Text(t("সেভ", "Save")) }
        }
    }
}
