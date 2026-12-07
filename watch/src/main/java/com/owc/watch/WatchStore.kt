package com.owc.watch

import android.content.Context
import android.util.Log
import com.owc.shared.ScheduleCodec
import com.owc.shared.SchedulePayload
import com.owc.shared.WatchConfig
import org.json.JSONException
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

object WatchStore {
    private val defaults = WatchConfig()

    private fun prefs(context: Context) = context.getSharedPreferences("owc", Context.MODE_PRIVATE)

    fun loadSchedule(context: Context): SchedulePayload? {
        val file = File(context.filesDir, "schedule.json")
        if (!file.exists()) return null
        return try {
            ScheduleCodec.fromJson(file.readText())
        } catch (error: IOException) {
            Log.w("OWCWatch", "Cannot read schedule", error)
            null
        } catch (error: JSONException) {
            Log.w("OWCWatch", "Invalid saved schedule", error)
            null
        } catch (error: IllegalArgumentException) {
            Log.w("OWCWatch", "Invalid saved schedule", error)
            null
        }
    }

    @Synchronized
    fun saveSchedule(context: Context, payload: SchedulePayload) {
        val file = File(context.filesDir, "schedule.json")
        val temp = File(context.filesDir, "schedule.json.tmp")
        try {
            temp.outputStream().use {
                it.write(ScheduleCodec.toJson(payload).toByteArray())
                it.fd.sync()
            }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
        payload.config?.let { saveConfig(context, it) }
    }

    fun loadConfig(context: Context): WatchConfig = with(prefs(context)) {
        val showRoom = if (!getBoolean("room_default_v2", false)) {
            edit().putBoolean("showRoom", true).putBoolean("room_default_v2", true).apply()
            true
        } else {
            getBoolean("showRoom", defaults.showRoom)
        }
        WatchConfig(
            leadMinutes = getInt("leadMinutes", defaults.leadMinutes),
            vibrate = getBoolean("vibrate", defaults.vibrate),
            showRoom = showRoom,
            showWeek = getBoolean("showWeek", defaults.showWeek),
            skipHolidays = getBoolean("skipHolidays", defaults.skipHolidays),
        )
    }

    fun saveConfig(context: Context, config: WatchConfig) {
        prefs(context).edit()
            .putInt("leadMinutes", config.leadMinutes)
            .putBoolean("vibrate", config.vibrate)
            .putBoolean("showRoom", config.showRoom)
            .putBoolean("room_default_v2", true)
            .putBoolean("showWeek", config.showWeek)
            .putBoolean("skipHolidays", config.skipHolidays)
            .remove("showCountdown")
            .apply()
    }

    fun lastNotifiedKey(context: Context): String? = prefs(context).getString("lastNotifiedKey", null)

    fun setLastNotifiedKey(context: Context, key: String) {
        prefs(context).edit().putString("lastNotifiedKey", key).apply()
    }

    fun pendingReschedule(context: Context): Boolean = prefs(context).getBoolean("pendingReschedule", false)

    fun setPendingReschedule(context: Context, pending: Boolean) {
        val prefs = prefs(context)
        if (prefs.getBoolean("pendingReschedule", false) != pending) {
            prefs.edit().putBoolean("pendingReschedule", pending).apply()
        }
    }

    // Only this app can issue reminder and wake commands to its exported components.
    fun wakeToken(context: Context): String = prefs(context).getString("wakeToken", null)
        ?: UUID.randomUUID().toString().also { prefs(context).edit().putString("wakeToken", it).apply() }
}
