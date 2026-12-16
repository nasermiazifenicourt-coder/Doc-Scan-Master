package bd.docscanner.app

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import java.text.SimpleDateFormat
import java.util.*

private val dateFmt get() = SimpleDateFormat("dd MMM yyyy, HH:mm", if (Prefs.lang == "bn") Locale("bn") else Locale.US)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(vm: AppVM) {
    val ctx = LocalContext.current
    var pendingPdfAction by remember { mutableStateOf("import") }

    val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(40)) { uris: List<Uri> ->
        if (uris.isNotEmpty()) vm.importAndReview(uris, null, 3)
    }
    val pdfPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isNotEmpty()) {
            val action = pendingPdfAction
            vm.work(tr("Reading PDF...", "পিডিএফ পড়া হচ্ছে..."), {
                Repo.importPdfs(uris, null) { n -> vm.progress = tr("Page $n", "পৃষ্ঠা $n") }
            }, { d -> vm.push(Screen.Doc(d.id, export = if (action == "compress" || action == "protect") action else "")) })
        }
    }

    fun startPdf(action: String) {
        pendingPdfAction = action
        pdfPicker.launch(arrayOf("application/pdf"))
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar {
                NavigationBarItem(vm.homeTab == 0, { vm.homeTab = 0 }, { Icon(Icons.Outlined.Description, null) }, label = { Text(tr("Docs", "ডকুমেন্ট")) })
                NavigationBarItem(vm.homeTab == 1, { vm.homeTab = 1 }, { Icon(Icons.Outlined.Build, null) }, label = { Text(tr("Tools", "টুলস")) })
                NavigationBarItem(vm.homeTab == 2, { vm.homeTab = 2 }, { Icon(Icons.Outlined.Settings, null) }, label = { Text(tr("Settings", "সেটিংস")) })
            }
        }
    ) { pad ->
        Box(Modifier.padding(pad).consumeWindowInsets(pad).fillMaxSize()) {
            when (vm.homeTab) {
                0 -> DocsTab(vm, onImport = { imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) })
                1 -> ToolsTab(vm,
                    onImages = { imagePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    onPdf = { startPdf(it) })
                else -> Box(Modifier.statusBarsPadding()) { SettingsContent(vm) }
            }
        }
    }
}

