package com.fengyu.coursewatch;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.text.TextUtils;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public class SettingsActivity extends Activity {
    private TextView reminderButton;
    private float rowTextSize;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION);

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setBackgroundColor(Color.BLACK);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        float width = getResources().getDisplayMetrics().widthPixels;
        float height = getResources().getDisplayMetrics().heightPixels;
        int side = ScreenShape.edgeInset(this, width, height);
        int vertical = ScreenShape.isRound(this) ? Math.round(Math.min(width, height) * 0.11f) : 8;
        root.setPadding(side, vertical, side, vertical);
        scroll.addView(root);

        rowTextSize = ScreenShape.isRound(this) ? 17f : 18f;
        root.addView(actionRow("‹  设置", "", v -> finish()), rowParams());
        LinearLayout reminder = actionRow("提前提醒", "", v ->
                startActivity(new Intent(this, ReminderPickerActivity.class)));
        reminderButton = (TextView) reminder.getChildAt(1);
        root.addView(reminder, rowParams());
        root.addView(toggleRow("提醒震动", UserSettings.vibrate(this), false), rowParams());
        root.addView(toggleRow("提醒亮屏并置顶", UserSettings.wakeScreen(this), true), rowParams());
        root.addView(actionRow("节假日提醒", UserSettings.holidayReminders(this) ? "开" : "关", v -> {
            boolean enabled = !UserSettings.holidayReminders(this);
            UserSettings.setHolidayReminders(this, enabled);
            ((TextView) ((LinearLayout) v).getChildAt(1)).setText(enabled ? "开" : "关");
        }), rowParams());
        root.addView(actionRow("Wi-Fi 接收课表", "›", v ->
                startActivity(new Intent(this, ReceiveScheduleActivity.class))), rowParams());
        root.addView(actionRow("蓝牙接收课表", "›", v ->
                startActivity(new Intent(this, BluetoothReceiveActivity.class))), rowParams());

        setContentView(scroll);
    }

    @Override protected void onResume() {
        super.onResume();
        if (reminderButton != null) {
            reminderButton.setText(UserSettings.reminderMinutes(this) + " 分");
        }
    }

    private TextView label(String text) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextColor(Color.WHITE);
        view.setTextSize(rowTextSize);
        view.setIncludeFontPadding(false);
        view.setSingleLine(true);
        view.setEllipsize(TextUtils.TruncateAt.END);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setPadding(dp(4), 0, dp(4), 0);
        return view;
    }

    private LinearLayout actionRow(String text, String detail, View.OnClickListener click) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = label(text);
        title.setSingleLine(false);
        title.setMaxLines(2);
        title.setLineSpacing(0f, 0.95f);
        row.addView(title, new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.MATCH_PARENT, 1f));
        TextView value = label(detail);
        value.setPadding(0, 0, 0, 0);
        value.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        row.addView(value, new LinearLayout.LayoutParams(dp(48),
                LinearLayout.LayoutParams.MATCH_PARENT));
        android.util.TypedValue background = new android.util.TypedValue();
        getTheme().resolveAttribute(android.R.attr.selectableItemBackground, background, true);
        row.setBackgroundResource(background.resourceId);
        row.setFocusable(true);
        row.setOnClickListener(click);
        return row;
    }

    private View toggleRow(String text, boolean checked, boolean wake) {
        LinearLayout row = actionRow(text, checked ? "开" : "关", null);
        TextView value = (TextView) row.getChildAt(1);
        row.setOnClickListener(v -> {
            boolean next = wake ? !UserSettings.wakeScreen(this) : !UserSettings.vibrate(this);
            if (wake) UserSettings.setWakeScreen(this, next);
            else UserSettings.setVibrate(this, next);
            value.setText(next ? "开" : "关");
        });
        return row;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }

    private LinearLayout.LayoutParams rowParams() {
        return new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(48));
    }
}
