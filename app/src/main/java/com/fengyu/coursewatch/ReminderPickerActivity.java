package com.fengyu.coursewatch;

import android.app.Activity;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;

/** Full-screen vertical wheel for the reminder offset (0-180 minutes). */
public class ReminderPickerActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION);
        setContentView(new Wheel());
    }

    private final class Wheel extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private int selected = UserSettings.reminderMinutes(ReminderPickerActivity.this);
        private float lastY, accumulated;
        private boolean moved;

        Wheel() {
            super(ReminderPickerActivity.this);
            setBackgroundColor(Color.BLACK);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth(), h = getHeight();
            boolean round = ScreenShape.isRound(ReminderPickerActivity.this);
            float center = h * 0.47f;
            float step = h * 0.135f;
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            paint.setColor(Color.WHITE);
            paint.setTextSize(Math.min(30f, h * 0.072f));
            canvas.drawText("提前提醒", w / 2f, h * 0.14f, paint);
            canvas.drawText("‹", round ? w * 0.18f : 26f, h * 0.14f, paint);

            for (int offset = -2; offset <= 2; offset++) {
                int minute = selected + offset;
                if (minute < 0 || minute > 180) continue;
                paint.setTypeface(Typeface.create("sans-serif", offset == 0 ? Typeface.BOLD : Typeface.NORMAL));
                paint.setTextSize(offset == 0 ? h * 0.125f : h * 0.07f);
                paint.setColor(offset == 0 ? Color.WHITE :
                        Color.argb(Math.abs(offset) == 1 ? 160 : 80, 255, 255, 255));
                Paint.FontMetrics fm = paint.getFontMetrics();
                float y = center + offset * step - (fm.ascent + fm.descent) / 2f;
                canvas.drawText(offset == 0 ? minute + " 分钟" : String.valueOf(minute), w / 2f, y, paint);
            }

            paint.setColor(Color.WHITE);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(1.5f);
            canvas.drawRoundRect(new RectF(w * (round ? 0.27f : 0.17f),
                            round ? h * 0.80f : h - 67f,
                            w * (round ? 0.73f : 0.83f),
                            round ? h * 0.90f : h - 15f),
                    18f, 18f, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setTextSize(24f);
            canvas.drawText("保存", w / 2f, round ? h * 0.868f : h - 31f, paint);
        }

        @Override public boolean onTouchEvent(MotionEvent event) {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    lastY = event.getY();
                    accumulated = 0f;
                    moved = false;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float delta = lastY - event.getY();
                    if (Math.abs(delta) > 2f) moved = true;
                    accumulated += delta;
                    lastY = event.getY();
                    float step = getHeight() * 0.135f;
                    int change = (int) (accumulated / step);
                    if (change != 0) {
                        selected = Math.max(0, Math.min(180, selected + change));
                        accumulated -= change * step;
                        invalidate();
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                    if (!moved) {
                        if (event.getY() > getHeight() * (ScreenShape.isRound(ReminderPickerActivity.this)
                                ? 0.78f : 1f) - (ScreenShape.isRound(ReminderPickerActivity.this) ? 0f : 80f)) {
                            UserSettings.setReminderMinutes(ReminderPickerActivity.this, selected);
                            finish();
                        } else if (event.getY() < getHeight() * 0.2f) {
                            finish();
                        } else {
                            int offset = Math.round((event.getY() - getHeight() * 0.47f)
                                    / (getHeight() * 0.135f));
                            selected = Math.max(0, Math.min(180, selected + offset));
                            invalidate();
                        }
                    }
                    return true;
                default:
                    return true;
            }
        }
    }
}
