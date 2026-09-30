package com.fengyu.coursewatch_phone

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import io.flutter.embedding.android.FlutterActivity
import io.flutter.embedding.engine.FlutterEngine
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.io.DataInputStream
import java.io.DataOutputStream
import java.util.UUID

class MainActivity : FlutterActivity() {
    private val channelName = "coursewatch/native"
    private val serviceUuid = UUID.fromString("f47a0fae-05e6-4cf0-979e-678bf2c59df8")
    private var pending: Pair<MethodCall, MethodChannel.Result>? = null
    private var pendingNotification: MethodChannel.Result? = null
    private var confirmAfterFloatingSettings = false
    private val reminderHandler = Handler(Looper.getMainLooper())
    private val reminderTick = object : Runnable {
        override fun run() {
            PhoneReminderScheduler.scheduleNext(this@MainActivity)
            reminderHandler.postDelayed(this, 15_000L)
        }
    }

    override fun onResume() {
        super.onResume()
        PhoneReminderScheduler.scheduleNext(this, force = true)
        reminderHandler.removeCallbacks(reminderTick)
        reminderHandler.postDelayed(reminderTick, 15_000L)
    }

    override fun onPause() {
        reminderHandler.removeCallbacks(reminderTick)
        super.onPause()
    }

    @Deprecated("Android activity result callback")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == 4204 && confirmAfterFloatingSettings) {
            confirmAfterFloatingSettings = false
            // Wait for the system settings window to leave before showing the banner.
            reminderHandler.postDelayed({ PhoneReminderScheduler.confirm(this) }, 700L)
        }
    }

    override fun configureFlutterEngine(flutterEngine: FlutterEngine) {
        super.configureFlutterEngine(flutterEngine)
        MethodChannel(flutterEngine.dartExecutor.binaryMessenger, channelName)
            .setMethodCallHandler { call, result ->
                if (call.method == "pairedDevices" || call.method == "sendSchedule" ||
                    call.method == "sendTestReminder") {
                    if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(
                            Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                        pending = call to result
                        requestPermissions(arrayOf(Manifest.permission.BLUETOOTH_CONNECT), 4201)
                        return@setMethodCallHandler
                    }
                }
                handleCall(call, result)
            }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>,
                                            grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == 4202) {
            pendingNotification?.success(grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED)
            pendingNotification = null
            return
        }
        if (requestCode != 4201) return
        val request = pending ?: return
        pending = null
        if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED) {
            handleCall(request.first, request.second)
        } else {
            request.second.error("permission", "请允许“附近设备”权限后重试", null)
        }
    }

    private fun handleCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "phoneNotificationStatus" -> result.success(PhoneReminderScheduler.status(this))
            "confirmPhoneNotification" -> {
                if (PhoneReminderScheduler.needsFloatingSetup()) {
                    confirmAfterFloatingSettings = true
                    try {
                        startActivityForResult(PhoneReminderScheduler.settingsIntent(this), 4204)
                    } catch (_: android.content.ActivityNotFoundException) {
                        confirmAfterFloatingSettings = false
                        PhoneReminderScheduler.openSettings(this)
                    }
                    Toast.makeText(this, "请开启悬浮通知", Toast.LENGTH_LONG).show()
                } else {
                    reminderHandler.postDelayed({ PhoneReminderScheduler.confirm(this) }, 700L)
                }
                result.success(true)
            }
            "testPhoneNotification" -> result.success(PhoneReminderScheduler.test(this))
            "openPhoneNotificationSettings" -> {
                PhoneReminderScheduler.openSettings(this)
                result.success(null)
            }
            "pairedDevices" -> {
                try {
                    val adapter = BluetoothAdapter.getDefaultAdapter()
                    if (adapter == null || !adapter.isEnabled) {
                        result.error("bluetooth_off", "请先打开手机蓝牙", null)
                        return
                    }
                    result.success(adapter.bondedDevices.map {
                        mapOf("name" to (it.name ?: "蓝牙设备"), "address" to it.address)
                    }.sortedBy { it["name"] })
                } catch (error: Exception) {
                    result.error("bluetooth", error.message ?: "读取蓝牙设备失败", null)
                }
            }
            "sendSchedule" -> {
                val address = call.argument<String>("address")
                val content = call.argument<String>("schedule")
                if (address.isNullOrBlank() || content.isNullOrBlank()) {
                    result.error("input", "请先选择手表并添加课程", null)
                    return
                }
                val bytes = content.toByteArray(Charsets.UTF_8)
                if (bytes.size > 1024 * 1024) {
                    result.error("size", "课表超过 1 MB", null)
                    return
                }
                Thread {
                    try {
                        val adapter = BluetoothAdapter.getDefaultAdapter()
                            ?: error("手机不支持蓝牙")
                        adapter.getRemoteDevice(address)
                            .createRfcommSocketToServiceRecord(serviceUuid).use { socket ->
                                socket.connect()
                                DataOutputStream(socket.outputStream).apply {
                                    writeUTF("CW1")
                                    writeInt(bytes.size)
                                    write(bytes)
                                    flush()
                                }
                                val reply = DataInputStream(socket.inputStream).readUTF()
                                runOnUiThread { result.success(reply) }
                            }
                    } catch (error: Exception) {
                        runOnUiThread { result.error("send", error.message ?: "蓝牙发送失败", null) }
                    }
                }.start()
            }
            "sendTestReminder" -> {
                val address = call.argument<String>("address")
                if (address.isNullOrBlank()) {
                    result.error("input", "请先选择已配对手表", null)
                    return
                }
                Thread {
                    try {
                        val adapter = BluetoothAdapter.getDefaultAdapter()
                            ?: error("手机不支持蓝牙")
                        adapter.getRemoteDevice(address)
                            .createRfcommSocketToServiceRecord(serviceUuid).use { socket ->
                                socket.connect()
                                DataOutputStream(socket.outputStream).apply {
                                    writeUTF("CWTEST1")
                                    flush()
                                }
                                val reply = DataInputStream(socket.inputStream).readUTF()
                                runOnUiThread { result.success(reply) }
                            }
                    } catch (error: Exception) {
                        runOnUiThread { result.error("test", error.message ?: "测试提醒发送失败", null) }
                    }
                }.start()
            }
            "requestNotificationPermission" -> {
                PhoneReminderScheduler.prepare(this)
                if (Build.VERSION.SDK_INT < 33 || checkSelfPermission(
                        Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) {
                    result.success(true)
                } else {
                    pendingNotification = result
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 4202)
                }
            }
            "updateWidget" -> {
                val prefs = getSharedPreferences("course_widget", MODE_PRIVATE)
                prefs.edit().putString("title", call.argument("title"))
                    .putString("semester", call.argument("semester"))
                    .putString("semesterStart", call.argument("semesterStart"))
                    .putString("events", call.argument("events"))
                    .putInt("reminderMinutes", call.argument<Int>("reminderMinutes") ?: 10)
                    .putBoolean("notificationsEnabled", call.argument<Boolean>("notificationsEnabled") ?: false)
                    .apply()
                CourseWidgetProvider.updateAll(this)
                PhoneReminderScheduler.scheduleNext(this)
                result.success(null)
            }
            else -> result.notImplemented()
        }
    }
}
