package io.github.zhan9san.kite

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import androidx.core.content.FileProvider
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The kinds of picture the daemon sends. */
enum class PictureFormat(val mime: String, val extension: String) {
    Png("image/png", "png"),
    Jpeg("image/jpeg", "jpg"),
    Gif("image/gif", "gif"),
    Webp("image/webp", "webp"),
}

/** The format of a picture, from its first bytes; null when it is none that Kite shows. */
fun pictureFormat(bytes: ByteArray): PictureFormat? {
    fun has(at: Int, text: String) = bytes.size >= at + text.length && text.indices.all { bytes[at + it] == text[it].code.toByte() }
    return when {
        has(0, "\u0089PNG") -> PictureFormat.Png
        has(0, "\u00FF\u00D8\u00FF") -> PictureFormat.Jpeg
        has(0, "GIF8") -> PictureFormat.Gif
        has(0, "RIFF") && has(8, "WEBP") -> PictureFormat.Webp
        else -> null
    }
}

/** A file name such as "Kite-20261227-140512-123.png". */
fun pictureName(format: PictureFormat, time: LocalDateTime): String =
    "Kite-${DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss-SSS", Locale.ROOT).format(time)}.${format.extension}"

private fun formatOf(bytes: ByteArray) = pictureFormat(bytes) ?: throw IOException("Not a picture")

/** How long another app can still read a picture shared with it. */
private const val SHARED_MILLIS = 24 * 60 * 60 * 1000L

/**
 * An intent that offers a picture to other apps. They read it from a copy in the
 * app's cache, which a later share deletes once it is a day old.
 */
fun shareIntent(context: Context, bytes: ByteArray): Intent {
    val format = formatOf(bytes)
    val folder = File(context.cacheDir, "shared").apply { mkdirs() }
    val old = System.currentTimeMillis() - SHARED_MILLIS
    folder.listFiles()?.filter { it.lastModified() < old }?.forEach { it.delete() }
    val file = File(folder, pictureName(format, LocalDateTime.now())).apply { writeBytes(bytes) }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND).apply {
        type = format.mime
        putExtra(Intent.EXTRA_STREAM, uri)
        // Lets the share sheet itself show a preview.
        clipData = ClipData.newRawUri(null, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return Intent.createChooser(send, null)
}

/** Whether saving first needs the storage permission, as it does before Android 10. */
val savingNeedsPermission = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q

/** Saves a picture to Pictures/Kite, where the gallery shows it. */
fun savePicture(context: Context, bytes: ByteArray) {
    val format = formatOf(bytes)
    val name = pictureName(format, LocalDateTime.now())
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) saveToMediaStore(context, bytes, format, name) else saveToFolder(context, bytes, format, name)
}

@RequiresApi(Build.VERSION_CODES.Q)
private fun saveToMediaStore(context: Context, bytes: ByteArray, format: PictureFormat, name: String) {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
        put(MediaStore.MediaColumns.MIME_TYPE, format.mime)
        put(MediaStore.MediaColumns.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Kite")
        // Hidden from other apps until it is whole.
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri: Uri = resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
        ?: throw IOException("The gallery did not take the picture")
    try {
        (resolver.openOutputStream(uri) ?: throw IOException("The gallery did not take the picture")).use { it.write(bytes) }
        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
    } catch (error: Exception) {
        resolver.delete(uri, null, null)
        throw error
    }
}

@Suppress("DEPRECATION") // The only way before Android 10.
private fun saveToFolder(context: Context, bytes: ByteArray, format: PictureFormat, name: String) {
    val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "Kite")
    if (!folder.isDirectory && !folder.mkdirs()) throw IOException("Could not create ${folder.path}")
    val file = File(folder, name)
    try {
        file.writeBytes(bytes)
    } catch (error: IOException) {
        file.delete()
        throw error
    }
    MediaScannerConnection.scanFile(context, arrayOf(file.path), arrayOf(format.mime), null)
}
