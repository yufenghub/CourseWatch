package com.owc.phone

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import java.io.File
import java.io.FileNotFoundException

/**
 * Private ContentProvider exposing temporary camera capture targets under cacheDir/camera_capture/.
 * Allows launching the native system camera via ACTION_IMAGE_CAPTURE + EXTRA_OUTPUT without any
 * third-party FileProvider dependency or external storage permission.
 */
class CoursePhotoProvider : ContentProvider() {
    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String = "image/jpeg"

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        val file = resolveFile(uri) ?: return null
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val names = ArrayList<String>(cols.size)
        val values = ArrayList<Any?>(cols.size)
        for (col in cols) {
            when (col) {
                OpenableColumns.DISPLAY_NAME -> {
                    names.add(OpenableColumns.DISPLAY_NAME)
                    values.add(file.name)
                }
                OpenableColumns.SIZE -> {
                    names.add(OpenableColumns.SIZE)
                    values.add(if (file.exists()) file.length() else 0L)
                }
            }
        }
        return MatrixCursor(names.toTypedArray(), 1).apply { addRow(values.toTypedArray()) }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val file = resolveFile(uri) ?: throw FileNotFoundException("Invalid photo capture URI: $uri")
        file.parentFile?.mkdirs()
        val pfdMode = ParcelFileDescriptor.parseMode(mode)
        if ((pfdMode and ParcelFileDescriptor.MODE_WRITE_ONLY) != 0 ||
            (pfdMode and ParcelFileDescriptor.MODE_READ_WRITE) != 0
        ) {
            if (!file.exists()) file.createNewFile()
        }
        return ParcelFileDescriptor.open(file, pfdMode)
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int {
        val file = resolveFile(uri) ?: return 0
        return if (file.exists() && file.delete()) 1 else 0
    }

    private fun resolveFile(uri: Uri): File? {
        val ctx = context ?: return null
        val segments = uri.pathSegments
        if (segments.size != 2 || segments[0] != PATH_SEGMENT) return null
        val name = segments[1]
        if (name.isBlank() || name.contains('/') || name.contains('\\') || name.contains("..")) return null
        val dir = captureDir(ctx)
        val file = File(dir, name)
        return if (file.canonicalFile.parentFile == dir.canonicalFile) file else null
    }

    companion object {
        private const val PATH_SEGMENT = "capture"

        fun authority(context: Context): String = "${context.packageName}.photo_provider"

        fun captureDir(context: Context): File = File(context.cacheDir, "camera_capture").apply { mkdirs() }

        fun uriForCaptureFile(context: Context, fileName: String): Uri =
            Uri.Builder()
                .scheme("content")
                .authority(authority(context))
                .appendPath(PATH_SEGMENT)
                .appendPath(fileName)
                .build()
    }
}
