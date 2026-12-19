package ma.ensa.atlas.androidapp

import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.material.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import ma.ensa.atlas.AccountStore
import ma.ensa.atlas.Invite
import ma.ensa.atlas.Pairing
import ma.ensa.atlas.ui.*
import java.io.IOException

class ChatModel : ViewModel() {
    private val main = Handler(Looper.getMainLooper())
    val session = Session({ action -> main.post { action() } }, ::androidPhotoPreview)
    val access = LocalAccess()
    var pickingForSession = 0
    var photoToSave: Photo? = null
    override fun onCleared() { session.dispose() }
}

class MainActivity : ComponentActivity() {
    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        enableEdgeToEdge()
        val model = ViewModelProvider(this)[ChatModel::class.java]
        setContent { PhoneApp(model) }
    }
}
private fun androidPhotoPreview(bytes: ByteArray): ImageBitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("Could not read this photo.")
    val options = BitmapFactory.Options().apply {
        inSampleSize = previewSample(bounds.outWidth, bounds.outHeight)
    }
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)?.asImageBitmap()
        ?: throw IOException("Could not read this photo.")
}

@Composable private fun PhoneApp(model: ChatModel) {
    val session = model.session
    val context = LocalContext.current
    val resolver = context.contentResolver
    val accounts = remember(context) {
        AccountStore(context.noBackupFilesDir.toPath().resolve("accounts"))
    }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) {
            session.loadPhoto(model.pickingForSession) {
                resolver.openInputStream(uri)?.use { it.readPhoto() }
                    ?: throw IOException("Could not open the selected photo.")
            }
        }
    }
    val saver = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val photo = model.photoToSave
        model.photoToSave = null
        val uri = result.data?.data
        if (result.resultCode == Activity.RESULT_OK && photo != null && uri != null) {
            session.savePhoto {
                val output = resolver.openOutputStream(uri, "w")
                    ?: throw IOException("Could not open the save location.")
                output.use { it.write(photo.bytes) }
            }
        }
    }
    Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).imePadding()) {
        Frame(session, model.access, accounts, "Android", "Windows PC", pickPhoto = {
            model.pickingForSession = session.sessionId
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        }, savePhoto = { photo ->
            model.photoToSave = photo
            saver.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                type = photo.format.mime
                addCategory(Intent.CATEGORY_OPENABLE)
                putExtra(Intent.EXTRA_TITLE, photo.fileName)
            })
        }) { PhonePanel(session) }
    }
}

@Composable private fun PhonePanel(session: Session) {
    val scanner = rememberLauncherForActivityResult(ScanContract()) { result ->
        val value = result.contents
        if (value != null) {
            val invitation = runCatching { Invite.parse(value) }
            invitation.onSuccess { parsed -> session.begin { job -> Pairing.join(parsed, job.track) } }
            invitation.onFailure { session.note("Scan a new invitation from AtlasLink on Windows.") }
        } else session.note("Scan cancelled. Allow camera access to scan a PC invitation.")
    }
    Title("Pair with Windows")
    if (session.phase == Phase.CONNECTING) {
        LinearProgressIndicator()
        Hint("Checking the PC’s certificate and invitation…")
        OutlinedButton(onClick = { session.stop() }) { Text("Cancel") }
    } else {
        Hint("On your PC, open AtlasLink and choose Create invitation. Keep both devices on the same Wi-Fi or hotspot.")
        Action("Scan invitation") {
            scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE)
                .setOrientationLocked(false).setBeepEnabled(false).setPrompt("Scan the invitation on your PC"))
        }
    }
}
