package com.owc.phone

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ext.SdkExtensions
import android.provider.MediaStore
import android.util.LruCache
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.owc.shared.CourseItem
import com.owc.shared.ScheduleEngine
import com.owc.shared.formatMin
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import kotlin.math.abs

private object PhotoThumbCache {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val executor = Executors.newFixedThreadPool(2)
    private val cache = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun clear() {
        cache.evictAll()
    }

    fun bind(imageView: ImageView, fileName: String, maxSizePx: Int) {
        val key = "$fileName@$maxSizePx"
        imageView.tag = key
        cache.get(key)?.let { cached ->
            if (!cached.isRecycled) {
                imageView.setImageBitmap(cached)
                return
            }
        }
        imageView.setImageDrawable(null)
        val appCtx = imageView.context.applicationContext
        executor.execute {
            val bmp = CoursePhotoStore.decodeThumbnail(appCtx, fileName, maxSizePx)
            if (bmp != null) {
                cache.put(key, bmp)
                mainHandler.post {
                    if (imageView.tag == key && !bmp.isRecycled) {
                        imageView.setImageBitmap(bmp)
                    }
                }
            }
        }
    }
}

internal fun clearPhotoThumbCache() {
    PhotoThumbCache.clear()
}

internal fun ImageView.bindAsyncThumbnail(fileName: String, maxSizePx: Int) {
    PhotoThumbCache.bind(this, fileName, maxSizePx)
}

internal fun MainActivity.launchNativeCameraForCourse(course: CourseItem, week: Int) {
    if (busy) {
        message("请稍候")
        return
    }
    val safeWeek = week.coerceIn(1, maxWeeks())
    val fileName = "capture_${UUID.randomUUID()}.jpg"
    val outFile = File(CoursePhotoProvider.captureDir(this), fileName)
    runCatching { if (!outFile.exists()) outFile.createNewFile() }
    val uri = CoursePhotoProvider.uriForCaptureFile(this, fileName)

    val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
        putExtra(MediaStore.EXTRA_OUTPUT, uri)
        clipData = ClipData.newRawUri("course_photo", uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
    }

    val handlers = packageManager.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY)
    for (info in handlers) {
        runCatching {
            grantUriPermission(
                info.activityInfo.packageName,
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            )
        }
    }

    pendingPhotoSemesterId = state.activeId
    pendingPhotoCourseId = course.id
    pendingPhotoWeek = safeWeek
    pendingCaptureFileName = fileName

    try {
        @Suppress("DEPRECATION")
        startActivityForResult(intent, MainActivity.REQ_COURSE_CAMERA)
    } catch (_: ActivityNotFoundException) {
        clearPendingPhotoTarget()
        runCatching { outFile.delete() }
        message("未找到相机")
    } catch (_: Exception) {
        clearPendingPhotoTarget()
        runCatching { outFile.delete() }
        message("无法打开相机")
    }
}

private fun isPrivacyPhotoPickerAvailable(): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return true
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        return runCatching { SdkExtensions.getExtensionVersion(Build.VERSION_CODES.R) >= 2 }.getOrDefault(false)
    }
    return false
}

internal fun MainActivity.launchPrivacyPhotoPicker(course: CourseItem, week: Int) {
    if (busy) {
        message("请稍候")
        return
    }
    val safeWeek = week.coerceIn(1, maxWeeks())
    pendingPhotoSemesterId = state.activeId
    pendingPhotoCourseId = course.id
    pendingPhotoWeek = safeWeek
    pendingCaptureFileName = null

    val candidates = buildList {
        if (isPrivacyPhotoPickerAvailable()) {
            add(Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                type = "image/*"
                putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 9)
            })
        }
        add(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        })
        add(Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        })
    }

    for (intent in candidates) {
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, MainActivity.REQ_COURSE_GALLERY)
            return
        } catch (_: ActivityNotFoundException) {
            continue
        }
    }
    clearPendingPhotoTarget()
    message("无法打开相册")
}

internal fun MainActivity.clearPendingPhotoTarget() {
    pendingPhotoSemesterId = null
    pendingPhotoCourseId = null
    pendingPhotoWeek = 0
    pendingCaptureFileName = null
}

