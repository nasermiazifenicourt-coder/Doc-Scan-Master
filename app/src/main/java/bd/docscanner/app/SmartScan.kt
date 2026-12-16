package bd.docscanner.app

import android.app.Activity
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult

/**
 * "Smart scan": Google's on-device ML Kit Document Scanner (trained model finds the page border,
 * crops and enhances; multi-page). Results are imported into a document of this app.
 * Returns a function to start it; pass an existing docId to append pages to it.
 */
@Composable
fun rememberSmartScan(vm: AppVM, docId: String?): () -> Unit {
    val ctx = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { r ->
        if (r.resultCode != Activity.RESULT_OK) return@rememberLauncherForActivityResult
        val res = GmsDocumentScanningResult.fromActivityResultIntent(r.data) ?: return@rememberLauncherForActivityResult
        val uris: List<Uri> = res.pages?.map { it.imageUri } ?: return@rememberLauncherForActivityResult
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        vm.work(tr("Importing...", "ইমপোর্ট হচ্ছে..."), {
            Repo.importImages(uris, docId, Prefs.defFilter, false).id
        }, { id -> if (docId == null) vm.push(Screen.Doc(id, false)) })
    }
    return {
        val act = ctx as? Activity
        if (act == null) vm.toast(tr("Not available", "চালু করা যায়নি"))
        else {
            val opts = GmsDocumentScannerOptions.Builder()
                .setGalleryImportAllowed(true)
                .setPageLimit(100)
                .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
                .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
                .build()
            GmsDocumentScanning.getClient(opts).getStartScanIntent(act)
                .addOnSuccessListener { sender -> launcher.launch(IntentSenderRequest.Builder(sender).build()) }
                .addOnFailureListener { vm.toast(tr("Smart scan needs Google Play services", "স্মার্ট স্ক্যানের জন্য Google Play services দরকার")) }
        }
    }
}
