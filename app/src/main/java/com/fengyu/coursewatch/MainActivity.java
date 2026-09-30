package com.fengyu.coursewatch;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;

import java.time.LocalDate;

/**
 * User-facing watch UI: deliberately only shows the next class.
 * Schedule editing is moved to the ADB companion tool / schedule.md.
 */
public class MainActivity extends Activity {
    private LiquidNextClassView view;
    private final Handler handler = new Handler();
    private long lastModified = -1L;

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            refresh(false);
            handler.postDelayed(this, 60_000L);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        enterImmersive();

        ScheduleFileStore.ensureExists(this);
        ScheduleFileStore.load(this);
        ReminderReceiver.createChannel(this);
        AlarmScheduler.rescheduleAll(this);

        view = new LiquidNextClassView(this);
        view.setOnReceiveModeListener(() -> {
            Intent intent = new Intent(MainActivity.this, ReceiveScheduleActivity.class);
            startActivity(intent);
        });
        view.setOnSettingsListener(() -> startActivity(new Intent(MainActivity.this, SettingsActivity.class)));
        setContentView(view);
        refresh(true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        applyReminderWake(getIntent());
        enterImmersive();
        refresh(false);
        handler.removeCallbacks(tick);
        handler.postDelayed(tick, 1000L);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        applyReminderWake(intent);
        refresh(false);
    }

    private void applyReminderWake(Intent intent) {
        if (intent != null && intent.getBooleanExtra("wake_for_reminder", false)) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
            intent.removeExtra("wake_for_reminder");
        }
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(tick);
        super.onPause();
    }

    @Override public void onBackPressed() {
        Intent stop = new Intent(this, ReminderWindowService.class);
        stop.setAction(ReminderWindowService.ACTION_STOP);
        startService(stop);
        super.onBackPressed();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) enterImmersive();
    }

    private void refresh(boolean forceReschedule) {
        long modified = ScheduleFileStore.modifiedAt(this);
        if (forceReschedule || modified != lastModified) {
            ScheduleFileStore.load(this);
            if (!forceReschedule) AlarmScheduler.rescheduleAll(this);
            lastModified = modified;
        }
        ScheduleUtils.ScheduleStatus status = ScheduleUtils.getScheduleStatus(this);
        view.setStatus(status, LocalDate.now());
    }

    private void enterImmersive() {
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
        );
    }
}
