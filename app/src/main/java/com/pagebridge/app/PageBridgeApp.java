package com.pagebridge.app;

import android.app.Application;

/**
 * Owns the Bluetooth HID controller for the lifetime of the app process.
 * Activity instances may be recreated by Android (for example after the
 * system discoverability prompt); the HID proxy, callback and registration
 * state must not be recreated with each Activity.
 */
public final class PageBridgeApp extends Application {
    private ClassicHidKeyboard classicHidKeyboard;

    @Override
    public void onCreate() {
        super.onCreate();
        classicHidKeyboard = new ClassicHidKeyboard(this);
        LogStore.add(this, "Application 初始化：创建进程级 HID 管理器 id="
                + classicHidKeyboard.getDebugId());
    }

    ClassicHidKeyboard getClassicHidKeyboard() {
        if (classicHidKeyboard == null) {
            // Normally created in onCreate(); defensive recovery only.
            classicHidKeyboard = new ClassicHidKeyboard(this);
            LogStore.add(this, "警告：进程级 HID 管理器曾为空，已重新创建 id="
                    + classicHidKeyboard.getDebugId());
        }
        return classicHidKeyboard;
    }
}