internal fun MainActivity.handlePhotoActivityResult(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
    if (requestCode != MainActivity.REQ_COURSE_CAMERA && requestCode != MainActivity.REQ_COURSE_GALLERY) {
        return false
    }
    val semesterId = pendingPhotoSemesterId ?: state.activeId
    val courseId = pendingPhotoCourseId
    val targetWeek = pendingPhotoWeek
    val captureName = pendingCaptureFileName
    clearPendingPhotoTarget()

    val captureFile = captureName?.let { File(CoursePhotoProvider.captureDir(this), it) }
    if (resultCode != Activity.RESULT_OK || courseId.isNullOrBlank() || targetWeek !in 1..30) {
        captureFile?.let { runCatching { it.delete() } }
        return true
    }

    if (requestCode == MainActivity.REQ_COURSE_CAMERA) {
        @Suppress("DEPRECATION")
        val fallbackBmp = data?.extras?.get("data") as? Bitmap
        background("保存中…", {
            val saved = if (captureFile != null && captureFile.exists() && captureFile.length() > 0L) {
                CoursePhotoStore.importFromCaptureFile(this, captureFile, semesterId, courseId, targetWeek)
            } else null
            saved ?: fallbackBmp?.let {
                CoursePhotoStore.importFromBitmap(this, it, semesterId, courseId, targetWeek)
            }
        }, title = "保存照片") { entry ->
            if (entry == null) {
                message("照片保存失败")
            } else {
                updateAllWidgets(this)
                PhoneAlarm.reschedule(this)
                render(keepScroll = true, animate = false)
                message("已保存")
            }
        }
        return true
    }

    val uris = buildList<Uri> {
        val clip = data?.clipData
        if (clip != null) {
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i)?.uri?.let(::add)
            }
        } else {
            data?.data?.let(::add)
        }
    }
    if (uris.isEmpty()) return true

    background("导入中（${uris.size} 张）…", {
        var imported = 0
        for (uri in uris) {
            if (CoursePhotoStore.importFromUri(this, uri, semesterId, courseId, targetWeek) != null) {
                imported++
            }
        }
        imported
    }, title = "导入照片") { count ->
        if (count == 0) {
            message("导入失败")
        } else {
            updateAllWidgets(this)
            PhoneAlarm.reschedule(this)
            render(keepScroll = true, animate = false)
            message("已导入 $count 张")
        }
    }
    return true
}

internal fun Context.roundedOutline(radiusDp: Int): ViewOutlineProvider = object : ViewOutlineProvider() {
    override fun getOutline(view: View, outline: Outline) {
        outline.setRoundRect(0, 0, view.width, view.height, dp(radiusDp).toFloat())
    }
}

internal fun Context.buildPhotoThumbBadge(
    photos: List<CoursePhotoEntry>,
    sizeDp: Int,
    radiusDp: Int,
    borderColor: Int,
    countBg: Int,
    onTap: () -> Unit,
): FrameLayout {
    val latest = photos.first()
    val px = dp(sizeDp)
    return FrameLayout(this).apply {
        val img = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            outlineProvider = context.roundedOutline(radiusDp)
            clipToOutline = true
            setBackgroundColor(0x22000000)
            bindAsyncThumbnail(latest.fileName, (px * 2).coerceAtLeast(96))
        }
        addView(img, FrameLayout.LayoutParams(px, px))
        addView(View(context).apply {
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = context.dp(radiusDp).toFloat()
                setStroke(context.dp(1).coerceAtLeast(1), borderColor)
            }
        }, FrameLayout.LayoutParams(px, px))

        if (photos.size > 1) {
            val badgeText = if (photos.size > 9) "9+" else "${photos.size}"
            addView(TextView(context).apply {
                text = badgeText
                textSize = if (sizeDp <= 28) 8.5f else 9.5f
                setTextColor(Color.WHITE)
                setTypeface(typeface, Typeface.BOLD)
                gravity = Gravity.CENTER
                includeFontPadding = false
                background = context.rounded(countBg, 7)
                setPadding(context.dp(4), context.dp(1), context.dp(4), context.dp(1))
            }, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END).apply {
                topMargin = context.dp(2)
                marginEnd = context.dp(2)
            })
        }
        isClickable = true
        isFocusable = true
        setOnClickListener { onTap() }
    }
}

