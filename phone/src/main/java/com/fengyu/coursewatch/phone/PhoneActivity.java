package com.fengyu.coursewatch.phone;

import android.Manifest;
import android.app.Activity;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothSocket;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;

import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

/** Paired-phone companion for direct Bluetooth schedule transfer. */
public class PhoneActivity extends Activity {
    private static final int PICK_FILE = 1;
    private static final int REQUEST_CONNECT = 2;
    private static final int MAX_BYTES = 1024 * 1024;
    private static final UUID SERVICE_UUID = UUID.fromString("f47a0fae-05e6-4cf0-979e-678bf2c59df8");

    private final List<BluetoothDevice> devices = new ArrayList<>();
    private Spinner deviceSpinner;
    private TextView status;
    private TextView fileLabel;
    private Button sendButton;
    private byte[] scheduleBytes;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.rgb(9, 14, 25));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(20), dp(30), dp(20), dp(20));
        scroll.addView(root);

        root.addView(text("CourseWatch 蓝牙传输", 25, Color.WHITE));
        TextView guide = text("先在手表课表主页左滑 → 设置 → 蓝牙接收课表。手机与手表需已在系统蓝牙中配对。", 16, Color.LTGRAY);
        guide.setPadding(0, dp(16), 0, dp(22));
        root.addView(guide);

        root.addView(text("已配对设备", 18, Color.WHITE));
        deviceSpinner = new Spinner(this);
        deviceSpinner.setBackgroundColor(Color.WHITE);
        root.addView(deviceSpinner);
        Button refresh = button("刷新已配对设备");
        refresh.setOnClickListener(v -> loadDevices());
        root.addView(refresh);

        Button pick = button("选择课表文件 (.md / .json)");
        pick.setOnClickListener(v -> {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
            intent.setType("*/*");
            intent.addCategory(Intent.CATEGORY_OPENABLE);
            startActivityForResult(intent, PICK_FILE);
        });
        root.addView(pick);
        fileLabel = text("尚未选择文件", 15, Color.LTGRAY);
        root.addView(fileLabel);

        sendButton = button("通过蓝牙发送到手表");
        sendButton.setOnClickListener(v -> sendSchedule());
        root.addView(sendButton);
        status = text("等待选择文件和手表", 16, Color.WHITE);
        status.setPadding(0, dp(20), 0, 0);
        root.addView(status);
        setContentView(scroll);
        loadDevices();
    }

    private void loadDevices() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, REQUEST_CONNECT);
            return;
        }
        devices.clear();
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            status.setText("请先打开手机蓝牙");
            return;
        }
        try {
            devices.addAll(adapter.getBondedDevices());
            devices.sort(Comparator.comparing(d -> String.valueOf(d.getName())));
            List<String> names = new ArrayList<>();
            for (BluetoothDevice d : devices) names.add(d.getName() + "  (" + d.getAddress() + ")");
            if (names.isEmpty()) names.add("没有已配对设备");
            ArrayAdapter<String> options = new ArrayAdapter<>(this,
                    android.R.layout.simple_spinner_item, names);
            options.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
            deviceSpinner.setAdapter(options);
            status.setText(devices.isEmpty() ? "请先在手机蓝牙设置中与手表配对" : "请选择手表和课表文件");
        } catch (SecurityException e) {
            status.setText("请允许蓝牙连接权限后重试");
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(code, permissions, results);
        if (code == REQUEST_CONNECT && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            loadDevices();
        } else if (code == REQUEST_CONNECT) {
            status.setText("需要蓝牙连接权限才能传输课表");
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != PICK_FILE || resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;
        try (InputStream in = getContentResolver().openInputStream(uri);
             ByteArrayOutputStream bytes = new ByteArrayOutputStream()) {
            if (in == null) throw new IllegalArgumentException("无法打开文件");
            byte[] chunk = new byte[8192];
            int n;
            while ((n = in.read(chunk)) != -1) {
                if (bytes.size() + n > MAX_BYTES) throw new IllegalArgumentException("课表文件不能超过 1 MB");
                bytes.write(chunk, 0, n);
            }
            if (bytes.size() == 0) throw new IllegalArgumentException("课表文件为空");
            scheduleBytes = bytes.toByteArray();
            fileLabel.setText("已选择课表：" + scheduleBytes.length + " 字节");
            status.setText("文件已准备好，请在手表打开蓝牙接收页后发送");
        } catch (Exception e) {
            scheduleBytes = null;
            status.setText("读取文件失败：" + e.getMessage());
        }
    }

    private void sendSchedule() {
        if (scheduleBytes == null || devices.isEmpty()) {
            status.setText("请先选择已配对手表和课表文件");
            return;
        }
        int index = deviceSpinner.getSelectedItemPosition();
        if (index < 0 || index >= devices.size()) return;
        BluetoothDevice device = devices.get(index);
        byte[] data = scheduleBytes;
        sendButton.setEnabled(false);
        status.setText("正在连接手表…");
        new Thread(() -> {
            String result;
            try (BluetoothSocket socket = device.createRfcommSocketToServiceRecord(SERVICE_UUID)) {
                socket.connect();
                runOnUiThread(() -> status.setText("正在发送并等待手表校验…"));
                DataOutputStream out = new DataOutputStream(socket.getOutputStream());
                out.writeUTF("CW1");
                out.writeInt(data.length);
                out.write(data);
                out.flush();
                result = new DataInputStream(socket.getInputStream()).readUTF();
            } catch (Exception e) {
                result = "连接或发送失败：" + e.getMessage() + "。请确认手表蓝牙接收页保持打开。";
            }
            final String message = result.startsWith("OK:") ? result.substring(3) : result;
            runOnUiThread(() -> {
                status.setText(message);
                sendButton.setEnabled(true);
            });
        }, "CourseWatch-BluetoothSend").start();
    }

    private TextView text(String value, int sp, int color) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(sp);
        view.setTextColor(color);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    private Button button(String text) {
        Button button = new Button(this);
        button.setText(text);
        return button;
    }

    private int dp(int n) {
        return Math.round(n * getResources().getDisplayMetrics().density);
    }
}
