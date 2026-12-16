package bd.docscanner.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.min

private val penColors = listOf(0xFF111111, 0xFF1565C0, 0xFFD32F2F, 0xFF2E7D32, 0xFFEF6C00).map { it.toInt() }
private val hlColors = listOf(0xFFFFEB3B, 0xFF76FF03, 0xFFFF80AB, 0xFF40C4FF, 0xFFFFAB40).map { it.toInt() }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MarkupScreen(docId: String, page: PageM, initialTool: String, onClose: () -> Unit, onDone: (List<Annot>) -> Unit) {
    BackHandler { onClose() }
    val density = LocalDensity.current
    val bmp by produceState<Bitmap?>(null, docId, page.id, page.ver) {
        value = withContext(Dispatchers.IO) { ImageEngine.loadBitmap(Repo.finalFile(docId, page), 1800) }
    }
    var tool by remember { mutableStateOf(if (initialTool == "sig") "sig" else "pen") }
    val items = remember { mutableStateListOf<Annot>() }
    val stroke = remember { mutableStateListOf<Float>() }
    var color by remember { mutableIntStateOf(penColors[1]) }
    var width by remember { mutableFloatStateOf(0.005f) }
    var textSize by remember { mutableFloatStateOf(0.04f) }
    var placing by remember { mutableStateOf<Annot?>(null) }
    var textAt by remember { mutableStateOf<Offset?>(null) }
    var sigTick by remember { mutableIntStateOf(0) }
    var padOpen by remember { mutableStateOf(false) }
    val sigCache = remember { HashMap<String, Bitmap?>() }

    fun sigBmp(name: String): Bitmap? = sigCache.getOrPut(name) { BitmapFactory.decodeFile(File(Repo.sigDir, name).path) }

    fun selectTool(t: String) {
        tool = t; placing = null
        when (t) {
            "pen" -> { color = penColors[1]; width = 0.005f }
            "hl" -> { color = hlColors[0]; width = 0.035f }
            "erase" -> { color = 0xFFFFFFFF.toInt(); width = 0.03f }
            "text" -> color = penColors[0]
            "stamp" -> color = penColors[2]
        }
    }

    Column(Modifier.fillMaxSize().background(Color(0xFF151719)).statusBarsPadding().navigationBarsPadding()) {
        TopAppBar(
            title = { Text(tr("Markup", "মার্কআপ"), color = Color.White) },
            navigationIcon = { IconButton(onClose) { Icon(Icons.Default.Close, null, tint = Color.White) } },
            actions = {
                IconButton({ if (placing != null) placing = null else if (items.isNotEmpty()) items.removeAt(items.size - 1) }) { Icon(Icons.Default.Undo, null, tint = Color.White) }
                TextButton({ onDone(items.toList()) }) { Icon(Icons.Default.Check, null, tint = Color(0xFFFFCA28)); Spacer(Modifier.width(4.dp)); Text(tr("Done", "সম্পন্ন"), color = Color(0xFFFFCA28)) }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF151719))
        )
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(8.dp)) {
            val b = bmp
            if (b == null) CircularProgressIndicator(Modifier.align(Alignment.Center))
            else {
                val wPx = with(density) { maxWidth.toPx() }; val hPx = with(density) { maxHeight.toPx() }
                val sc = min(wPx / b.width, hPx / b.height)
                val dw = b.width * sc; val dh = b.height * sc
                val ox = (wPx - dw) / 2; val oy = (hPx - dh) / 2
                val img = remember(b) { b.asImageBitmap() }
                fun nx(x: Float) = ((x - ox) / dw).coerceIn(0f, 1f)
                fun ny(y: Float) = ((y - oy) / dh).coerceIn(0f, 1f)

                Canvas(Modifier.fillMaxSize()
                    .pointerInput(tool, placing != null) {
                        if (placing != null) {
                            detectDragGestures { ch, drag ->
                                ch.consume()
                                placing = placing?.copy(x = (placing!!.x + drag.x / dw).coerceIn(0f, 1f), y = (placing!!.y + drag.y / dh).coerceIn(0f, 1f))
                            }
                        } else if (tool == "pen" || tool == "hl" || tool == "erase") {
                            detectDragGestures(
                                onDragStart = { o -> stroke.clear(); stroke.add(nx(o.x)); stroke.add(ny(o.y)) },
                                onDrag = { ch, _ -> ch.consume(); stroke.add(nx(ch.position.x)); stroke.add(ny(ch.position.y)) },
                                onDragEnd = {
                                    if (stroke.size >= 2) items.add(Annot(if (tool == "hl") "hl" else "ink", color, width, stroke.toList(), alpha = if (tool == "hl") 0.4f else 1f))
                                    stroke.clear()
                                },
                                onDragCancel = { stroke.clear() }
                            )
                        } else if (tool == "text") {
                            detectTapGestures { o -> textAt = Offset(nx(o.x), ny(o.y)) }
                        }
                    }
                ) {
                    drawImage(img, dstOffset = IntOffset(ox.toInt(), oy.toInt()), dstSize = IntSize(dw.toInt(), dh.toInt()))
                    items.forEach { drawAnnot(it, ox, oy, dw, dh, ::sigBmp) }
                    placing?.let { drawAnnot(it, ox, oy, dw, dh, ::sigBmp) }
                    if (stroke.size >= 2) drawAnnot(Annot(if (tool == "hl") "hl" else "ink", color, width, stroke.toList(), alpha = if (tool == "hl") 0.4f else 1f), ox, oy, dw, dh, ::sigBmp)
                }
            }
        }

        // --- options
        Column(Modifier.fillMaxWidth().background(Color(0xFF22262A)).padding(horizontal = 10.dp, vertical = 6.dp)) {
            if (placing != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("Drag to place • size", "টেনে বসান • সাইজ"), color = Color.White, fontSize = 12.sp)
                    Slider(placing!!.w, { v -> placing = placing?.copy(w = v) }, Modifier.weight(1f).padding(horizontal = 8.dp),
                        valueRange = if (placing!!.type == "sig") 0.1f..0.8f else 0.02f..0.15f)
                    IconButton({ placing?.let { items.add(it) }; placing = null }) { Icon(Icons.Default.CheckCircle, null, tint = Color(0xFF69F0AE), modifier = Modifier.size(34.dp)) }
                    IconButton({ placing = null }) { Icon(Icons.Default.Cancel, null, tint = Color(0xFFFF8A80), modifier = Modifier.size(34.dp)) }
                }
            } else when (tool) {
                "pen", "hl" -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        (if (tool == "pen") penColors else hlColors).forEach { c -> ColorDot(c, color == c) { color = c } }
                        Slider(width, { width = it }, Modifier.weight(1f), valueRange = if (tool == "pen") 0.002f..0.02f else 0.015f..0.07f)
                    }
                }
                "erase" -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(tr("Eraser size (paints white over marks)", "ইরেজার সাইজ (দাগের উপর সাদা রং)"), color = Color.White, fontSize = 12.sp)
                        Slider(width, { width = it }, Modifier.weight(1f).padding(start = 8.dp), valueRange = 0.01f..0.1f)
                    }
                }
                "text" -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        penColors.forEach { c -> ColorDot(c, color == c) { color = c } }
                        Text(tr("Tap on page to add text", "পৃষ্ঠায় ট্যাপ করে লেখা যোগ করুন"), color = Color.White, fontSize = 12.sp)
                    }
                }
                "stamp" -> {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        listOf(penColors[2], penColors[3], penColors[1]).forEach { c -> ColorDot(c, color == c) { color = c } }
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val d = SimpleDateFormat("dd/MM/yyyy", Locale.US).format(Date())
                        items(listOf("APPROVED", "PAID", "COPY", "DRAFT", "CONFIDENTIAL", d)) { t ->
                            AssistChip({ placing = Annot("stamp", color, 0.06f, text = t, x = 0.3f, y = 0.4f) }, { Text(t) })
                        }
                    }
                }
                "sig" -> {
                    sigTick.let { }
                    val files = remember(sigTick) { Repo.sigDir.listFiles { f -> f.extension == "png" }?.sortedByDescending { it.lastModified() } ?: emptyList() }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        item {
                            FilledTonalButton({ padOpen = true }) { Icon(Icons.Default.Add, null); Text(tr("New signature", "নতুন সই")) }
                        }
                        items(files) { f ->
                            Box(Modifier.size(90.dp, 50.dp).clip(RoundedCornerShape(8.dp)).background(Color.White)
                                .clickable { placing = Annot("sig", 0, 0.3f, file = f.name, x = 0.3f, y = 0.5f) }) {
                                AsyncImage(f, null, Modifier.fillMaxSize().padding(4.dp))
                                Icon(Icons.Default.Close, null, Modifier.align(Alignment.TopEnd).size(18.dp).background(Color(0x99000000), CircleShape)
                                    .clickable { f.delete(); sigCache.remove(f.name); sigTick++ }, tint = Color.White)
                            }
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                MToolBtn(Icons.Default.Edit, tr("Pen", "কলম"), tool == "pen") { selectTool("pen") }
                MToolBtn(Icons.Default.BorderColor, tr("Highlight", "হাইলাইট"), tool == "hl") { selectTool("hl") }
                MToolBtn(Icons.Default.CleaningServices, tr("Erase", "মুছুন"), tool == "erase") { selectTool("erase") }
                MToolBtn(Icons.Default.TextFields, tr("Text", "লেখা"), tool == "text") { selectTool("text") }
                MToolBtn(Icons.Default.Approval, tr("Stamp", "স্ট্যাম্প"), tool == "stamp") { selectTool("stamp") }
                MToolBtn(Icons.Default.Gesture, tr("Signature", "সই"), tool == "sig") { selectTool("sig") }
            }
        }
    }

    textAt?.let { at ->
        var t by remember { mutableStateOf("") }
        AlertDialog(onDismissRequest = { textAt = null }, title = { Text(tr("Add text", "লেখা যোগ করুন")) },
            text = { OutlinedTextField(t, { t = it }, modifier = Modifier.fillMaxWidth()) },
            confirmButton = { TextButton({ if (t.isNotBlank()) placing = Annot("text", color, textSize, text = t, x = at.x, y = at.y); textAt = null }) { Text(tr("Place", "বসান")) } },
            dismissButton = { TextButton({ textAt = null }) { Text(tr("Cancel", "বাতিল")) } })
    }
    if (padOpen) SignaturePad({ padOpen = false }) { sigTick++; padOpen = false }
}

