package com.pagebridge.app;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothHidDevice;
import android.bluetooth.BluetoothHidDeviceAppSdpSettings;
import android.bluetooth.BluetoothProfile;
import android.content.Context;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.Executor;

/**
 * Classic Bluetooth HID keyboard test using Android's public BluetoothHidDevice API.
 * No local BLE GATT HID server is created by this class.
 */
final class ClassicHidKeyboard {
    private static final String DEVICE_NAME = "PageBridge Keyboard";
    private static final String DEVICE_DESCRIPTION = "Bluetooth Keyboard";
    private static final String PROVIDER = "PageBridge";
    private static final int KEY_REPORT_ID = 0; // Descriptor has no Report ID item.
    private static final int KEY_REPORT_LENGTH = 8;

    // Keyboard-only report descriptor. It contains no mouse or pointer collection.
    // Input report: modifier byte, reserved byte, six-key array (8 bytes total).
    private static final byte[] KEYBOARD_REPORT_DESCRIPTOR = new byte[]{
            0x05, 0x01,       // Usage Page (Generic Desktop)
            0x09, 0x06,       // Usage (Keyboard)
            (byte) 0xA1, 0x01,// Collection (Application)
            0x05, 0x07,       // Usage Page (Keyboard/Keypad)
            0x19, (byte) 0xE0,// Usage Minimum (224)
            0x29, (byte) 0xE7,// Usage Maximum (231)
            0x15, 0x00,       // Logical Minimum (0)
            0x25, 0x01,       // Logical Maximum (1)
            0x75, 0x01,       // Report Size (1)
            (byte) 0x95, 0x08,       // Report Count (8)
            (byte) 0x81, 0x02,// Input (Data, Variable, Absolute): modifier bits
            (byte) 0x95, 0x01,       // Report Count (1)
            0x75, 0x08,       // Report Size (8)
            (byte) 0x81, 0x01,// Input (Constant): reserved byte
            0x05, 0x08,       // Usage Page (LEDs)
            0x19, 0x01,       // Usage Minimum (Num Lock)
            0x29, 0x05,       // Usage Maximum (Kana)
            0x15, 0x00,       // Logical Minimum (0)
            0x25, 0x01,       // Logical Maximum (1)
            0x75, 0x01,       // Report Size (1)
            (byte) 0x95, 0x05,       // Report Count (5)
            (byte) 0x91, 0x02,// Output (Data, Variable, Absolute): LEDs
            (byte) 0x95, 0x01,       // Report Count (1)
            0x75, 0x03,       // Report Size (3)
            (byte) 0x91, 0x01,// Output (Constant): padding
            0x05, 0x07,       // Usage Page (Keyboard/Keypad)
            0x19, 0x00,       // Usage Minimum (0)
            0x29, 0x65,       // Usage Maximum (101)
            0x15, 0x00,       // Logical Minimum (0)
            0x25, 0x65,       // Logical Maximum (101)
            0x75, 0x08,       // Report Size (8)
            (byte) 0x95, 0x06,       // Report Count (6)
            (byte) 0x81, 0x00,// Input (Data, Array, Absolute): six keys
            (byte) 0xC0       // End Collection
    };

    private final Context appContext;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Executor callbackExecutor;
    private BluetoothAdapter adapter;
    private BluetoothHidDevice hidDevice;
    private boolean profileRequested;
    private boolean discoverabilityGranted;
    private boolean registrationRequested;
    private boolean registered;
    private BluetoothDevice connectedHost;
    private byte protocolMode = BluetoothHidDevice.PROTOCOL_REPORT_MODE;
    private final int debugId;

    ClassicHidKeyboard(Context context) {
        appContext = context.getApplicationContext();
        callbackExecutor = appContext.getMainExecutor();
        debugId = System.identityHashCode(this);
        LogStore.add(appContext, "创建 ClassicHidKeyboard 管理器 id=" + debugId);
    }

    int getDebugId() { return debugId; }

    private final BluetoothProfile.ServiceListener profileListener = new BluetoothProfile.ServiceListener() {
        @Override
        public void onServiceConnected(int profile, BluetoothProfile proxy) {
            if (profile != BluetoothProfile.HID_DEVICE) return;
            hidDevice = (BluetoothHidDevice) proxy;
            LogStore.add(appContext, "经典蓝牙 HID_DEVICE Profile Proxy 已连接；系统原生 HID Device API 可用；管理器 id=" + debugId);
            tryRegisterApp();
        }

        @Override
        public void onServiceDisconnected(int profile) {
            if (profile == BluetoothProfile.HID_DEVICE) {
                hidDevice = null;
                profileRequested = false;
                registrationRequested = false;
                registered = false;
                connectedHost = null;
                LogStore.add(appContext, "HID_DEVICE Profile Proxy 已断开；键盘服务不可用；管理器 id=" + debugId);
            }
        }
    };

