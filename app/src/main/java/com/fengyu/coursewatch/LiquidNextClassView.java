package com.fengyu.coursewatch;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.os.Vibrator;
import android.text.TextPaint;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

/** Four full-height lines, with each row constrained to the round-screen chord. */
public class LiquidNextClassView extends View {
    public interface OnReceiveModeListener { void onReceiveModeRequested(); }
    public interface OnSettingsListener { void onSettingsRequested(); }

    private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final int touchSlop;
    private final DateTimeFormatter clockFormat = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT);
    private ScheduleUtils.ScheduleStatus status;
    private OnReceiveModeListener receiveListener;
    private OnSettingsListener settingsListener;
    private float downX, downY;
    private boolean longPressed;

    private final Runnable longPress = () -> {
        longPressed = true;
        performLongClick();
        if (receiveListener != null) receiveListener.onReceiveModeRequested();
    };

    public LiquidNextClassView(Context context) {
        super(context);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        setClickable(true);
        setLongClickable(true);
        setContentDescription("课表主页。左滑进入设置，长按接收课表");
    }

    public void setOnReceiveModeListener(OnReceiveModeListener listener) {
        receiveListener = listener;
    }

    public void setOnSettingsListener(OnSettingsListener listener) {
        settingsListener = listener;
    }

    public void setStatus(ScheduleUtils.ScheduleStatus newStatus, java.time.LocalDate ignored) {
        status = newStatus;
        invalidate();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(Color.BLACK);
        float w = getWidth();
        float h = getHeight();
        if (w <= 0 || h <= 0) return;

        ScheduleUtils.Occurrence lesson = status == null ? null : status.hero;
        String clock = LocalTime.now().format(clockFormat);
        String name = lesson == null ? "暂无课程" : safe(lesson.course.name, "未命名课程");
        String room = lesson == null ? "—" : safe(lesson.course.room, "地点未填写");
        String time = lesson == null ? "—" : "周" + ScheduleUtils.weekdayName(lesson.course.weekday)
                + " " + lesson.course.startTime + "—" + lesson.course.endTime;

        float row = h / 4f;
        drawLine(canvas, clock, w, h, row * 0.5f, row * 0.73f, true);
        drawLine(canvas, name, w, h, row * 1.5f, row * 0.66f, true);
        drawLine(canvas, room, w, h, row * 2.5f, row * 0.56f, false);
        drawLine(canvas, time, w, h, row * 3.5f, row * 0.49f, false);
    }

    private void drawLine(Canvas canvas, String value, float width, float height, float centerY,
                          float preferredSize, boolean bold) {
        textPaint.setColor(Color.WHITE);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTypeface(Typeface.create("sans-serif", bold ? Typeface.BOLD : Typeface.NORMAL));
        float available = ScreenShape.safeWidth(getContext(), width, height, centerY, 28f);
        float size = preferredSize;
        textPaint.setTextSize(size);
        if (textPaint.measureText(value) > available) {
            size *= available / textPaint.measureText(value);
            textPaint.setTextSize(Math.max(size, 22f));
        }
        if (textPaint.measureText(value) > available) {
            value = android.text.TextUtils.ellipsize(value, textPaint, available,
                    android.text.TextUtils.TruncateAt.END).toString();
        }
        Paint.FontMetrics fm = textPaint.getFontMetrics();
        canvas.drawText(value, width / 2f, centerY - (fm.ascent + fm.descent) / 2f, textPaint);
    }

    private String safe(String value, String fallback) {
        return value == null || value.trim().isEmpty() ? fallback : value.trim();
    }

    @Override public boolean performLongClick() {
        try {
            Vibrator v = (Vibrator) getContext().getSystemService(Context.VIBRATOR_SERVICE);
            if (v != null) v.vibrate(60);
        } catch (Exception ignored) {}
        return super.performLongClick();
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                longPressed = false;
                postDelayed(longPress, 900L);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (Math.abs(event.getX() - downX) > touchSlop ||
                        Math.abs(event.getY() - downY) > touchSlop) removeCallbacks(longPress);
                return true;
            case MotionEvent.ACTION_UP:
                removeCallbacks(longPress);
                if (!longPressed && downX - event.getX() > 55f &&
                        Math.abs(event.getY() - downY) < 90f && settingsListener != null) {
                    settingsListener.onSettingsRequested();
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                removeCallbacks(longPress);
                return true;
            default:
                return true;
        }
    }
}
