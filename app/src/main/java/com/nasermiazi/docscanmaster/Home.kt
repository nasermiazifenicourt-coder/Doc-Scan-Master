@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.nasermiazi.docscanmaster

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun FileImage(f: File?, modifier: Modifier, maxSide: Int = 400, scale: ContentScale = ContentScale.Crop) {
    val stamp = f?.lastModified() ?: 0L
    val img by produceState<ImageBitmap?>(null, f?.path, stamp) {
        value = withContext(Dispatchers.IO) { f?.let { runCatching { Img.load(it, maxSide).asImageBitmap() }.getOrNull() } }
    }
    val b = img
    if (b != null) Image(b, null, modifier, contentScale = scale)
    else Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant), Alignment.Center) { Icon(Icons.Outlined.Description, null) }
}

@Composable
fun TextDialog(title: String, initial: String = "", label: String = "", password: Boolean = false, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var v by remember { mutableStateOf(initial) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) },
        text = { OutlinedTextField(v, { v = it }, label = { Text(label) }, singleLine = true,
            visualTransformation = if (password) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None) },
        confirmButton = { TextButton({ if (v.isNotBlank()) { onDismiss(); onOk(v.trim()) } }) { Text(t("ঠিক আছে", "OK")) } },
        dismissButton = { TextButton(onDismiss) { Text(t("বাতিল", "Cancel")) } })
}

data class Tool(val icon: ImageVector, val label: String, val color: Color, val run: () -> Unit)

@Composable
fun rememberTools(): List<Tool> {
    val c = LocalContext.current
    var splitUri by remember { mutableStateOf<Uri?>(null) }
    var lockUri by remember { mutableStateOf<Uri?>(null) }
    var unlockUri by remember { mutableStateOf<Uri?>(null) }
    val pdf = arrayOf("application/pdf")
    val import = rememberLauncherForActivityResult(OpenDocument()) { u -> if (u != null) Busy.run(work = { Export.importPdf(c, u) }) { Nav.go(Screen.DocView(it)) } }
    val merge = rememberLauncherForActivityResult(OpenMultipleDocuments()) { us ->
        if (us.size >= 2) Busy.run(work = { Export.merge(c, us) }) { Busy.result = listOf(it) }
        else if (us.isNotEmpty()) Toast.makeText(c, t("কমপক্ষে ২টি PDF বাছুন", "Pick at least 2 PDFs"), Toast.LENGTH_LONG).show()
    }
    val split = rememberLauncherForActivityResult(OpenDocument()) { splitUri = it }
    val compress = rememberLauncherForActivityResult(OpenDocument()) { u -> if (u != null) Busy.run(work = { Export.compress(c, u) }) { Busy.result = listOf(it) } }
    val lock = rememberLauncherForActivityResult(OpenDocument()) { lockUri = it }
    val unlock = rememberLauncherForActivityResult(OpenDocument()) { unlockUri = it }
    val toImg = rememberLauncherForActivityResult(OpenDocument()) { u -> if (u != null) Busy.run(work = { Export.pdfToImages(c, u) }) { Busy.result = it } }
    val idPhoto = rememberLauncherForActivityResult(PickVisualMedia()) { u -> if (u != null) Busy.run(work = { Img.importToCache(c, u) }) { Nav.go(Screen.IdPhoto(it.path)) } }
    val images = rememberImagePicker(null)
    splitUri?.let { u -> TextDialog(t("কোন কোন পৃষ্ঠা?", "Which pages?"), "1", "1-3, 5", onDismiss = { splitUri = null }) { r -> Busy.run(work = { Export.split(c, u, r) }) { Busy.result = listOf(it) } } }
    lockUri?.let { u -> TextDialog(t("PDF পাসওয়ার্ড দিন", "Set PDF password"), password = true, onDismiss = { lockUri = null }) { p -> Busy.run(work = { Export.lock(c, u, p) }) { Busy.result = listOf(it) } } }
    unlockUri?.let { u -> TextDialog(t("বর্তমান পাসওয়ার্ড", "Current password"), password = true, onDismiss = { unlockUri = null }) { p -> Busy.run(work = { Export.unlock(c, u, p) }) { Busy.result = listOf(it) } } }
    return listOf(
        Tool(Icons.Filled.DocumentScanner, t("স্মার্ট স্ক্যান", "Smart scan"), Color(0xFF4F46E5)) { Nav.go(Screen.Camera(ScanMode.SINGLE)) },
        Tool(Icons.Filled.BurstMode, t("ব্যাচ স্ক্যান", "Batch scan"), Color(0xFF0891B2)) { Nav.go(Screen.Camera(ScanMode.BATCH)) },
        Tool(Icons.Filled.Badge, t("আইডি কার্ড", "ID card"), Color(0xFFDB2777)) { Nav.go(Screen.Camera(ScanMode.ID_CARD)) },
        Tool(Icons.Filled.TextFields, t("ছবি থেকে লেখা", "Image to text"), Color(0xFF059669)) { Nav.go(Screen.Camera(ScanMode.OCR)) },
        Tool(Icons.AutoMirrored.Filled.MenuBook, t("বই স্ক্যান", "Book scan"), Color(0xFF7C3AED)) { Nav.go(Screen.Camera(ScanMode.BOOK)) },
        Tool(Icons.Filled.Portrait, t("পাসপোর্ট ছবি", "ID photo"), Color(0xFFEA580C)) { idPhoto.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) },
        Tool(Icons.Filled.PhotoLibrary, t("ছবি থেকে PDF", "Image to PDF"), Color(0xFF2563EB)) { images() },
        Tool(Icons.Filled.FileOpen, t("PDF ইমপোর্ট", "Import PDF"), Color(0xFF65A30D)) { import.launch(pdf) },
        Tool(Icons.Filled.Image, t("PDF থেকে ছবি", "PDF to images"), Color(0xFFC026D3)) { toImg.launch(pdf) },
        Tool(Icons.AutoMirrored.Filled.MergeType, t("PDF জোড়া", "Merge PDF"), Color(0xFFDC2626)) { merge.launch(pdf) },
        Tool(Icons.Filled.ContentCut, t("PDF ভাগ", "Split PDF"), Color(0xFF0D9488)) { split.launch(pdf) },
        Tool(Icons.Filled.Compress, t("PDF ছোট করুন", "Compress PDF"), Color(0xFFCA8A04)) { compress.launch(pdf) },
        Tool(Icons.Filled.Lock, t("PDF লক", "Lock PDF"), Color(0xFF475569)) { lock.launch(pdf) },
        Tool(Icons.Filled.LockOpen, t("PDF আনলক", "Unlock PDF"), Color(0xFF9333EA)) { unlock.launch(pdf) },
        Tool(Icons.Filled.QrCodeScanner, t("QR স্ক্যান", "QR scan"), Color(0xFF0284C7)) { Nav.go(Screen.Qr) },
        Tool(Icons.Filled.QrCode2, t("QR তৈরি", "QR maker"), Color(0xFFE11D48)) { Nav.go(Screen.QrMake) },
    )
}

