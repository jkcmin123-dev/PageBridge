package com.pagebridge.app;

import android.Manifest;
import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ComponentName;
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
    private static final int REQUEST_BT_PERMISSIONS = 309;
    private final Handler handler = new Handler();
    private BleHidServer bleHidServer;
    private TextView accessibilityStatus;
    private TextView lastKeyStatus;
    private TextView bleStatus;
    private TextView bleScanInfo;
    private TextView forwardingStatus;
    private TextView logView;
    private Button forwardingButton;
    private boolean permissionRequestPending;

    private final Runnable refreshRunnable = new Runnable() {
        @Override public void run() {
            refreshUi();
            handler.postDelayed(this, 650);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        bleHidServer = ((PageBridgeApplication) getApplication()).getBleHidServer();
        buildUi();
        LogStore.add(this, "PageBridge 0.3.9 最终实机测试版已启动；同时提供 HOGP Report 与 Boot Keyboard；加入 YYYKQ 到 iReader 自动转发");
        LogStore.add(this, "BLE HID 管理器 instanceId=" + bleHidServer.getInstanceId());
        refreshUi();
    }

    @Override protected void onResume() {
        super.onResume();
        handler.removeCallbacks(refreshRunnable);
        handler.post(refreshRunnable);
    }

    @Override protected void onPause() {
        super.onPause();
        handler.removeCallbacks(refreshRunnable);
    }

    @Override protected void onDestroy() {
        handler.removeCallbacks(refreshRunnable);
        // BLE GATT Server is owned by PageBridgeApplication and survives Activity recreation.
        super.onDestroy();
    }

    private void buildUi() {
        ScrollView scroll = new ScrollView(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(18), dp(16), dp(18), dp(30));
        scroll.addView(root);

        addText(root, "PageBridge 0.3.9", 25, true, 0, 7);
        addText(root,
                "最终实机测试版：手机通过无障碍服务捕获 YYYKQ 按键，再通过 BLE HOGP 键盘报告发送给 iReader。"
                        + "本版同时提供 Report Protocol 与 Boot Protocol，兼容不同类型的 HID Host。",
                14, false, 0, 14);

        addSection(root, "一、输入端：连接 YYYKQ 遥控器");
        accessibilityStatus = addText(root, "无障碍服务状态：检查中", 15, true, 0, 5);
        lastKeyStatus = addText(root, "最近按键：尚未捕获到按键事件", 14, false, 0, 8);
        addButton(root, "① 打开无障碍设置并启用 PageBridge 按键捕获", v -> {
            try { startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)); }
            catch (Exception e) { toast("无法打开无障碍设置：" + e.getMessage()); }
        });
        addButton(root, "② 打开蓝牙设置，确认 YYYKQ 已连接", v -> {
            try { startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)); }
            catch (Exception e) { toast("无法打开蓝牙设置：" + e.getMessage()); }
        });
        addText(root,
                "先让手机在系统蓝牙中连接 YYYKQ，并启用 PageBridge 无障碍服务。按下遥控器时，日志应出现 KEY EVENT，设备名为 YYYKQ Keyboard。",
                13, false, 0, 14);

        addSection(root, "二、输出端：手机模拟 BLE HOGP 键盘");
        bleStatus = addText(root, "BLE 键盘状态：尚未启动", 15, true, 0, 6);
        bleScanInfo = addText(root, "扫描识别信息：启动后显示。BLE 随机地址由 Android 管理，普通 APP 无法可靠读取。", 13, false, 0, 8);
        addButton(root, "③ 启动 BLE HID 键盘（PageBridge 0.3.9）", v -> startBleServer());
        addButton(root, "打印本机 GATT 服务数据库（诊断）", v -> {
            if (bleHidServer != null) bleHidServer.dumpGattDatabase();
            refreshUi();
        });
        addButton(root, "停止 BLE HID 键盘", v -> {
            if (bleHidServer != null) {
                bleHidServer.setForwardingEnabled(false);
                bleHidServer.stop();
            }
            refreshUi();
        });
        addText(root,
                "启动后在 iReader 的蓝牙设置中删除之前保存的 PageBridge 旧配对记录，再搜索并连接 PageBridge 0.3.9。"
                        + "允许手机与电纸书完成配对。连接后，本 APP 应记录 Report Input(2A4D) 或 Boot Keyboard Input(2A22) 的 CCCD 通知订阅。",
                13, false, 0, 14);

        addSection(root, "三、直接测试电纸书，再启用遥控器转发");
        addButton(root, "④ 发送测试键：PageDown（翻下一页）", v -> {
            if (bleHidServer == null || !bleHidServer.sendPageDown()) {
                toast("未能发送。请确认 iReader 已连接，并已订阅 Report 或 Boot Keyboard Input 通知。");
            } else {
                toast("PageDown 报告已交给 Android 蓝牙栈发送；请观察电纸书是否翻页。");
            }
            refreshUi();
        });
        forwardingStatus = addText(root, "YYYKQ 自动转发：关闭", 15, true, 0, 5);
        forwardingButton = addButton(root, "⑤ 开启 YYYKQ → iReader 自动按键转发", v -> {
            if (bleHidServer == null) return;
            boolean enabled = !bleHidServer.isForwardingEnabled();
            bleHidServer.setForwardingEnabled(enabled);
            refreshUi();
            toast(enabled ? "自动转发已开启。按 YYYKQ 测试电纸书。" : "自动转发已关闭。");
        });
        addText(root,
                "请先确认手动 PageDown 能让 iReader 翻页，再开启自动转发。默认映射：方向键→方向键；PageUp/音量+→上一页；"
                        + "PageDown/音量−→下一页；Enter→确认；Back/Menu→Esc。只有成功发送到已订阅的 HID 主机时，遥控器按键才会被手机拦截。",
                13, false, 0, 14);

        addSection(root, "四、诊断日志");
        logView = addText(root, "", 12, false, 0, 8);
        logView.setTextIsSelectable(true);
        addButton(root, "复制全部诊断日志", v -> {
            ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            cm.setPrimaryClip(ClipData.newPlainText("PageBridge 0.3.9 log", LogStore.getLog(this)));
            toast("日志已复制，可以粘贴到聊天中");
        });
        addButton(root, "清空日志", v -> {
            LogStore.clear(this);
            LogStore.add(this, "日志已清空");
            refreshUi();
        });
        addText(root,
                "说明：本版尝试同时支持 HOGP Report Host 与 Boot Host。Report Host 应订阅 2A4D 的输入报告；Boot Host 应将 Protocol Mode(2A4E) 设为 0，并订阅 2A22。"
                        + "本版不再要求 Windows 或 Bluetooth LE Explorer 测试，直接使用 iReader 验证。若本次仍没有任何输入报告订阅，或 PageDown 无法翻页，我们就以这次结果作为最终结论，不再继续迭代。",
                12, false, 0, 8);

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
            bleScanInfo.setText("扫描识别名称：PageBridge 0.3.9\nHID Service UUID：1812\nBLE 随机广播地址由 Android 管理，普通 APP 无法可靠读取。");
            forwardingStatus.setText("YYYKQ 自动转发：关闭");
            forwardingButton.setText("⑤ 开启 YYYKQ → iReader 自动按键转发");
        } else {
            String state = bleHidServer.connectedCount() > 0 ? "iReader/GATT 主机已连接"
                    : (bleHidServer.isAdvertising() ? "正在广播，等待 iReader" : "未广播/服务启动中");
            bleStatus.setText("BLE 键盘状态：" + state
                    + "；连接主机=" + bleHidServer.connectedCount()
                    + "；Report 订阅=" + bleHidServer.reportSubscriberCount()
                    + "；Boot 订阅=" + bleHidServer.bootSubscriberCount());
            bleScanInfo.setText(bleHidServer.getScanIdentityText());
            boolean forwarding = bleHidServer.isForwardingEnabled();
            forwardingStatus.setText("YYYKQ 自动转发：" + (forwarding ? "已开启" : "关闭")
                    + "；当前有效（与 Protocol Mode 匹配）订阅设备数=" + bleHidServer.activeSubscriberCount());
            forwardingButton.setText(forwarding ? "⑤ 关闭 YYYKQ → iReader 自动按键转发"
                    : "⑤ 开启 YYYKQ → iReader 自动按键转发");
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

    private Button addButton(LinearLayout parent, String label, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setOnClickListener(listener);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        parent.addView(b, lp);
        return b;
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