@Composable
private fun ColorDot(c: Int, selected: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(30.dp).clip(CircleShape).background(Color(c)).border(if (selected) 3.dp else 1.dp, if (selected) Color.White else Color.Gray, CircleShape).clickable(onClick = onClick))
}

@Composable
private fun MToolBtn(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, sel: Boolean, onClick: () -> Unit) {
    Column(Modifier.clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(horizontal = 10.dp, vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = if (sel) Color(0xFFFFCA28) else Color.White)
        Text(label, fontSize = 11.sp, color = if (sel) Color(0xFFFFCA28) else Color.White)
    }
}

private fun DrawScope.drawAnnot(a: Annot, ox: Float, oy: Float, dw: Float, dh: Float, sig: (String) -> Bitmap?) {
    when (a.type) {
        "ink", "hl" -> {
            val col = Color(a.color).copy(alpha = a.alpha)
            if (a.pts.size == 2) drawCircle(col, a.w * dw / 2, Offset(ox + a.pts[0] * dw, oy + a.pts[1] * dh))
            else if (a.pts.size >= 4) {
                val path = Path().apply {
                    moveTo(ox + a.pts[0] * dw, oy + a.pts[1] * dh)
                    var i = 2
                    while (i + 1 < a.pts.size) { lineTo(ox + a.pts[i] * dw, oy + a.pts[i + 1] * dh); i += 2 }
                }
                drawPath(path, col, style = Stroke(a.w * dw, cap = if (a.type == "hl") StrokeCap.Square else StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
        "text", "stamp" -> drawIntoCanvas { c ->
            val p = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = a.color; textSize = a.w * dw }
            val x = ox + a.x * dw
            if (a.type == "text") {
                var y = oy + a.y * dh + p.textSize
                for (line in a.text.split("\n")) { c.nativeCanvas.drawText(line, x, y, p); y += p.textSize * 1.2f }
            } else {
                val y = oy + a.y * dh
                val tw = p.measureText(a.text); val pad = p.textSize * 0.4f
                c.nativeCanvas.save(); c.nativeCanvas.rotate(-8f, x, y)
                c.nativeCanvas.drawText(a.text, x, y + p.textSize, p)
                p.style = android.graphics.Paint.Style.STROKE; p.strokeWidth = p.textSize * 0.1f
                c.nativeCanvas.drawRoundRect(x - pad, y - pad / 2, x + tw + pad, y + p.textSize * 1.35f + pad / 2, pad, pad, p)
                c.nativeCanvas.restore()
            }
        }
        "sig" -> sig(a.file)?.let { s ->
            val w = a.w * dw; val h = w * s.height / s.width
            drawImage(s.asImageBitmap(), dstOffset = IntOffset((ox + a.x * dw).toInt(), (oy + a.y * dh).toInt()), dstSize = IntSize(w.toInt(), h.toInt()))
        }
    }
}

@Composable
fun SignaturePad(onDismiss: () -> Unit, onSaved: () -> Unit) {
    val strokes = remember { mutableStateListOf<List<Offset>>() }
    var cur by remember { mutableStateOf<List<Offset>>(emptyList()) }
    var size by remember { mutableStateOf(androidx.compose.ui.unit.IntSize.Zero) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxWidth().padding(16.dp), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.padding(16.dp)) {
                Text(tr("Draw your signature", "আপনার সই আঁকুন"), fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
                Box(Modifier.fillMaxWidth().height(200.dp).padding(vertical = 10.dp).clip(RoundedCornerShape(10.dp)).background(Color.White).border(1.dp, Color.LightGray, RoundedCornerShape(10.dp))) {
                    Canvas(Modifier.fillMaxSize().pointerInput(Unit) {
                        detectDragGestures(
                            onDragStart = { cur = listOf(it) },
                            onDrag = { ch, _ -> ch.consume(); cur = cur + ch.position },
                            onDragEnd = { strokes.add(cur); cur = emptyList() }
                        )
                    }.also { }) {
                        size = androidx.compose.ui.unit.IntSize(this.size.width.toInt(), this.size.height.toInt())
                        (strokes + listOf(cur)).forEach { s ->
                            if (s.size > 1) {
                                val p = Path().apply { moveTo(s[0].x, s[0].y); s.drop(1).forEach { lineTo(it.x, it.y) } }
                                drawPath(p, Color(0xFF0D1B5E), style = Stroke(6f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                            }
                        }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({ strokes.clear(); cur = emptyList() }) { Text(tr("Clear", "মুছুন")) }
                    Spacer(Modifier.weight(1f))
                    TextButton(onDismiss) { Text(tr("Cancel", "বাতিল")) }
                    Button({
                        val all = strokes.filter { it.size > 1 }
                        if (all.isNotEmpty() && size.width > 0) {
                            val pts = all.flatten()
                            val minX = pts.minOf { it.x } - 8f; val maxX = pts.maxOf { it.x } + 8f
                            val minY = pts.minOf { it.y } - 8f; val maxY = pts.maxOf { it.y } + 8f
                            val w = (maxX - minX).toInt().coerceAtLeast(20); val h = (maxY - minY).toInt().coerceAtLeast(20)
                            val bm = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                            val cv = android.graphics.Canvas(bm)
                            val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                                color = 0xFF0D1B5E.toInt(); style = android.graphics.Paint.Style.STROKE; strokeWidth = 6f
                                strokeCap = android.graphics.Paint.Cap.ROUND; strokeJoin = android.graphics.Paint.Join.ROUND
                            }
                            all.forEach { s ->
                                val p = android.graphics.Path(); p.moveTo(s[0].x - minX, s[0].y - minY)
                                s.drop(1).forEach { p.lineTo(it.x - minX, it.y - minY) }
                                cv.drawPath(p, paint)
                            }
                            File(Repo.sigDir, "sig_${Repo.newId()}.png").outputStream().use { bm.compress(Bitmap.CompressFormat.PNG, 100, it) }
                            onSaved()
                        }
                    }) { Text(tr("Save", "সেভ")) }
                }
            }
        }
    }
}