// ============================================================ documents tab

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun DocsTab(vm: AppVM, onImport: () -> Unit) {
    val smartScan = rememberSmartScan(vm, null)
    val docsAll by Repo.docs.collectAsState()
    val folders by Repo.folders.collectAsState()
    var folder by remember { mutableStateOf("") }          // "" all, "*" starred, else folder id
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var showNewFolder by remember { mutableStateOf(false) }
    var showMove by remember { mutableStateOf(false) }
    var showSort by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var folderMenu by remember { mutableStateOf<FolderM?>(null) }
    var pinFor by remember { mutableStateOf<DocM?>(null) }
    val selecting = selected.isNotEmpty()

    val list = remember(docsAll, folder, query, Prefs.sort) {
        docsAll.asSequence().filter { it.trashedAt == 0L }
            .filter { when (folder) { "" -> true; "*" -> it.starred; else -> it.folder == folder } }
            .filter { query.isBlank() || it.name.contains(query, true) || Repo.searchText(it.id, query) }
            .sortedWith(
                when (Prefs.sort) {
                    1 -> compareBy<DocM> { it.name.lowercase() }
                    2 -> compareByDescending<DocM> { it.created }
                    else -> compareByDescending<DocM> { it.modified }
                }
            ).toList()
    }

    BackHandlerCompat(selecting) { selected = emptySet() }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            if (selecting) {
                TopAppBar(
                    title = { Text(tr("${selected.size} selected", "${selected.size} টি নির্বাচিত")) },
                    navigationIcon = { IconButton({ selected = emptySet() }) { Icon(Icons.Default.Close, null) } },
                    actions = {
                        IconButton({ selected = list.map { it.id }.toSet() }) { Icon(Icons.Default.SelectAll, null) }
                        if (selected.size > 1) IconButton({
                            val ids = list.filter { it.id in selected }.map { it.id }
                            vm.work(tr("Merging...", "মার্জ হচ্ছে..."), { Repo.mergeDocs(ids, Repo.defaultName("Merged")) }, { d -> selected = emptySet(); vm.push(Screen.Doc(d.id)) })
                        }) { Icon(Icons.Default.CallMerge, null) }
                        IconButton({ showMove = true }) { Icon(Icons.Default.DriveFileMove, null) }
                        IconButton({ confirmDelete = true }) { Icon(Icons.Default.Delete, null) }
                    }
                )
            } else if (searching) {
                TopAppBar(
                    title = {
                        OutlinedTextField(query, { query = it }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                            placeholder = { Text(tr("Search name or text...", "নাম বা লেখা খুঁজুন...")) })
                    },
                    navigationIcon = { IconButton({ searching = false; query = "" }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } }
                )
            } else {
                TopAppBar(
                    title = { Text("Doc Scanner BD", fontWeight = FontWeight.Bold) },
                    actions = {
                        IconButton({ searching = true }) { Icon(Icons.Default.Search, null) }
                        IconButton({ Prefs.gridView = !Prefs.gridView; Prefs.save() }) {
                            Icon(if (Prefs.gridView) Icons.Default.ViewList else Icons.Default.GridView, null)
                        }
                        Box {
                            IconButton({ showSort = true }) { Icon(Icons.Default.Sort, null) }
                            DropdownMenu(showSort, { showSort = false }) {
                                listOf(tr("Last modified", "সর্বশেষ পরিবর্তন"), tr("Name", "নাম"), tr("Date created", "তৈরির তারিখ")).forEachIndexed { i, s ->
                                    DropdownMenuItem({ Text(s) }, { Prefs.sort = i; Prefs.save(); showSort = false },
                                        leadingIcon = { if (Prefs.sort == i) Icon(Icons.Default.Check, null) })
                                }
                            }
                        }
                        IconButton({ vm.push(Screen.Trash) }) { Icon(Icons.Default.DeleteSweep, null) }
                    }
                )
            }
        },
        floatingActionButton = {
            if (!selecting) Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SmallFloatingActionButton(onClick = onImport, containerColor = MaterialTheme.colorScheme.secondary) { Icon(Icons.Default.Image, null) }
                ExtendedFloatingActionButton(
                    onClick = smartScan,
                    icon = { Icon(Icons.Default.AutoAwesome, null) },
                    text = { Text(tr("Smart scan", "স্মার্ট স্ক্যান")) },
                    containerColor = MaterialTheme.colorScheme.tertiaryContainer
                )
                ExtendedFloatingActionButton(
                    onClick = { vm.push(Screen.Camera(ScanMode.SINGLE, null)) },
                    icon = { Icon(Icons.Default.CameraAlt, null) },
                    text = { Text(tr("Scan", "স্ক্যান")) }
                )
            }
        }
    ) { pad ->
        Column(Modifier.padding(pad)) {
            LazyRow(contentPadding = PaddingValues(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                item { FilterChip(folder == "", { folder = "" }, { Text(tr("All", "সব")) }) }
                item { FilterChip(folder == "*", { folder = "*" }, { Text(tr("Starred", "স্টার")) }, leadingIcon = { Icon(Icons.Default.Star, null, Modifier.size(16.dp)) }) }
                items(folders) { f ->
                    Box {
                        FilterChip(folder == f.id, { folder = f.id }, { Text(f.name) },
                            leadingIcon = { Icon(Icons.Default.Folder, null, Modifier.size(16.dp)) },
                            modifier = Modifier.combinedClickable(onClick = { folder = f.id }, onLongClick = { folderMenu = f }))
                    }
                }
                item { AssistChip({ showNewFolder = true }, { Text(tr("New folder", "নতুন ফোল্ডার")) }, leadingIcon = { Icon(Icons.Default.CreateNewFolder, null, Modifier.size(16.dp)) }) }
            }
            if (list.isEmpty()) {
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Icon(Icons.Outlined.DocumentScanner, null, Modifier.size(84.dp), tint = MaterialTheme.colorScheme.primary.copy(alpha = .5f))
                    Spacer(Modifier.height(10.dp))
                    Text(tr("No documents yet", "এখনো কোনো ডকুমেন্ট নেই"), style = MaterialTheme.typography.titleMedium)
                    Text(tr("Tap Scan to begin", "শুরু করতে স্ক্যান চাপুন"), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                fun open(d: DocM) {
                    if (selecting) { selected = if (d.id in selected) selected - d.id else selected + d.id }
                    else if (d.locked && Prefs.hasPin) pinFor = d
                    else vm.push(Screen.Doc(d.id))
                }
                fun toggle(d: DocM) { selected = if (d.id in selected) selected - d.id else selected + d.id }
                if (Prefs.gridView) {
                    LazyVerticalGrid(GridCells.Adaptive(160.dp), contentPadding = PaddingValues(12.dp, 8.dp, 12.dp, 150.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(list, key = { it.id }) { d -> DocCard(d, d.id in selected, { open(d) }, { toggle(d) }) }
                    }
                } else {
                    LazyColumn(contentPadding = PaddingValues(12.dp, 8.dp, 12.dp, 150.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        items(list, key = { it.id }) { d -> DocRow(d, d.id in selected, { open(d) }, { toggle(d) }) }
                    }
                }
            }
        }
    }

    if (showNewFolder) TextPromptDialog(tr("New folder", "নতুন ফোল্ডার"), "", { showNewFolder = false }) { Repo.addFolder(it); showNewFolder = false }
    folderMenu?.let { f ->
        var rename by remember { mutableStateOf(false) }
        if (rename) TextPromptDialog(tr("Rename folder", "ফোল্ডারের নাম"), f.name, { folderMenu = null }) { Repo.renameFolder(f.id, it); folderMenu = null }
        else AlertDialog(onDismissRequest = { folderMenu = null }, title = { Text(f.name) },
            text = { Text(tr("Folder options", "ফোল্ডার অপশন")) },
            confirmButton = { TextButton({ rename = true }) { Text(tr("Rename", "নাম বদলান")) } },
            dismissButton = { TextButton({ Repo.deleteFolder(f.id); if (folder == f.id) folder = ""; folderMenu = null }) { Text(tr("Delete", "মুছুন")) } })
    }
    if (showMove) AlertDialog(onDismissRequest = { showMove = false }, title = { Text(tr("Move to folder", "ফোল্ডারে সরান")) },
        text = {
            Column {
                TextButton({ Repo.moveToFolder(selected, ""); selected = emptySet(); showMove = false }) { Text(tr("No folder", "কোনো ফোল্ডার নয়")) }
                folders.forEach { f -> TextButton({ Repo.moveToFolder(selected, f.id); selected = emptySet(); showMove = false }) { Text(f.name) } }
            }
        }, confirmButton = {}, dismissButton = { TextButton({ showMove = false }) { Text(tr("Cancel", "বাতিল")) } })
    if (confirmDelete) AlertDialog(onDismissRequest = { confirmDelete = false },
        title = { Text(tr("Move to trash?", "ট্র্যাশে পাঠাবেন?")) },
        text = { Text(tr("You can restore them within 30 days.", "৩০ দিনের মধ্যে ফিরিয়ে আনতে পারবেন।")) },
        confirmButton = { TextButton({ Repo.trash(selected); selected = emptySet(); confirmDelete = false }) { Text(tr("Delete", "মুছুন")) } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text(tr("Cancel", "বাতিল")) } })
    pinFor?.let { d -> PinDialog({ pinFor = null }) { pinFor = null; vm.push(Screen.Doc(d.id)) } }
}

@Composable
fun BackHandlerCompat(enabled: Boolean, onBack: () -> Unit) = androidx.activity.compose.BackHandler(enabled, onBack)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DocCard(d: DocM, sel: Boolean, onClick: () -> Unit, onLong: () -> Unit) {
    Card(
        Modifier.combinedClickable(onClick = onClick, onLongClick = onLong),
        colors = CardDefaults.cardColors(containerColor = if (sel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface),
        elevation = CardDefaults.cardElevation(2.dp)
    ) {
        Column(Modifier.padding(8.dp)) {
            Box(Modifier.fillMaxWidth().aspectRatio(0.78f).clip(RoundedCornerShape(8.dp)).background(Color(0xFFE9EEF0))) {
                val p = d.pages.firstOrNull()
                if (p != null && !d.locked) AsyncImage(Repo.thumbFile(d.id, p), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
                if (d.locked) Icon(Icons.Default.Lock, null, Modifier.align(Alignment.Center).size(40.dp), tint = Color.Gray)
                Box(Modifier.align(Alignment.BottomEnd).padding(6.dp).clip(RoundedCornerShape(10.dp)).background(Color(0x99000000)).padding(horizontal = 7.dp, vertical = 2.dp)) {
                    Text("${d.pages.size}", color = Color.White, fontSize = 12.sp)
                }
                if (sel) Icon(Icons.Default.CheckCircle, null, Modifier.align(Alignment.TopStart).padding(6.dp), tint = MaterialTheme.colorScheme.primary)
                if (d.starred) Icon(Icons.Default.Star, null, Modifier.align(Alignment.TopEnd).padding(6.dp), tint = Color(0xFFFFB300))
            }
            Spacer(Modifier.height(6.dp))
            Text(d.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium, fontSize = 14.sp)
            Text(dateFmt.format(Date(d.modified)), fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun DocRow(d: DocM, sel: Boolean, onClick: () -> Unit, onLong: () -> Unit) {
    Card(
        Modifier.fillMaxWidth().combinedClickable(onClick = onClick, onLongClick = onLong),
        colors = CardDefaults.cardColors(containerColor = if (sel) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surface)
    ) {
        Row(Modifier.padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(56.dp, 72.dp).clip(RoundedCornerShape(6.dp)).background(Color(0xFFE9EEF0))) {
                val p = d.pages.firstOrNull()
                if (p != null && !d.locked) AsyncImage(Repo.thumbFile(d.id, p), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop, alignment = Alignment.TopCenter)
                if (d.locked) Icon(Icons.Default.Lock, null, Modifier.align(Alignment.Center), tint = Color.Gray)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(d.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                Text(dateFmt.format(Date(d.modified)) + "  •  " + tr("${d.pages.size} pages", "${d.pages.size} পৃষ্ঠা"),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (d.starred) Icon(Icons.Default.Star, null, tint = Color(0xFFFFB300))
            if (sel) Icon(Icons.Default.CheckCircle, null, tint = MaterialTheme.colorScheme.primary)
        }
    }
}

// ================================================================ tools tab

private data class Tool(val icon: ImageVector, val en: String, val bn: String, val run: () -> Unit)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ToolsTab(vm: AppVM, onImages: () -> Unit, onPdf: (String) -> Unit) {
    val scan = listOf(
        Tool(Icons.Default.CameraAlt, "Scan document", "ডকুমেন্ট স্ক্যান") { vm.push(Screen.Camera(ScanMode.SINGLE, null)) },
        Tool(Icons.Default.PhotoLibrary, "Batch scan", "ব্যাচ স্ক্যান") { vm.push(Screen.Camera(ScanMode.BATCH, null)) },
        Tool(Icons.Default.Badge, "ID card (2 sides)", "আইডি কার্ড (দুই পাশ)") { vm.push(Screen.Camera(ScanMode.ID_CARD, null)) },
        Tool(Icons.Default.Book, "Passport / ID page", "পাসপোর্ট / আইডি পৃষ্ঠা") { vm.push(Screen.Camera(ScanMode.PASSPORT, null)) },
        Tool(Icons.Default.MenuBook, "Book scan (2 pages)", "বই স্ক্যান (২ পৃষ্ঠা)") { vm.push(Screen.Camera(ScanMode.BOOK, null)) },
        Tool(Icons.Default.TextFields, "Image to text (OCR)", "ছবি থেকে লেখা (OCR)") { vm.push(Screen.Camera(ScanMode.TEXT, null)) },
        Tool(Icons.Default.QrCodeScanner, "QR / barcode", "কিউআর / বারকোড") { vm.push(Screen.Camera(ScanMode.QR, null)) }
    )
    val import = listOf(
        Tool(Icons.Default.Image, "Import images", "গ্যালারি থেকে ছবি") { onImages() },
        Tool(Icons.Default.PictureAsPdf, "Import PDF", "পিডিএফ ইমপোর্ট") { onPdf("import") },
        Tool(Icons.Default.CallMerge, "Merge PDFs", "পিডিএফ মার্জ") { onPdf("import") },
        Tool(Icons.Default.Compress, "Compress PDF", "পিডিএফ ছোট করুন") { onPdf("compress") },
        Tool(Icons.Default.Lock, "Password-protect PDF", "পিডিএফে পাসওয়ার্ড") { onPdf("protect") }
    )
    Scaffold(containerColor = MaterialTheme.colorScheme.background, topBar = { TopAppBar(title = { Text(tr("Tools", "টুলস"), fontWeight = FontWeight.Bold) }) }) { pad ->
        LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            item { Text(tr("Scan", "স্ক্যান"), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary) }
            items(scan) { ToolRow(it) }
            item { Spacer(Modifier.height(8.dp)); Text(tr("Import & convert", "ইমপোর্ট ও কনভার্ট"), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary) }
            items(import) { ToolRow(it) }
            item {
                Spacer(Modifier.height(8.dp))
                Text(tr("Inside a document you can also: crop, filter, rotate, adjust, annotate, sign, watermark, run OCR, reorder pages and export as PDF / JPG / TXT / Word.",
                    "ডকুমেন্টের ভেতরে আরও পাবেন: ক্রপ, ফিল্টার, রোটেট, অ্যাডজাস্ট, মার্কআপ, সিগনেচার, ওয়াটারমার্ক, OCR, পৃষ্ঠা সাজানো এবং PDF / JPG / TXT / Word এক্সপোর্ট।"),
                    fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun ToolRow(t: Tool) {
    Card(Modifier.fillMaxWidth().clickable { t.run() }, colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primaryContainer), contentAlignment = Alignment.Center) {
                Icon(t.icon, null, tint = MaterialTheme.colorScheme.primary)
            }
            Spacer(Modifier.width(14.dp))
            Text(tr(t.en, t.bn), fontWeight = FontWeight.Medium)
        }
    }
}

// ============================================================== small shared

@Composable
fun TextPromptDialog(title: String, initial: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var t by remember { mutableStateOf(initial) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) },
        text = { OutlinedTextField(t, { t = it }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton({ if (t.isNotBlank()) onOk(t.trim()) }) { Text(tr("OK", "ঠিক আছে")) } },
        dismissButton = { TextButton(onDismiss) { Text(tr("Cancel", "বাতিল")) } })
}

@Composable
fun PinDialog(onDismiss: () -> Unit, onOk: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    var err by remember { mutableStateOf(false) }
    AlertDialog(onDismissRequest = onDismiss, title = { Text(tr("Enter PIN", "পিন দিন")) },
        text = {
            OutlinedTextField(pin, { if (it.length <= 6 && it.all(Char::isDigit)) { pin = it; err = false } }, singleLine = true,
                isError = err, label = { Text(if (err) tr("Wrong PIN", "ভুল পিন") else "PIN") },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword),
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
        },
        confirmButton = { TextButton({ if (Prefs.checkPin(pin)) onOk() else err = true }) { Text(tr("OK", "ঠিক আছে")) } },
        dismissButton = { TextButton(onDismiss) { Text(tr("Cancel", "বাতিল")) } })
}

@Composable
fun PinScreen(onOk: () -> Unit) {
    var pin by remember { mutableStateOf("") }
    var err by remember { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Icon(Icons.Default.Lock, null, Modifier.size(56.dp), tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.height(12.dp))
            Text(tr("Enter PIN to open", "খুলতে পিন দিন"), style = MaterialTheme.typography.titleLarge)
            Spacer(Modifier.height(16.dp))
            OutlinedTextField(pin, {
                if (it.length <= 6 && it.all(Char::isDigit)) {
                    pin = it; err = false
                    if (Prefs.checkPin(it)) onOk()
                }
            }, singleLine = true, isError = err, label = { Text("PIN") },
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword),
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
        }
    }
}

// ================================================================= trash

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashScreen(vm: AppVM) {
    val docs by Repo.docs.collectAsState()
    val list = docs.filter { it.trashedAt > 0 }.sortedByDescending { it.trashedAt }
    Scaffold(topBar = {
        TopAppBar(title = { Text(tr("Trash", "ট্র্যাশ")) },
            navigationIcon = { IconButton({ vm.pop() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } },
            actions = { if (list.isNotEmpty()) TextButton({ vm.quiet({ Repo.emptyTrash() }) }) { Text(tr("Empty", "খালি করুন")) } })
    }) { pad ->
        if (list.isEmpty()) Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) { Text(tr("Trash is empty", "ট্র্যাশ খালি")) }
        else LazyColumn(Modifier.padding(pad), contentPadding = PaddingValues(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(list, key = { it.id }) { d ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(d.name, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.Medium)
                            Text(tr("${d.pages.size} pages", "${d.pages.size} পৃষ্ঠা"), fontSize = 12.sp)
                        }
                        IconButton({ Repo.restore(setOf(d.id)) }) { Icon(Icons.Default.Restore, null) }
                        IconButton({ vm.quiet({ Repo.deleteForever(d.id) }) }) { Icon(Icons.Default.DeleteForever, null) }
                    }
                }
            }
        }
    }
}

// ============================================================== settings

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(vm: AppVM) {
    Scaffold(topBar = {
        TopAppBar(title = { Text(tr("Settings", "সেটিংস")) }, navigationIcon = { IconButton({ vm.pop() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) } })
    }) { pad -> Box(Modifier.padding(pad)) { SettingsContent(vm) } }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsContent(vm: AppVM) {
    var pinDialog by remember { mutableStateOf(false) }
    var newPin by remember { mutableStateOf("") }
    LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        item { Text(tr("Settings", "সেটিংস"), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold) }
        item {
            SettingGroup(tr("Language", "ভাষা")) {
                ChipRow(listOf("bn" to "বাংলা", "en" to "English"), Prefs.lang) { Prefs.lang = it; Prefs.save() }
            }
        }
        item {
            SettingGroup(tr("Theme", "থিম")) {
                ChipRow(listOf("system" to tr("System", "সিস্টেম"), "light" to tr("Light", "লাইট"), "dark" to tr("Dark", "ডার্ক")), Prefs.theme) { Prefs.theme = it; Prefs.save() }
            }
        }
        item {
            SettingGroup(tr("Default filter for new scans", "নতুন স্ক্যানের ডিফল্ট ফিল্টার")) {
                ChipRow(Filt.values().map { it.name to tr(it.en, it.bn) }, Prefs.defFilter.name) { Prefs.defFilter = Filt.valueOf(it); Prefs.save() }
            }
        }
        item {
            SettingGroup(tr("Default PDF page size", "ডিফল্ট পিডিএফ পেজ সাইজ")) {
                ChipRow(PageSize.values().map { it.name to tr(it.en, it.bn) }, Prefs.defSize.name) { Prefs.defSize = PageSize.valueOf(it); Prefs.save() }
            }
        }
        item {
            SettingGroup(tr("Default PDF quality", "ডিফল্ট পিডিএফ কোয়ালিটি")) {
                ChipRow(Quality.values().map { it.name to tr(it.en, it.bn) }, Prefs.defQuality.name) { Prefs.defQuality = Quality.valueOf(it); Prefs.save() }
            }
        }
        item {
            SettingGroup(tr("OCR language", "OCR ভাষা")) {
                ChipRow(listOf("ben+eng" to tr("Bangla + English", "বাংলা + ইংরেজি"), "ben" to "বাংলা", "eng" to "English"), Prefs.ocrLang) { Prefs.ocrLang = it; Prefs.save() }
            }
        }
        item {
            SettingGroup(tr("Camera", "ক্যামেরা")) {
                SwitchRow(tr("Auto-detect page edges", "পৃষ্ঠার কিনারা অটো ডিটেক্ট"), Prefs.autoCrop) { Prefs.autoCrop = it; Prefs.save() }
                SwitchRow(tr("Show crop preview after each scan (Next returns to camera)", "প্রতি স্ক্যানের পর ক্রপ প্রিভিউ দেখান (Next চাপলে ক্যামেরায় ফেরে)"), Prefs.cropAfter) { Prefs.cropAfter = it; Prefs.save() }
                SwitchRow(tr("Show grid", "গ্রিড দেখান"), Prefs.grid) { Prefs.grid = it; Prefs.save() }
            }
        }
        item {
            SettingGroup(tr("Security", "নিরাপত্তা")) {
                if (Prefs.hasPin) {
                    Text(tr("App lock is ON", "অ্যাপ লক চালু"), color = MaterialTheme.colorScheme.primary)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({ pinDialog = true }) { Text(tr("Change PIN", "পিন বদলান")) }
                        OutlinedButton({ Prefs.setPin("") }) { Text(tr("Turn off", "বন্ধ করুন")) }
                    }
                } else OutlinedButton({ pinDialog = true }) { Text(tr("Set app PIN lock", "অ্যাপ পিন লক সেট করুন")) }
                Text(tr("Documents can also be locked individually from the document menu.", "ডকুমেন্ট মেনু থেকে আলাদা ডকুমেন্টও লক করা যায়।"), fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            Text(tr("Doc Scanner BD 2.0 — works fully offline. Your files never leave the phone unless you share them.",
                "Doc Scanner BD ২.০ — পুরোপুরি অফলাইনে চলে। আপনি শেয়ার না করলে ফাইল ফোনের বাইরে যায় না।"),
                fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(80.dp))
        }
    }
    if (pinDialog) AlertDialog(onDismissRequest = { pinDialog = false; newPin = "" }, title = { Text(tr("Set PIN (4-6 digits)", "পিন সেট করুন (৪-৬ সংখ্যা)")) },
        text = {
            OutlinedTextField(newPin, { if (it.length <= 6 && it.all(Char::isDigit)) newPin = it }, singleLine = true,
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.NumberPassword),
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation())
        },
        confirmButton = { TextButton({ if (newPin.length >= 4) { Prefs.setPin(newPin); pinDialog = false; newPin = "" } }) { Text(tr("Save", "সেভ")) } },
        dismissButton = { TextButton({ pinDialog = false; newPin = "" }) { Text(tr("Cancel", "বাতিল")) } })
}

@Composable
private fun SettingGroup(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, fontWeight = FontWeight.SemiBold)
            content()
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ChipRow(items: List<Pair<String, String>>, selected: String, onSel: (String) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        items.forEach { (k, label) -> FilterChip(selected == k, { onSel(k) }, { Text(label) }) }
    }
}

@Composable
fun SwitchRow(label: String, v: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), fontSize = 14.sp)
        Switch(v, onChange)
    }
}
