package com.pagebridge.app;

import android.app.Application;

/** Owns the BLE GATT server for the lifetime of the application process. */
public final class PageBridgeApplication extends Application {
    private BleHidServer bleHidServer;

    @Override
    public void onCreate() {
        super.onCreate();
        LogStore.add(this, "PageBridgeApplication 已创建；BLE Server 生命周期由 Application 管理");
    }

    synchronized BleHidServer getBleHidServer() {
        if (bleHidServer == null) {
            bleHidServer = new BleHidServer(getApplicationContext());
            LogStore.add(this, "Application 创建唯一 BleHidServer 实例 id="
                    + bleHidServer.getInstanceId());
        }
        return bleHidServer;
    }
}