/** Gallery multi-pick that feeds the crop queue. */
@Composable
fun rememberImagePicker(docId: String?): () -> Unit {
    val c = LocalContext.current
    val l = rememberLauncherForActivityResult(PickMultipleVisualMedia()) { uris ->
        if (uris.isNotEmpty()) Busy.run(t("ছবি আনা হচ্ছে…", "Importing…"), work = {
            uris.map { val f = Img.importToCache(c, it); Pending(f, Img.detect(f)) }
        }) {
            Session.start(ScanMode.BATCH, docId); Session.pages.addAll(it); Session.fromCamera = false
            Nav.go(Screen.Crop(0))
        }
    }
    return { l.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }
}

@Composable
fun ToolCell(tool: Tool) {
    Column(Modifier.clip(RoundedCornerShape(16.dp)).clickable { tool.run() }.padding(vertical = 10.dp, horizontal = 2.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(52.dp).clip(RoundedCornerShape(18.dp)).background(tool.color.copy(alpha = .14f)), Alignment.Center) {
            Icon(tool.icon, null, tint = tool.color, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.height(6.dp))
        Text(tool.label, fontSize = 11.sp, lineHeight = 14.sp, textAlign = TextAlign.Center, maxLines = 2)
    }
}

@Composable
fun HomeScreen() {
    var tab by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(0) }
    val tools = rememberTools()
    Scaffold(bottomBar = {
        NavigationBar {
            @Composable fun RowScope.item(i: Int, icon: ImageVector, label: String) =
                NavigationBarItem(tab == i, { tab = i }, { Icon(icon, label) }, label = { Text(label, fontSize = 11.sp, maxLines = 1) })
            item(0, Icons.Outlined.Home, t("হোম", "Home"))
            item(1, Icons.Outlined.Folder, t("ফাইল", "Files"))
            Box(Modifier.weight(1f).fillMaxHeight(), Alignment.Center) {
                FloatingActionButton({ Nav.go(Screen.Camera(ScanMode.SINGLE)) }, shape = CircleShape,
                    containerColor = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(top = 8.dp)) {
                    Icon(Icons.Filled.PhotoCamera, t("স্ক্যান", "Scan"))
                }
            }
            item(2, Icons.Outlined.GridView, t("টুলস", "Tools"))
            item(3, Icons.Outlined.Person, t("আমি", "Me"))
        }
    }) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            when (tab) {
                0 -> HomeTab(tools) { tab = it }
                1 -> FilesTab()
                2 -> ToolsTab(tools)
                else -> MeTab()
            }
        }
    }
}

