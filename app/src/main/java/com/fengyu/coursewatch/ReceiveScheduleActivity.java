package com.fengyu.coursewatch;

import android.app.Activity;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;

import java.io.IOException;

/** Minimal Wi-Fi receiver: only a QR code and its address. */
public class ReceiveScheduleActivity extends Activity implements ScheduleWebServer.OnScheduleImportListener {
    private ScheduleWebServer server;
    private ReceiverView view;
    private String address = "未连接 Wi-Fi";
    private Bitmap code;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION);
        view = new ReceiverView();
        setContentView(view);
    }

    @Override protected void onResume() {
        super.onResume();
        startReceiver();
    }

    @Override protected void onPause() {
        if (server != null) {
            server.stop();
            server = null;
        }
        super.onPause();
    }

    private void startReceiver() {
        if (server != null) return;
        String ip = NetworkUtils.getLocalIpAddress(this);
        if (ip == null || ip.isEmpty()) {
            address = "未连接 Wi-Fi";
            code = null;
            view.invalidate();
            return;
        }
        try {
            server = new ScheduleWebServer(this);
            server.setOnScheduleImportListener(this);
            server.start(5000, false);
            address = "http://" + ip + ":" + ScheduleWebServer.DEFAULT_PORT;
            code = QrCodeGen.encodeText(address, QrCodeGen.Ecc.MEDIUM).toBitmap(8, 4);
        } catch (IOException | IllegalArgumentException e) {
            if (server != null) server.stop();
            server = null;
            address = "接收服务启动失败";
            code = null;
        }
        view.invalidate();
    }

    @Override public void onScheduleImported(ScheduleImporter.ValidationResult result) {
        view.postDelayed(this::finish, 1200L);
    }

    private final class ReceiverView extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Rect source = new Rect();
        private final RectF target = new RectF();

        ReceiverView() { super(ReceiveScheduleActivity.this); }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            canvas.drawColor(Color.BLACK);
            float w = getWidth(), h = getHeight();
            if (w <= 0 || h <= 0) return;
            boolean round = ScreenShape.isRound(ReceiveScheduleActivity.this);
            float square = round ? Math.min(w, h) * 0.66f : Math.min(w * 0.78f, h * 0.7f);
            float left = (w - square) / 2f;
            float top = round ? (h - square) * 0.42f : (h - square) * 0.36f;
            if (code != null) {
                paint.setColor(Color.WHITE);
                canvas.drawRoundRect(left, top, left + square, top + square,
                        12f, 12f, paint);
                float pad = square * 0.02f;
                source.set(0, 0, code.getWidth(), code.getHeight());
                target.set(left + pad, top + pad, left + square - pad, top + square - pad);
                canvas.drawBitmap(code, source, target, null);
            }
            paint.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            paint.setColor(Color.WHITE);
            paint.setTextAlign(Paint.Align.CENTER);
            float size = Math.min(22f, w * 0.052f);
            paint.setTextSize(size);
            float addressY = top + square + (h - top - square) * 0.55f;
            float safe = ScreenShape.safeWidth(ReceiveScheduleActivity.this,
                    w, h, addressY, 24f);
            while (paint.measureText(address) > safe && size > 12f) {
                size -= 1f;
                paint.setTextSize(size);
            }
            canvas.drawText(address, w / 2f, addressY, paint);
        }
    }
}
