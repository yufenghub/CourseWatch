package com.fengyu.coursewatch;

import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothServerSocket;
import android.bluetooth.BluetoothSocket;
import android.graphics.Color;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.util.UUID;

/** Accepts a schedule from the paired Android phone over Bluetooth RFCOMM. */
public class BluetoothReceiveActivity extends Activity {
    private static final String TAG = "CourseWatchBluetooth";
    public static final UUID SERVICE_UUID = UUID.fromString("f47a0fae-05e6-4cf0-979e-678bf2c59df8");
    private static final int MAX_BYTES = 1024 * 1024;
    private volatile boolean running;
    private BluetoothServerSocket server;
    private TextView status;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN,
                WindowManager.LayoutParams.FLAG_FULLSCREEN);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        float width = getResources().getDisplayMetrics().widthPixels;
        float height = getResources().getDisplayMetrics().heightPixels;
        int side = ScreenShape.edgeInset(this, width, height);
        int vertical = ScreenShape.isRound(this) ? Math.round(Math.min(width, height) * 0.10f) : 20;
        root.setPadding(side, vertical, side, vertical);
        root.setBackgroundColor(Color.BLACK);
        TextView title = line("蓝牙接收课表", 22);
        root.addView(title);
        status = line("正在准备…", 17);
        status.setPadding(0, 22, 0, 18);
        root.addView(status);
        TextView hint = line("手机选择已配对手表\n选课表文件后发送", 14);
        root.addView(hint);
        TextView close = line("关闭", 16);
        close.setPadding(0, 22, 0, 0);
        close.setOnClickListener(v -> finish());
        root.addView(close);
        setContentView(root);
        startListening();
    }

    private TextView line(String value, int size) {
        TextView v = new TextView(this);
        v.setText(value);
        v.setTextColor(Color.WHITE);
        v.setTextSize(size);
        v.setGravity(Gravity.CENTER);
        return v;
    }

    private void show(String text) {
        runOnUiThread(() -> status.setText(text));
    }

    private void startListening() {
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            show("请先打开手表蓝牙");
            return;
        }
        running = true;
        new Thread(() -> {
            try {
                server = adapter.listenUsingRfcommWithServiceRecord("CourseWatch", SERVICE_UUID);
                Log.i(TAG, "RFCOMM receiver listening");
                show("等待手机连接…");
                while (running) {
                    try (BluetoothSocket socket = server.accept()) {
                        if (!running) break;
                        show("正在接收并校验…");
                        int outcome = receive(socket);
                        if (outcome == 1) {
                            running = false;
                            runOnUiThread(() -> status.postDelayed(this::finish, 2500L));
                        } else if (outcome == 0 && running) {
                            show("导入失败，可重新发送");
                        }
                    } catch (Exception e) {
                        if (running) show("连接中断，可重新发送");
                    }
                }
            } catch (Exception e) {
                Log.e(TAG, "RFCOMM receiver could not start", e);
                if (running) show("蓝牙接收启动失败：" + e.getMessage());
            } finally {
                closeServer();
            }
        }, "CourseWatch-BluetoothReceive").start();
    }

    private int receive(BluetoothSocket socket) throws Exception {
        DataInputStream in = new DataInputStream(socket.getInputStream());
        DataOutputStream out = new DataOutputStream(socket.getOutputStream());
        File incoming = new File(getCacheDir(), "bluetooth-schedule.pending");
        try {
            String command = in.readUTF();
            if ("CWTEST1".equals(command)) {
                ReminderReceiver.showTest(this);
                out.writeUTF("OK:测试提醒已显示，原课表未改动");
                out.flush();
                show("测试提醒已显示，可继续传输");
                return 2;
            }
            if (!"CW1".equals(command)) {
                out.writeUTF("ERROR:协议不匹配");
                out.flush();
                return 0;
            }
            int length = in.readInt();
            if (length < 1 || length > MAX_BYTES) {
                out.writeUTF("ERROR:文件为空或超过 1 MB");
                out.flush();
                return 0;
            }
            try (FileOutputStream file = new FileOutputStream(incoming)) {
                byte[] buffer = new byte[8192];
                int remaining = length;
                while (remaining > 0) {
                    int read = in.read(buffer, 0, Math.min(buffer.length, remaining));
                    if (read < 0) throw new java.io.EOFException("传输中断");
                    file.write(buffer, 0, read);
                    remaining -= read;
                }
            }
            ScheduleImporter.ValidationResult result = ScheduleImporter.validateAndParse(incoming);
            if (!result.isValid) {
                out.writeUTF("ERROR:" + result.errorMessage);
                out.flush();
                show("课表校验失败");
                return 0;
            }
            ScheduleImporter.apply(this, incoming, result);
            String response = "OK:已导入 " + result.courseCount + " 门课程";
            out.writeUTF(response);
            out.flush();
            show(response.substring(3));
            return 1;
        } finally {
            if (incoming.exists()) incoming.delete();
        }
    }

    private void closeServer() {
        try { if (server != null) server.close(); } catch (Exception ignored) {}
        server = null;
    }

    @Override protected void onDestroy() {
        running = false;
        closeServer();
        super.onDestroy();
    }
}