@Composable
fun HomeTab(tools: List<Tool>, goTab: (Int) -> Unit) {
    val recent = Store.docs.filter { !it.trashed }.sortedByDescending { it.updated }.take(15)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF4F46E5), Color(0xFF7C3AED)))).padding(20.dp)) {
                Text("Doc Scan Master", color = Color.White, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                Text(t("স্ক্যান করুন, সাজান, শেয়ার করুন", "Scan, organise, share"), color = Color.White.copy(alpha = .8f))
                Spacer(Modifier.height(14.dp))
                Surface(onClick = { goTab(1) }, shape = CircleShape, color = Color.White.copy(alpha = .18f)) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Search, null, tint = Color.White); Spacer(Modifier.width(8.dp))
                        Text(t("ডকুমেন্ট খুঁজুন", "Search documents"), color = Color.White)
                    }
                }
            }
        }
        items(tools.take(8).chunked(4)) { row -> Row { row.forEach { Box(Modifier.weight(1f), Alignment.TopCenter) { ToolCell(it) } } } }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(t("সাম্প্রতিক", "Recent"), fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                TextButton({ goTab(2) }) { Text(t("সব টুলস", "All tools")) }
            }
        }
        if (recent.isEmpty()) item { Empty(t("এখনো কোনো ডকুমেন্ট নেই। নিচের ক্যামেরা বাটনে চাপ দিন।", "No documents yet. Tap the camera button below.")) }
        items(recent, key = { it.id }) { d -> DocRow(d, false, { Nav.go(Screen.DocView(d.id)) }, {}) }
    }
}