    private final BluetoothHidDevice.Callback hidCallback = new BluetoothHidDevice.Callback() {
        @Override
        public void onAppStatusChanged(BluetoothDevice pluggedDevice, boolean isRegistered) {
            registered = isRegistered;
            registrationRequested = isRegistered;
            if (isRegistered) {
                LogStore.add(appContext, "系统回调：HID 键盘应用注册状态=" + isRegistered
                    + "；管理器 id=" + debugId + "；SDP 名称=" + DEVICE_NAME
                        + (pluggedDevice == null ? "；当前尚无 Virtual Cable 主机" : "；已有主机=" + safeName(pluggedDevice)));
            } else {
                connectedHost = null;
                LogStore.add(appContext, "系统回调：HID 键盘应用当前未注册（可能主动注销、蓝牙关闭或应用不在前台）");
            }
        }

        @Override
        public void onConnectionStateChanged(BluetoothDevice device, int state) {
            String name = safeName(device);
            if (state == BluetoothProfile.STATE_CONNECTED) {
                connectedHost = device;
                LogStore.add(appContext, "HID 主机连接成功：" + name + "；STATE_CONNECTED；管理器 id=" + debugId);
            } else if (state == BluetoothProfile.STATE_CONNECTING) {
                LogStore.add(appContext, "HID 主机正在连接：" + name);
            } else if (state == BluetoothProfile.STATE_DISCONNECTING) {
                LogStore.add(appContext, "HID 主机正在断开：" + name);
            } else {
                if (connectedHost != null && connectedHost.equals(device)) connectedHost = null;
                LogStore.add(appContext, "HID 主机已断开：" + name + "；STATE_DISCONNECTED");
            }
        }

        @Override
        public void onGetReport(BluetoothDevice device, byte type, byte id, int bufferSize) {
            LogStore.add(appContext, "主机 GET_REPORT：device=" + safeName(device)
                    + ", type=" + type + ", id=" + id + ", bufferSize=" + bufferSize);
            if (hidDevice == null) return;
            try {
                int descriptorLength = type == BluetoothHidDevice.REPORT_TYPE_OUTPUT ? 1 : KEY_REPORT_LENGTH;
                int length = Math.max(descriptorLength, bufferSize);
                byte[] report = new byte[length];
                boolean ok = hidDevice.replyReport(device, type, id, report);
                LogStore.add(appContext, "GET_REPORT 已回复：" + ok + "，长度=" + report.length);
            } catch (SecurityException e) {
                LogStore.add(appContext, "GET_REPORT 回复权限错误：" + e.getMessage());
            }
        }

        @Override
        public void onSetProtocol(BluetoothDevice device, byte protocol) {
            protocolMode = protocol;
            String mode = protocol == BluetoothHidDevice.PROTOCOL_BOOT_MODE ? "BOOT" :
                    protocol == BluetoothHidDevice.PROTOCOL_REPORT_MODE ? "REPORT" : "UNKNOWN";
            LogStore.add(appContext, "主机 SET_PROTOCOL：" + mode + "(" + protocol + ")");
        }

        @Override
        public void onSetReport(BluetoothDevice device, byte type, byte id, byte[] data) {
            LogStore.add(appContext, "主机 SET_REPORT：type=" + type + ", id=" + id
                    + ", data=" + hex(data));
        }

        @Override
        public void onInterruptData(BluetoothDevice device, byte reportId, byte[] data) {
            LogStore.add(appContext, "主机发送 Output Report：id=" + reportId + ", data=" + hex(data));
        }

        @Override
        public void onVirtualCableUnplug(BluetoothDevice device) {
            LogStore.add(appContext, "主机请求 Virtual Cable Unplug：" + safeName(device));
        }
    };

    @SuppressLint("MissingPermission")
    boolean prepareProfile() {
        try {
            adapter = BluetoothAdapter.getDefaultAdapter();
            if (adapter == null) {
                LogStore.add(appContext, "本机没有 BluetoothAdapter；不支持经典蓝牙");
                return false;
            }
            LogStore.add(appContext, "设备信息：Android API=" + Build.VERSION.SDK_INT
                    + ", Bluetooth enabled=" + adapter.isEnabled()
                    + ", 本机蓝牙名称=" + adapter.getName());
            if (!adapter.isEnabled()) {
                LogStore.add(appContext, "蓝牙未开启；请先开启手机蓝牙，再重试");
                return false;
            }
            if (hidDevice != null) {
                LogStore.add(appContext, "HID_DEVICE Profile Proxy 已就绪");
                return true;
            }
            if (profileRequested) {
                LogStore.add(appContext, "正在等待 HID_DEVICE Profile Proxy 回调");
                return true;
            }
            profileRequested = true;
            boolean accepted = adapter.getProfileProxy(appContext, profileListener, BluetoothProfile.HID_DEVICE);
            LogStore.add(appContext, "请求系统 HID_DEVICE Profile Proxy：" + accepted);
            if (!accepted) profileRequested = false;
            return accepted;
        } catch (SecurityException e) {
            LogStore.add(appContext, "准备 HID Device Profile 权限错误：" + e.getMessage());
            return false;
        } catch (RuntimeException e) {
            LogStore.add(appContext, "准备 HID Device Profile 异常：" + e.getClass().getSimpleName() + ": " + e.getMessage());
            return false;
        }
    }

