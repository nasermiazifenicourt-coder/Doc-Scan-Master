package bd.docscanner.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocScreen(vm: AppVM, s: Screen.Doc) {
    val ctx = LocalContext.current
    val docs by Repo.docs.collectAsState()
    val folders by Repo.folders.collectAsState()
    val doc = docs.firstOrNull { it.id == s.docId }
    if (doc == null) { LaunchedEffect(Unit) { vm.pop() }; return }

    var sheet by remember { mutableStateOf(if (s.export.isNotEmpty()) "export" else if (s.ocr) "ocr" else "") }
    var markup by remember { mutableStateOf("") }          // "" off, else initial tool
    var zoomed by remember { mutableStateOf(false) }
    var preview by remember { mutableStateOf<Bitmap?>(null) }
    var menu by remember { mutableStateOf(false) }
    var addMenu by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var moveDlg by remember { mutableStateOf(false) }
    var delDlg by remember { mutableStateOf(false) }
    var delPageDlg by remember { mutableStateOf(false) }
    var wmDlg by remember { mutableStateOf(false) }
    var pagesDlg by remember { mutableStateOf(false) }

    val pager = rememberPagerState { doc.pages.size }
    val thumbScope = rememberCoroutineScope()
    val curIdx = pager.currentPage.coerceIn(0, max(0, doc.pages.size - 1))
    val cur = doc.pages.getOrNull(curIdx)

    val smartScan = rememberSmartScan(vm, doc.id)
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(40)) { uris: List<Uri> ->
        if (uris.isNotEmpty()) vm.importAndReview(uris, doc.id, 2)
    }

    if (markup.isNotEmpty() && cur != null) {
        MarkupScreen(doc.id, cur, markup, onClose = { markup = "" }) { add ->
            markup = ""
            if (add.isNotEmpty()) vm.work(tr("Saving...", "সেভ হচ্ছে..."), { Repo.updatePage(doc.id, cur.id) { it.copy(annots = it.annots + add) } })
        }
        return
    }

    Scaffold(
        containerColor = Color(0xFF1B1F22),
        floatingActionButton = {
            if (!zoomed) Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SmallFloatingActionButton({ gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                    Icon(Icons.Default.PhotoLibrary, tr("Add from gallery", "গ্যালারি থেকে যোগ"))
                }
                ExtendedFloatingActionButton(
                    onClick = smartScan, containerColor = MaterialTheme.colorScheme.tertiaryContainer,
                    icon = { Icon(Icons.Default.AutoAwesome, null) },
                    text = { Text(tr("Smart scan", "স্মার্ট স্ক্যান")) }
                )
                ExtendedFloatingActionButton(
                    onClick = { vm.push(Screen.Camera(ScanMode.SINGLE, doc.id)) },
                    icon = { Icon(Icons.Default.AddAPhoto, null) },
                    text = { Text(tr("Scan new page", "নতুন পৃষ্ঠা স্ক্যান")) }
                )
            }
        },
        topBar = {
            TopAppBar(
                title = {
                    Column(Modifier.clickable { rename = true }) {
                        Text(doc.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 17.sp)
                        Text(tr("${doc.pages.size} pages", "${doc.pages.size} পৃষ্ঠা"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                },
                navigationIcon = { IconButton({ vm.pop() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
                actions = {
                    IconButton({ Repo.setStar(doc.id, !doc.starred) }) {
                        Icon(if (doc.starred) Icons.Default.Star else Icons.Default.StarBorder, null, tint = if (doc.starred) Color(0xFFFFB300) else LocalContentColor.current)
                    }
                    IconButton({ sheet = "export" }) { Icon(Icons.Default.IosShare, null) }
                    Box {
                        IconButton({ menu = true }) { Icon(Icons.Default.MoreVert, null) }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text(tr("Rename", "নাম বদলান")) }, { menu = false; rename = true }, leadingIcon = { Icon(Icons.Default.Edit, null) })
                            DropdownMenuItem({ Text(tr("Reorder / select pages", "পৃষ্ঠা সাজান / নির্বাচন")) }, { menu = false; pagesDlg = true }, leadingIcon = { Icon(Icons.Default.ViewModule, null) })
                            DropdownMenuItem({ Text(tr("Run OCR on all pages", "সব পৃষ্ঠায় OCR")) }, { menu = false; sheet = "ocr" }, leadingIcon = { Icon(Icons.Default.TextFields, null) })
                            DropdownMenuItem({ Text(tr("Watermark", "ওয়াটারমার্ক")) }, { menu = false; wmDlg = true }, leadingIcon = { Icon(Icons.Default.WaterDrop, null) })
                            DropdownMenuItem({ Text(tr("Move to folder", "ফোল্ডারে সরান")) }, { menu = false; moveDlg = true }, leadingIcon = { Icon(Icons.Default.DriveFileMove, null) })
                            DropdownMenuItem({ Text(tr("Duplicate", "ডুপ্লিকেট")) }, { menu = false; vm.work(tr("Copying...", "কপি হচ্ছে..."), { Repo.duplicate(doc.id) }, { vm.toast(tr("Duplicated", "ডুপ্লিকেট হয়েছে")) }) }, leadingIcon = { Icon(Icons.Default.ContentCopy, null) })
                            DropdownMenuItem({ Text(if (doc.locked) tr("Remove lock", "লক সরান") else tr("Lock document", "ডকুমেন্ট লক করুন")) }, {
                                menu = false
                                if (!Prefs.hasPin) { vm.toast(tr("Set an app PIN in Settings first", "আগে সেটিংসে অ্যাপ পিন সেট করুন")); vm.push(Screen.Settings) }
                                else Repo.setLock(doc.id, !doc.locked)
                            }, leadingIcon = { Icon(if (doc.locked) Icons.Default.LockOpen else Icons.Default.Lock, null) })
                            DropdownMenuItem({ Text(tr("Delete document", "ডকুমেন্ট মুছুন")) }, { menu = false; delDlg = true }, leadingIcon = { Icon(Icons.Default.Delete, null) })
                        }
                    }
                }
            )
        },
        bottomBar = {
            Column(Modifier.background(MaterialTheme.colorScheme.surface).navigationBarsPadding()) {
                if (doc.pages.size > 1) {
                    LazyRow(Modifier.padding(vertical = 6.dp), contentPadding = PaddingValues(horizontal = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        itemsIndexed(doc.pages, key = { _, p -> p.id }) { i, p ->
                            Box(Modifier.size(38.dp, 50.dp).clip(RoundedCornerShape(5.dp))
                                .border(if (i == curIdx) 2.dp else 0.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(5.dp))
                                .clickable { thumbScope.launch { pager.animateScrollToPage(i) } }) {
                                AsyncImage(Repo.thumbFile(doc.id, p), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            }
                        }
                    }
                }
                LazyRow(Modifier.padding(bottom = 4.dp), contentPadding = PaddingValues(horizontal = 6.dp)) {
                    val tools = listOf(
                        ToolDef(Icons.Default.Crop, tr("Crop", "ক্রপ")) { cur?.let { vm.push(Screen.Crop(doc.id, it.id, false)) }; Unit },
                        ToolDef(Icons.Default.AutoAwesome, tr("Filter", "ফিল্টার")) { sheet = "filter" },
                        ToolDef(Icons.Default.RotateRight, tr("Rotate", "ঘোরান")) { cur?.let { p -> vm.work(tr("Rotating...", "ঘোরানো হচ্ছে..."), { Repo.updatePage(doc.id, p.id) { it.copy(rot = (it.rot + 90) % 360) } }) }; Unit },
                        ToolDef(Icons.Default.Tune, tr("Adjust", "অ্যাডজাস্ট")) { sheet = "adjust" },
                        ToolDef(Icons.Default.Draw, tr("Markup", "মার্কআপ")) { markup = "pen" },
                        ToolDef(Icons.Default.Gesture, tr("Sign", "সই")) { markup = "sig" },
                        ToolDef(Icons.Default.TextFields, tr("OCR", "OCR")) { sheet = "ocr" },
                        ToolDef(Icons.Default.WaterDrop, tr("Watermark", "ওয়াটারমার্ক")) { wmDlg = true },
                        ToolDef(Icons.Default.AddAPhoto, tr("Add", "যোগ")) { addMenu = true },
                        ToolDef(Icons.Default.ViewModule, tr("Pages", "পৃষ্ঠা")) { pagesDlg = true },
                        ToolDef(Icons.Default.DeleteOutline, tr("Delete", "মুছুন")) { delPageDlg = true }
                    )
                    items(tools.size) { i ->
                        val t = tools[i]
                        Box {
                            ToolBtn(t.icon, t.label, t.run)
                            if (i == 8) DropdownMenu(addMenu, { addMenu = false }) {
                                DropdownMenuItem({ Text(tr("Camera", "ক্যামেরা")) }, { addMenu = false; vm.push(Screen.Camera(ScanMode.SINGLE, doc.id)) }, leadingIcon = { Icon(Icons.Default.CameraAlt, null) })
                                DropdownMenuItem({ Text(tr("Gallery", "গ্যালারি")) }, { addMenu = false; gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, leadingIcon = { Icon(Icons.Default.Image, null) })
                            }
                        }
                    }
                }
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            if (doc.pages.isEmpty()) {
                Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(tr("This document has no pages", "এই ডকুমেন্টে কোনো পৃষ্ঠা নেই"), color = Color.White)
                    Button({ vm.push(Screen.Camera(ScanMode.SINGLE, doc.id)) }) { Text(tr("Scan a page", "পৃষ্ঠা স্ক্যান করুন")) }
                }
            } else {
                HorizontalPager(pager, Modifier.fillMaxSize(), pageSpacing = 10.dp, userScrollEnabled = !zoomed, key = { doc.pages[it].id }) { i ->
                    val p = doc.pages[i]
                    ZoomBox(onZoom = { zoomed = it }) {
                        val pv = preview
                        if (i == curIdx && pv != null) Image(pv.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                        else AsyncImage(Repo.finalFile(doc.id, p), null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                    }
                }
                Text("${curIdx + 1} / ${doc.pages.size}", color = Color.White, fontSize = 12.sp,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(10.dp).clip(RoundedCornerShape(12.dp)).background(Color(0x99000000)).padding(horizontal = 12.dp, vertical = 3.dp))
            }
        }
    }

    // ---------------------------------------------------------------- sheets
    if (sheet == "filter" && cur != null) FilterSheet(doc, cur, vm) { sheet = "" }
    if (sheet == "adjust" && cur != null) AdjustSheet(doc, cur, vm, { preview = it }) { sheet = ""; preview = null }
    if (sheet == "export") ExportSheet(doc, cur, s.export, vm) { sheet = "" }
    if (sheet == "ocr") OcrSheet(doc, cur, vm) { sheet = "" }

    if (rename) TextPromptDialog(tr("Rename", "নাম বদলান"), doc.name, { rename = false }) { Repo.rename(doc.id, it); rename = false }
    if (wmDlg) WatermarkDialog(doc, cur, vm) { wmDlg = false }
    if (pagesDlg) PagesDialog(doc, vm) { pagesDlg = false }
    if (moveDlg) AlertDialog(onDismissRequest = { moveDlg = false }, title = { Text(tr("Move to folder", "ফোল্ডারে সরান")) },
        text = {
            Column {
                TextButton({ Repo.moveToFolder(setOf(doc.id), ""); moveDlg = false }) { Text(tr("No folder", "কোনো ফোল্ডার নয়")) }
                folders.forEach { f -> TextButton({ Repo.moveToFolder(setOf(doc.id), f.id); moveDlg = false }) { Text(f.name) } }
            }
        }, confirmButton = {}, dismissButton = { TextButton({ moveDlg = false }) { Text(tr("Cancel", "বাতিল")) } })
    if (delDlg) AlertDialog(onDismissRequest = { delDlg = false }, title = { Text(tr("Move to trash?", "ট্র্যাশে পাঠাবেন?")) },
        confirmButton = { TextButton({ delDlg = false; Repo.trash(setOf(doc.id)); vm.pop() }) { Text(tr("Delete", "মুছুন")) } },
        dismissButton = { TextButton({ delDlg = false }) { Text(tr("Cancel", "বাতিল")) } })
    if (delPageDlg && cur != null) AlertDialog(onDismissRequest = { delPageDlg = false }, title = { Text(tr("Delete this page?", "এই পৃষ্ঠা মুছবেন?")) },
        confirmButton = { TextButton({ delPageDlg = false; Repo.deletePage(doc.id, cur.id) }) { Text(tr("Delete", "মুছুন")) } },
        dismissButton = { TextButton({ delPageDlg = false }) { Text(tr("Cancel", "বাতিল")) } })
}

private class ToolDef(val icon: ImageVector, val label: String, val run: () -> Unit)

@Composable
fun ToolBtn(icon: ImageVector, label: String, onClick: () -> Unit) {
    Column(Modifier.width(66.dp).clip(RoundedCornerShape(10.dp)).clickable(onClick = onClick).padding(vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
        Text(label, fontSize = 11.sp, maxLines = 1)
    }
}

// ------------------------------------------------------------- zoomable box

@Composable
fun ZoomBox(onZoom: (Boolean) -> Unit, content: @Composable BoxScope.() -> Unit) {
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    Box(
        Modifier.fillMaxSize().clipToBounds()
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { scale = if (scale > 1.05f) 1f else 2.5f; offset = Offset.Zero; onZoom(scale > 1f) }) }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val ev = awaitPointerEvent()
                        val pressed = ev.changes.count { it.pressed }
                        if (pressed >= 2 || scale > 1f) {
                            val z = ev.calculateZoom(); val pan = ev.calculatePan()
                            if (z != 1f || pan != Offset.Zero) {
                                scale = (scale * z).coerceIn(1f, 6f)
                                val mx = size.width * (scale - 1f) / 2f; val my = size.height * (scale - 1f) / 2f
                                offset = if (scale <= 1.001f) Offset.Zero else Offset((offset.x + pan.x).coerceIn(-mx, mx), (offset.y + pan.y).coerceIn(-my, my))
                                onZoom(scale > 1.001f)
                                ev.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        }
                    } while (ev.changes.any { it.pressed })
                }
            }
            .graphicsLayer { scaleX = scale; scaleY = scale; translationX = offset.x; translationY = offset.y },
        content = content
    )
}

// --------------------------------------------------------------- filter sheet

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FilterSheet(doc: DocM, page: PageM, vm: AppVM, onDismiss: () -> Unit) {
    var all by remember { mutableStateOf(false) }
    ModalBottomSheet(onDismiss) {
        Column(Modifier.padding(bottom = 24.dp)) {
            Text(tr("Filters", "ফিল্টার"), Modifier.padding(horizontal = 16.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            LazyRow(contentPadding = PaddingValues(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                items(Filt.values().size) { i ->
                    val f = Filt.values()[i]
                    val bmp by produceState<Bitmap?>(null, page.id, page.ver, page.quad, page.rot, f) {
                        value = withContext(Dispatchers.Default) {
                            ImageEngine.render(Repo.origFile(doc.id, page.id), page.copy(filter = f, bright = 0, contrast = 1f, sharp = 0f, denoise = false), 240, Repo.sigDir, false)
                        }
                    }
                    Column(Modifier.width(84.dp).clickable {
                        vm.work(tr("Applying...", "প্রয়োগ হচ্ছে..."), {
                            if (all) Repo.updateAllPages(doc.id) { it.copy(filter = f) } else Repo.updatePage(doc.id, page.id) { it.copy(filter = f) }
                        })
                    }, horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(Modifier.size(84.dp, 110.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFFE0E0E0))
                            .border(if (page.filter == f) 3.dp else 0.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp))) {
                            bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter) }
                        }
                        Text(tr(f.en, f.bn), fontSize = 11.sp, maxLines = 1, modifier = Modifier.padding(top = 4.dp),
                            color = if (page.filter == f) MaterialTheme.colorScheme.primary else LocalContentColor.current)
                    }
                }
            }
            SwitchRow(tr("Apply to all pages", "সব পৃষ্ঠায় প্রয়োগ করুন"), all) { all = it }
        }
    }
}

// -------------------------------------------------------------- adjust sheet

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AdjustSheet(doc: DocM, page: PageM, vm: AppVM, setPreview: (Bitmap?) -> Unit, onDismiss: () -> Unit) {
    var b by remember { mutableFloatStateOf(page.bright.toFloat()) }
    var c by remember { mutableFloatStateOf(page.contrast) }
    var sh by remember { mutableFloatStateOf(page.sharp) }
    var dn by remember { mutableStateOf(page.denoise) }
    var all by remember { mutableStateOf(false) }
    LaunchedEffect(b, c, sh, dn) {
        delay(140)
        val bmp = withContext(Dispatchers.Default) {
            ImageEngine.render(Repo.origFile(doc.id, page.id), page.copy(bright = b.toInt(), contrast = c, sharp = sh, denoise = dn), 1000, Repo.sigDir)
        }
        setPreview(bmp)
    }
    ModalBottomSheet(onDismiss, scrimColor = Color.Transparent) {
        Column(Modifier.padding(horizontal = 18.dp).padding(bottom = 24.dp)) {
            Text(tr("Adjust", "অ্যাডজাস্ট"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            Text(tr("Brightness", "উজ্জ্বলতা") + "  ${b.toInt()}", fontSize = 13.sp)
            Slider(b, { b = it }, valueRange = -100f..100f)
            Text(tr("Contrast", "কনট্রাস্ট") + "  ${"%.2f".format(c)}", fontSize = 13.sp)
            Slider(c, { c = it }, valueRange = 0.5f..2f)
            Text(tr("Sharpness", "স্পষ্টতা") + "  ${"%.1f".format(sh)}", fontSize = 13.sp)
            Slider(sh, { sh = it }, valueRange = 0f..2f)
            SwitchRow(tr("Remove noise", "নয়েজ কমান"), dn) { dn = it }
            SwitchRow(tr("Apply to all pages", "সব পৃষ্ঠায় প্রয়োগ করুন"), all) { all = it }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.padding(top = 8.dp)) {
                OutlinedButton({ b = 0f; c = 1f; sh = 0f; dn = false }) { Text(tr("Reset", "রিসেট")) }
                Button({
                    val bi = b.toInt(); val cc = c; val ss = sh; val dd = dn; val aa = all
                    vm.work(tr("Applying...", "প্রয়োগ হচ্ছে..."), {
                        val f = { p: PageM -> p.copy(bright = bi, contrast = cc, sharp = ss, denoise = dd) }
                        if (aa) Repo.updateAllPages(doc.id, f) else Repo.updatePage(doc.id, page.id, true, f)
                    }, { onDismiss() })
                }) { Text(tr("Apply", "প্রয়োগ")) }
            }
        }
    }
}

// ------------------------------------------------------------------- export

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun ExportSheet(doc: DocM, cur: PageM?, preset: String, vm: AppVM, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var fmt by remember { mutableStateOf("pdf") }
    var current by remember { mutableStateOf(false) }
    var size by remember { mutableStateOf(Prefs.defSize) }
    var quality by remember { mutableStateOf(if (preset == "compress") Quality.LOW else Prefs.defQuality) }
    var margin by remember { mutableIntStateOf(0) }
    var pw by remember { mutableStateOf("") }
    var searchable by remember { mutableStateOf(false) }
    var numbers by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<File?>(null) }

    val savePdf = rememberSaveLauncher("application/pdf", { pending }, vm, onDismiss)
    val saveTxt = rememberSaveLauncher("text/plain", { pending }, vm, onDismiss)
    val saveDocx = rememberSaveLauncher("application/vnd.openxmlformats-officedocument.wordprocessingml.document", { pending }, vm, onDismiss)

    fun run(action: String) {
        val ids: List<String>? = if (current) cur?.let { listOf(it.id) } else null
        val opts = ExportOpts(size, quality, margin, pw, searchable, numbers)
        vm.work(tr("Preparing...", "প্রস্তুত হচ্ছে..."), {
            when (fmt) {
                "pdf" -> {
                    val f = File(Exporter.shareDir(ctx), Exporter.safeName(doc.name) + ".pdf")
                    Exporter.exportPdf(ctx, doc, ids, opts, Prefs.ocrLang, f) { i, n -> vm.progress = "$i / $n" }
                    listOf(f)
                }
                "jpg" -> Exporter.exportImages(ctx, doc, ids, quality)
                else -> {
                    val targets = doc.pages.filter { ids == null || it.id in ids }
                    targets.forEachIndexed { i, p ->
                        if (Repo.getOcr(doc.id, p.id).isBlank()) {
                            vm.progress = "OCR ${i + 1} / ${targets.size}"
                            ocrPage(doc.id, p)
                        }
                    }
                    val text = Exporter.collectText(Repo.doc(doc.id)!!, ids)
                    listOf(if (fmt == "txt") Exporter.writeText(ctx, doc.name, text) else Exporter.writeDocx(ctx, doc.name, text))
                }
            }
        }, { files ->
            when (action) {
                "share" -> Exporter.share(ctx, files, when (fmt) { "pdf" -> "application/pdf"; "jpg" -> "image/jpeg"; "txt" -> "text/plain"; else -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document" })
                "print" -> if (fmt == "pdf") Exporter.printPdf(ctx, files[0], doc.name)
                else -> when (fmt) {
                    "jpg" -> { val n = Exporter.saveToGallery(ctx, files); vm.toast(tr("$n image(s) saved to Gallery", "$n টি ছবি গ্যালারিতে সেভ হয়েছে")); onDismiss() }
                    "pdf" -> { pending = files[0]; savePdf.launch(files[0].name) }
                    "txt" -> { pending = files[0]; saveTxt.launch(files[0].name) }
                    else -> { pending = files[0]; saveDocx.launch(files[0].name) }
                }
            }
        })
    }

    ModalBottomSheet(onDismiss) {
        Column(Modifier.padding(horizontal = 18.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("Export / Share", "এক্সপোর্ট / শেয়ার"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            ChipRow(listOf("pdf" to "PDF", "jpg" to "JPG", "txt" to "TXT", "docx" to "Word"), fmt) { fmt = it }
            ChipRow(listOf("all" to tr("All pages", "সব পৃষ্ঠা"), "cur" to tr("This page", "এই পৃষ্ঠা")), if (current) "cur" else "all") { current = it == "cur" }
            if (fmt == "pdf") {
                Text(tr("Page size", "পেজ সাইজ"), fontSize = 12.sp)
                ChipRow(PageSize.values().map { it.name to tr(it.en, it.bn) }, size.name) { size = PageSize.valueOf(it) }
                Text(tr("Margin", "মার্জিন"), fontSize = 12.sp)
                ChipRow(listOf("0" to tr("None", "নেই"), "1" to tr("Small", "ছোট"), "2" to tr("Big", "বড়")), margin.toString()) { margin = it.toInt() }
            }
            if (fmt == "pdf" || fmt == "jpg") {
                Text(tr("Quality / file size", "কোয়ালিটি / ফাইল সাইজ"), fontSize = 12.sp)
                ChipRow(Quality.values().map { it.name to tr(it.en, it.bn) }, quality.name) { quality = Quality.valueOf(it) }
            }
            if (fmt == "pdf") {
                SwitchRow(tr("Page numbers", "পৃষ্ঠা নম্বর"), numbers) { numbers = it }
                SwitchRow(tr("Searchable text layer (OCR, slower)", "সার্চযোগ্য টেক্সট লেয়ার (OCR, ধীর)"), searchable) { searchable = it }
                OutlinedTextField(pw, { pw = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                    label = { Text(tr("Password (optional)", "পাসওয়ার্ড (ঐচ্ছিক)")) },
                    visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
            }
            if (fmt == "txt" || fmt == "docx") Text(tr("Text is read with OCR (language: ${Prefs.ocrLang}).", "লেখা OCR দিয়ে পড়া হবে (ভাষা: ${Prefs.ocrLang})।"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth().padding(top = 6.dp)) {
                Button({ run("share") }, Modifier.weight(1f)) { Icon(Icons.Default.Share, null); Spacer(Modifier.width(6.dp)); Text(tr("Share", "শেয়ার")) }
                OutlinedButton({ run("save") }, Modifier.weight(1f)) { Icon(Icons.Default.Download, null); Spacer(Modifier.width(6.dp)); Text(tr("Save", "সেভ")) }
                if (fmt == "pdf") OutlinedButton({ run("print") }) { Icon(Icons.Default.Print, null) }
            }
        }
    }
}

@Composable
private fun rememberSaveLauncher(mime: String, pending: () -> File?, vm: AppVM, onDone: () -> Unit) =
    run {
        val ctx = LocalContext.current
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(mime)) { uri: Uri? ->
            val f = pending()
            if (uri != null && f != null) {
                runCatching { ctx.contentResolver.openOutputStream(uri)?.use { o -> f.inputStream().use { it.copyTo(o) } } }
                    .onSuccess { vm.toast(tr("Saved", "সেভ হয়েছে")); onDone() }
                    .onFailure { vm.toast(tr("Could not save", "সেভ করা যায়নি")) }
            }
        }
    }

/** Runs OCR for a page using its finished image. Blocking. */
fun ocrPage(docId: String, p: PageM): String {
    val bmp = ImageEngine.loadBitmap(Repo.finalFile(docId, p), 2400) ?: return ""
    val r = Ocr.recognize(bmp, Prefs.ocrLang)
    Repo.setOcr(docId, p.id, r.text)
    bmp.recycle()
    return r.text
}

// ---------------------------------------------------------------------- OCR

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun OcrSheet(doc: DocM, cur: PageM?, vm: AppVM, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    var text by remember(cur?.id, tick) { mutableStateOf(cur?.let { Repo.getOcr(doc.id, it.id) } ?: "") }

    fun runCurrent() {
        val p = cur ?: return
        vm.work(tr("Reading text...", "লেখা পড়া হচ্ছে..."), { ocrPage(doc.id, p) }, { tick++ })
    }
    fun runAll() {
        vm.work(tr("Reading text...", "লেখা পড়া হচ্ছে..."), {
            doc.pages.forEachIndexed { i, p -> vm.progress = "${i + 1} / ${doc.pages.size}"; ocrPage(doc.id, p) }
        }, { tick++ })
    }
    LaunchedEffect(cur?.id) { if (cur != null && text.isBlank()) runCurrent() }

    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp).fillMaxHeight(0.85f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(tr("Text from image (OCR)", "ছবি থেকে লেখা (OCR)"), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            ChipRow(listOf("ben+eng" to tr("Bangla + English", "বাংলা + ইংরেজি"), "ben" to "বাংলা", "eng" to "English"), Prefs.ocrLang) { Prefs.ocrLang = it; Prefs.save() }
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth().weight(1f),
                placeholder = { Text(tr("No text yet. Tap Read text.", "এখনো লেখা নেই। 'লেখা পড়ুন' চাপুন।")) })
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ runCurrent() }) { Text(tr("Read text", "লেখা পড়ুন")) }
                OutlinedButton({ runAll() }) { Text(tr("All pages", "সব পৃষ্ঠা")) }
                OutlinedButton({
                    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("ocr", text))
                    vm.toast(tr("Copied", "কপি হয়েছে"))
                }) { Text(tr("Copy", "কপি")) }
                OutlinedButton({ Exporter.shareText(ctx, text) }) { Text(tr("Share", "শেয়ার")) }
                OutlinedButton({ cur?.let { Repo.setOcr(doc.id, it.id, text); vm.toast(tr("Saved", "সেভ হয়েছে")) } }) { Text(tr("Save edits", "সংশোধন সেভ")) }
            }
        }
    }
}

// ---------------------------------------------------------------- watermark

@Composable
fun WatermarkDialog(doc: DocM, cur: PageM?, vm: AppVM, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(doc.pages.firstOrNull()?.annots?.firstOrNull { it.type == "wm" }?.text ?: "") }
    var size by remember { mutableFloatStateOf(0.09f) }
    var alpha by remember { mutableFloatStateOf(0.3f) }
    var color by remember { mutableIntStateOf(0xFF808080.toInt()) }
    var all by remember { mutableStateOf(true) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(tr("Watermark", "ওয়াটারমার্ক")) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                OutlinedTextField(text, { text = it }, singleLine = true, label = { Text(tr("Text", "লেখা")) })
                Text(tr("Size", "সাইজ"), fontSize = 12.sp); Slider(size, { size = it }, valueRange = 0.03f..0.2f)
                Text(tr("Opacity", "স্বচ্ছতা"), fontSize = 12.sp); Slider(alpha, { alpha = it }, valueRange = 0.1f..0.9f)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    listOf(0xFF808080, 0xFFD32F2F, 0xFF1565C0, 0xFF2E7D32, 0xFF000000).forEach { c ->
                        Box(Modifier.size(30.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Color(c))
                            .border(if (color == c.toInt()) 3.dp else 0.dp, MaterialTheme.colorScheme.primary, androidx.compose.foundation.shape.CircleShape)
                            .clickable { color = c.toInt() })
                    }
                }
                SwitchRow(tr("All pages", "সব পৃষ্ঠা"), all) { all = it }
            }
        },
        confirmButton = {
            TextButton({
                val t = text; val sz = size; val al = alpha; val col = color; val aa = all
                vm.work(tr("Applying...", "প্রয়োগ হচ্ছে..."), {
                    val f = { p: PageM ->
                        val clean = p.annots.filter { it.type != "wm" }
                        p.copy(annots = if (t.isBlank()) clean else clean + Annot("wm", col, sz, text = t, alpha = al))
                    }
                    if (aa) Repo.updateAllPages(doc.id, f) else cur?.let { Repo.updatePage(doc.id, it.id, true, f) }
                }, { onDismiss() })
            }) { Text(if (text.isBlank()) tr("Remove", "সরান") else tr("Apply", "প্রয়োগ")) }
        },
        dismissButton = { TextButton(onDismiss) { Text(tr("Cancel", "বাতিল")) } })
}