@Composable
fun Empty(msg: String) {
    Column(Modifier.fillMaxWidth().padding(40.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(Icons.Outlined.DocumentScanner, null, Modifier.size(72.dp), tint = MaterialTheme.colorScheme.primary.copy(alpha = .4f))
        Spacer(Modifier.height(12.dp)); Text(msg, textAlign = TextAlign.Center)
    }
}

fun dateText(ms: Long): String = SimpleDateFormat("dd MMM yyyy, h:mm a", Locale.getDefault()).format(Date(ms))

@Composable
fun DocRow(d: Doc, selected: Boolean, onClick: () -> Unit, onLong: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
        .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh)
        .combinedClickable(onClick = onClick, onLongClick = onLong).padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
        FileImage(d.pages.firstOrNull()?.let { Store.out(d.id, it) }, Modifier.size(56.dp, 72.dp).clip(RoundedCornerShape(10.dp)), 200)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(d.name, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(dateText(d.updated), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(t("${d.pages.size} পৃষ্ঠা", "${d.pages.size} pages") + if (d.folder.isNotEmpty()) "  •  ${d.folder}" else "", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        IconButton({ Store.update(d.id, false) { it.copy(fav = !it.fav) } }) {
            Icon(if (d.fav) Icons.Filled.Star else Icons.Outlined.StarBorder, null, tint = if (d.fav) Color(0xFFF59E0B) else MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
fun DocCard(d: Doc, selected: Boolean, onClick: () -> Unit, onLong: () -> Unit) {
    Column(Modifier.clip(RoundedCornerShape(16.dp))
        .background(if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh)
        .combinedClickable(onClick = onClick, onLongClick = onLong).padding(8.dp)) {
        FileImage(d.pages.firstOrNull()?.let { Store.out(d.id, it) }, Modifier.fillMaxWidth().aspectRatio(.8f).clip(RoundedCornerShape(10.dp)))
        Spacer(Modifier.height(6.dp))
        Text((if (d.fav) "★ " else "") + d.name, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(t("${d.pages.size} পৃষ্ঠা", "${d.pages.size} pages"), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
fun FilesTab() {
    var q by remember { mutableStateOf("") }
    var folder by remember { mutableStateOf("") }
    var favOnly by remember { mutableStateOf(false) }
    var sel by remember { mutableStateOf(setOf<String>()) }
    var sortMenu by remember { mutableStateOf(false) }
    var newFolder by remember { mutableStateOf(false) }
    var moveMenu by remember { mutableStateOf(false) }
    var confirmFolder by remember { mutableStateOf(false) }
    BackHandler(sel.isNotEmpty()) { sel = setOf() }
    val list = Store.docs.filter { d ->
        !d.trashed && (folder.isEmpty() || d.folder == folder) && (!favOnly || d.fav) &&
            (q.isBlank() || d.name.contains(q, true) || d.pages.any { it.ocr.contains(q, true) })
    }.let { l -> when (Prefs.sort) { "name" -> l.sortedBy { it.name.lowercase() }; "created" -> l.sortedByDescending { it.created }; else -> l.sortedByDescending { it.updated } } }
    fun toggle(id: String) { sel = if (id in sel) sel - id else sel + id }
    fun open(d: Doc) { if (sel.isNotEmpty()) toggle(d.id) else Nav.go(Screen.DocView(d.id)) }
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        if (sel.isEmpty()) {
            OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(top = 8.dp), singleLine = true, shape = CircleShape,
                leadingIcon = { Icon(Icons.Filled.Search, null) },
                placeholder = { Text(t("নাম বা ভেতরের লেখা দিয়ে খুঁজুন", "Search name or OCR text"), fontSize = 13.sp) })
            Row(verticalAlignment = Alignment.CenterVertically) {
                LazyRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    item { FilterChip(folder.isEmpty() && !favOnly, { folder = ""; favOnly = false }, { Text(t("সব", "All")) }) }
                    item { FilterChip(favOnly, { favOnly = !favOnly }, { Text("★") }) }
                    items(Store.folders) { f -> FilterChip(folder == f, { folder = if (folder == f) "" else f }, { Text(f) }) }
                }
                if (folder.isNotEmpty()) IconButton({ confirmFolder = true }) { Icon(Icons.Outlined.FolderDelete, t("ফোল্ডার মুছুন", "Delete folder")) }
                IconButton({ newFolder = true }) { Icon(Icons.Outlined.CreateNewFolder, t("নতুন ফোল্ডার", "New folder")) }
                IconButton({ Prefs.putGrid(!Prefs.grid) }) { Icon(if (Prefs.grid) Icons.AutoMirrored.Filled.ViewList else Icons.Filled.GridView, null) }
                Box {
                    IconButton({ sortMenu = true }) { Icon(Icons.AutoMirrored.Filled.Sort, null) }
                    DropdownMenu(sortMenu, { sortMenu = false }) {
                        listOf("updated" to t("সর্বশেষ পরিবর্তন", "Last modified"), "created" to t("তৈরির তারিখ", "Date created"), "name" to t("নাম", "Name")).forEach { (k, v) ->
                            DropdownMenuItem({ Text((if (Prefs.sort == k) "✓ " else "") + v) }, { Prefs.putSort(k); sortMenu = false })
                        }
                    }
                }
            }
        } else {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton({ sel = setOf() }) { Icon(Icons.Filled.Close, null) }
                Text("${sel.size}", Modifier.weight(1f))
                IconButton({ sel = list.map { it.id }.toSet() }) { Icon(Icons.Filled.SelectAll, null) }
                if (sel.size > 1) IconButton({ val ids = sel.toList(); Busy.run(work = { Store.merge(ids) }) { sel = setOf(); Nav.go(Screen.DocView(it.id)) } }) { Icon(Icons.AutoMirrored.Filled.MergeType, t("জোড়া", "Merge")) }
                Box {
                    IconButton({ moveMenu = true }) { Icon(Icons.Outlined.DriveFileMove, t("সরান", "Move")) }
                    DropdownMenu(moveMenu, { moveMenu = false }) {
                        (listOf("") + Store.folders).forEach { f ->
                            DropdownMenuItem({ Text(f.ifEmpty { t("কোনো ফোল্ডার নয়", "No folder") }) }, {
                                sel.forEach { id -> Store.update(id) { it.copy(folder = f) } }; sel = setOf(); moveMenu = false
                            })
                        }
                    }
                }
                IconButton({ sel.forEach { id -> Store.update(id) { it.copy(trashed = true) } }; sel = setOf() }) { Icon(Icons.Outlined.Delete, t("মুছুন", "Delete")) }
            }
        }
        if (list.isEmpty()) Empty(t("কিছু পাওয়া যায়নি", "Nothing here"))
        else if (Prefs.grid) LazyVerticalGrid(GridCells.Fixed(3), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
            items(list, key = { it.id }) { d -> DocCard(d, d.id in sel, { open(d) }, { toggle(d.id) }) }
        } else LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp), contentPadding = PaddingValues(vertical = 8.dp)) {
            items(list, key = { it.id }) { d -> DocRow(d, d.id in sel, { open(d) }, { toggle(d.id) }) }
        }
    }
    if (newFolder) TextDialog(t("নতুন ফোল্ডার", "New folder"), onDismiss = { newFolder = false }) { Store.addFolder(it) }
    if (confirmFolder) AlertDialog({ confirmFolder = false },
        title = { Text(t("\"$folder\" ফোল্ডার মুছবেন?", "Delete folder \"$folder\"?")) },
        text = { Text(t("ভেতরের ডকুমেন্টগুলো মুছবে না।", "The documents inside are kept.")) },
        confirmButton = { TextButton({ Store.deleteFolder(folder); folder = ""; confirmFolder = false }) { Text(t("মুছুন", "Delete")) } },
        dismissButton = { TextButton({ confirmFolder = false }) { Text(t("বাতিল", "Cancel")) } })
}

@Composable
fun ToolsTab(tools: List<Tool>) {
    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Text(t("সব টুলস", "All tools"), fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(8.dp))
        LazyVerticalGrid(GridCells.Fixed(4)) { items(tools) { ToolCell(it) } }
    }
}

@Composable
fun MeTab() {
    val c = LocalContext.current
    var pinDialog by remember { mutableStateOf(false) }
    var pinOff by remember { mutableStateOf(false) }
    val backup = rememberLauncherForActivityResult(CreateDocument("application/zip")) { u ->
        if (u != null) Busy.run(work = { Export.backup(c, u) }) { Toast.makeText(c, t("ব্যাকআপ তৈরি হয়েছে", "Backup created"), Toast.LENGTH_LONG).show() }
    }
    val restore = rememberLauncherForActivityResult(OpenDocument()) { u ->
        if (u != null) Busy.run(work = { Export.restore(c, u) }) { Toast.makeText(c, t("রিস্টোর হয়েছে", "Restored"), Toast.LENGTH_LONG).show() }
    }
    @Composable fun row(icon: ImageVector, title: String, sub: String = "", on: () -> Unit) =
        ListItem({ Text(title) }, Modifier.clip(RoundedCornerShape(16.dp)).clickable(onClick = on),
            supportingContent = if (sub.isEmpty()) null else { { Text(sub) } }, leadingContent = { Icon(icon, null) })
    @Composable fun chips(title: String, opts: List<Pair<String, String>>, cur: String, set: (String) -> Unit) {
        Text(title, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 14.dp, start = 8.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            opts.forEach { (k, v) -> FilterChip(k == cur, { set(k) }, { Text(v) }) }
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp)) {
        Text(t("সেটিংস", "Settings"), fontSize = 22.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(8.dp))
        chips(t("ভাষা", "Language"), listOf("bn" to "বাংলা", "en" to "English"), Prefs.lang, Prefs::putLang)
        chips(t("থিম", "Theme"), listOf("system" to t("সিস্টেম", "System"), "light" to t("লাইট", "Light"), "dark" to t("ডার্ক", "Dark")), Prefs.theme, Prefs::putTheme)
        chips(t("PDF পৃষ্ঠার মাপ", "PDF page size"), listOf("A4" to "A4", "Legal" to "Legal", "Letter" to "Letter", "Fit" to t("ছবির মাপে", "Fit image")), Prefs.pageSize, Prefs::putPageSize)
        chips(t("PDF কোয়ালিটি", "PDF quality"), listOf("95" to t("হাই", "High"), "85" to t("মাঝারি", "Medium"), "55" to t("ছোট ফাইল", "Small")), Prefs.quality.toString()) { Prefs.putQuality(it.toInt()) }
        Spacer(Modifier.height(12.dp))
        if (Prefs.pin.isEmpty()) row(Icons.Outlined.Lock, t("অ্যাপ লক চালু করুন", "Turn on app lock"), t("PIN দিয়ে", "With a PIN")) { pinDialog = true }
        else row(Icons.Outlined.LockOpen, t("অ্যাপ লক বন্ধ করুন", "Turn off app lock")) { pinOff = true }
        row(Icons.Outlined.DeleteSweep, t("রিসাইকেল বিন", "Recycle bin"), t("${Store.docs.count { it.trashed }}টি ডকুমেন্ট", "${Store.docs.count { it.trashed }} documents")) { Nav.go(Screen.Trash) }
        row(Icons.Outlined.Backup, t("ব্যাকআপ নিন", "Back up"), t("সব ডকুমেন্ট একটি ZIP ফাইলে (Drive-এও রাখা যাবে)", "All documents into one ZIP (Drive works too)")) { backup.launch("DocScanMaster-backup.zip") }
        row(Icons.Outlined.Restore, t("রিস্টোর করুন", "Restore"), t("ব্যাকআপ ZIP থেকে", "From a backup ZIP")) { restore.launch(arrayOf("application/zip", "application/octet-stream")) }
        row(Icons.Outlined.Info, "Doc Scan Master 1.0.0", t("সব কাজ আপনার ফোনেই হয়। ইন্টারনেট লাগে না।", "Everything runs on your phone. No internet needed.")) {}
    }
    if (pinDialog) TextDialog(t("নতুন PIN (৪-৮ সংখ্যা)", "New PIN (4-8 digits)"), password = true, onDismiss = { pinDialog = false }) {
        if (it.length in 4..8 && it.all { ch -> ch in '0'..'9' }) Prefs.setPinCode(it) else Busy.error = t("৪ থেকে ৮টি ইংরেজি সংখ্যা দিন", "Use 4 to 8 digits")
    }
    if (pinOff) TextDialog(t("বর্তমান PIN দিন", "Enter current PIN"), password = true, onDismiss = { pinOff = false }) {
        if (Prefs.checkPin(it)) Prefs.setPinCode("") else Busy.error = t("PIN ভুল", "Wrong PIN")
    }
}

@Composable
fun TrashScreen() {
    var del by remember { mutableStateOf<Doc?>(null) }
    Scaffold(topBar = { TopBar(t("রিসাইকেল বিন", "Recycle bin")) }) { pad ->
        val list = Store.docs.filter { it.trashed }
        if (list.isEmpty()) Box(Modifier.padding(pad)) { Empty(t("বিন খালি", "Bin is empty")) }
        LazyColumn(Modifier.padding(pad)) {
            items(list, key = { it.id }) { d ->
                ListItem({ Text(d.name) }, supportingContent = { Text(t("${d.pages.size} পৃষ্ঠা", "${d.pages.size} pages")) }, trailingContent = {
                    Row {
                        IconButton({ Store.update(d.id) { it.copy(trashed = false) } }) { Icon(Icons.Outlined.RestoreFromTrash, t("ফিরিয়ে আনুন", "Restore")) }
                        IconButton({ del = d }) { Icon(Icons.Outlined.DeleteForever, t("চিরতরে মুছুন", "Delete forever")) }
                    }
                })
            }
        }
    }
    del?.let { d -> AlertDialog({ del = null }, title = { Text(t("চিরতরে মুছবেন?", "Delete forever?")) }, text = { Text(d.name) },
        confirmButton = { TextButton({ Store.deleteForever(d.id); del = null }) { Text(t("মুছুন", "Delete")) } },
        dismissButton = { TextButton({ del = null }) { Text(t("বাতিল", "Cancel")) } }) }
}

@Composable
fun TopBar(title: String, actions: @Composable RowScope.() -> Unit = {}) {
    TopAppBar(title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontSize = 18.sp) },
        navigationIcon = { IconButton({ Nav.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } }, actions = actions)
}

@Composable
fun LockScreen(onUnlock: () -> Unit) {
    var v by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf(false) }
    BackHandler {}
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.padding(32.dp), Arrangement.Center, Alignment.CenterHorizontally) {
            Icon(Icons.Filled.Lock, null, Modifier.size(64.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(v, { v = it; wrong = false }, label = { Text("PIN") }, singleLine = true, isError = wrong,
                visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword))
            if (wrong) Text(t("PIN ভুল", "Wrong PIN"), color = MaterialTheme.colorScheme.error)
            Spacer(Modifier.height(16.dp))
            Button({ if (Prefs.checkPin(v)) onUnlock() else wrong = true }) { Text(t("আনলক", "Unlock")) }
        }
    }
}
