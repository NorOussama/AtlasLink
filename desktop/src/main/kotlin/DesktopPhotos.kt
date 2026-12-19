package ma.ensa.atlas.desktop

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import ma.ensa.atlas.ui.Photo
import ma.ensa.atlas.ui.Session
import ma.ensa.atlas.ui.previewSample
import ma.ensa.atlas.ui.readPhoto
import java.awt.FileDialog
import java.awt.Frame
import java.io.File
import java.io.IOException
import javax.imageio.ImageIO
import javax.imageio.stream.MemoryCacheImageInputStream

internal fun desktopPhotoPreview(bytes: ByteArray): ImageBitmap {
    return MemoryCacheImageInputStream(bytes.inputStream()).use { input ->
        val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull()
            ?: throw IOException("Could not read this photo.")
        try {
            reader.setInput(input, true, true)
            val sample = previewSample(reader.getWidth(0), reader.getHeight(0))
            val parameters = reader.defaultReadParam
            parameters.setSourceSubsampling(sample, sample, 0, 0)
            reader.read(0, parameters).toComposeImageBitmap()
        } finally {
            reader.dispose()
        }
    }
}

internal fun pickDesktopPhoto(window: Frame, session: Session) {
    val id = session.sessionId
    val file = FileDialog(window, "Choose a JPEG or PNG photo", FileDialog.LOAD).let { dialog ->
        try {
            dialog.setFilenameFilter { _, name ->
                name.substringAfterLast('.', "").lowercase() in setOf("jpg", "jpeg", "png")
            }
            dialog.isVisible = true
            dialog.file?.let { File(dialog.directory, it) }
        } finally {
            dialog.dispose()
        }
    } ?: return
    session.loadPhoto(id) {
        if (!file.isFile) throw IOException("Could not open the selected photo.")
        file.inputStream().use { it.readPhoto() }
    }
}

internal fun saveDesktopPhoto(window: Frame, session: Session, photo: Photo) {
    val file = FileDialog(window, "Save photo", FileDialog.SAVE).let { dialog ->
        try {
            dialog.file = photo.fileName
            dialog.isVisible = true
            dialog.file?.let { File(dialog.directory, it) }
        } finally {
            dialog.dispose()
        }
    } ?: return
    session.savePhoto { file.writeBytes(photo.bytes) }
}