    void setDiscoverabilityGranted(boolean granted) {
        discoverabilityGranted = granted;
        LogStore.add(appContext, granted
                ? "用户已允许手机进入经典蓝牙可发现状态；准备注册 HID 键盘"
                : "用户未允许手机进入可发现状态；未注册 HID 键盘");
        tryRegisterApp();
    }

    private void tryRegisterApp() {
        if (!discoverabilityGranted || hidDevice == null || registered || registrationRequested) return;
        try {
            BluetoothHidDeviceAppSdpSettings sdp = new BluetoothHidDeviceAppSdpSettings(
                    DEVICE_NAME,
                    DEVICE_DESCRIPTION,
                    PROVIDER,
                    BluetoothHidDevice.SUBCLASS1_KEYBOARD,
                    KEYBOARD_REPORT_DESCRIPTOR);
            registrationRequested = true;
            boolean accepted = hidDevice.registerApp(sdp, null, null, callbackExecutor, hidCallback);
            LogStore.add(appContext, "调用 BluetoothHidDevice.registerApp()：" + accepted
                    + "；subclass=KEYBOARD(0x40)；reportDescriptorBytes=" + KEYBOARD_REPORT_DESCRIPTOR.length
                    + "；Report ID=未定义（发送时使用 id=0）");
            if (!accepted) {
                registrationRequested = false;
                LogStore.add(appContext, "系统未接受 registerApp 请求；请检查 HID_DEVICE Profile / ROM 支持");
            } else {
                LogStore.add(appContext, "registerApp 请求已提交；等待 onAppStatusChanged 回调。注意：返回 true 不代表注册完成");
            }
        } catch (SecurityException e) {
            registrationRequested = false;
            LogStore.add(appContext, "registerApp 权限错误：" + e.getMessage());
        } catch (RuntimeException e) {
            registrationRequested = false;
            LogStore.add(appContext, "registerApp 异常：" + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    @SuppressLint("MissingPermission")
    boolean connectToPairedIReader() {
        if (hidDevice == null || !registered) {
            LogStore.add(appContext, "无法手动连接：当前管理器 id=" + debugId
                    + "；hidDevice=" + (hidDevice != null) + "；registered=" + registered
                    + "；registrationRequested=" + registrationRequested);
            return false;
        }
        try {
            Set<BluetoothDevice> bonded = adapter.getBondedDevices();
            if (bonded == null || bonded.isEmpty()) {
                LogStore.add(appContext, "系统没有已配对设备；请先在 iReader 上搜索并配对手机");
                return false;
            }
            boolean found = false;
            for (BluetoothDevice device : bonded) {
                String name = safeName(device);
                LogStore.add(appContext, "已配对设备：" + name);
                if (name.toLowerCase(Locale.ROOT).contains("ireader")) {
                    found = true;
                    boolean accepted = hidDevice.connect(device);
                    LogStore.add(appContext, "调用 HID connect(iReader)：" + accepted
                            + "；等待 onConnectionStateChanged 确认真实连接");
                }
            }
            if (!found) {
                LogStore.add(appContext, "已配对列表中没有名称包含 iReader 的设备；请检查 iReader 是否与手机完成配对。上面已列出可见的已配对设备名");
            }
            return found;
        } catch (SecurityException e) {
            LogStore.add(appContext, "查询已配对设备/连接 iReader 权限错误：" + e.getMessage());
            return false;
        } catch (RuntimeException e) {
            LogStore.add(appContext, "连接 iReader 异常：" + e.getClass().getSimpleName() + ": " + e.getMessage());
            return false;
        }
    }

    @SuppressLint("MissingPermission")
    boolean sendPageDown() {
        BluetoothDevice host = getConnectedHost();
        if (!registered || hidDevice == null) {
            LogStore.add(appContext, "发送 PageDown 失败：当前管理器 id=" + debugId
                    + "；hidDevice=" + (hidDevice != null) + "；registered=" + registered
                    + "；registrationRequested=" + registrationRequested);
            return false;
        }
        if (host == null) {
            LogStore.add(appContext, "发送 PageDown 失败：当前没有经典 HID Host 连接；配对不等于连接");
            return false;
        }
        byte[] down = new byte[KEY_REPORT_LENGTH];
        down[2] = 0x4E; // USB HID Keyboard Page Down usage.
        try {
            boolean pressAccepted = hidDevice.sendReport(host, KEY_REPORT_ID, down);
            LogStore.add(appContext, "发送 PageDown 按下报告：" + pressAccepted + "；host=" + safeName(host)
                    + "；reportId=0；data=" + hex(down));
            if (!pressAccepted) return false;
            mainHandler.postDelayed(() -> {
                try {
                    boolean releaseAccepted = hidDevice != null
                            && hidDevice.sendReport(host, KEY_REPORT_ID, new byte[KEY_REPORT_LENGTH]);
                    LogStore.add(appContext, "发送 PageDown 释放报告：" + releaseAccepted);
                } catch (SecurityException e) {
                    LogStore.add(appContext, "发送释放报告权限错误：" + e.getMessage());
                }
            }, 90);
            return true;
        } catch (SecurityException e) {
            LogStore.add(appContext, "发送 PageDown 权限错误：" + e.getMessage());
            return false;
        } catch (RuntimeException e) {
            LogStore.add(appContext, "发送 PageDown 异常：" + e.getClass().getSimpleName() + ": " + e.getMessage());
            return false;
        }
    }

    @SuppressLint("MissingPermission")
    private BluetoothDevice getConnectedHost() {
        if (hidDevice == null) return null;
        try {
            List<BluetoothDevice> connected = hidDevice.getConnectedDevices();
            if (connected != null && !connected.isEmpty()) {
                connectedHost = connected.get(0);
                return connectedHost;
            }
        } catch (SecurityException e) {
            LogStore.add(appContext, "查询 HID 连接状态权限错误：" + e.getMessage());
        }
        return connectedHost;
    }

    @SuppressLint("MissingPermission")
    String getStatus() {
        if (adapter == null) return "尚未请求 HID Profile（管理器 id=" + debugId + ")";
        if (hidDevice == null) return (profileRequested ? "正在连接系统 HID_DEVICE Profile" : "HID Profile 未就绪")
                + "（管理器 id=" + debugId + ")";
        if (!registered) return (registrationRequested ? "已提交注册请求，等待系统确认" : "HID 应用尚未注册")
                + "（管理器 id=" + debugId + ")";
        BluetoothDevice host = getConnectedHost();
        return (host == null ? "已注册，等待主机连接" : "已连接主机：" + safeName(host))
                + "（管理器 id=" + debugId + ")";
    }

    boolean isRegistered() { return registered; }

    void stopRegistration() {
        try {
            discoverabilityGranted = false;
            boolean shouldUnregister = registered || registrationRequested;
            if (hidDevice != null && shouldUnregister) {
                boolean accepted = hidDevice.unregisterApp();
                LogStore.add(appContext, "调用 unregisterApp()：" + accepted + "；当前 HID 主机会断开；管理器 id=" + debugId);
                // Wait for onAppStatusChanged(false) to become authoritative.
            } else {
                registrationRequested = false;
                LogStore.add(appContext, "HID 应用当前未注册，无需注销；管理器 id=" + debugId);
            }
        } catch (SecurityException e) {
            LogStore.add(appContext, "注销 HID 应用权限错误：" + e.getMessage());
        } catch (RuntimeException e) {
            LogStore.add(appContext, "注销 HID 应用异常：" + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    void close() {
        stopRegistration();
        if (adapter != null && hidDevice != null) {
            try {
                adapter.closeProfileProxy(BluetoothProfile.HID_DEVICE, hidDevice);
                LogStore.add(appContext, "已关闭 HID_DEVICE Profile Proxy");
            } catch (RuntimeException e) {
                LogStore.add(appContext, "关闭 HID Profile Proxy 异常：" + e.getMessage());
            }
        }
        hidDevice = null;
    }

    private static String safeName(BluetoothDevice device) {
        if (device == null) return "unknown";
        try {
            String name = device.getName();
            return name == null || name.trim().isEmpty() ? "(未命名设备)" : name;
        } catch (SecurityException e) {
            return "(名称读取权限不足)";
        }
    }

    private static String hex(byte[] data) {
        if (data == null) return "null";
        StringBuilder out = new StringBuilder();
        for (byte b : data) {
            if (out.length() > 0) out.append(' ');
            out.append(String.format(Locale.ROOT, "%02X", b & 0xFF));
        }
        return out.toString();
    }
}
