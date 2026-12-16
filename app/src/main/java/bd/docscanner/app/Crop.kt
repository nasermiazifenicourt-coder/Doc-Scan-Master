package bd.docscanner.app

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CropScreen(vm: AppVM, docId: String, pageId: String, fromCamera: Boolean, src: Int = 0, queue: List<String> = emptyList()) {
    var showResult by remember { mutableStateOf(false) }
    val page = Repo.doc(docId)?.pages?.firstOrNull { it.id == pageId }
    if (page == null) { LaunchedEffect(Unit) { vm.pop() }; return }
    val bmp by produceState<Bitmap?>(null, docId, pageId) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ImageEngine.loadBitmap(Repo.origFile(docId, pageId), 1800) }
    }
    var pts by remember(bmp) { mutableStateOf(List(4) { Offset(page.quad[it * 2], page.quad[it * 2 + 1]) }) }
    if (showResult) {
        val d = Repo.doc(docId); val pg = d?.pages?.firstOrNull { it.id == pageId }
        Column(Modifier.fillMaxSize().background(Color(0xFF111111)).statusBarsPadding().navigationBarsPadding()) {
            Text(tr("Page ${(d?.pages?.indexOfFirst { it.id == pageId } ?: 0) + 1} of ${d?.pages?.size ?: 1} — final preview", "পৃষ্ঠা ${(d?.pages?.indexOfFirst { it.id == pageId } ?: 0) + 1} / ${d?.pages?.size ?: 1} — ফাইনাল প্রিভিউ"),
                color = Color.White, modifier = Modifier.padding(16.dp), fontWeight = androidx.compose.ui.text.font.FontWeight.Bold)
            Box(Modifier.weight(1f).fillMaxWidth().padding(12.dp), contentAlignment = Alignment.Center) {
                if (pg != null) coil.compose.AsyncImage(Repo.finalFile(docId, pg), null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
            }
            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedButton({ if (src >= 2) vm.replaceTop(Screen.Camera(ScanMode.SINGLE, docId)) else vm.pop() }, Modifier.weight(1f)) { Icon(Icons.Default.AddAPhoto, null); Spacer(Modifier.width(6.dp)); Text(tr("Add new page", "নতুন পেইজ যোগ")) }
                Button({
                    when (src) { 1 -> { vm.pop(); vm.pop() }; 0 -> { vm.pop(); vm.replaceTop(Screen.Doc(docId, false)) }; 2 -> vm.pop(); else -> vm.replaceTop(Screen.Doc(docId, false)) }
                }, Modifier.weight(1f)) { Icon(Icons.Default.Check, null); Spacer(Modifier.width(6.dp)); Text(tr("Done", "সম্পন্ন")) }
            }
        }
        return
    }
    var active by remember { mutableIntStateOf(-1) }
    var proposals by remember { mutableStateOf<List<List<Float>>>(emptyList()) }
    var propIdx by remember { mutableIntStateOf(-1) }
    val density = LocalDensity.current

    fun setAll(q: List<Float>) { pts = List(4) { Offset(q[it * 2], q[it * 2 + 1]) } }

    Column(Modifier.fillMaxSize().background(Color(0xFF111111)).statusBarsPadding().navigationBarsPadding()) {
        TopAppBar(
            title = { Text(tr("Adjust crop", "ক্রপ ঠিক করুন"), color = Color.White) },
            navigationIcon = { IconButton({ vm.pop() }) { Icon(Icons.Default.Close, null, tint = Color.White) } },
            actions = {
                TextButton({
                    val flat = pts.flatMap { listOf(it.x.coerceIn(0f, 1f), it.y.coerceIn(0f, 1f)) }
                    vm.work(tr("Applying...", "প্রয়োগ হচ্ছে..."), { Repo.updatePage(docId, pageId) { it.copy(quad = flat) } }, { if (fromCamera && queue.isNotEmpty()) vm.replaceTop(Screen.Crop(docId, queue[0], true, src, queue.drop(1))) else if (fromCamera) showResult = true else vm.pop() })
                }) { Icon(Icons.Default.Check, null, tint = Color(0xFFFFCA28)); Spacer(Modifier.width(4.dp)); Text(tr("Done", "সম্পন্ন"), color = Color(0xFFFFCA28)) }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0xFF111111))
        )
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth().padding(14.dp)) {
            val b = bmp
            if (b == null) CircularProgressIndicator(Modifier.align(Alignment.Center))
            else {
                val wPx = with(density) { maxWidth.toPx() }
                val hPx = with(density) { maxHeight.toPx() }
                val sc = min(wPx / b.width, hPx / b.height)
                val dw = b.width * sc; val dh = b.height * sc
                val ox = (wPx - dw) / 2; val oy = (hPx - dh) / 2
                val img = remember(b) { b.asImageBitmap() }
                val hitR = with(density) { 40.dp.toPx() }
                val handleR = with(density) { 11.dp.toPx() }
                val magR = with(density) { 58.dp.toPx() }

                fun toScreen(p: Offset) = Offset(ox + p.x * dw, oy + p.y * dh)
                fun handles(): List<Offset> {
                    val c = pts.map { toScreen(it) }
                    return c + List(4) { (c[it] + c[(it + 1) % 4]) / 2f }
                }

                Canvas(Modifier.fillMaxSize().pointerInput(b) {
                    detectDragGestures(
                        onDragStart = { start ->
                            val hs = handles()
                            var best = -1; var bd = Float.MAX_VALUE
                            hs.forEachIndexed { i, h -> val d = hypot(h.x - start.x, h.y - start.y); if (d < bd) { bd = d; best = i } }
                            active = if (bd < hitR) best else -1
                        },
                        onDrag = { change, drag ->
                            change.consume()
                            if (active >= 0) {
                                val d = Offset(drag.x / dw, drag.y / dh)
                                val n = pts.toMutableList()
                                fun mv(i: Int) { n[i] = Offset((n[i].x + d.x).coerceIn(0f, 1f), (n[i].y + d.y).coerceIn(0f, 1f)) }
                                if (active < 4) mv(active) else { mv(active - 4); mv((active - 3) % 4) }
                                pts = n
                            }
                        },
                        onDragEnd = { active = -1 },
                        onDragCancel = { active = -1 }
                    )
                }) {
                    drawImage(img, dstOffset = IntOffset(ox.toInt(), oy.toInt()), dstSize = IntSize(dw.toInt(), dh.toInt()))
                    val c = pts.map { toScreen(it) }
                    val poly = Path().apply { moveTo(c[0].x, c[0].y); lineTo(c[1].x, c[1].y); lineTo(c[2].x, c[2].y); lineTo(c[3].x, c[3].y); close() }
                    val outside = Path().apply {
                        fillType = PathFillType.EvenOdd
                        addRect(androidx.compose.ui.geometry.Rect(ox, oy, ox + dw, oy + dh))
                        addPath(poly)
                    }
                    drawPath(outside, Color(0x99000000))
                    drawPath(poly, Color(0xFF00E5FF), style = Stroke(4f))
                    val hs = handles()
                    hs.forEachIndexed { i, h ->
                        drawCircle(Color.White, if (i < 4) handleR else handleR * 0.72f, h)
                        drawCircle(Color(0xFF0E7C86), if (i < 4) handleR * 0.72f else handleR * 0.48f, h)
                    }
                    if (active >= 0) {
                        val h = hs[active]
                        val left = h.x > size.width / 2
                        val center = Offset(if (left) magR + 10f else size.width - magR - 10f, magR + 10f)
                        val srcSide = (min(b.width, b.height) * 0.12f).toInt().coerceAtLeast(40)
                        val sx = ((pts.getOrNull(active)?.x ?: ((pts[active - 4].x + pts[(active - 3) % 4].x) / 2)) * b.width - srcSide / 2f).toInt().coerceIn(0, max(0, b.width - srcSide))
                        val sy = ((pts.getOrNull(active)?.y ?: ((pts[active - 4].y + pts[(active - 3) % 4].y) / 2)) * b.height - srcSide / 2f).toInt().coerceIn(0, max(0, b.height - srcSide))
                        val circle = Path().apply { addOval(androidx.compose.ui.geometry.Rect(center, magR)) }
                        clipPath(circle) {
                            drawRect(Color.Black, Offset(center.x - magR, center.y - magR), Size(magR * 2, magR * 2))
                            drawImage(img, srcOffset = IntOffset(sx, sy), srcSize = IntSize(srcSide, srcSide),
                                dstOffset = IntOffset((center.x - magR).toInt(), (center.y - magR).toInt()), dstSize = IntSize((magR * 2).toInt(), (magR * 2).toInt()))
                        }
                        drawCircle(Color.White, magR, center, style = Stroke(5f))
                        drawLine(Color(0xFFFF5252), Offset(center.x - 14f, center.y), Offset(center.x + 14f, center.y), 3f)
                        drawLine(Color(0xFFFF5252), Offset(center.x, center.y - 14f), Offset(center.x, center.y + 14f), 3f)
                    }
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(10.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            CropBtn(Icons.Default.AutoFixHigh, tr("Auto", "অটো")) {
                bmp?.let { b ->
                    fun applyNext() {
                        val list = proposals
                        if (list.isEmpty()) { vm.toast(tr("Edges not found", "কিনারা পাওয়া যায়নি")); return }
                        propIdx = (propIdx + 1) % list.size
                        setAll(list[propIdx])
                        if (list.size > 1) vm.toast(tr("Border ${propIdx + 1}/${list.size} — tap Auto for another", "বর্ডার ${propIdx + 1}/${list.size} — আরেকটির জন্য অটো চাপুন"))
                    }
                    if (proposals.isEmpty()) vm.quiet({ Detector.detectAll(b, 900) }, { l -> proposals = l; propIdx = -1; applyNext() })
                    else applyNext()
                }
            }
            CropBtn(Icons.Default.CropFree, tr("Full image", "পুরো ছবি")) { setAll(FULL_QUAD) }
            CropBtn(Icons.Default.Restore, tr("Reset", "রিসেট")) { setAll(page.quad) }
        }
        Text(tr("Drag the corners or edge dots to fit the page", "পৃষ্ঠার সাথে মেলাতে কোণ বা কিনারার বিন্দু টানুন"),
            color = Color(0xAAFFFFFF), modifier = Modifier.align(Alignment.CenterHorizontally).padding(bottom = 10.dp))
    }
}

@Composable
private fun CropBtn(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    TextButton(onClick) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, null, tint = Color.White)
            Text(label, color = Color.White)
        }
    }
}
