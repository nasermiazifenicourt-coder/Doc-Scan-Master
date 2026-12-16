package com.nasermiazi.docscanmaster

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.view.CameraController
import androidx.camera.view.LifecycleCameraController
import androidx.camera.view.PreviewView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.google.zxing.*
import com.google.zxing.common.HybridBinarizer
import org.opencv.android.Utils
import org.opencv.core.Mat
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

@Composable
fun WithCamera(content: @Composable () -> Unit) {
    val c = LocalContext.current
    var ok by remember { mutableStateOf(ContextCompat.checkSelfPermission(c, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) }
    val ask = rememberLauncherForActivityResult(RequestPermission()) { ok = it }
    LaunchedEffect(Unit) { if (!ok) ask.launch(Manifest.permission.CAMERA) }
    if (ok) content() else Column(Modifier.fillMaxSize().padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
        Text(t("স্ক্যান করতে ক্যামেরার অনুমতি লাগবে", "Camera permission is needed to scan"))
        Spacer(Modifier.height(16.dp))
        Button({ ask.launch(Manifest.permission.CAMERA) }) { Text(t("অনুমতি দিন", "Allow")) }
        TextButton({ c.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${c.packageName}"))) }) { Text(t("সেটিংস খুলুন", "Open settings")) }
        TextButton({ Nav.back() }) { Text(t("ফিরে যান", "Back")) }
    }
}

@Composable
fun CameraScreen(s: Screen.Camera) {
    // Start a fresh session once; coming back from the crop screen keeps the captured pages.
    if (Session.owner !== s) { Session.start(s.mode, s.docId); Session.owner = s }
    WithCamera { CameraBody() }
}

@Composable
private fun CameraBody() {
    val c = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var quad by remember { mutableStateOf<FloatArray?>(null) }
    var frame by remember { mutableStateOf(3f to 4f) }
    var torch by remember { mutableStateOf(false) }
    var grid by remember { mutableStateOf(false) }
    var taking by remember { mutableStateOf(false) }
    val exec = remember { Executors.newSingleThreadExecutor() }
    val ctl = remember {
        LifecycleCameraController(c).apply {
            setEnabledUseCases(CameraController.IMAGE_CAPTURE or CameraController.IMAGE_ANALYSIS)
            imageCaptureMode = ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
            imageAnalysisBackpressureStrategy = ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST
            setImageAnalysisAnalyzer(exec) { p: ImageProxy ->
                p.use {
                    if (Img.ready) runCatching {
                        val b: Bitmap = Img.rotate(it.toBitmap(), it.imageInfo.rotationDegrees)
                        val m = Mat(); Utils.bitmapToMat(b, m)
                        val q = Img.detectMat(m); m.release()
                        frame = b.width.toFloat() to b.height.toFloat()
                        quad = if (q.contentEquals(FULL_QUAD)) null else q
                    }
                }
            }
        }
    }
    DisposableEffect(owner) {
        ctl.bindToLifecycle(owner)
        onDispose { ctl.unbind(); exec.shutdown() }
    }
    fun shoot() {
        if (taking) return
        taking = true
        val f = File(c.cacheDir, "scan/${UUID.randomUUID()}.cap").apply { parentFile!!.mkdirs() }
        ctl.takePicture(ImageCapture.OutputFileOptions.Builder(f).build(), ContextCompat.getMainExecutor(c), object : ImageCapture.OnImageSavedCallback {
            override fun onImageSaved(r: ImageCapture.OutputFileResults) {
                taking = false
                Busy.run(t("বর্ডার খোঁজা হচ্ছে…", "Finding edges…"), work = { val n = Img.normalize(f); Pending(n, Img.detect(n)) }) {
                    Session.pages.add(it); Session.fromCamera = true
                    Nav.go(Screen.Crop(Session.pages.lastIndex))
                }
            }
            override fun onError(e: ImageCaptureException) { taking = false; Busy.error = e.message }
        })
    }
    val pick = rememberImagePicker(Session.docId)
    Column(Modifier.fillMaxSize().background(Color.Black).systemBarsPadding()) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ Nav.back() }) { Icon(Icons.Filled.Close, null, tint = Color.White) }
            Spacer(Modifier.weight(1f))
            IconButton({ grid = !grid }) { Icon(if (grid) Icons.Filled.GridOn else Icons.Filled.GridOff, null, tint = Color.White) }
            IconButton({ torch = !torch; ctl.enableTorch(torch) }) { Icon(if (torch) Icons.Filled.FlashOn else Icons.Filled.FlashOff, null, tint = if (torch) Color.Yellow else Color.White) }
        }
        Box(Modifier.weight(1f).fillMaxWidth()) {
            AndroidView({ PreviewView(it).apply { controller = ctl; scaleType = PreviewView.ScaleType.FIT_CENTER } }, Modifier.fillMaxSize())
            Canvas(Modifier.fillMaxSize()) {
                val (fw, fh) = frame
                val k = minOf(size.width / fw, size.height / fh)
                val ox = (size.width - fw * k) / 2; val oy = (size.height - fh * k) / 2
                if (grid) for (i in 1..2) {
                    drawLine(Color.White.copy(alpha = .35f), Offset(size.width * i / 3, 0f), Offset(size.width * i / 3, size.height))
                    drawLine(Color.White.copy(alpha = .35f), Offset(0f, size.height * i / 3), Offset(size.width, size.height * i / 3))
                }
                quad?.let { q ->
                    val path = Path().apply {
                        for (i in 0..3) { val x = ox + q[i * 2] * fw * k; val y = oy + q[i * 2 + 1] * fh * k; if (i == 0) moveTo(x, y) else lineTo(x, y) }
                        close()
                    }
                    drawPath(path, Color(0xFFF59E0B).copy(alpha = .18f)); drawPath(path, Color(0xFFF59E0B), style = Stroke(3.dp.toPx()))
                }
            }
            if (Session.mode == ScanMode.ID_CARD) Text(
                if (Session.pages.isEmpty()) t("কার্ডের সামনের দিক", "Front of the card") else t("কার্ডের পেছনের দিক", "Back of the card"),
                color = Color.White, modifier = Modifier.align(Alignment.TopCenter).padding(12.dp).background(Color.Black.copy(.6f), CircleShape).padding(horizontal = 14.dp, vertical = 6.dp))
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), Arrangement.Center) {
            listOf(ScanMode.SINGLE to t("একক", "Single"), ScanMode.BATCH to t("ব্যাচ", "Batch"), ScanMode.ID_CARD to t("আইডি", "ID"), ScanMode.BOOK to t("বই", "Book"), ScanMode.OCR to "OCR").forEach { (m, label) ->
                val on = Session.mode == m
                Text(label, color = if (on) Color(0xFFF59E0B) else Color.White, fontSize = 14.sp,
                    modifier = Modifier.clip(CircleShape).clickable(enabled = Session.pages.isEmpty()) { Session.mode = m }.padding(horizontal = 12.dp, vertical = 8.dp))
            }
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
            IconButton(pick, Modifier.size(56.dp)) { Icon(Icons.Filled.PhotoLibrary, t("গ্যালারি", "Gallery"), tint = Color.White, modifier = Modifier.size(32.dp)) }
            Box(Modifier.size(76.dp).clip(CircleShape).background(Color.White).clickable { shoot() }.padding(6.dp)) {
                Box(Modifier.fillMaxSize().clip(CircleShape).background(if (taking) Color.Gray else Color(0xFF4F46E5)))
            }
            Box(Modifier.size(56.dp), Alignment.Center) {
                if (Session.pages.isNotEmpty()) BadgedBox({ Badge { Text("${Session.pages.size}") } }) {
                    IconButton({ Nav.go(Screen.Filter) }, Modifier.size(52.dp).background(Color(0xFF4F46E5), CircleShape)) { Icon(Icons.Filled.Check, t("শেষ", "Done"), tint = Color.White) }
                }
            }
        }
    }
}

