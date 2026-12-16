package bd.docscanner.app

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AColor
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import coil.compose.AsyncImage
import com.google.mlkit.vision.barcode.BarcodeScanning
import com.google.mlkit.vision.common.InputImage
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.abs
import kotlin.math.min

@OptIn(ExperimentalGetImage::class, ExperimentalMaterial3Api::class)
@Composable
fun CameraScreen(vm: AppVM, startMode: ScanMode, targetDocId: String?) {
    val ctx = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var hasPerm by remember { mutableStateOf(ContextCompat.checkSelfPermission(ctx, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { hasPerm = it }
    LaunchedEffect(Unit) { if (!hasPerm) permLauncher.launch(Manifest.permission.CAMERA) }

    var mode by remember { mutableStateOf(startMode) }
    var docId by remember { mutableStateOf(targetDocId) }
    var busy by remember { mutableStateOf(false) }
    var flash by remember { mutableIntStateOf(0) }
    var grid by remember { mutableStateOf(Prefs.grid) }
    var auto by remember { mutableStateOf(Prefs.autoCapture) }
    var idStep by remember { mutableIntStateOf(0) }
    var idFront by remember { mutableStateOf<Bitmap?>(null) }
    var qr by remember { mutableStateOf<String?>(null) }
    val quadState = remember { mutableStateOf<List<Float>?>(null) }
    val trigger = remember { mutableIntStateOf(0) }
    val modeRef = rememberUpdatedState(mode)
    val autoRef = rememberUpdatedState(auto)
    val busyRef = rememberUpdatedState(busy)
    val docs by Repo.docs.collectAsState()
    val sessionDoc = docs.firstOrNull { it.id == docId }

    if (!hasPerm) {
        Column(Modifier.fillMaxSize().background(Color.Black).padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Text(tr("Camera permission is needed to scan documents.", "ডকুমেন্ট স্ক্যান করতে ক্যামেরার অনুমতি দরকার।"), color = Color.White)
            Spacer(Modifier.height(12.dp))
            Button({ permLauncher.launch(Manifest.permission.CAMERA) }) { Text(tr("Allow camera", "ক্যামেরা অনুমতি দিন")) }
            TextButton({ vm.pop() }) { Text(tr("Back", "ফিরে যান"), color = Color.White) }
        }
        return
    }

    val controller = remember {
        LifecycleCameraController(ctx).apply {
            setEnabledUseCases(CameraController.IMAGE_CAPTURE or CameraController.IMAGE_ANALYSIS)
            imageCaptureMode = ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
            setImageAnalysisBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
            imageAnalysisTargetSize = CameraController.OutputSize(android.util.Size(640, 480))
        }
    }
    val analysisExec = remember { Executors.newSingleThreadExecutor() }
    val scanner = remember { BarcodeScanning.getClient() }
    val steady = remember { intArrayOf(0) }
    val lastQ = remember { arrayOfNulls<List<Float>>(1) }
    val capQ = remember { arrayOfNulls<List<Float>>(1) }
    val cooldown = remember { longArrayOf(0L) }

    DisposableEffect(owner) {
        controller.bindToLifecycle(owner)
        controller.setImageAnalysisAnalyzer(analysisExec) { proxy ->
            val m = modeRef.value
            if (m == ScanMode.QR) {
                val img = proxy.image
                if (img == null) { proxy.close(); return@setImageAnalysisAnalyzer }
                val input = InputImage.fromMediaImage(img, proxy.imageInfo.rotationDegrees)
                scanner.process(input)
                    .addOnSuccessListener { list -> list.firstOrNull()?.rawValue?.let { if (qr == null) qr = it } }
                    .addOnCompleteListener { proxy.close() }
                return@setImageAnalysisAnalyzer
            }
            // no live detection: borders are detected on the captured photo
            proxy.close()
        }
        onDispose { controller.clearImageAnalysisAnalyzer(); controller.unbind() }
    }

    LaunchedEffect(flash) {
        when (flash) {
            0 -> { controller.imageCaptureFlashMode = ImageCapture.FLASH_MODE_OFF; controller.enableTorch(false) }
            1 -> { controller.imageCaptureFlashMode = ImageCapture.FLASH_MODE_AUTO; controller.enableTorch(false) }
            2 -> { controller.imageCaptureFlashMode = ImageCapture.FLASH_MODE_ON; controller.enableTorch(false) }
            else -> { controller.imageCaptureFlashMode = ImageCapture.FLASH_MODE_OFF; controller.enableTorch(true) }
        }
    }

    fun finish(ocr: Boolean = false) {
        val id = docId
        if (id == null) { vm.pop(); return }
        if (targetDocId != null) vm.pop() else vm.replaceTop(Screen.Doc(id, ocr))
    }

    fun ensureDoc(): String {
        var id = docId
        if (id == null) { id = Repo.createDoc().id; docId = id }
        return id
    }

    fun processCapture(f: File) {
        val m = mode
        vm.quiet({
            val bmp = ImageEngine.loadBitmap(f, 3200)
            f.delete()
            if (bmp == null) return@quiet null
            val q = if (Prefs.autoCrop) ImageEngine.detectQuad(bmp, 900) ?: FULL_QUAD else FULL_QUAD
            when (m) {
                ScanMode.ID_CARD -> {
                    val card = ImageEngine.warp(bmp, q, 1800)
                    val front = idFront
                    if (front == null) { idFront = card; idStep = 1; Triple("", "", 0) }
                    else {
                        val comp = composeId(front, card)
                        val did = ensureDoc()
                        Repo.addPage(did, comp, FULL_QUAD, Filt.ORIGINAL)
                        idFront = null; idStep = 0
                        Triple(did, "", 2)
                    }
                }
                ScanMode.BOOK -> {
                    val spread = ImageEngine.warp(bmp, q, 3000)
                    val w = spread.width / 2
                    val left = Bitmap.createBitmap(spread, 0, 0, w, spread.height)
                    val right = Bitmap.createBitmap(spread, w, 0, spread.width - w, spread.height)
                    val did = ensureDoc()
                    Repo.addPage(did, left, FULL_QUAD, Prefs.defFilter)
                    Repo.addPage(did, right, FULL_QUAD, Prefs.defFilter)
                    Triple(did, "", 1)
                }
                else -> {
                    val did = ensureDoc()
                    val p = Repo.addPage(did, bmp, q, Prefs.defFilter)
                    Triple(did, p.id, 1)
                }
            }
        }, { r ->
            busy = false
            if (r != null && r.first.isNotEmpty()) {
                when {
                    m == ScanMode.TEXT -> finish(true)
                    m == ScanMode.ID_CARD || m == ScanMode.BOOK -> finish()
                    (m == ScanMode.SINGLE || m == ScanMode.PASSPORT || m == ScanMode.BATCH) && Prefs.cropAfter -> vm.push(Screen.Crop(r.first, r.second, true, if (targetDocId != null) 1 else 0))
                    else -> {}
                }
            }
        })
    }

    fun capture() {
        if (busy || mode == ScanMode.QR) return
        busy = true
        val f = File(ctx.cacheDir, "cap_${System.currentTimeMillis()}.jpg")
        controller.takePicture(ImageCapture.OutputFileOptions.Builder(f).build(), ContextCompat.getMainExecutor(ctx),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) { processCapture(f) }
                override fun onError(e: ImageCaptureException) { busy = false; vm.toast(tr("Capture failed", "ছবি তোলা যায়নি")) }
            })
    }

    LaunchedEffect(trigger.intValue) { if (trigger.intValue > 0) capture() }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(40)) { uris: List<Uri> ->
        if (uris.isNotEmpty()) vm.importAndReview(uris, docId, if (targetDocId != null) 1 else 0) { id -> docId = id }
    }

    Column(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding()) {
        // top bar
        Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ vm.pop() }) { Icon(Icons.Default.Close, null, tint = Color.White) }
            Spacer(Modifier.weight(1f))
            if (mode != ScanMode.QR) {
                IconButton({ grid = !grid }) { Icon(Icons.Default.GridOn, null, tint = if (grid) Color(0xFFFFCA28) else Color.White) }
            }
            IconButton({ flash = (flash + 1) % 4 }) {
                Icon(when (flash) { 0 -> Icons.Default.FlashOff; 1 -> Icons.Default.FlashAuto; 2 -> Icons.Default.FlashOn; else -> Icons.Default.Highlight }, null, tint = if (flash == 0) Color.White else Color(0xFFFFCA28))
            }
        }
        // preview
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(Modifier.fillMaxWidth().aspectRatio(3f / 4f)) {
                AndroidView(factory = { c ->
                    PreviewView(c).apply {
                        this.controller = controller
                        scaleType = PreviewView.ScaleType.FIT_CENTER
                        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                    }
                }, modifier = Modifier.fillMaxSize())
                Canvas(Modifier.fillMaxSize()) {
                    if (grid) {
                        for (i in 1..2) {
                            drawLine(Color(0x88FFFFFF), Offset(size.width * i / 3, 0f), Offset(size.width * i / 3, size.height), 1.5f)
                            drawLine(Color(0x88FFFFFF), Offset(0f, size.height * i / 3), Offset(size.width, size.height * i / 3), 1.5f)
                        }
                    }
                    val q = quadState.value
                    if (q != null && mode != ScanMode.QR) {
                        val pts = List(4) { Offset(q[it * 2] * size.width, q[it * 2 + 1] * size.height) }
                        val path = Path().apply { moveTo(pts[0].x, pts[0].y); lineTo(pts[1].x, pts[1].y); lineTo(pts[2].x, pts[2].y); lineTo(pts[3].x, pts[3].y); close() }
                        drawPath(path, Color(0x3300E5FF))
                        drawPath(path, Color(0xFF00E5FF), style = Stroke(5f))
                        pts.forEach { drawCircle(Color(0xFF00E5FF), 9f, it) }
                    }
                    if (mode == ScanMode.QR) {
                        val s = min(size.width, size.height) * 0.62f
                        drawRect(Color(0xFFFFCA28), Offset((size.width - s) / 2, (size.height - s) / 2), Size(s, s), style = Stroke(5f))
                    }
                }
                val hint = when {
                    mode == ScanMode.ID_CARD && idStep == 0 -> tr("Place the FRONT of the ID card", "আইডি কার্ডের সামনের পাশ রাখুন")
                    mode == ScanMode.ID_CARD -> tr("Now the BACK side", "এবার পেছনের পাশ")
                    mode == ScanMode.BOOK -> tr("Open the book flat — both pages in view", "বই খুলে ধরুন — দুই পৃষ্ঠাই ফ্রেমে রাখুন")
                    mode == ScanMode.QR -> tr("Point at a QR code or barcode", "কিউআর/বারকোডের দিকে ধরুন")
                    mode == ScanMode.TEXT -> tr("Frame the text and capture", "লেখা ফ্রেমে এনে ছবি তুলুন")
                    quadState.value == null -> tr("Place the document inside the frame", "ডকুমেন্ট ফ্রেমের ভেতরে রাখুন")
                    else -> ""
                }
                if (hint.isNotEmpty()) Text(hint, color = Color.White, fontSize = 13.sp, modifier = Modifier.align(Alignment.TopCenter).padding(10.dp)
                    .clip(RoundedCornerShape(12.dp)).background(Color(0x99000000)).padding(horizontal = 12.dp, vertical = 5.dp))
                qr?.let { text ->
                    Card(Modifier.align(Alignment.BottomCenter).padding(12.dp).fillMaxWidth()) {
                        Column(Modifier.padding(14.dp)) {
                            Text(text, maxLines = 6)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                TextButton({
                                    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(ClipData.newPlainText("qr", text))
                                    vm.toast(tr("Copied", "কপি হয়েছে"))
                                }) { Text(tr("Copy", "কপি")) }
                                if (text.startsWith("http", true)) TextButton({
                                    ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(text)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                                }) { Text(tr("Open", "খুলুন")) }
                                TextButton({ Exporter.shareText(ctx, text) }) { Text(tr("Share", "শেয়ার")) }
                                TextButton({ qr = null }) { Text(tr("Scan again", "আবার স্ক্যান")) }
                            }
                        }
                    }
                }
            }
        }
        // mode selector
        LazyRow(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(18.dp, Alignment.CenterHorizontally),
            contentPadding = PaddingValues(horizontal = 16.dp)) {
            items(ScanMode.values().toList()) { m ->
                Text(tr(m.en, m.bn), color = if (m == mode) Color(0xFFFFCA28) else Color.White,
                    fontWeight = if (m == mode) FontWeight.Bold else FontWeight.Normal, fontSize = 14.sp,
                    modifier = Modifier.clickable { mode = m; idStep = 0; idFront = null; qr = null })
            }
        }
        // shutter row
        Row(Modifier.fillMaxWidth().padding(bottom = 12.dp, start = 24.dp, end = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, Modifier.size(52.dp)) {
                Icon(Icons.Default.PhotoLibrary, null, tint = Color.White, modifier = Modifier.size(30.dp))
            }
            Spacer(Modifier.weight(1f))
            Box(Modifier.size(76.dp).clip(CircleShape).border(4.dp, Color.White, CircleShape).padding(7.dp)
                .clip(CircleShape).background(if (busy) Color.Gray else Color.White)
                .clickable(enabled = mode != ScanMode.QR) { capture() }, contentAlignment = Alignment.Center) {
                if (busy) CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 3.dp)
            }
            Spacer(Modifier.weight(1f))
            Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) {
                val last = sessionDoc?.pages?.lastOrNull()
                if (sessionDoc != null && last != null) {
                    Box(Modifier.size(48.dp).clip(RoundedCornerShape(8.dp)).border(2.dp, Color.White, RoundedCornerShape(8.dp)).clickable { finish() }) {
                        AsyncImage(Repo.thumbFile(sessionDoc.id, last), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        Text("${sessionDoc.pages.size}", color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.align(Alignment.BottomEnd).background(Color(0xCC0E7C86), RoundedCornerShape(topStart = 8.dp)).padding(horizontal = 5.dp))
                    }
                }
            }
        }
        if (sessionDoc != null && sessionDoc.pages.isNotEmpty()) {
            Button({ finish() }, Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 8.dp)) {
                Icon(Icons.Default.Check, null); Spacer(Modifier.width(6.dp)); Text(tr("Done (${sessionDoc.pages.size})", "শেষ (${sessionDoc.pages.size})"))
            }
        }
    }
}

private fun composeId(a: Bitmap, b: Bitmap): Bitmap {
    val w = 1654; val h = 2339
    val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    val c = Canvas(out)
    c.drawColor(AColor.WHITE)
    fun put(src: Bitmap, top: Float) {
        val s = min(1200f / src.width, 900f / src.height)
        val dw = src.width * s; val dh = src.height * s
        val left = (w - dw) / 2
        c.drawBitmap(src, null, android.graphics.RectF(left, top, left + dw, top + dh), null)
        val p = android.graphics.Paint().apply { color = 0xFFBBBBBB.toInt(); style = android.graphics.Paint.Style.STROKE; strokeWidth = 3f }
        c.drawRect(left, top, left + dw, top + dh, p)
    }
    put(a, 260f)
    put(b, 1300f)
    return out
}
