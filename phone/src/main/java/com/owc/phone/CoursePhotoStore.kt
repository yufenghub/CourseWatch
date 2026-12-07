package com.owc.phone

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.util.AtomicFile
import android.util.LruCache
import com.owc.shared.CourseItem
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.UUID

data class CoursePhotoEntry(
    val id: String,
    val semesterId: String,
    val courseId: String,
    val week: Int,
    val fileName: String,
    val createdAt: Long,
)

object CoursePhotoStore {
    private const val META_FILE = "course_photos.json"
    private const val MAX_LONG_EDGE = 2048
    private const val JPEG_QUALITY = 88

    private var cachedEntries: List<CoursePhotoEntry>? = null

    private val thumbCache = object : LruCache<String, Bitmap>(6 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private fun metaFile(context: Context) = AtomicFile(File(context.filesDir, META_FILE))

    fun photoDir(context: Context): File = File(context.filesDir, "course_photos").apply { mkdirs() }

    fun photoFile(context: Context, fileName: String): File = File(photoDir(context), fileName)

    @Synchronized
    fun loadAll(context: Context): List<CoursePhotoEntry> {
        cachedEntries?.let { return it }
        val entries = try {
            val raw = metaFile(context).readFully().toString(Charsets.UTF_8)
            val arr = JSONObject(raw).optJSONArray("photos") ?: JSONArray()
            val dir = photoDir(context)
            buildList {
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val id = obj.optString("id")
                    val semesterId = obj.optString("semesterId")
                    val courseId = obj.optString("courseId")
                    val week = obj.optInt("week", 0)
                    val fileName = obj.optString("fileName")
                    val createdAt = obj.optLong("createdAt", 0L)
                    if (id.isNotBlank() && semesterId.isNotBlank() && courseId.isNotBlank() &&
                        week in 1..30 && fileName.isNotBlank() && File(dir, fileName).exists()
                    ) {
                        add(CoursePhotoEntry(id, semesterId, courseId, week, fileName, createdAt))
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
        cachedEntries = entries
        return entries
    }

    @Synchronized
    private fun saveAll(context: Context, entries: List<CoursePhotoEntry>) {
        val arr = JSONArray()
        for (e in entries) {
            arr.put(JSONObject().apply {
                put("id", e.id)
                put("semesterId", e.semesterId)
                put("courseId", e.courseId)
                put("week", e.week)
                put("fileName", e.fileName)
                put("createdAt", e.createdAt)
            })
        }
        val root = JSONObject().put("photos", arr)
        val target = metaFile(context)
        val stream = target.startWrite()
        try {
            stream.write(root.toString().toByteArray(Charsets.UTF_8))
            target.finishWrite(stream)
        } catch (error: Exception) {
            target.failWrite(stream)
            throw error
        }
        cachedEntries = entries
    }

    /**
     * Resolves all course IDs belonging to the same visual class block (when mergeSameNameCourses is enabled)
     * so Today page, Week Grid, and Widgets stay 100% consistent for consecutive merged slots.
     */
    fun relatedCourseIds(
        course: CourseItem,
        allCourses: List<CourseItem>,
        mergeSameName: Boolean,
    ): Set<String> {
        if (!mergeSameName) return setOf(course.id)
        val sameDay = allCourses.filter {
            it.weekday == course.weekday &&
                it.name == course.name &&
                it.room == course.room &&
                it.weeks == course.weeks
        }.sortedBy { it.startMin }
        if (sameDay.size <= 1) return setOf(course.id)
        val groups = mutableListOf<MutableList<CourseItem>>()
        for (slot in sameDay) {
            val prev = groups.lastOrNull()?.lastOrNull()
            if (prev != null && slot.startMin - prev.endMin <= 30) {
                groups.last().add(slot)
            } else {
                groups.add(mutableListOf(slot))
            }
        }
        return groups.firstOrNull { group -> group.any { it.id == course.id } }
            ?.map { it.id }?.toSet()
            ?: setOf(course.id)
    }

    fun photosFor(
        context: Context,
        semesterId: String,
        courseIds: Collection<String>,
        week: Int,
    ): List<CoursePhotoEntry> {
        if (courseIds.isEmpty() || week !in 1..30) return emptyList()
        val idSet = if (courseIds is Set<String>) courseIds else courseIds.toSet()
        return loadAll(context)
            .filter { it.semesterId == semesterId && it.week == week && it.courseId in idSet }
            .sortedByDescending { it.createdAt }
    }

    fun photosForOccurrence(
        context: Context,
        semesterId: String,
        course: CourseItem,
        week: Int,
        allCourses: List<CourseItem>,
        mergeSameName: Boolean,
    ): List<CoursePhotoEntry> =
        photosFor(context, semesterId, relatedCourseIds(course, allCourses, mergeSameName), week)

    fun hasPhotosForOccurrence(
        context: Context,
        semesterId: String,
        course: CourseItem,
        week: Int,
        allCourses: List<CourseItem>,
        mergeSameName: Boolean,
    ): Boolean = photosForOccurrence(context, semesterId, course, week, allCourses, mergeSameName).isNotEmpty()

    fun importFromCaptureFile(
        context: Context,
        captureFile: File,
        semesterId: String,
        courseId: String,
        week: Int,
    ): CoursePhotoEntry? {
        if (!captureFile.exists() || captureFile.length() == 0L) return null
        val bitmap = decodeOrientedFile(captureFile) ?: return null
        return try {
            saveBitmapEntry(context, bitmap, semesterId, courseId, week)
        } finally {
            bitmap.recycle()
            runCatching { captureFile.delete() }
        }
    }

    fun importFromBitmap(
        context: Context,
        bitmap: Bitmap,
        semesterId: String,
        courseId: String,
        week: Int,
    ): CoursePhotoEntry = saveBitmapEntry(context, bitmap, semesterId, courseId, week)

    fun importFromUri(
        context: Context,
        uri: Uri,
        semesterId: String,
        courseId: String,
        week: Int,
    ): CoursePhotoEntry? {
        val bitmap = decodeOrientedUri(context, uri) ?: return null
        return try {
            saveBitmapEntry(context, bitmap, semesterId, courseId, week)
        } finally {
            bitmap.recycle()
        }
    }

    @Synchronized
    private fun saveBitmapEntry(
        context: Context,
        bitmap: Bitmap,
        semesterId: String,
        courseId: String,
        week: Int,
    ): CoursePhotoEntry {
        val scaled = scaleDownIfNeeded(bitmap, MAX_LONG_EDGE)
        val fileName = "${UUID.randomUUID()}.jpg"
        val outFile = photoFile(context, fileName)
        FileOutputStream(outFile).use { out ->
            scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        }
        if (scaled !== bitmap) scaled.recycle()
        val entry = CoursePhotoEntry(
            id = UUID.randomUUID().toString(),
            semesterId = semesterId,
            courseId = courseId,
            week = week.coerceIn(1, 30),
            fileName = fileName,
            createdAt = System.currentTimeMillis(),
        )
        val updated = loadAll(context) + entry
        saveAll(context, updated)
        return entry
    }

    @Synchronized
    fun copyEntries(
        context: Context,
        sources: List<CoursePhotoEntry>,
        targetSemesterId: String,
        targetCourseId: String,
        targetWeeks: Collection<Int>,
    ): Int {
        if (sources.isEmpty() || targetWeeks.isEmpty()) return 0
        val current = loadAll(context).toMutableList()
        var added = 0
        val now = System.currentTimeMillis()
        for (wk in targetWeeks.map { it.coerceIn(1, 30) }.distinct()) {
            for (src in sources) {
                val duplicate = current.any {
                    it.semesterId == targetSemesterId &&
                        it.courseId == targetCourseId &&
                        it.week == wk &&
                        it.fileName == src.fileName
                }
                if (!duplicate && photoFile(context, src.fileName).exists()) {
                    current.add(
                        CoursePhotoEntry(
                            id = UUID.randomUUID().toString(),
                            semesterId = targetSemesterId,
                            courseId = targetCourseId,
                            week = wk,
                            fileName = src.fileName,
                            createdAt = now + added,
                        ),
                    )
                    added++
                }
            }
        }
        if (added > 0) saveAll(context, current)
        return added
    }

    @Synchronized
    fun deletePhoto(context: Context, entryId: String): Boolean {
        val current = loadAll(context)
        val target = current.firstOrNull { it.id == entryId } ?: return false
        val remaining = current.filterNot { it.id == entryId }
        saveAll(context, remaining)
        if (remaining.none { it.fileName == target.fileName }) {
            runCatching { photoFile(context, target.fileName).delete() }
            evictCache(target.fileName)
        }
        return true
    }

    @Synchronized
    fun deleteForCourse(context: Context, semesterId: String, courseId: String) {
        val current = loadAll(context)
        val removed = current.filter { it.semesterId == semesterId && it.courseId == courseId }
        if (removed.isEmpty()) return
        val remaining = current.filterNot { it.semesterId == semesterId && it.courseId == courseId }
        saveAll(context, remaining)
        cleanupUnreferencedFiles(context, remaining)
    }

    @Synchronized
    fun deleteForSemester(context: Context, semesterId: String) {
        val current = loadAll(context)
        if (current.none { it.semesterId == semesterId }) return
        val remaining = current.filterNot { it.semesterId == semesterId }
        saveAll(context, remaining)
        cleanupUnreferencedFiles(context, remaining)
    }

    @Synchronized
    fun pruneMissingCourses(context: Context, semesterId: String, validCourseIds: Set<String>) {
        val current = loadAll(context)
        val remaining = current.filterNot { it.semesterId == semesterId && it.courseId !in validCourseIds }
        if (remaining.size == current.size) return
        saveAll(context, remaining)
        cleanupUnreferencedFiles(context, remaining)
    }

    @Synchronized
    fun deleteAll(context: Context): Int {
        val count = loadAll(context).size
        saveAll(context, emptyList())
        photoDir(context).listFiles()?.forEach { runCatching { it.delete() } }
        CoursePhotoProvider.captureDir(context).listFiles()?.forEach { runCatching { it.delete() } }
        thumbCache.evictAll()
        return count
    }

    @Synchronized
    fun replaceWithProcessedBitmap(context: Context, entryId: String, processed: Bitmap): CoursePhotoEntry? {
        val current = loadAll(context)
        val old = current.firstOrNull { it.id == entryId } ?: return null
        val scaled = scaleDownIfNeeded(processed, MAX_LONG_EDGE)
        val newFile = "${UUID.randomUUID()}.jpg"
        FileOutputStream(photoFile(context, newFile)).use { out ->
            scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        }
        if (scaled !== processed) scaled.recycle()
        val updatedEntry = old.copy(fileName = newFile)
        val next = current.map { if (it.id == entryId) updatedEntry else it }
        saveAll(context, next)
        if (next.none { it.fileName == old.fileName }) {
            runCatching { photoFile(context, old.fileName).delete() }
            evictCache(old.fileName)
        }
        return updatedEntry
    }

    fun stats(context: Context): Pair<Int, Long> {
        val entries = loadAll(context)
        val uniqueFiles = entries.map { it.fileName }.toSet()
        val dir = photoDir(context)
        var bytes = 0L
        for (name in uniqueFiles) {
            val f = File(dir, name)
            if (f.exists()) bytes += f.length()
        }
        return entries.size to bytes
    }

    fun formatBytes(bytes: Long): String = when {
        bytes < 1024L -> "${bytes} B"
        bytes < 1024L * 1024L -> String.format("%.1f KB", bytes / 1024.0)
        else -> String.format("%.1f MB", bytes / (1024.0 * 1024.0))
    }

    fun decodeThumbnail(context: Context, fileName: String, maxPx: Int): Bitmap? {
        val key = "$fileName@$maxPx"
        thumbCache.get(key)?.takeIf { !it.isRecycled }?.let { return it }
        val file = photoFile(context, fileName)
        if (!file.exists()) return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        var sample = 1
        while (opts.outWidth / (sample * 2) >= maxPx && opts.outHeight / (sample * 2) >= maxPx) {
            sample *= 2
        }
        opts.inJustDecodeBounds = false
        opts.inSampleSize = sample
        val bmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        thumbCache.put(key, bmp)
        return bmp
    }

    fun decodeFullBitmap(context: Context, fileName: String, maxPx: Int = MAX_LONG_EDGE): Bitmap? {
        val file = photoFile(context, fileName)
        if (!file.exists()) return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        var sample = 1
        while (opts.outWidth / sample > maxPx || opts.outHeight / sample > maxPx) {
            sample *= 2
        }
        opts.inJustDecodeBounds = false
        opts.inSampleSize = sample
        return BitmapFactory.decodeFile(file.absolutePath, opts)
    }

    fun rotate90(source: Bitmap): Bitmap {
        val m = Matrix().apply { postRotate(90f) }
        return Bitmap.createBitmap(source, 0, 0, source.width, source.height, m, true)
    }

    /**
     * Offline document enhancement (auto percentile contrast stretch + mild unsharp sharpening)
     * so PPT slides, blackboards, and paper notes look crisp and readable.
     */
    fun enhanceDocument(source: Bitmap): Bitmap {
        val w = source.width
        val h = source.height
        val pixels = IntArray(w * h)
        source.getPixels(pixels, 0, w, 0, 0, w, h)

        val hist = IntArray(256)
        for (p in pixels) {
            val lum = (Color.red(p) * 77 + Color.green(p) * 150 + Color.blue(p) * 29) shr 8
            hist[lum]++
        }
        val total = pixels.size
        val lowTarget = (total * 0.015f).toInt()
        val highTarget = (total * 0.985f).toInt()
        var acc = 0
        var minLum = 0
        var maxLum = 255
        for (i in 0..255) {
            acc += hist[i]
            if (acc >= lowTarget) {
                minLum = i
                break
            }
        }
        acc = 0
        for (i in 0..255) {
            acc += hist[i]
            if (acc >= highTarget) {
                maxLum = i
                break
            }
        }
        val range = (maxLum - minLum).coerceAtLeast(24)
        val scale = 255f / range

        val stretched = IntArray(pixels.size)
        for (i in pixels.indices) {
            val p = pixels[i]
            val r = (((Color.red(p) - minLum) * scale).toInt()).coerceIn(0, 255)
            val g = (((Color.green(p) - minLum) * scale).toInt()).coerceIn(0, 255)
            val b = (((Color.blue(p) - minLum) * scale).toInt()).coerceIn(0, 255)
            stretched[i] = Color.rgb(r, g, b)
        }

        val out = stretched.copyOf()
        // Mild 3x3 cross sharpening for crisp text strokes.
        for (y in 1 until h - 1) {
            val row = y * w
            for (x in 1 until w - 1) {
                val idx = row + x
                val c = stretched[idx]
                val t = stretched[idx - w]
                val b = stretched[idx + w]
                val l = stretched[idx - 1]
                val r = stretched[idx + 1]
                fun sharp(shift: Int): Int {
                    val cv = (c ushr shift) and 0xff
                    val avg = (((t ushr shift) and 0xff) + ((b ushr shift) and 0xff) +
                        ((l ushr shift) and 0xff) + ((r ushr shift) and 0xff)) shr 2
                    return (cv + ((cv - avg) * 65) / 100).coerceIn(0, 255)
                }
                out[idx] = Color.rgb(sharp(16), sharp(8), sharp(0))
            }
        }
        return Bitmap.createBitmap(out, w, h, Bitmap.Config.ARGB_8888)
    }

    private fun cleanupUnreferencedFiles(context: Context, remaining: List<CoursePhotoEntry>) {
        val referenced = remaining.map { it.fileName }.toSet()
        photoDir(context).listFiles()?.forEach { f ->
            if (f.name !in referenced) {
                runCatching { f.delete() }
                evictCache(f.name)
            }
        }
    }

    private fun evictCache(fileName: String) {
        val snapshot = thumbCache.snapshot().keys
        for (k in snapshot) {
            if (k.startsWith("$fileName@")) thumbCache.remove(k)
        }
    }

    private fun decodeOrientedFile(file: File): Bitmap? {
        val orientation = runCatching {
            ExifInterface(file.absolutePath).getAttributeInt(
                ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL,
            )
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        opts.inSampleSize = computeSampleSize(opts.outWidth, opts.outHeight, MAX_LONG_EDGE)
        opts.inJustDecodeBounds = false
        val raw = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return null
        return applyExifOrientation(raw, orientation)
    }

    private fun decodeOrientedUri(context: Context, uri: Uri): Bitmap? {
        val orientation = runCatching {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL,
                )
            }
        }.getOrNull() ?: ExifInterface.ORIENTATION_NORMAL

        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        opts.inSampleSize = computeSampleSize(opts.outWidth, opts.outHeight, MAX_LONG_EDGE)
        opts.inJustDecodeBounds = false
        val raw = context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        } ?: return null
        return applyExifOrientation(raw, orientation)
    }

    private fun computeSampleSize(width: Int, height: Int, maxEdge: Int): Int {
        var sample = 1
        while (width / (sample * 2) >= maxEdge || height / (sample * 2) >= maxEdge) {
            sample *= 2
        }
        return sample
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxEdge: Int): Bitmap {
        val longEdge = maxOf(bitmap.width, bitmap.height)
        if (longEdge <= maxEdge) return bitmap
        val ratio = maxEdge.toFloat() / longEdge
        val w = (bitmap.width * ratio).toInt().coerceAtLeast(1)
        val h = (bitmap.height * ratio).toInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, w, h, true)
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.postScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.postScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.postScale(-1f, 1f)
            }
            else -> return bitmap
        }
        val rotated = Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
        if (rotated !== bitmap) bitmap.recycle()
        return rotated
    }
}
