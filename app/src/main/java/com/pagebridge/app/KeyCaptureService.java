package com.pagebridge.app;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.view.InputDevice;
import android.view.KeyEvent;

import java.util.Locale;

/** Captures system-dispatched key events and optionally forwards YYYKQ keys to the BLE HID host. */
public class KeyCaptureService extends AccessibilityService {
    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        AccessibilityServiceInfo info = getServiceInfo();
        if (info != null) {
            info.flags |= AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
            setServiceInfo(info);
        }
        LogStore.add(this, "无障碍按键捕获服务已连接；已申请 FLAG_REQUEST_FILTER_KEY_EVENTS；自动转发由 APP 开关控制");
    }

    @Override
    protected boolean onKeyEvent(KeyEvent event) {
        if (event == null) return false;

        int deviceId = event.getDeviceId();
        InputDevice inputDevice = InputDevice.getDevice(deviceId);
        String deviceName = inputDevice != null ? inputDevice.getName() : "unknown";
        String action = event.getAction() == KeyEvent.ACTION_DOWN ? "DOWN" :
                event.getAction() == KeyEvent.ACTION_UP ? "UP" : "ACTION_" + event.getAction();
        String keyName = KeyEvent.keyCodeToString(event.getKeyCode());
        String line = "action=" + action
                + ", key=" + keyName
                + ", keyCode=" + event.getKeyCode()
                + ", device=" + deviceName
                + ", deviceId=" + deviceId
                + ", repeat=" + event.getRepeatCount()
                + ", source=0x" + Integer.toHexString(event.getSource());

        LogStore.setLastKey(this, line);
        LogStore.add(this, "KEY EVENT: " + line);

        // Only forward events originating from the known YYYKQ remote, never phone/system keyboards.
        if (deviceName != null && deviceName.toUpperCase(Locale.ROOT).contains("YYYKQ")) {
            try {
                BleHidServer server = ((PageBridgeApplication) getApplication()).getBleHidServer();
                if (server.isForwardingEnabled()) {
                    boolean forwarded = server.forwardKeyEvent(event);
                    if (forwarded) {
                        LogStore.add(this, "KEY FORWARDED: " + keyName + " -> iReader HID");
                        // Consume only when a notification was accepted by Android's GATT stack.
                        return true;
                    }
                    LogStore.add(this, "KEY NOT FORWARDED: " + keyName
                            + "；请确认 iReader 已连接并订阅 Report 或 Boot Input 通知");
                }
            } catch (Exception e) {
                LogStore.add(this, "按键转发异常：" + e.getClass().getSimpleName() + ": " + e.getMessage());
            }
        }
        // Pass through unless forwarding actually succeeded.
        return false;
    }

    @Override
    public void onAccessibilityEvent(android.view.accessibility.AccessibilityEvent event) {
        // No screen content is requested or processed.
    }

    @Override
    public void onInterrupt() {
        LogStore.add(this, "无障碍服务收到 onInterrupt");
    }
}
