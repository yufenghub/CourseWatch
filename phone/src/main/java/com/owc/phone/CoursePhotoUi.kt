package com.owc.phone

import android.annotation.SuppressLint
import android.app.Activity
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Outline
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.ext.SdkExtensions
import android.provider.MediaStore
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.Window
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import com.owc.shared.CourseItem
import com.owc.shared.ScheduleEngine
import com.owc.shared.formatMin
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

internal fun MainActivity.launchNativeCameraForCourse(course: CourseItem, week: Int) {
    if (busy) {
        message("请等待当前操作完成")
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
        message("未找到可用的系统相机应用")
    } catch (error: Exception) {
        clearPendingPhotoTarget()
        runCatching { outFile.delete() }
        message("无法拉起系统相机：${error.localizedMessage.orEmpty()}")
    }
}

private fun isPrivacyPhotoPickerAvailable(): Boolean {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return true
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
        return runCatching { SdkExtensions.getExtensionVersion(Build.VERSION_CODES.R) >= 2 }.getOrDefault(false)
    }
    return false
}

/**
 * Launches Android's system privacy-safe photo picker (ACTION_PICK_IMAGES on Android 13+/R-ext2+,
 * falling back cleanly to Storage Access Framework ACTION_OPEN_DOCUMENT on older Android).
 * Requires ZERO storage/media permissions and only grants access to the user's selected photos.
 */
