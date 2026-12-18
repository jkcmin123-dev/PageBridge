package com.pagebridge.app;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private static final int REQUEST_BT_PERMISSIONS = 301;
    private final Handler handler = new Handler();
    private BleHidServer bleHidServer;
    private TextView accessibilityStatus;
    private TextView lastKeyStatus;
    private TextView bleStatus;
    private TextView bleScanInfo;
    private TextView logView;
    private boolean permissionRequestPending;

    private final Runnable refreshRunnable = new Runnable() {
        @Override public void run() {
            refreshUi();
            handler.postDelayed(this, 700);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        bleHidServer = ((PageBridgeApplication) getApplication()).getBleHidServer();
        buildUi();
        LogStore.add(this, "PageBridge 0.3.8 已启动；使用 Report-only 最小 HID 服务诊断；暂不做按键转发/映射");
        refreshUi();
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.removeCallbacks(refreshRunnable);
        handler.post(refreshRunnable);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(refreshRunnable);
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(refreshRunnable);
        // The BLE server belongs to PageBridgeApplication, not this Activity.
        // Activity recreation must not orphan or duplicate the GATT server.
        super.onDestroy();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(16), dp(18), dp(28));
        scroll.addView(root);

        addText(root, "PageBridge 0.3.8", 25, true, 0, 8);
        addText(root, "兼容性验证版：输入端捕获 YYYKQ 按键；输出端只提供一个最简 Report-Protocol 键盘输入报告，用于确认主机是否会订阅 CCCD。", 14, false, 0, 14);

        addSection(root, "一、输入端：捕获 YYYKQ 按键");
        accessibilityStatus = addText(root, "无障碍服务状态：检查中", 15, true, 0, 5);
        lastKeyStatus = addText(root, "最近按键：尚未捕获到按键事件", 14, false, 0, 8);
        addButton(root, "① 打开无障碍设置并启用 PageBridge 按键捕获", v -> {
            try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
            catch (Exception e) { toast("无法打开无障碍设置：" + e.getMessage()); }
        });
        addButton(root, "② 打开蓝牙设置，检查 YYYKQ 已连接", v -> {
            try { startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)); }
            catch (Exception e) { toast("无法打开蓝牙设置：" + e.getMessage()); }
        });
        addText(root, "测试方法：先在系统蓝牙设置中让 YYYKQ 连接手机；再启用上面的无障碍服务。返回本页，按遥控器任意实体按键。若成功，下面的日志会出现 KEY EVENT，并显示设备名是否为 YYYKQ。\n\n注意：本版只观察按键，返回 false，不会拦截按键；音量键等系统按键可能受 Flyme/Android 限制。若另一个无障碍服务已占用按键过滤权，本服务也可能收不到事件。", 13, false, 0, 14);

        addSection(root, "二、输出端：手机模拟 BLE HID 键盘");
        bleStatus = addText(root, "BLE 键盘状态：尚未启动", 15, true, 0, 6);
        bleScanInfo = addText(root,
                "扫描识别信息：启动后显示。注意：Android 可能不向普通 APP 暴露 BLE 随机广播地址。",
                13, false, 0, 8);
        addButton(root, "③ 启动 BLE HID 键盘（PageBridge 0.3.8）", v -> startBleServer());
        addButton(root, "④ 打印服务端实际 GATT 服务列表（诊断）", v -> {
            if (bleHidServer != null) bleHidServer.dumpGattDatabase();
            refreshUi();
        });
        addButton(root, "⑤ 停止 BLE HID 键盘", v -> {
            if (bleHidServer != null) bleHidServer.stop();
            refreshUi();
        });
        addButton(root, "⑥ 发送测试键：PageDown（翻下一页）", v -> {
            if (bleHidServer == null || !bleHidServer.sendPageDown()) {
                toast("未能发送。请先确认 iReader 已连接并订阅 HID 键盘报告。");
            }
        });
        addText(root, "测试方法：点击启动；本版把完整名称 PageBridge 0.3.8 放进主广播包，因此 Bluetooth LE Explorer 的 Advertisement Watcher 即使被动扫描，也应能直接显示名称，不必依赖 Scan Response。若仍然只显示地址，请同时按 HID Service UUID=1812 核对。连接后回到本 APP，查看日志中的“绑定状态”。若出现系统配对提示，请按提示确认。HOGP 需要完成绑定与加密；本版只提供 Report Protocol，不提供 Boot Protocol、Protocol Mode 或 LED 输出。只有看到主机对唯一 Report Input(2A4D) 写入 CCCD=01 00 并出现“通知订阅=开启”，才算完成准备。\n\n重要：Android 普通应用通常无法读取实际 BLE 广播随机地址；本版会显示系统是否允许读取蓝牙适配器硬件地址，但该硬件地址也不保证等于扫描器显示的 BLE 地址。\n\n本版不负责自动连接 iReader，也不保证每台手机都支持 BLE 外设广播；若启动失败，日志会显示具体系统错误。将本 APP 切到后台去 iReader 配对时，不要从最近任务中划掉它。", 13, false, 0, 14);

        addSection(root, "三、诊断日志（请在测试后复制发回）");
        logView = addText(root, "", 12, false, 0, 8);
        logView.setTextIsSelectable(true);
        addButton(root, "复制全部诊断日志", v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("PageBridge 0.3.8 log", LogStore.getLog(this)));
            toast("日志已复制，可以粘贴到聊天中");
        });
        addButton(root, "清空日志", v -> {
            LogStore.clear(this);
            LogStore.add(this, "日志已清空");
            refreshUi();
        });

        addText(root, "本版 0.3.8 的扫描识别改动：将完整名称 PageBridge 0.3.8 放入主广播包，避免 Advertisement Watcher 只看到随机地址；启动后本页会显示名称、HID Service UUID 和系统是否允许读取蓝牙适配器硬件地址。Android 普通 APP 通常不能读取 BLE 实际随机广播地址，因此请优先用名称 + UUID 识别设备，不要把适配器硬件地址误当成广播地址。\n\n服务端仍由 Application 级单例管理；当前 Report Input CCCD 未被 Windows/iReader 订阅的问题尚未解决。本版本不改变 Report Map、PnP ID、CCCD 权限或报告格式，只改广告名称呈现与扫描身份诊断，目的是减少测试时找错设备的可能。", 12, false, 0, 8);
        setContentView(scroll);
    }

    private void startBleServer() {
        if (Build.VERSION.SDK_INT >= 31 && !hasBluetoothPermissions()) {
            if (!permissionRequestPending) {
                permissionRequestPending = true;
                requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT,
                        Manifest.permission.BLUETOOTH_ADVERTISE}, REQUEST_BT_PERMISSIONS);
            }
            return;
        }
        if (bleHidServer == null) bleHidServer = ((PageBridgeApplication) getApplication()).getBleHidServer();
        boolean started = bleHidServer.start();
        if (!started) toast("启动未完成，请查看下方诊断日志");
        refreshUi();
    }

    private boolean hasBluetoothPermissions() {
        return checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
                && checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_BT_PERMISSIONS) {
            permissionRequestPending = false;
            boolean granted = grantResults.length >= 2
                    && grantResults[0] == PackageManager.PERMISSION_GRANTED
                    && grantResults[1] == PackageManager.PERMISSION_GRANTED;
            if (granted) startBleServer();
            else {
                LogStore.add(this, "用户未授予 Bluetooth Connect/Advertise 权限，BLE HID 服务无法启动");
                toast("需要授予附近设备/蓝牙权限才能启动 BLE 键盘");
            }
            refreshUi();
        }
    }

    private void refreshUi() {
        if (accessibilityStatus == null) return;
        boolean enabled = isKeyCaptureEnabled();
        accessibilityStatus.setText("无障碍服务状态：" + (enabled ? "已启用" : "未启用（请点上方按钮开启）"));
        lastKeyStatus.setText("最近按键：" + LogStore.getLastKey(this));
        if (bleHidServer == null) {
            bleStatus.setText("BLE 键盘状态：尚未启动");
            if (bleScanInfo != null) bleScanInfo.setText("扫描识别信息：启动后显示。Android 可能不会向普通 APP 暴露 BLE 随机广播地址。");
        } else {
            String state = bleHidServer.connectedCount() > 0 ? "主机已连接（广播暂停）"
                    : (bleHidServer.isAdvertising() ? "正在广播" : "未广播/启动中");
            bleStatus.setText("BLE 键盘状态：" + state
                    + "；已连接主机=" + bleHidServer.connectedCount()
                    + "；已订阅报告=" + bleHidServer.subscriberCount());
            if (bleScanInfo != null) {
                bleScanInfo.setText(bleHidServer.getScanIdentityText());
            }
        }
        logView.setText(LogStore.getLog(this));
    }

    private boolean isKeyCaptureEnabled() {
        String enabledServices = Settings.Secure.getString(getContentResolver(),
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (TextUtils.isEmpty(enabledServices)) return false;
        ComponentName expected = new ComponentName(this, KeyCaptureService.class);
        String target = expected.flattenToString();
        for (String item : enabledServices.split(":")) {
            if (target.equalsIgnoreCase(item)) return true;
        }
        return false;
    }

    private void addSection(LinearLayout parent, String title) {
        TextView t = addText(parent, title, 18, true, 0, 9);
        t.setPadding(0, dp(6), 0, dp(2));
    }

    private TextView addText(LinearLayout parent, String text, int sp, boolean bold, int top, int bottom) {
        TextView v = new TextView(this);
        v.setText(text);
        v.setTextSize(sp);
        v.setTextColor(0xFF20242A);
        if (bold) v.setTypeface(null, android.graphics.Typeface.BOLD);
        v.setPadding(0, dp(top), 0, dp(bottom));
        parent.addView(v, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        return v;
    }

    private void addButton(LinearLayout parent, String label, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setOnClickListener(listener);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        parent.addView(b, lp);
    }

    private int dp(float value) {
        return (int) (value * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void toast(String text) {
        Toast toast = Toast.makeText(this, text, Toast.LENGTH_LONG);
        toast.setGravity(Gravity.BOTTOM, 0, dp(70));
        toast.show();
    }
}