private fun decode(source: LuminanceSource): String? = try {
    MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(source)), mapOf(DecodeHintType.TRY_HARDER to true)).text
} catch (e: ReaderException) { null }

@Composable
fun QrScreen() = WithCamera {
    val c = LocalContext.current
    val owner = LocalLifecycleOwner.current
    var result by remember { mutableStateOf<String?>(null) }
    val exec = remember { Executors.newSingleThreadExecutor() }
    val ctl = remember {
        LifecycleCameraController(c).apply {
            setEnabledUseCases(CameraController.IMAGE_ANALYSIS)
            setImageAnalysisAnalyzer(exec) { p: ImageProxy ->
                p.use {
                    if (result == null) runCatching {
                        val b = Img.rotate(it.toBitmap(), it.imageInfo.rotationDegrees)
                        val px = IntArray(b.width * b.height); b.getPixels(px, 0, b.width, 0, 0, b.width, b.height)
                        decode(RGBLuminanceSource(b.width, b.height, px))?.let { s -> result = s }
                    }
                }
            }
        }
    }
    DisposableEffect(owner) { ctl.bindToLifecycle(owner); onDispose { ctl.unbind(); exec.shutdown() } }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        AndroidView({ PreviewView(it).apply { controller = ctl } }, Modifier.fillMaxSize())
        Canvas(Modifier.fillMaxSize()) {
            val s = size.width * .7f
            drawRoundRect(Color(0xFFF59E0B), Offset((size.width - s) / 2, (size.height - s) / 2), androidx.compose.ui.geometry.Size(s, s), androidx.compose.ui.geometry.CornerRadius(32f), style = Stroke(4.dp.toPx()))
        }
        IconButton({ Nav.back() }, Modifier.systemBarsPadding()) { Icon(Icons.Filled.Close, null, tint = Color.White) }
    }
    result?.let { r ->
        val clip = androidx.compose.ui.platform.LocalClipboardManager.current
        AlertDialog({ result = null }, title = { Text(t("ফলাফল", "Result")) }, text = { SelectionContainer { Text(r) } },
            confirmButton = {
                Row {
                    if (r.startsWith("https://") || r.startsWith("http://")) TextButton({ runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(r))) } }) { Text(t("খুলুন", "Open")) }
                    TextButton({ clip.setText(androidx.compose.ui.text.AnnotatedString(r)); Toast.makeText(c, t("কপি হয়েছে", "Copied"), Toast.LENGTH_SHORT).show() }) { Text(t("কপি", "Copy")) }
                }
            }, dismissButton = { TextButton({ result = null }) { Text(t("আবার স্ক্যান", "Scan again")) } })
    }
}