internal fun MainActivity.openCoursePhotosSheet(
    course: CourseItem,
    week: Int,
    relatedCourseIds: Set<String> = CoursePhotoStore.relatedCourseIds(
        course, state.active.courses, state.mergeSameNameCourses,
    ),
    displayEndMin: Int = state.active.courses.filter { it.id in relatedCourseIds }.maxOfOrNull { it.endMin } ?: course.endMin,
) {
    val safeWeek = week.coerceIn(1, maxWeeks())
    val semesterId = state.activeId
    var currentPhotos = CoursePhotoStore.photosFor(this, semesterId, relatedCourseIds, safeWeek)
    val baseSub = "${weekdayNames[course.weekday - 1]} ${formatMin(course.startMin)}–${formatMin(displayEndMin)}"

    var subtitleView: TextView? = null
    var copyAllView: TextView? = null

    buildGlassSheet(
        title = "${course.name} · 第${safeWeek}周",
        subtitle = baseSub,
        headerAction = "复制全部" to { _ ->
            if (currentPhotos.isNotEmpty()) openCopyPhotosSheet(currentPhotos, course, safeWeek)
        },
        onHeaderReady = { sub, act ->
            subtitleView = sub
            copyAllView = act
        },
    ) { dialog, sheet ->
        val gridHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val maxH = (resources.displayMetrics.heightPixels * 0.54f).toInt()
        val scroll = MaxHeightScrollView(this, maxH).apply { addView(gridHost) }
        sheet.addView(scroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })

        lateinit var rebuild: () -> Unit
        rebuild = {
            currentPhotos = CoursePhotoStore.photosFor(this, semesterId, relatedCourseIds, safeWeek)
            subtitleView?.text = if (currentPhotos.isEmpty()) baseSub else "$baseSub · ${currentPhotos.size} 张"
            copyAllView?.visibility = if (currentPhotos.size > 1) View.VISIBLE else View.GONE
            gridHost.removeAllViews()
            if (currentPhotos.isEmpty()) {
                gridHost.addView(label("暂无照片", 15f, colors.muted).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(16), dp(28), dp(16), dp(28))
                })
            } else if (currentPhotos.size == 1) {
                val entry = currentPhotos.first()
                val tile = FrameLayout(this).apply {
                    val img = ImageView(context).apply {
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        outlineProvider = context.roundedOutline(14)
                        clipToOutline = true
                        setBackgroundColor(colors.surfaceSubtle)
                        bindAsyncThumbnail(entry.fileName, dp(360))
                        setOnClickListener {
                            openFullPhotoViewer(currentPhotos, 0, course, safeWeek) {
                                PhotoThumbCache.clear()
                                updateAllWidgets(this@openCoursePhotosSheet)
                                render(keepScroll = true, animate = false)
                                rebuild()
                            }
                        }
                    }
                    addView(img, FrameLayout.LayoutParams(-1, dp(200)))
                }
                gridHost.addView(tile, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
                val quickRow = LinearLayout(this).apply {
                    addView(neutralButton("复制", colors, compact = true) {
                        openCopyPhotosSheet(listOf(entry), course, safeWeek)
                    }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
                    addView(pillButton("删除", colors, primary = false, danger = true, compact = true) {
                        glassConfirmSheet("删除照片？", "删除后无法恢复", "删除", danger = true) {
                            CoursePhotoStore.deletePhoto(this@openCoursePhotosSheet, entry.id)
                            updateAllWidgets(this@openCoursePhotosSheet)
                            render(keepScroll = true, animate = false)
                            rebuild()
                            message("已删除")
                        }
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                }
                gridHost.addView(quickRow)
            } else {
                currentPhotos.chunked(2).forEachIndexed { rowIdx, pair ->
                    val row = LinearLayout(this).apply { setPadding(0, 0, 0, dp(8)) }
                    pair.forEachIndexed { colIdx, entry ->
                        val flatIdx = rowIdx * 2 + colIdx
                        val tile = FrameLayout(this).apply {
                            val img = ImageView(context).apply {
                                scaleType = ImageView.ScaleType.CENTER_CROP
                                outlineProvider = context.roundedOutline(12)
                                clipToOutline = true
                                setBackgroundColor(colors.surfaceSubtle)
                                bindAsyncThumbnail(entry.fileName, dp(220))
                                setOnClickListener {
                                    openFullPhotoViewer(currentPhotos, flatIdx, course, safeWeek) {
                                        PhotoThumbCache.clear()
                                        updateAllWidgets(this@openCoursePhotosSheet)
                                        render(keepScroll = true, animate = false)
                                        rebuild()
                                    }
                                }
                            }
                            addView(img, FrameLayout.LayoutParams(-1, dp(138)))
                            addView(TextView(context).apply {
                                text = "✕"
                                textSize = 11f
                                setTextColor(Color.WHITE)
                                gravity = Gravity.CENTER
                                background = context.rounded(0x88000000.toInt(), 11)
                                setOnClickListener {
                                    glassConfirmSheet("删除照片？", "删除后无法恢复", "删除", danger = true) {
                                        CoursePhotoStore.deletePhoto(this@openCoursePhotosSheet, entry.id)
                                        updateAllWidgets(this@openCoursePhotosSheet)
                                        render(keepScroll = true, animate = false)
                                        rebuild()
                                        message("已删除")
                                    }
                                }
                            }, FrameLayout.LayoutParams(dp(22), dp(22), Gravity.TOP or Gravity.END).apply {
                                topMargin = dp(6)
                                marginEnd = dp(6)
                            })
                        }
                        row.addView(tile, LinearLayout.LayoutParams(0, -2, 1f).apply {
                            if (colIdx == 0) marginEnd = dp(8)
                        })
                    }
                    if (pair.size == 1) {
                        row.addView(View(this), LinearLayout.LayoutParams(0, 1, 1f))
                    }
                    gridHost.addView(row)
                }
            }
        }
        rebuild()

        val bar = LinearLayout(this).apply {
            addView(pillButton("拍照", colors, primary = true) {
                dialog.dismiss()
                launchNativeCameraForCourse(course, safeWeek)
            }, LinearLayout.LayoutParams(0, -2, 1.2f).apply { marginEnd = dp(8) })
            addView(neutralButton("相册", colors) {
                dialog.dismiss()
                launchPrivacyPhotoPicker(course, safeWeek)
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        sheet.addView(bar)
    }
}

/** 1-layer Copy Photos Sheet: quick prev/next week + per-session target course picker + inline 5-col week matrix. */
internal fun MainActivity.openCopyPhotosSheet(
    entries: List<CoursePhotoEntry>,
    sourceCourse: CourseItem,
    sourceWeek: Int,
) {
    if (entries.isEmpty()) return
    val total = maxWeeks()
    var targetCourse = sourceCourse
    val defaultWeek = when {
        sourceWeek < total -> sourceWeek + 1
        sourceWeek > 1 -> sourceWeek - 1
        else -> 1
    }
    val selectedWeeks = mutableSetOf(defaultWeek)

    // Deduplicate ONLY same-day consecutive merged sessions so Mon Math and Wed Math are both selectable!
    val seenIds = mutableSetOf<String>()
    val targetSessions = buildList {
        val sorted = state.active.courses.sortedWith(compareBy(CourseItem::weekday, CourseItem::startMin, CourseItem::name))
        for (c in sorted) {
            if (c.id in seenIds) continue
            val groupIds = CoursePhotoStore.relatedCourseIds(c, state.active.courses, state.mergeSameNameCourses)
            seenIds.addAll(groupIds)
            val groupCourses = sorted.filter { it.id in groupIds }
            val endMin = groupCourses.maxOfOrNull { it.endMin } ?: c.endMin
            add(c to endMin)
        }
    }
    val nameCounts = targetSessions.groupingBy { it.first.name }.eachCount()
    fun formatSessionLabel(c: CourseItem, endMin: Int): String {
        val multiSlot = (nameCounts[c.name] ?: 0) > 1
        return if (multiSlot) {
            "${c.name} · ${weekdayNames[c.weekday - 1]} ${formatMin(c.startMin)}–${formatMin(endMin)}"
        } else {
            val room = c.room.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""
            "${c.name}$room"
        }
    }

    buildGlassSheet(
        title = if (entries.size > 1) "复制 ${entries.size} 张照片" else "复制照片",
        subtitle = "${sourceCourse.name} · 第${sourceWeek}周",
        showClose = false,
    ) { dialog, sheet ->
        val quickRow = LinearLayout(this).apply { setPadding(0, 0, 0, dp(10)) }
        val hasNext = sourceWeek < total
        val hasPrev = sourceWeek > 1
        if (hasNext) {
            val nextWk = sourceWeek + 1
            quickRow.addView(tonalButton("下周 · 第${nextWk}周", colors, compact = true) {
                val count = CoursePhotoStore.copyEntries(this, entries, state.activeId, sourceCourse.id, listOf(nextWk))
                updateAllWidgets(this)
                render(keepScroll = true, animate = false)
                dialog.dismiss()
                message(if (count > 0) "已复制到第${nextWk}周" else "该周已有此照片")
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { if (hasPrev) marginEnd = dp(8) })
        }
        if (hasPrev) {
            val prevWk = sourceWeek - 1
            quickRow.addView(neutralButton("上周 · 第${prevWk}周", colors, compact = true) {
                val count = CoursePhotoStore.copyEntries(this, entries, state.activeId, sourceCourse.id, listOf(prevWk))
                updateAllWidgets(this)
                render(keepScroll = true, animate = false)
                dialog.dismiss()
                message(if (count > 0) "已复制到第${prevWk}周" else "该周已有此照片")
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        if (quickRow.childCount > 0) sheet.addView(quickRow)

        lateinit var courseValueView: TextView
        lateinit var refreshWeekMatrix: () -> Unit

        val initialSessionEnd = targetSessions.firstOrNull { it.first.id == targetCourse.id }?.second ?: targetCourse.endMin
        val courseRow = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = glassRipple(colors.surfaceSubtle, 12)
            setPadding(dp(12), dp(10), dp(12), dp(10))
            addView(label("目标课程", 13.5f, colors.muted), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(10) })
            courseValueView = label(formatSessionLabel(targetCourse, initialSessionEnd), 14f, colors.ink, bold = true).apply {
                gravity = Gravity.END
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            addView(courseValueView, LinearLayout.LayoutParams(0, -2, 1f))
            addView(label(" ▾", 14f, colors.muted))
            setOnClickListener {
                if (targetSessions.size <= 1) {
                    message("暂无其他课程")
                    return@setOnClickListener
                }
                val labels = targetSessions.map { (c, endMin) -> formatSessionLabel(c, endMin) }
                val curIdx = targetSessions.indexOfFirst { it.first.id == targetCourse.id }.coerceAtLeast(0)
                glassSingleChoiceSheet("选择课程", labels, curIdx) { idx ->
                    val (pickedCourse, pickedEnd) = targetSessions[idx]
                    targetCourse = pickedCourse
                    courseValueView.text = formatSessionLabel(pickedCourse, pickedEnd)
                    refreshWeekMatrix()
                }
            }
        }
        sheet.addView(courseRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        val weekBar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), 0, dp(2), dp(6))
            addView(label("选择周次", 13f, colors.muted, bold = true), LinearLayout.LayoutParams(0, -2, 1f))
            addView(TextView(context).apply {
                text = "全选有课周"
                textSize = 13f
                setTextColor(colors.accent)
                setTypeface(typeface, Typeface.BOLD)
                setOnClickListener {
                    val scheduled = ScheduleEngine.parseWeeks(targetCourse.weeks).filter { it in 1..total }
                    val allOn = scheduled.isNotEmpty() && scheduled.all { it in selectedWeeks }
                    selectedWeeks.clear()
                    if (!allOn) selectedWeeks.addAll(scheduled)
                    refreshWeekMatrix()
                }
            })
        }
        sheet.addView(weekBar)

        val cellViews = mutableMapOf<Int, Pair<LinearLayout, TextView>>()
        refreshWeekMatrix = {
            val scheduled = ScheduleEngine.parseWeeks(targetCourse.weeks)
            for ((wk, pair) in cellViews) {
                val (box, txt) = pair
                val on = wk in selectedWeeks
                val hasClass = wk in scheduled
                box.background = when {
                    on -> glassRipple(colors.accent, 9)
                    hasClass -> glassRipple(colors.accentSoft, 9)
                    else -> glassRipple(colors.surfaceSubtle, 9)
                }
                txt.setTextColor(when {
                    on -> colors.onAccent
                    hasClass -> colors.accent
                    else -> colors.muted
                })
                txt.setTypeface(null, if (on || hasClass) Typeface.BOLD else Typeface.NORMAL)
            }
        }

        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val cols = 5
        val rows = (total + cols - 1) / cols
        for (r in 0 until rows) {
            val row = LinearLayout(this).apply { setPadding(0, 0, 0, dp(6)) }
            for (c in 0 until cols) {
                val wk = r * cols + c + 1
                if (wk <= total) {
                    val txt = label("$wk", 14f, colors.ink).apply {
                        fontFeatureSettings = "tnum"
                        includeFontPadding = false
                    }
                    val cell = LinearLayout(this).apply {
                        gravity = Gravity.CENTER
                        addView(txt)
                        setOnClickListener {
                            if (wk in selectedWeeks) selectedWeeks.remove(wk) else selectedWeeks.add(wk)
                            refreshWeekMatrix()
                        }
                    }
                    cellViews[wk] = cell to txt
                    row.addView(cell, LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                        if (c < cols - 1) marginEnd = dp(6)
                    })
                } else {
                    row.addView(View(this), LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                        if (c < cols - 1) marginEnd = dp(6)
                    })
                }
            }
            grid.addView(row)
        }
        refreshWeekMatrix()
        val maxH = (resources.displayMetrics.heightPixels * 0.32f).toInt()
        sheet.addView(MaxHeightScrollView(this, maxH).apply { addView(grid) },
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        val bar = LinearLayout(this).apply {
            addView(neutralButton("取消", colors) { dialog.dismiss() },
                LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
            addView(pillButton("复制", colors, primary = true) {
                if (selectedWeeks.isEmpty()) {
                    Toast.makeText(this@openCopyPhotosSheet, "至少选一周", Toast.LENGTH_SHORT).show()
                    return@pillButton
                }
                val added = CoursePhotoStore.copyEntries(this@openCopyPhotosSheet, entries, state.activeId, targetCourse.id, selectedWeeks.sorted())
                updateAllWidgets(this@openCopyPhotosSheet)
                render(keepScroll = true, animate = false)
                dialog.dismiss()
                message(if (added > 0) "已复制到 ${selectedWeeks.size} 周" else "所选周次已有此照片")
            }, LinearLayout.LayoutParams(0, -2, 1.3f))
        }
        sheet.addView(bar)
    }
}

internal fun MainActivity.openFullPhotoViewer(
    initialList: List<CoursePhotoEntry>,
    initialIndex: Int,
    course: CourseItem,
    week: Int,
    onChanged: () -> Unit,
) {
    if (initialList.isEmpty()) return
    val photos = initialList.toMutableList()
    var index = initialIndex.coerceIn(0, photos.lastIndex)
    var chromeVisible = true
    val undoBackups = mutableMapOf<String, ByteArray>()

    val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

    lateinit var titleLabel: TextView
    lateinit var enhanceBtn: TextView
    lateinit var topBar: LinearLayout
    lateinit var bottomBar: LinearLayout

    val zoomView = ZoomableImageView(this)

    fun currentEntry(): CoursePhotoEntry = photos[index]

    fun updateChromeLabels() {
        val counter = if (photos.size > 1) "  ${index + 1}/${photos.size}" else ""
        titleLabel.text = "${course.name} · 第${week}周$counter"
        enhanceBtn.text = if (currentEntry().id in undoBackups) "还原原图" else "清晰增强"
    }

    fun reloadImage() {
        val bmp = CoursePhotoStore.decodeFullBitmap(this, currentEntry().fileName)
        zoomView.setBitmap(bmp)
        updateChromeLabels()
    }

    zoomView.onSingleTap = {
        chromeVisible = !chromeVisible
        if (chromeVisible) {
            topBar.visibility = View.VISIBLE
            bottomBar.visibility = View.VISIBLE
            topBar.animate().alpha(1f).setDuration(150L).withEndAction(null).start()
            bottomBar.animate().alpha(1f).setDuration(150L).withEndAction(null).start()
        } else {
            topBar.animate().alpha(0f).setDuration(150L).withEndAction { topBar.visibility = View.GONE }.start()
            bottomBar.animate().alpha(0f).setDuration(150L).withEndAction { bottomBar.visibility = View.GONE }.start()
        }
    }
    zoomView.onSwipeHorizontal = { delta ->
        val nextIdx = index + delta
        if (nextIdx in photos.indices) {
            index = nextIdx
            reloadImage()
        }
    }

    val root = FrameLayout(this).apply {
        setBackgroundColor(Color.BLACK)
        addView(zoomView, FrameLayout.LayoutParams(-1, -1))
    }

    topBar = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(0x99000000.toInt())
        setPadding(dp(16), dp(20), dp(14), dp(12))
        titleLabel = label("", 15.5f, Color.WHITE, bold = true).apply {
            fontFeatureSettings = "tnum"
        }
        addView(titleLabel, LinearLayout.LayoutParams(0, -2, 1f))
        addView(TextView(context).apply {
            text = "✕"
            textSize = 16f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = RippleDrawable(ColorStateList.valueOf(0x44ffffff), context.rounded(0x33ffffff, 16), context.rounded(Color.WHITE, 16))
            setOnClickListener { dialog.dismiss() }
        }, LinearLayout.LayoutParams(dp(32), dp(32)))
    }
    root.addView(topBar, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

    bottomBar = LinearLayout(this).apply {
        gravity = Gravity.CENTER
        setBackgroundColor(0xaa000000.toInt())
        setPadding(dp(12), dp(10), dp(12), dp(18))

        fun actionPill(text: String, fg: Int = Color.WHITE, onClick: () -> Unit) = TextView(context).apply {
            this.text = text
            textSize = 13.5f
            setTextColor(fg)
            setTypeface(typeface, Typeface.BOLD)
            gravity = Gravity.CENTER
            background = RippleDrawable(
                ColorStateList.valueOf(0x44ffffff),
                context.rounded(0x28ffffff, 10),
                context.rounded(Color.WHITE, 10),
            )
            setPadding(context.dp(8), context.dp(10), context.dp(8), context.dp(10))
            setOnClickListener { onClick() }
        }

        enhanceBtn = actionPill("清晰增强") {
            val entry = currentEntry()
            val backup = undoBackups[entry.id]
            if (backup != null) {
                background("还原中…", {
                    val bmp = android.graphics.BitmapFactory.decodeByteArray(backup, 0, backup.size)
                        ?: error("无法还原")
                    try {
                        CoursePhotoStore.replaceWithProcessedBitmap(this@openFullPhotoViewer, entry.id, bmp)
                    } finally {
                        bmp.recycle()
                    }
                }, title = "还原原图") { updated ->
                    if (updated != null) {
                        undoBackups.remove(entry.id)
                        photos[index] = updated
                        reloadImage()
                        onChanged()
                        message("已还原")
                    }
                }
            } else {
                background("处理中…", {
                    val origFile = CoursePhotoStore.photoFile(this@openFullPhotoViewer, entry.fileName)
                    val bytes = runCatching { origFile.readBytes() }.getOrNull()
                    val src = CoursePhotoStore.decodeFullBitmap(this@openFullPhotoViewer, entry.fileName)
                        ?: error("无法读取照片")
                    val enhanced = try {
                        CoursePhotoStore.enhanceDocument(src)
                    } finally {
                        src.recycle()
                    }
                    try {
                        val updated = CoursePhotoStore.replaceWithProcessedBitmap(this@openFullPhotoViewer, entry.id, enhanced)
                        updated to bytes
                    } finally {
                        enhanced.recycle()
                    }
                }, title = "清晰增强") { (updated, bytes) ->
                    if (updated != null) {
                        if (bytes != null) undoBackups[updated.id] = bytes
                        photos[index] = updated
                        reloadImage()
                        onChanged()
                        message("已增强")
                    }
                }
            }
        }
        addView(enhanceBtn, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })

        addView(actionPill("旋转") {
            val entry = currentEntry()
            background("旋转中…", {
                val src = CoursePhotoStore.decodeFullBitmap(this@openFullPhotoViewer, entry.fileName)
                    ?: error("无法读取照片")
                val rotated = try {
                    CoursePhotoStore.rotate90(src)
                } finally {
                    src.recycle()
                }
                try {
                    CoursePhotoStore.replaceWithProcessedBitmap(this@openFullPhotoViewer, entry.id, rotated)
                } finally {
                    rotated.recycle()
                }
            }, title = "旋转照片") { updated ->
                if (updated != null) {
                    undoBackups.remove(entry.id)
                    photos[index] = updated
                    reloadImage()
                    onChanged()
                }
            }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })

        addView(actionPill("复制") {
            openCopyPhotosSheet(listOf(currentEntry()), course, week)
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(6) })

        addView(actionPill("删除", fg = 0xfff87171.toInt()) {
            val entry = currentEntry()
            glassConfirmSheet("删除照片？", "删除后无法恢复", "删除", danger = true) {
                CoursePhotoStore.deletePhoto(this@openFullPhotoViewer, entry.id)
                undoBackups.remove(entry.id)
                photos.removeAt(index)
                onChanged()
                message("已删除")
                if (photos.isEmpty()) {
                    dialog.dismiss()
                } else {
                    index = index.coerceIn(0, photos.lastIndex)
                    reloadImage()
                }
            }
        }, LinearLayout.LayoutParams(0, -2, 1f))
    }
    root.addView(bottomBar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

    root.setOnApplyWindowInsetsListener { _, insets ->
        val topInset = if (Build.VERSION.SDK_INT >= 30) {
            insets.getInsets(WindowInsets.Type.statusBars() or WindowInsets.Type.displayCutout()).top
        } else {
            @Suppress("DEPRECATION")
            insets.systemWindowInsetTop
        }
        val bottomInset = if (Build.VERSION.SDK_INT >= 30) {
            insets.getInsets(WindowInsets.Type.navigationBars()).bottom
        } else {
            @Suppress("DEPRECATION")
            insets.systemWindowInsetBottom
        }
        topBar.setPadding(dp(16), dp(12) + topInset, dp(14), dp(12))
        bottomBar.setPadding(dp(12), dp(10), dp(12), dp(14) + bottomInset)
        insets
    }

    reloadImage()
    dialog.setContentView(root)
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.BLACK))
        setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        if (Build.VERSION.SDK_INT >= 30) {
            setDecorFitsSystemWindows(false)
        }
    }
    dialog.show()
    root.requestApplyInsets()
}

@SuppressLint("AppCompatCustomView")
private class ZoomableImageView(context: Context) : ImageView(context) {
    var onSingleTap: (() -> Unit)? = null
    var onSwipeHorizontal: ((Int) -> Unit)? = null

    private val imgMatrix = Matrix()
    private val values = FloatArray(9)
    private var baseScale = 1f
    private var currentScale = 1f
    private var bitmapRef: Bitmap? = null
    private var activePointerId = MotionEvent.INVALID_POINTER_ID
    private var downX = 0f
    private var downY = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false
    private var hadMultiTouch = false

    private val scaleDetector = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(detector: ScaleGestureDetector): Boolean {
            val next = (currentScale * detector.scaleFactor).coerceIn(1f, 5f)
            val factor = next / currentScale
            currentScale = next
            imgMatrix.postScale(factor, factor, detector.focusX, detector.focusY)
            clampTranslation()
            imageMatrix = imgMatrix
            return true
        }
    })

    private val gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
            onSingleTap?.invoke()
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            if (currentScale > 1.2f) {
                resetFit()
            } else {
                val target = 2.6f
                val factor = target / currentScale
                currentScale = target
                imgMatrix.postScale(factor, factor, e.x, e.y)
                clampTranslation()
                imageMatrix = imgMatrix
            }
            return true
        }
    })

    init {
        scaleType = ScaleType.MATRIX
    }

    fun setBitmap(bmp: Bitmap?) {
        bitmapRef = bmp
        setImageBitmap(bmp)
        post { resetFit() }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        resetFit()
    }

    private fun resetFit() {
        val bmp = bitmapRef ?: return
        if (width <= 0 || height <= 0 || bmp.width <= 0 || bmp.height <= 0) return
        val sx = width.toFloat() / bmp.width
        val sy = height.toFloat() / bmp.height
        baseScale = minOf(sx, sy)
        currentScale = 1f
        val dx = (width - bmp.width * baseScale) / 2f
        val dy = (height - bmp.height * baseScale) / 2f
        imgMatrix.reset()
        imgMatrix.postScale(baseScale, baseScale)
        imgMatrix.postTranslate(dx, dy)
        imageMatrix = imgMatrix
    }

    private fun clampTranslation() {
        val bmp = bitmapRef ?: return
        imgMatrix.getValues(values)
        val totalScale = values[Matrix.MSCALE_X]
        val contentW = bmp.width * totalScale
        val contentH = bmp.height * totalScale
        var tx = values[Matrix.MTRANS_X]
        var ty = values[Matrix.MTRANS_Y]
        tx = if (contentW <= width) (width - contentW) / 2f else tx.coerceIn(width - contentW, 0f)
        ty = if (contentH <= height) (height - contentH) / 2f else ty.coerceIn(height - contentH, 0f)
        values[Matrix.MTRANS_X] = tx
        values[Matrix.MTRANS_Y] = ty
        imgMatrix.setValues(values)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(event)
        gestureDetector.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                activePointerId = event.getPointerId(0)
                downX = event.x
                downY = event.y
                lastX = event.x
                lastY = event.y
                dragging = true
                hadMultiTouch = false
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                hadMultiTouch = true
            }
            MotionEvent.ACTION_MOVE -> {
                val ptrIdx = event.findPointerIndex(activePointerId)
                if (ptrIdx >= 0) {
                    val curX = event.getX(ptrIdx)
                    val curY = event.getY(ptrIdx)
                    if (dragging && !scaleDetector.isInProgress && currentScale > 1.02f) {
                        imgMatrix.postTranslate(curX - lastX, curY - lastY)
                        clampTranslation()
                        imageMatrix = imgMatrix
                    }
                    lastX = curX
                    lastY = curY
                }
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val liftedIdx = event.actionIndex
                if (event.getPointerId(liftedIdx) == activePointerId) {
                    val newIdx = if (liftedIdx == 0) 1 else 0
                    if (newIdx < event.pointerCount) {
                        activePointerId = event.getPointerId(newIdx)
                        lastX = event.getX(newIdx)
                        lastY = event.getY(newIdx)
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                if (dragging && !hadMultiTouch && !scaleDetector.isInProgress && currentScale <= 1.02f) {
                    val dx = event.x - downX
                    val dy = event.y - downY
                    if (abs(dx) > context.dp(60) && abs(dx) > abs(dy) * 1.5f) {
                        onSwipeHorizontal?.invoke(if (dx < 0) 1 else -1)
                    }
                }
                activePointerId = MotionEvent.INVALID_POINTER_ID
                dragging = false
            }
            MotionEvent.ACTION_CANCEL -> {
                activePointerId = MotionEvent.INVALID_POINTER_ID
                dragging = false
            }
        }
        return true
    }
}
