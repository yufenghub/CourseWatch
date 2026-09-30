package com.fengyu.coursewatch;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        ScheduleFileStore.ensureExists(context);
        ScheduleFileStore.load(context);
        ReminderReceiver.createChannel(context);
        AlarmScheduler.rescheduleAll(context);
    }
}
