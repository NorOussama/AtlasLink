package ma.ensa.atlas.ui

import androidx.compose.ui.graphics.ImageBitmap
import ma.ensa.atlas.Channel
import ma.ensa.atlas.PhotoFormat
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream

data class Photo(val bytes: ByteArray, val format: PhotoFormat, val preview: ImageBitmap) {
    val fileName: String get() = "AtlasLink-photo." + format.extension
}

internal const val PREVIEW_EDGE = 1024

internal fun previewSample(width: Int, height: Int): Int {
    if (width !in 1..16384 || height !in 1..16384 || width.toLong() * height > 70_000_000) {
        throw IOException("Choose a photo under 70 megapixels and 16,384 pixels per side.")
    }
    var sample = 1
    while (maxOf(width, height) > PREVIEW_EDGE * sample) sample *= 2
    return sample
}

internal fun InputStream.readPhoto(): ByteArray {
    val output = ByteArrayOutputStream()
    val buffer = ByteArray(64 * 1024)
    while (true) {
        val count = read(buffer)
        if (count == -1) return output.toByteArray()
        if (output.size() + count > Channel.MAX_PHOTO_BYTES) throw IOException("Choose a photo up to 8 MiB.")
        output.write(buffer, 0, count)
    }
}
