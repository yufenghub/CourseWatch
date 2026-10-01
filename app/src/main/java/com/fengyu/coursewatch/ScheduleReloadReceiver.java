package com.fengyu.coursewatch;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * ADB companion script calls this after pushing schedule.md.
 */
public class ScheduleReloadReceiver extends BroadcastReceiver {
    public static final String ACTION_RELOAD = "com.fengyu.coursewatch.RELOAD";

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent != null && ACTION_RELOAD.equals(intent.getAction())) {
            ScheduleFileStore.invalidate();
            ScheduleFileStore.load(context);
            UserSettings.acceptImportedDefaults(context);
            ReminderReceiver.createChannel(context);
            AlarmScheduler.rescheduleAll(context);
        }
    }
}
