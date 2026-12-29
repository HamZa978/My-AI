package krd.kurdishai

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.util.Base64
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.FileOutputStream
import java.io.InputStream

/** Photos: shrink, fix rotation, save, and encode for Claude. */
object Images {

    /**
     * Reads a photo from [open] (called up to three times), fixes its rotation, shrinks it to at most [max] px
     * and saves it as a JPEG in the app's private photos folder.
     */
    fun prepare(ctx: Context, max: Int = 1568, open: () -> InputStream?): File? = try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        open()?.use { BitmapFactory.decodeStream(it, null, bounds) }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            null
        } else {
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= max || bounds.outHeight / (sample * 2) >= max) sample *= 2
            val opts = BitmapFactory.Options().apply { inSampleSize = sample }
            val src = open()?.use { BitmapFactory.decodeStream(it, null, opts) }
            if (src == null) {
                null
            } else {
                val orientation = try {
                    open()?.use { ExifInterface(it).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL) }
                } catch (e: Exception) {
                    null
                } ?: ExifInterface.ORIENTATION_NORMAL
                val degrees = when (orientation) {
                    ExifInterface.ORIENTATION_ROTATE_90 -> 90f
                    ExifInterface.ORIENTATION_ROTATE_180 -> 180f
                    ExifInterface.ORIENTATION_ROTATE_270 -> 270f
                    else -> 0f
                }
                val scale = minOf(1f, max.toFloat() / maxOf(src.width, src.height))
                val bmp = if (scale < 1f || degrees != 0f) {
                    val m = Matrix()
                    if (scale < 1f) m.postScale(scale, scale)
                    if (degrees != 0f) m.postRotate(degrees)
                    Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
                } else src
                val f = File(Store.photoDir(ctx), "img_${System.currentTimeMillis()}.jpg")
                FileOutputStream(f).use { bmp.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                if (bmp !== src) src.recycle()
                bmp.recycle()
                f
            }
        }
    } catch (e: Exception) {
        null
    } catch (e: OutOfMemoryError) {
        null
    }

    fun base64(path: String): String? = try {
        Base64.encodeToString(File(path).readBytes(), Base64.NO_WRAP)
    } catch (e: Exception) {
        null
    }

    /** JPEG of [bmp] shrunk to at most [max] px; returns (base64, long edge in px). */
    fun jpegBase64(bmp: Bitmap, max: Int): Pair<String, Int> {
        val long = maxOf(bmp.width, bmp.height)
        val s = if (long > max) max.toFloat() / long else 1f
        val small = if (s < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * s).toInt(), (bmp.height * s).toInt(), true) else bmp
        val out = ByteArrayOutputStream()
        small.compress(Bitmap.CompressFormat.JPEG, 80, out)
        val edge = maxOf(small.width, small.height)
        if (small !== bmp) small.recycle()
        return Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP) to edge
    }

    /** Small preview for the chat. */
    fun thumb(path: String, px: Int): Bitmap? = try {
        val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, b)
        var sample = 1
        while (b.outWidth / (sample * 2) >= px && b.outHeight / (sample * 2) >= px) sample *= 2
        BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
    } catch (e: Exception) {
        null
    }
}

/**
 * Lets the camera app write the photo straight into this app's private folder
 * (content://krd.kurdishai.photos/<name>). Not exported; access is granted per photo.
 */
class PhotoProvider : ContentProvider() {
    companion object {
        const val AUTHORITY = "krd.kurdishai.photos"
        fun uriFor(f: File): Uri = Uri.parse("content://$AUTHORITY/" + f.name)
    }

    private fun fileFor(uri: Uri): File {
        val name = uri.lastPathSegment ?: throw FileNotFoundException()
        if (!name.matches(Regex("[A-Za-z0-9_.-]+"))) throw FileNotFoundException()
        val ctx = context ?: throw FileNotFoundException()
        return File(Store.photoDir(ctx), name)
    }

    override fun onCreate(): Boolean = true

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor =
        ParcelFileDescriptor.open(fileFor(uri), ParcelFileDescriptor.parseMode(mode))

    override fun getType(uri: Uri): String = "image/jpeg"

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, selectionArgs: Array<out String>?, sortOrder: String?): Cursor {
        val f = fileFor(uri)
        val c = MatrixCursor(arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE))
        c.addRow(arrayOf<Any>(f.name, f.length()))
        return c
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
}
