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
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

public class MainActivity extends Activity {
    private static final int REQUEST_BT_PERMISSIONS = 401;
    private static final int REQUEST_DISCOVERABLE = 402;

    private final Handler handler = new Handler();
    private ClassicHidKeyboard classicHid;
    private TextView accessibilityStatus;
    private TextView lastKeyStatus;
    private TextView hidStatus;
    private TextView logView;
    private boolean permissionRequestPending;
    private boolean discoverabilityRequestPending;

    private final Runnable refreshRunnable = new Runnable() {
        @Override public void run() {
            refreshUi();
            handler.postDelayed(this, 600);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        classicHid = ((PageBridgeApp) getApplication()).getClassicHidKeyboard();
        buildUi();
        LogStore.add(this, "PageBridge 0.4.1 Activity 已创建/重建；复用进程级 HID 管理器 id="
                + classicHid.getDebugId() + "；savedInstanceState=" + (savedInstanceState != null));
        LogStore.add(this, "当前 HID 管理器状态：" + classicHid.getStatus());
        LogStore.add(this, "重要限制：系统文档说明注册 HID Device 应用期间 HID Host 服务会被禁用；需实测 YYYKQ 的 BLE 按键输入是否仍然可用");
        LogStore.add(this, "测试提示：启动后保持本 APP 在前台；请从 iReader 上搜索/配对手机，不要切到手机蓝牙设置");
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
        // Do not close the HID proxy here. Android may recreate this Activity
        // while the process-level BluetoothHidDevice registration is active.
        // PageBridgeApp owns the controller; explicit stop is the UI button.
        LogStore.add(this, "MainActivity onDestroy；保留进程级 HID 管理器 id="
                + (classicHid == null ? "null" : classicHid.getDebugId())
                + "；isFinishing=" + isFinishing());
        super.onDestroy();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(16), dp(18), dp(28));
        scroll.addView(root);

        addText(root, "PageBridge 0.4.1", 25, true, 0, 8);
        addText(root,
                "新路线验证版：输入端继续使用已验证的无障碍按键捕获；输出端改用 Android 系统原生 BluetoothHidDevice API，模拟纯经典蓝牙键盘。此版本只发送测试键，不做自动映射。",
                14, false, 0, 14);

        addSection(root, "一、输入端：YYYKQ 按键捕获");
        accessibilityStatus = addText(root, "无障碍服务状态：检查中", 15, true, 0, 5);
        lastKeyStatus = addText(root, "最近按键：尚未捕获到按键事件", 14, false, 0, 8);
        addButton(root, "① 打开无障碍设置并启用 PageBridge 按键捕获", v -> {
            try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
            catch (Exception e) { toast("无法打开无障碍设置：" + e.getMessage()); }
        });
        addButton(root, "② 打开手机蓝牙设置（仅用于启动本方案前连接 YYYKQ）", v -> {
            try { startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)); }
            catch (Exception e) { toast("无法打开蓝牙设置：" + e.getMessage()); }
        });
        addText(root,
                "先让手机系统连接 YYYKQ，并确认按键事件能出现在日志中。之后再启动下方经典 HID 键盘。注册 HID Device 可能影响系统 HID Host 服务，因此启动后必须再按一次 YYYKQ，检查输入端是否仍正常。",
                13, false, 0, 14);

        addSection(root, "二、输出端：Android 原生经典蓝牙 HID 键盘");
        hidStatus = addText(root, "经典 HID 状态：尚未请求系统服务", 15, true, 0, 6);
        addButton(root, "③ 启动经典蓝牙 HID 键盘（请求可被发现 5 分钟）", v -> startClassicHid());
        addButton(root, "④ 尝试连接已配对的 iReader", v -> {
            if (classicHid == null || !classicHid.connectToPairedIReader()) {
                toast("没有发出 iReader 连接请求；请查看日志确认是否已配对、名称是否可识别");
            }
        });
        addButton(root, "⑤ 发送测试键：PageDown", v -> {
            if (classicHid == null || !classicHid.sendPageDown()) {
                toast("发送失败。请确认 HID 应用已注册，且 iReader 已建立经典 HID 连接。");
            }
        });
        addButton(root, "⑥ 停止并注销经典 HID 键盘", v -> {
            if (classicHid != null) classicHid.stopRegistration();
            refreshUi();
        });
        addText(root,
                "操作方法：\n"
                + "1. 点击③，允许系统弹出的“允许其他设备发现此手机”请求。\n"
                + "2. 系统回到本 APP 后，等待日志显示“HID 键盘应用注册成功”。\n"
                + "3. 保持本 APP 在手机前台，不要切换到其他手机应用。\n"
                + "4. 在 iReader 的蓝牙设置里搜索手机当前的蓝牙名称（日志会显示本机蓝牙名称），与手机配对。注意：iReader 看到的设备名可能是手机系统名称；SDP 服务名是 PageBridge Keyboard。\n"
                + "5. 如果配对后没有自动连接，回到仍在前台的本 APP，点击④尝试连接已配对 iReader。\n"
                + "6. 日志出现“HID 主机连接成功”后，点击⑤，观察 iReader 是否翻页。\n\n"
                + "本版不创建 BLE GATT Server，不会出现 0.3.x 的 CCCD 订阅步骤。Android 官方文档提示：注册 BluetoothHidDevice 应用时系统 HID Host 服务会被禁用，而且应用不在前台时可能被自动注销。YYYKQ 的按键捕获是否受影响，需要你在注册后实际按键验证。",
                13, false, 0, 14);

        addSection(root, "三、诊断日志（测试后请完整复制）");
        logView = addText(root, "", 12, false, 0, 8);
        logView.setTextIsSelectable(true);
        addButton(root, "复制全部诊断日志", v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("PageBridge 0.4.1 log", LogStore.getLog(this)));
            toast("日志已复制，可以粘贴到聊天中");
        });
        addButton(root, "清空日志", v -> {
            LogStore.clear(this);
            LogStore.add(this, "日志已清空");
            refreshUi();
        });
        addText(root,
                "成功标准：先看到 HID 应用注册成功，再看到 iReader 的 HID 主机连接回调，最后 PageDown 发送报告返回 true 且电纸书翻页。若注册期间 YYYKQ 输入中断，也请记录，这是 Android 系统双角色限制的重要证据。",
                12, false, 0, 8);

        setContentView(scroll);
    }

    private void startClassicHid() {
        if (Build.VERSION.SDK_INT >= 31 && !hasBluetoothPermissions()) {
            if (!permissionRequestPending) {
                permissionRequestPending = true;
                requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT,
                        Manifest.permission.BLUETOOTH_ADVERTISE}, REQUEST_BT_PERMISSIONS);
            }
            return;
        }
        beginDiscoverableFlow();
    }

    private void beginDiscoverableFlow() {
        if (discoverabilityRequestPending) {
            toast("已经请求系统开启可发现状态，请先完成系统弹窗");
            return;
        }
        if (classicHid == null) {
            classicHid = ((PageBridgeApp) getApplication()).getClassicHidKeyboard();
            LogStore.add(this, "恢复进程级 HID 管理器引用；id=" + classicHid.getDebugId());
        }
        boolean readyRequest = classicHid.prepareProfile();
        if (!readyRequest) {
            toast("系统 HID_DEVICE Profile 请求未成功，请查看日志");
            return;
        }
        try {
            Intent intent = new Intent(android.bluetooth.BluetoothAdapter.ACTION_REQUEST_DISCOVERABLE);
            intent.putExtra(android.bluetooth.BluetoothAdapter.EXTRA_DISCOVERABLE_DURATION, 300);
            discoverabilityRequestPending = true;
            startActivityForResult(intent, REQUEST_DISCOVERABLE);
        } catch (SecurityException e) {
            discoverabilityRequestPending = false;
            LogStore.add(this, "请求手机进入经典蓝牙可发现状态权限错误：" + e.getMessage());
            toast("无法请求蓝牙可发现状态，请检查附近设备权限");
        } catch (Exception e) {
            discoverabilityRequestPending = false;
            LogStore.add(this, "请求手机进入可发现状态异常：" + e.getClass().getSimpleName() + ": " + e.getMessage());
            toast("无法请求蓝牙可发现状态：" + e.getMessage());
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == REQUEST_DISCOVERABLE) {
            discoverabilityRequestPending = false;
            if (resultCode > 0) {
                LogStore.add(this, "系统允许手机可被发现，时长=" + resultCode + " 秒");
                if (classicHid != null) classicHid.setDiscoverabilityGranted(true);
            } else {
                LogStore.add(this, "用户拒绝或系统未能开启蓝牙可发现状态；未注册 HID 应用");
                if (classicHid != null) classicHid.setDiscoverabilityGranted(false);
                toast("未允许蓝牙可发现，HID 键盘未注册");
            }
            refreshUi();
        }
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
            if (granted) beginDiscoverableFlow();
            else {
                LogStore.add(this, "用户未授予 Bluetooth Connect/Advertise 权限，经典 HID 无法启动");
                toast("需要授予附近设备/蓝牙权限才能启动经典 HID 键盘");
            }
            refreshUi();
        }
    }

    private void refreshUi() {
        if (accessibilityStatus == null) return;
        boolean enabled = isKeyCaptureEnabled();
        accessibilityStatus.setText("无障碍服务状态：" + (enabled ? "已启用" : "未启用（请点上方按钮开启）"));
        lastKeyStatus.setText("最近按键：" + LogStore.getLastKey(this));
        hidStatus.setText("经典 HID 状态：" + (classicHid == null ? "尚未请求系统服务" : classicHid.getStatus()));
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