// -------------------------------------------------------------- pages dialog

@Composable
fun PagesDialog(doc: DocM, vm: AppVM, onDismiss: () -> Unit) {
    var sel by remember { mutableStateOf(setOf<String>()) }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.statusBarsPadding().navigationBarsPadding()) {
                Row(Modifier.fillMaxWidth().padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onDismiss) { Icon(Icons.Default.Close, null) }
                    Text(if (sel.isEmpty()) tr("Pages", "পৃষ্ঠা") else tr("${sel.size} selected", "${sel.size} টি নির্বাচিত"), Modifier.weight(1f), fontWeight = FontWeight.Bold)
                    IconButton({ sel = if (sel.size == doc.pages.size) emptySet() else doc.pages.map { it.id }.toSet() }) { Icon(Icons.Default.SelectAll, null) }
                }
                LazyVerticalGrid(GridCells.Fixed(3), Modifier.weight(1f), contentPadding = PaddingValues(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    itemsIndexed(doc.pages, key = { _, p -> p.id }) { i, p ->
                        Box(Modifier.aspectRatio(0.75f).clip(RoundedCornerShape(8.dp)).background(Color(0xFFE0E0E0))
                            .border(if (p.id in sel) 3.dp else 0.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp))
                            .clickable { sel = if (p.id in sel) sel - p.id else sel + p.id }) {
                            AsyncImage(Repo.thumbFile(doc.id, p), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
                            Text("${i + 1}", color = Color.White, fontSize = 12.sp, modifier = Modifier.align(Alignment.BottomStart).padding(4.dp)
                                .background(Color(0xAA000000), RoundedCornerShape(8.dp)).padding(horizontal = 7.dp))
                            if (p.id in sel) Icon(Icons.Default.CheckCircle, null, Modifier.align(Alignment.TopEnd).padding(4.dp), tint = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
                Row(Modifier.fillMaxWidth().padding(8.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    fun move(d: Int) {
                        val ids = doc.pages.map { it.id }.toMutableList()
                        val picked = ids.filter { it in sel }
                        if (picked.isEmpty()) return
                        if (d < 0) for (id in picked) { val i = ids.indexOf(id); if (i > 0 && ids[i - 1] !in sel) { ids.removeAt(i); ids.add(i - 1, id) } }
                        else for (id in picked.reversed()) { val i = ids.indexOf(id); if (i < ids.size - 1 && ids[i + 1] !in sel) { ids.removeAt(i); ids.add(i + 1, id) } }
                        Repo.setPageOrder(doc.id, ids)
                    }
                    ToolBtn(Icons.Default.ArrowBack, tr("Earlier", "আগে")) { move(-1) }
                    ToolBtn(Icons.Default.ArrowForward, tr("Later", "পরে")) { move(1) }
                    ToolBtn(Icons.Default.CallSplit, tr("Extract", "আলাদা করুন")) {
                        if (sel.isNotEmpty()) {
                            val ids = sel
                            vm.work(tr("Extracting...", "আলাদা হচ্ছে..."), { Repo.extractPages(doc.id, ids, Repo.defaultName("Split")) }, { d -> onDismiss(); vm.push(Screen.Doc(d.id)) })
                        }
                    }
                    ToolBtn(Icons.Default.Delete, tr("Delete", "মুছুন")) {
                        if (sel.isNotEmpty() && sel.size < doc.pages.size) { sel.forEach { Repo.deletePage(doc.id, it) }; sel = emptySet() }
                        else if (sel.size == doc.pages.size) vm.toast(tr("Cannot delete every page here", "সব পৃষ্ঠা এখান থেকে মোছা যাবে না"))
                    }
                }
            }
        }
    }
}