@Composable
fun QrMakeScreen() {
    val c = LocalContext.current
    var text by remember { mutableStateOf("") }
    val bmp = remember(text) {
        if (text.isBlank()) null else runCatching {
            val m = com.google.zxing.qrcode.QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 720, 720, mapOf(EncodeHintType.CHARACTER_SET to "UTF-8"))
            val px = IntArray(720 * 720) { if (m[it % 720, it / 720]) android.graphics.Color.BLACK else android.graphics.Color.WHITE }
            Bitmap.createBitmap(px, 720, 720, Bitmap.Config.ARGB_8888)
        }.getOrNull()
    }
    Scaffold(topBar = { TopBar(t("QR তৈরি", "QR maker")) }) { pad ->
        Column(Modifier.padding(pad).padding(20.dp).fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            OutlinedTextField(text, { text = it }, Modifier.fillMaxWidth(), label = { Text(t("লেখা বা লিংক", "Text or link")) }, maxLines = 4)
            Spacer(Modifier.height(24.dp))
            if (bmp != null) {
                Image(bmp.asImageBitmap(), "QR", Modifier.size(260.dp))
                Spacer(Modifier.height(20.dp))
                Button({ Busy.result = listOf(File(c.cacheDir, "share/qr/QR.jpg").also { Img.save(bmp, it, 95) }) }) { Text(t("শেয়ার / সেভ", "Share / Save")) }
            }
        }
    }
}