internal fun MainActivity.launchPrivacyPhotoPicker(course: CourseItem, week: Int) {
    if (busy) {
        message("请等待当前操作完成")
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
    message("系统没有可用的安全照片选择器")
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

    val courseName = state.semesters.firstOrNull { it.id == semesterId }
        ?.courses?.firstOrNull { it.id == courseId }?.name ?: "课程"

    if (requestCode == MainActivity.REQ_COURSE_CAMERA) {
        @Suppress("DEPRECATION")
        val fallbackBmp = data?.extras?.get("data") as? Bitmap
        background("正在保存照片…", {
            val saved = if (captureFile != null && captureFile.exists() && captureFile.length() > 0L) {
                CoursePhotoStore.importFromCaptureFile(this, captureFile, semesterId, courseId, targetWeek)
            } else null
            saved ?: fallbackBmp?.let {
                CoursePhotoStore.importFromBitmap(this, it, semesterId, courseId, targetWeek)
            }
        }) { entry ->
            if (entry == null) {
                message("未能读取拍摄的照片")
            } else {
                updateAllWidgets(this)
                PhoneAlarm.reschedule(this)
                render(keepScroll = true, animate = false)
                message("已保存照片到「$courseName」第${targetWeek}周")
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

    background("正在导入照片（共 ${uris.size} 张）…", {
        var imported = 0
        for (uri in uris) {
            if (CoursePhotoStore.importFromUri(this, uri, semesterId, courseId, targetWeek) != null) {
                imported++
            }
        }
        imported
    }) { count ->
        if (count == 0) {
            message("未能导入选中的照片")
        } else {
            updateAllWidgets(this)
            PhoneAlarm.reschedule(this)
            render(keepScroll = true, animate = false)
            message("已导入 $count 张照片到「$courseName」第${targetWeek}周")
        }
    }
    return true
}

internal fun Context.roundedOutline(radiusDp: Int): ViewOutlineProvider = object : ViewOutlineProvider() {
    override fun getOutline(view: View, outline: Outline) {
        outline.setRoundRect(0, 0, view.width, view.height, dp(radiusDp).toFloat())
    }
}

/**
 * Compact rounded thumbnail badge placed in the bottom-right corner of Today & Week Grid cards.
 */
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
            setBackgroundColor(0x28000000)
            val bmp = CoursePhotoStore.decodeThumbnail(context, latest.fileName, (px * 2).coerceAtLeast(96))
            if (bmp != null) setImageBitmap(bmp)
        }
        addView(img, FrameLayout.LayoutParams(px, px))
        // Crisp rounded glass border overlay on top of the image.
        addView(View(context).apply {
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = context.dp(radiusDp).toFloat()
                setStroke(context.dp(1).coerceAtLeast(2), borderColor)
            }
        }, FrameLayout.LayoutParams(px, px))

        if (photos.size > 1) {
            val badgeText = if (photos.size > 9) "9+" else "${photos.size}"
            addView(TextView(context).apply {
                text = badgeText
                textSize = if (sizeDp <= 28) 8.5f else 10f
                setTextColor(Color.WHITE)
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                gravity = Gravity.CENTER
                includeFontPadding = false
                background = context.rounded(countBg, 8)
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
) {
    val safeWeek = week.coerceIn(1, maxWeeks())
    val semesterId = state.activeId
    val formatter = SimpleDateFormat("M月d日 HH:mm", Locale.CHINA)

    buildGlassSheet(
        title = "${course.name} · 第${safeWeek}周",
        subtitle = "${weekdayNames[course.weekday - 1]} ${formatMin(course.startMin)}–${formatMin(course.endMin)}",
    ) { dialog, sheet ->
        val countHint = label("", 13.5f, colors.muted, bold = true)
        sheet.addView(countHint, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })

        val listHost = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val maxH = (resources.displayMetrics.heightPixels * 0.48f).toInt()
        val scroll = MaxHeightScrollView(this, maxH).apply { addView(listHost) }
        sheet.addView(scroll, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })

        val copyAllHolder = FrameLayout(this)
        sheet.addView(copyAllHolder, LinearLayout.LayoutParams(-1, -2))

        lateinit var rebuild: () -> Unit
        rebuild = {
            val photos = CoursePhotoStore.photosFor(this, semesterId, relatedCourseIds, safeWeek)
            countHint.text = if (photos.isEmpty()) "暂无照片备注，可拍照或从相册导入"
            else "共 ${photos.size} 张照片备注 · 点击图片可放大与文档增强"
            listHost.removeAllViews()
            copyAllHolder.removeAllViews()

            if (photos.isEmpty()) {
                listHost.addView(label("还没有给这节课添加照片", 15f, colors.muted).apply {
                    gravity = Gravity.CENTER
                    setPadding(dp(16), dp(26), dp(16), dp(26))
                })
            } else {
                for (entry in photos) {
                    val card = LinearLayout(this).apply {
                        orientation = LinearLayout.VERTICAL
                        background = rounded(colors.glassAlt, 18, colors.border)
                        setPadding(dp(10), dp(10), dp(10), dp(10))

                        val preview = ImageView(context).apply {
                            scaleType = ImageView.ScaleType.CENTER_CROP
                            outlineProvider = context.roundedOutline(14)
                            clipToOutline = true
                            setBackgroundColor(if (colors.night) 0xff161b26.toInt() else 0xffe5eaf2.toInt())
                            val bmp = CoursePhotoStore.decodeThumbnail(context, entry.fileName, dp(320))
                            if (bmp != null) setImageBitmap(bmp)
                            setOnClickListener {
                                openFullPhotoViewer(entry, course, safeWeek) {
                                    updateAllWidgets(this@openCoursePhotosSheet)
                                    render(keepScroll = true, animate = false)
                                    rebuild()
                                }
                            }
                        }
                        addView(preview, LinearLayout.LayoutParams(-1, dp(168)))

                        val timeStr = if (entry.createdAt > 0L) formatter.format(Date(entry.createdAt)) else "已保存"
                        val actions = LinearLayout(context).apply {
                            gravity = Gravity.CENTER_VERTICAL
                            setPadding(dp(2), dp(8), dp(2), 0)
                            addView(label(timeStr, 12.5f, colors.muted).apply {
                                fontFeatureSettings = "tnum"
                            }, LinearLayout.LayoutParams(0, -2, 1f))

                            addView(badgeChip("查看", colors.glass, colors.ink, colors.border) {
                                openFullPhotoViewer(entry, course, safeWeek) {
                                    updateAllWidgets(this@openCoursePhotosSheet)
                                    render(keepScroll = true, animate = false)
                                    rebuild()
                                }
                            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })

                            addView(badgeChip("复制", colors.accentSoft, colors.accent, colors.rim) {
                                openCopyPhotosSheet(listOf(entry), course, safeWeek)
                            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(6) })

                            addView(badgeChip("删除", colors.dangerSoft, colors.danger) {
                                glassConfirmSheet(
                                    title = "删除这张照片？",
                                    message = "仅删除本节课的这张照片备注（已复制到其他周/课程的副本不受影响）。",
                                    confirmText = "删除",
                                    danger = true,
                                ) {
                                    CoursePhotoStore.deletePhoto(this@openCoursePhotosSheet, entry.id)
                                    updateAllWidgets(this@openCoursePhotosSheet)
                                    render(keepScroll = true, animate = false)
                                    rebuild()
                                    message("已删除照片")
                                }
                            })
                        }
                        addView(actions)
                    }
                    listHost.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
                }

                if (photos.size > 1) {
                    copyAllHolder.addView(
                        tonalButton("复制全部（${photos.size} 张）到其他周或课程", colors) {
                            openCopyPhotosSheet(photos, course, safeWeek)
                        },
                        LinearLayout.LayoutParams(-1, dp(44)).apply { bottomMargin = dp(10) },
                    )
                }
            }
        }
        rebuild()

        val bar = LinearLayout(this).apply {
            addView(pillButton("拍照添加", colors, primary = true) {
                dialog.dismiss()
                launchNativeCameraForCourse(course, safeWeek)
            }, LinearLayout.LayoutParams(0, dp(48), 1.15f).apply { marginEnd = dp(8) })
            addView(tonalButton("相册导入", colors) {
                dialog.dismiss()
                launchPrivacyPhotoPicker(course, safeWeek)
            }, LinearLayout.LayoutParams(0, dp(48), 1f))
        }
        sheet.addView(bar)
    }
}

internal fun MainActivity.openCopyPhotosSheet(
    entries: List<CoursePhotoEntry>,
    sourceCourse: CourseItem,
    sourceWeek: Int,
) {
    if (entries.isEmpty()) return
    val total = maxWeeks()
    val options = mutableListOf<Pair<String, () -> Unit>>()

    if (sourceWeek < total) {
        val nextWk = sourceWeek + 1
        options += "复制到下一周本课程（第${nextWk}周）" to {
            val count = CoursePhotoStore.copyEntries(this, entries, state.activeId, sourceCourse.id, listOf(nextWk))
            updateAllWidgets(this)
            render(keepScroll = true, animate = false)
            message(if (count > 0) "已复制到第${nextWk}周「${sourceCourse.name}」" else "目标周次已有相同照片")
        }
    }
    if (sourceWeek > 1) {
        val prevWk = sourceWeek - 1
        options += "复制到上一周本课程（第${prevWk}周）" to {
            val count = CoursePhotoStore.copyEntries(this, entries, state.activeId, sourceCourse.id, listOf(prevWk))
            updateAllWidgets(this)
            render(keepScroll = true, animate = false)
            message(if (count > 0) "已复制到第${prevWk}周「${sourceCourse.name}」" else "目标周次已有相同照片")
        }
    }
    options += "复制到本课程的其他周次…" to {
        pickWeeksAndCopy(entries, sourceCourse, defaultWeek = (sourceWeek + 1).coerceAtMost(total))
    }
    options += "复制到其他课程…" to {
        val all = state.active.courses.sortedWith(compareBy(CourseItem::weekday, CourseItem::startMin, CourseItem::name))
        if (all.isEmpty()) {
            message("当前学期暂无其他课程")
        } else {
            val labels = all.map { c ->
                val room = c.room.takeIf { it.isNotBlank() }?.let { " · @$it" } ?: ""
                "${c.name}（${weekdayNames[c.weekday - 1]} ${formatMin(c.startMin)}–${formatMin(c.endMin)}$room）"
            }
            glassActionSheet("选择目标课程", labels, "将选中的 ${entries.size} 张照片复制到该课程") { idx ->
                val target = all[idx]
                pickWeeksAndCopy(entries, target, defaultWeek = sourceWeek.coerceIn(1, total))
            }
        }
    }

    glassActionSheet(
        title = "复制照片（${entries.size} 张）",
        items = options.map { it.first },
        subtitle = "来源：${sourceCourse.name} · 第${sourceWeek}周",
    ) { idx ->
        options[idx].second()
    }
}

private fun MainActivity.pickWeeksAndCopy(
    entries: List<CoursePhotoEntry>,
    targetCourse: CourseItem,
    defaultWeek: Int,
) {
    val total = maxWeeks()
    val scheduledWeeks = ScheduleEngine.parseWeeks(targetCourse.weeks)
    val items = (1..total).map { wk ->
        if (wk in scheduledWeeks) "第${wk}周（有课）" else "第${wk}周"
    }
    val initial = BooleanArray(total) { it + 1 == defaultWeek }
    glassMultiChoiceSheet(
        title = "选择复制到「${targetCourse.name}」的周次",
        items = items,
        initialChecked = initial,
        quickLabel = "全选有课周次",
        onQuick = { checked, refresh ->
            val allOn = scheduledWeeks.filter { it in 1..total }.all { checked[it - 1] }
            for (wk in 1..total) {
                checked[wk - 1] = !allOn && (wk in scheduledWeeks)
            }
            refresh()
        },
    ) { checked ->
        val weeks = (1..total).filter { checked[it - 1] }
        if (weeks.isEmpty()) return@glassMultiChoiceSheet "请至少选择一个周次"
        val added = CoursePhotoStore.copyEntries(this, entries, state.activeId, targetCourse.id, weeks)
        updateAllWidgets(this)
        render(keepScroll = true, animate = false)
        message(if (added > 0) "已复制到「${targetCourse.name}」共 ${weeks.size} 个周次" else "所选周次已有相同照片")
        null
    }
}

internal fun MainActivity.openFullPhotoViewer(
    initialEntry: CoursePhotoEntry,
    course: CourseItem,
    week: Int,
    onChanged: () -> Unit,
) {
    var currentEntry = initialEntry
    val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
    dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

    val zoomView = ZoomableImageView(this)
    fun reloadImage() {
        val bmp = CoursePhotoStore.decodeFullBitmap(this, currentEntry.fileName)
        zoomView.setBitmap(bmp)
    }
    reloadImage()

    val root = FrameLayout(this).apply {
        setBackgroundColor(Color.BLACK)
        addView(zoomView, FrameLayout.LayoutParams(-1, -1))
    }

    val topBar = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(0x99000000.toInt())
        setPadding(dp(16), dp(36), dp(14), dp(12))
        addView(label("${course.name} · 第${week}周", 16f, Color.WHITE, bold = true),
            LinearLayout.LayoutParams(0, -2, 1f))
        addView(badgeChip("关闭", 0x38ffffff, Color.WHITE) { dialog.dismiss() })
    }
    root.addView(topBar, FrameLayout.LayoutParams(-1, -2, Gravity.TOP))

    val bottomBar = LinearLayout(this).apply {
        gravity = Gravity.CENTER
        setBackgroundColor(0xaa000000.toInt())
        setPadding(dp(12), dp(12), dp(12), dp(22))

        fun actionPill(text: String, bg: Int, fg: Int, onClick: () -> Unit) = TextView(context).apply {
            this.text = text
            textSize = 13.5f
            setTextColor(fg)
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            gravity = Gravity.CENTER
            background = context.rounded(bg, 16)
            setPadding(context.dp(10), context.dp(10), context.dp(10), context.dp(10))
            setOnClickListener { onClick() }
        }

        addView(actionPill("文档增强", 0x440a84ff, Color.WHITE) {
            background("正在优化文档清晰度…", {
                val src = CoursePhotoStore.decodeFullBitmap(this@openFullPhotoViewer, currentEntry.fileName)
                    ?: error("无法读取照片")
                val enhanced = try {
                    CoursePhotoStore.enhanceDocument(src)
                } finally {
                    src.recycle()
                }
                try {
                    CoursePhotoStore.replaceWithProcessedBitmap(this@openFullPhotoViewer, currentEntry.id, enhanced)
                } finally {
                    enhanced.recycle()
                }
            }) { updated ->
                if (updated != null) {
                    currentEntry = updated
                    reloadImage()
                    onChanged()
                    message("已应用文档清晰度增强")
                }
            }
        }, LinearLayout.LayoutParams(0, -2, 1.15f).apply { marginEnd = dp(6) })

        addView(actionPill("旋转", 0x33ffffff, Color.WHITE) {
            background("正在旋转照片…", {
                val src = CoursePhotoStore.decodeFullBitmap(this@openFullPhotoViewer, currentEntry.fileName)
                    ?: error("无法读取照片")
                val rotated = try {
                    CoursePhotoStore.rotate90(src)
                } finally {
                    src.recycle()
                }
                try {
                    CoursePhotoStore.replaceWithProcessedBitmap(this@openFullPhotoViewer, currentEntry.id, rotated)
                } finally {
                    rotated.recycle()
                }
            }) { updated ->
                if (updated != null) {
                    currentEntry = updated
                    reloadImage()
                    onChanged()
                }
            }
        }, LinearLayout.LayoutParams(0, -2, 0.85f).apply { marginEnd = dp(6) })

        addView(actionPill("复制", 0x33ffffff, Color.WHITE) {
            openCopyPhotosSheet(listOf(currentEntry), course, week)
        }, LinearLayout.LayoutParams(0, -2, 0.85f).apply { marginEnd = dp(6) })

        addView(actionPill("删除", 0x55ef4444, Color.WHITE) {
            glassConfirmSheet(
                title = "删除这张照片？",
                message = "仅删除本节课的这张照片备注。",
                confirmText = "删除",
                danger = true,
            ) {
                CoursePhotoStore.deletePhoto(this@openFullPhotoViewer, currentEntry.id)
                dialog.dismiss()
                onChanged()
                message("已删除照片")
            }
        }, LinearLayout.LayoutParams(0, -2, 0.85f))
    }
    root.addView(bottomBar, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM))

    dialog.setContentView(root)
    dialog.window?.apply {
        setBackgroundDrawable(ColorDrawable(Color.BLACK))
        setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
    }
    dialog.show()
}

/**
 * Lightweight pinch-to-zoom, double-tap zoom, and pan ImageView for inspecting document & blackboard photos.
 */
@SuppressLint("AppCompatCustomView")
private class ZoomableImageView(context: Context) : ImageView(context) {
    private val imgMatrix = Matrix()
    private val values = FloatArray(9)
    private var baseScale = 1f
    private var currentScale = 1f
    private var bitmapRef: Bitmap? = null
    private var lastX = 0f
    private var lastY = 0f
    private var dragging = false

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
                lastX = event.x
                lastY = event.y
                dragging = true
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragging && !scaleDetector.isInProgress && currentScale > 1.02f) {
                    imgMatrix.postTranslate(event.x - lastX, event.y - lastY)
                    clampTranslation()
                    imageMatrix = imgMatrix
                }
                lastX = event.x
                lastY = event.y
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> dragging = false
        }
        return true
    }
}
