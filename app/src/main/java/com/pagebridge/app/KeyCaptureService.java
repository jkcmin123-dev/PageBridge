package com.pagebridge.app;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.view.InputDevice;
import android.view.KeyEvent;

public class KeyCaptureService extends AccessibilityService {
    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        AccessibilityServiceInfo info = getServiceInfo();
        if (info != null) {
            info.flags |= AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS;
            setServiceInfo(info);
        }
        LogStore.add(this, "无障碍按键捕获服务已连接；已申请 FLAG_REQUEST_FILTER_KEY_EVENTS");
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

        // Diagnostic-only build: observe the event but do not consume it.
        return false;
    }

    @Override
    public void onAccessibilityEvent(android.view.accessibility.AccessibilityEvent event) {
        // No screen content is requested or processed in this test build.
    }

    @Override
    public void onInterrupt() {
        LogStore.add(this, "无障碍服务收到 onInterrupt");
    }
}
