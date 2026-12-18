package com.pagebridge.app;

import android.Manifest;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothGatt;
import android.bluetooth.BluetoothGattCharacteristic;
import android.bluetooth.BluetoothGattDescriptor;
import android.bluetooth.BluetoothGattServer;
import android.bluetooth.BluetoothGattServerCallback;
import android.bluetooth.BluetoothGattService;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothProfile;
import android.bluetooth.le.AdvertiseCallback;
import android.bluetooth.le.AdvertiseData;
import android.bluetooth.le.AdvertiseSettings;
import android.bluetooth.le.BluetoothLeAdvertiser;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelUuid;
import android.view.KeyEvent;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentSkipListSet;

/**
 * Full compatibility BLE HID keyboard for PageBridge 0.3.9.
 * Exposes both Report Protocol and Boot Protocol, plus the Scan Parameters Service.
 */
final class BleHidServer {
    private static final UUID HID_SERVICE = uuid16(0x1812);
    private static final UUID HID_INFORMATION = uuid16(0x2A4A);
    private static final UUID REPORT_MAP = uuid16(0x2A4B);
    private static final UUID HID_CONTROL_POINT = uuid16(0x2A4C);
    private static final UUID REPORT = uuid16(0x2A4D);
    private static final UUID PROTOCOL_MODE = uuid16(0x2A4E);
    private static final UUID BOOT_KEYBOARD_INPUT = uuid16(0x2A22);
    private static final UUID BOOT_KEYBOARD_OUTPUT = uuid16(0x2A32);
    private static final UUID REPORT_REFERENCE = uuid16(0x2908);
    private static final UUID CCCD = uuid16(0x2902);

    private static final UUID DEVICE_INFORMATION = uuid16(0x180A);
    private static final UUID PNP_ID = uuid16(0x2A50);
    private static final UUID BATTERY_SERVICE = uuid16(0x180F);
    private static final UUID BATTERY_LEVEL = uuid16(0x2A19);
    private static final UUID SCAN_PARAMETERS_SERVICE = uuid16(0x1813);
    private static final UUID SCAN_INTERVAL_WINDOW = uuid16(0x2A4F);
    private static final UUID SCAN_REFRESH = uuid16(0x2A31);

    private static final String BROADCAST_NAME = "PageBridge 0.3.9";
    private static final byte[] HID_INFO_VALUE = new byte[]{0x11, 0x01, 0x00, 0x02};
    // PnP ID: Bluetooth SIG Company Identifier source, Meizu company identifier FCA2,
    // local test Product ID 5042, Product Version 0039. Diagnostic identity only.
    private static final byte[] PNP_ID_VALUE = new byte[]{0x01, (byte) 0xA2, (byte) 0xFC,
            0x42, 0x50, 0x39, 0x00};

    // One keyboard application collection. Report ID 1 has an 8-byte Input report
    // (modifiers + reserved + six key slots) and a 1-byte LED Output report.
    private static final byte[] REPORT_MAP_VALUE = new byte[]{
            0x05, 0x01,             // Usage Page (Generic Desktop)
            0x09, 0x06,             // Usage (Keyboard)
            (byte) 0xA1, 0x01,      // Collection (Application)
            (byte) 0x85, 0x01,      //   Report ID (1)
            0x05, 0x07,             //   Usage Page (Keyboard/Keypad)
            0x19, (byte) 0xE0,      //   Usage Minimum (Left Control)
            0x29, (byte) 0xE7,      //   Usage Maximum (Right GUI)
            0x15, 0x00,             //   Logical Minimum (0)
            0x25, 0x01,             //   Logical Maximum (1)
            0x75, 0x01,             //   Report Size (1)
            (byte) 0x95, 0x08,      //   Report Count (8)
            (byte) 0x81, 0x02,      //   Input (Data, Variable, Absolute): modifiers
            (byte) 0x95, 0x01,      //   Report Count (1)
            0x75, 0x08,             //   Report Size (8)
            (byte) 0x81, 0x01,      //   Input (Constant): reserved byte
            (byte) 0x95, 0x06,      //   Report Count (6)
            0x75, 0x08,             //   Report Size (8)
            0x15, 0x00,             //   Logical Minimum (0)
            0x25, 0x65,             //   Logical Maximum (101)
            0x05, 0x07,             //   Usage Page (Keyboard/Keypad)
            0x19, 0x00,             //   Usage Minimum (0)
            0x29, 0x65,             //   Usage Maximum (101)
            (byte) 0x81, 0x00,      //   Input (Data, Array, Absolute): six keys
            0x05, 0x08,             //   Usage Page (LEDs)
            0x19, 0x01,             //   Usage Minimum (Num Lock)
            0x29, 0x05,             //   Usage Maximum (Kana)
            0x15, 0x00,             //   Logical Minimum (0)
            0x25, 0x01,             //   Logical Maximum (1)
            0x75, 0x01,             //   Report Size (1)
            (byte) 0x95, 0x05,      //   Report Count (5)
            (byte) 0x91, 0x02,      //   Output (Data, Variable, Absolute): LED states
            (byte) 0x95, 0x01,      //   Report Count (1)
            0x75, 0x03,             //   Report Size (3)
            (byte) 0x91, 0x01,      //   Output (Constant): padding
            (byte) 0xC0             // End Collection
    };

    private final Context context;
    private final String instanceId = Integer.toHexString(System.identityHashCode(this));
    private final BluetoothManager bluetoothManager;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private BluetoothAdapter adapter;
    private BluetoothLeAdvertiser advertiser;
    private BluetoothGattServer gattServer;
    private AdvertiseCallback advertiseCallback;
    private String oldAdapterName;
    private boolean nameChanged;
    private volatile boolean advertising;
    private volatile boolean forwardingEnabled;
    private volatile String scanIdentityText = "扫描识别信息：BLE HID 尚未启动。";

    private BluetoothGattService hidService;
    private BluetoothGattService disService;
    private BluetoothGattService batteryService;
    private BluetoothGattService scanParametersService;

    private BluetoothGattCharacteristic reportInputCharacteristic;
    private BluetoothGattCharacteristic reportOutputCharacteristic;
    private BluetoothGattCharacteristic bootInputCharacteristic;
    private BluetoothGattCharacteristic bootOutputCharacteristic;
    private BluetoothGattCharacteristic protocolModeCharacteristic;
    private BluetoothGattCharacteristic scanIntervalWindowCharacteristic;
    private BluetoothGattCharacteristic scanRefreshCharacteristic;

    private final Map<String, BluetoothDevice> connectedDevices = new ConcurrentHashMap<>();
    private final Set<String> reportSubscribers = ConcurrentHashMap.newKeySet();
    private final Set<String> bootSubscribers = ConcurrentHashMap.newKeySet();
    private final Set<String> scanRefreshSubscribers = ConcurrentHashMap.newKeySet();
    private final Set<String> bondTrackedDevices = ConcurrentHashMap.newKeySet();
    private final Map<String, Integer> protocolModes = new ConcurrentHashMap<>();
    private final Set<String> suspendedDevices = ConcurrentHashMap.newKeySet();
    private final Set<Integer> pressedUsages = new ConcurrentSkipListSet<>();

    private BroadcastReceiver bondStateReceiver;
    private boolean bondReceiverRegistered;

    BleHidServer(Context context) {
        this.context = context.getApplicationContext();
        this.bluetoothManager = (BluetoothManager) this.context.getSystemService(Context.BLUETOOTH_SERVICE);
        log("创建完整 HOGP HID 管理器 instanceId=" + instanceId);
    }

    String getInstanceId() { return instanceId; }
    boolean isForwardingEnabled() { return forwardingEnabled; }
    void setForwardingEnabled(boolean enabled) {
        forwardingEnabled = enabled;
        if (!enabled) {
            pressedUsages.clear();
            // Send an all-keys-released report so the reader cannot retain a stuck key.
            sendCurrentKeyboardReport("关闭自动转发：释放全部按键");
        }
        log("YYYKQ 按键自动转发=" + (enabled ? "开启" : "关闭"));
    }

    boolean isAdvertising() { return advertising; }
    String getScanIdentityText() { return scanIdentityText; }
    int connectedCount() { return connectedDevices.size(); }
    int subscriberCount() {
        Set<String> all = ConcurrentHashMap.newKeySet();
        all.addAll(reportSubscribers);
        all.addAll(bootSubscribers);
        return all.size();
    }
    int activeSubscriberCount() {
        int count = 0;
        for (String id : connectedDevices.keySet()) {
            if (suspendedDevices.contains(id)) continue;
            int mode = protocolModes.getOrDefault(id, 1);
            if (mode == 0 && bootSubscribers.contains(id)) count++;
            else if (mode == 1 && reportSubscribers.contains(id)) count++;
        }
        return count;
    }
    int reportSubscriberCount() { return reportSubscribers.size(); }
    int bootSubscriberCount() { return bootSubscribers.size(); }

    void dumpGattDatabase() { dumpLocalServices("用户手动请求"); }

    private void dumpLocalServices(String reason) {
        BluetoothGattServer server = gattServer;
        if (server == null) {
            log("本地 GATT 数据库检查失败：gattServer=null；reason=" + reason + "；instanceId=" + instanceId);
            return;
        }
        try {
            List<BluetoothGattService> services = server.getServices();
            StringBuilder summary = new StringBuilder();
            for (BluetoothGattService service : services) {
                if (summary.length() > 0) summary.append(" | ");
                summary.append(service.getUuid()).append("[");
                List<BluetoothGattCharacteristic> chars = service.getCharacteristics();
                for (int i = 0; i < chars.size(); i++) {
                    if (i > 0) summary.append(",");
                    BluetoothGattCharacteristic c = chars.get(i);
                    summary.append(shortUuid(c.getUuid())).append("/p=").append(c.getProperties());
                    for (BluetoothGattDescriptor d : c.getDescriptors()) {
                        summary.append("/d=").append(shortUuid(d.getUuid()));
                    }
                }
                summary.append("]");
            }
            log("本地 GATT 数据库：reason=" + reason + "；instanceId=" + instanceId
                    + "；count=" + services.size() + "；services=" + summary);
        } catch (Exception e) {
            log("读取本地 GATT 服务数据库失败：" + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    boolean start() {
        if (gattServer != null) {
            log("BLE HID 已启动；复用当前 GATT Server instanceId=" + instanceId);
            dumpLocalServices("重复启动保护");
            return true;
        }
        if (!hasBluetoothPermissions()) {
            log("缺少 BLUETOOTH_CONNECT / BLUETOOTH_ADVERTISE 权限");
            return false;
        }
        if (bluetoothManager == null) {
            log("无法取得 BluetoothManager");
            return false;
        }
        adapter = bluetoothManager.getAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            log("手机蓝牙未开启或不可用");
            return false;
        }
        if (!context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)) {
            log("此手机未声明支持 Bluetooth LE");
            return false;
        }
        advertiser = adapter.getBluetoothLeAdvertiser();
        if (advertiser == null) {
            log("BluetoothLeAdvertiser=null；系统未提供 BLE 外设广播能力");
            return false;
        }

        try {
            registerBondStateReceiver();
            oldAdapterName = adapter.getName();
            try {
                nameChanged = adapter.setName(BROADCAST_NAME);
                if (!nameChanged) log("系统未接受蓝牙名称修改；继续使用现有名称。");
            } catch (SecurityException e) {
                nameChanged = false;
                log("设置蓝牙名称失败：" + e.getMessage());
            }
            updateScanIdentityText();

            log("正在打开 Android BluetoothGattServer；instanceId=" + instanceId);
            gattServer = bluetoothManager.openGattServer(context, gattCallback);
            if (gattServer == null) {
                log("openGattServer 返回 null");
                unregisterBondStateReceiver();
                restoreAdapterName();
                return false;
            }

            buildServices();
            if (!gattServer.addService(hidService)) {
                log("提交 HID Service(1812) 失败：addService=false");
                stopInternal(false);
                return false;
            }
            log("HID Service(1812) 已提交；后续服务将等待 onServiceAdded 后依次注册。instanceId=" + instanceId);
            return true;
        } catch (SecurityException e) {
            log("启动 GATT Server 被系统拒绝：" + e.getMessage());
            stopInternal(false);
            return false;
        } catch (Exception e) {
            log("启动 BLE HID 异常：" + e.getClass().getSimpleName() + ": " + e.getMessage());
            stopInternal(false);
            return false;
        }
    }

    private void buildServices() {
        hidService = new BluetoothGattService(HID_SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY);

        BluetoothGattCharacteristic hidInfo = characteristic(HID_INFORMATION,
                BluetoothGattCharacteristic.PROPERTY_READ,
                BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED, HID_INFO_VALUE);
        BluetoothGattCharacteristic reportMap = characteristic(REPORT_MAP,
                BluetoothGattCharacteristic.PROPERTY_READ,
                BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED, REPORT_MAP_VALUE);
        BluetoothGattCharacteristic controlPoint = characteristic(HID_CONTROL_POINT,
                BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED, new byte[]{0x01});
        protocolModeCharacteristic = characteristic(PROTOCOL_MODE,
                BluetoothGattCharacteristic.PROPERTY_READ | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED | BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED,
                new byte[]{0x01});

        reportInputCharacteristic = characteristic(REPORT,
                BluetoothGattCharacteristic.PROPERTY_READ | BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED, new byte[8]);
        addCccd(reportInputCharacteristic, true);
        addReportReference(reportInputCharacteristic, (byte) 0x01, (byte) 0x01);

        reportOutputCharacteristic = characteristic(REPORT,
                BluetoothGattCharacteristic.PROPERTY_READ | BluetoothGattCharacteristic.PROPERTY_WRITE
                        | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED | BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED,
                new byte[]{0x00});
        addReportReference(reportOutputCharacteristic, (byte) 0x01, (byte) 0x02);

        bootInputCharacteristic = characteristic(BOOT_KEYBOARD_INPUT,
                BluetoothGattCharacteristic.PROPERTY_READ | BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED, new byte[8]);
        addCccd(bootInputCharacteristic, true);

        bootOutputCharacteristic = characteristic(BOOT_KEYBOARD_OUTPUT,
                BluetoothGattCharacteristic.PROPERTY_READ | BluetoothGattCharacteristic.PROPERTY_WRITE
                        | BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED | BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED,
                new byte[]{0x00});

        hidService.addCharacteristic(hidInfo);
        hidService.addCharacteristic(reportMap);
        hidService.addCharacteristic(controlPoint);
        hidService.addCharacteristic(protocolModeCharacteristic);
        hidService.addCharacteristic(reportInputCharacteristic);
        hidService.addCharacteristic(reportOutputCharacteristic);
        hidService.addCharacteristic(bootInputCharacteristic);
        hidService.addCharacteristic(bootOutputCharacteristic);

        log("HID Service 配置：同时支持 Report Protocol 与 Boot Protocol；"
                + "Report Input(2A4D, ReportRef=01 01)；Report Output(2A4D, ReportRef=01 02)；"
                + "Boot Input(2A22)；Boot Output(2A32)；Protocol Mode(2A4E)；Control Point(2A4C)。");

        disService = new BluetoothGattService(DEVICE_INFORMATION, BluetoothGattService.SERVICE_TYPE_PRIMARY);
        disService.addCharacteristic(characteristic(PNP_ID, BluetoothGattCharacteristic.PROPERTY_READ,
                BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED, PNP_ID_VALUE));

        batteryService = new BluetoothGattService(BATTERY_SERVICE, BluetoothGattService.SERVICE_TYPE_PRIMARY);
        batteryService.addCharacteristic(characteristic(BATTERY_LEVEL, BluetoothGattCharacteristic.PROPERTY_READ,
                BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED, new byte[]{100}));

        // Scan Parameters Service: 2A4F is Write Without Response only; 2A31 is Notify.
        // HOGP adds encrypted-link requirements to Scan Parameters Service characteristics.
        scanParametersService = new BluetoothGattService(SCAN_PARAMETERS_SERVICE,
                BluetoothGattService.SERVICE_TYPE_PRIMARY);
        scanIntervalWindowCharacteristic = characteristic(SCAN_INTERVAL_WINDOW,
                BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
                BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED,
                new byte[]{0x10, 0x00, 0x10, 0x00});
        scanRefreshCharacteristic = characteristic(SCAN_REFRESH,
                BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED, new byte[]{0x00});
        addCccd(scanRefreshCharacteristic, true);
        scanParametersService.addCharacteristic(scanIntervalWindowCharacteristic);
        scanParametersService.addCharacteristic(scanRefreshCharacteristic);
        log("Scan Parameters Service(1813) 已配置：2A4F=WRITE_NO_RESPONSE only；2A31=NOTIFY + CCCD。");
    }

    private BluetoothGattCharacteristic characteristic(UUID uuid, int properties, int permissions, byte[] value) {
        BluetoothGattCharacteristic c = new BluetoothGattCharacteristic(uuid, properties, permissions);
        c.setValue(value);
        return c;
    }

    private void addCccd(BluetoothGattCharacteristic c, boolean encrypted) {
        int permissions = encrypted
                ? BluetoothGattDescriptor.PERMISSION_READ_ENCRYPTED | BluetoothGattDescriptor.PERMISSION_WRITE_ENCRYPTED
                : BluetoothGattDescriptor.PERMISSION_READ | BluetoothGattDescriptor.PERMISSION_WRITE;
        BluetoothGattDescriptor d = new BluetoothGattDescriptor(CCCD, permissions);
        d.setValue(BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE);
        c.addDescriptor(d);
    }

    private void addReportReference(BluetoothGattCharacteristic c, byte reportId, byte reportType) {
        BluetoothGattDescriptor d = new BluetoothGattDescriptor(REPORT_REFERENCE,
                BluetoothGattDescriptor.PERMISSION_READ_ENCRYPTED);
        d.setValue(new byte[]{reportId, reportType});
        c.addDescriptor(d);
    }

    private void addNextService(BluetoothGattService service) {
        if (gattServer == null || service == null) return;
        boolean accepted = gattServer.addService(service);
        if (!accepted) {
            log("提交 GATT 服务失败：" + service.getUuid() + "；停止本次服务初始化。");
            stopInternal(false);
        }
    }

    private final BluetoothGattServerCallback gattCallback = new BluetoothGattServerCallback() {
        @Override
        public void onServiceAdded(int status, BluetoothGattService service) {
            if (gattServer == null) {
                log("收到迟到的 onServiceAdded 回调，Server 已关闭；忽略。instanceId=" + instanceId);
                return;
            }
            if (status != BluetoothGatt.GATT_SUCCESS) {
                log("GATT 服务添加失败：status=" + status + "；uuid=" + service.getUuid());
                stopInternal(false);
                return;
            }
            log("GATT 服务添加成功：" + service.getUuid() + "；instanceId=" + instanceId);
            dumpLocalServices("onServiceAdded " + shortUuid(service.getUuid()));
            if (HID_SERVICE.equals(service.getUuid())) {
                addNextService(disService);
            } else if (DEVICE_INFORMATION.equals(service.getUuid())) {
                addNextService(batteryService);
            } else if (BATTERY_SERVICE.equals(service.getUuid())) {
                addNextService(scanParametersService);
            } else if (SCAN_PARAMETERS_SERVICE.equals(service.getUuid())) {
                startAdvertising();
            }
        }

        @Override
        public void onConnectionStateChange(BluetoothDevice device, int status, int newState) {
            String id = safeAddress(device);
            if (newState == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                connectedDevices.put(id, device);
                protocolModes.putIfAbsent(id, 1);
                stopAdvertisingForConnection();
                log("BLE GATT 客户端已连接：" + safeDeviceName(device) + "；status=" + status
                        + "；mode=REPORT(default)；instanceId=" + instanceId);
                requestBondIfNeeded(device);
                log("等待主机发现 HID 服务并选择 Report 或 Boot Keyboard 路径。");
                dumpLocalServices("主机连接");
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                connectedDevices.remove(id);
                reportSubscribers.remove(id);
                bootSubscribers.remove(id);
                scanRefreshSubscribers.remove(id);
                protocolModes.remove(id);
                suspendedDevices.remove(id);
                if (connectedDevices.isEmpty()) pressedUsages.clear();
                log("BLE GATT 客户端断开：" + safeDeviceName(device) + "；status=" + status);
                mainHandler.postDelayed(BleHidServer.this::startAdvertising, 500);
            } else {
                log("GATT 连接状态变化：state=" + newState + "；status=" + status
                        + "；device=" + safeDeviceName(device));
            }
        }

        @Override
        public void onMtuChanged(BluetoothDevice device, int mtu) {
            log("GATT MTU=" + mtu + "；device=" + safeDeviceName(device));
        }

        @Override
        public void onCharacteristicReadRequest(BluetoothDevice device, int requestId,
                                                int offset, BluetoothGattCharacteristic characteristic) {
            byte[] value = getCharacteristicValue(device, characteristic);
            log("收到特征读取：" + shortUuid(characteristic.getUuid()) + "；offset=" + offset
                    + "；length=" + value.length + "；device=" + safeDeviceName(device));
            if (offset < 0 || offset > value.length) {
                gattServer.sendResponse(device, requestId, BluetoothGatt.GATT_INVALID_OFFSET, offset, null);
                log("特征读取响应：INVALID_OFFSET");
                return;
            }
            byte[] part = Arrays.copyOfRange(value, offset, value.length);
            gattServer.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, part);
            log("特征读取成功：" + shortUuid(characteristic.getUuid()) + "；responseLength=" + part.length
                    + (REPORT_MAP.equals(characteristic.getUuid()) ? "；ReportMap=" + bytesToHex(part) : "")
                    + (PNP_ID.equals(characteristic.getUuid()) ? "；PnP=" + bytesToHex(part) : ""));
        }

        @Override
        public void onCharacteristicWriteRequest(BluetoothDevice device, int requestId,
                                                 BluetoothGattCharacteristic characteristic,
                                                 boolean preparedWrite, boolean responseNeeded,
                                                 int offset, byte[] value) {
            UUID uuid = characteristic.getUuid();
            String id = safeAddress(device);
            int status = BluetoothGatt.GATT_SUCCESS;
            log("收到特征写入：" + shortUuid(uuid) + "；value=" + bytesToHex(value)
                    + "；offset=" + offset + "；prepared=" + preparedWrite
                    + "；responseNeeded=" + responseNeeded + "；device=" + safeDeviceName(device));

            if (offset != 0 || preparedWrite) {
                status = BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED;
            } else if (PROTOCOL_MODE.equals(uuid)) {
                if (value == null || value.length != 1 || (value[0] != 0x00 && value[0] != 0x01)) {
                    status = BluetoothGatt.GATT_INVALID_ATTRIBUTE_LENGTH;
                } else {
                    int mode = value[0] & 0xFF;
                    protocolModes.put(id, mode);
                    characteristic.setValue(value);
                    log("主机选择 HID Protocol Mode=" + (mode == 0 ? "BOOT" : "REPORT")
                            + "；device=" + safeDeviceName(device));
                }
            } else if (HID_CONTROL_POINT.equals(uuid)) {
                if (value == null || value.length != 1 || (value[0] != 0x00 && value[0] != 0x01)) {
                    status = BluetoothGatt.GATT_INVALID_ATTRIBUTE_LENGTH;
                } else if (value[0] == 0x00) {
                    suspendedDevices.add(id);
                    log("主机发送 HID Suspend；暂停该主机键盘报告");
                } else {
                    suspendedDevices.remove(id);
                    log("主机发送 HID Exit Suspend；恢复键盘报告");
                }
            } else if (BOOT_KEYBOARD_OUTPUT.equals(uuid)) {
                if (value == null || value.length != 1) status = BluetoothGatt.GATT_INVALID_ATTRIBUTE_LENGTH;
                else {
                    characteristic.setValue(value);
                    log("Boot Keyboard LED Output=" + bytesToHex(value));
                }
            } else if (REPORT.equals(uuid) && characteristic == reportOutputCharacteristic) {
                if (value == null || value.length != 1) status = BluetoothGatt.GATT_INVALID_ATTRIBUTE_LENGTH;
                else {
                    characteristic.setValue(value);
                    log("Report Protocol LED Output=" + bytesToHex(value));
                }
            } else if (SCAN_INTERVAL_WINDOW.equals(uuid)) {
                if (value == null || value.length != 4) status = BluetoothGatt.GATT_INVALID_ATTRIBUTE_LENGTH;
                else {
                    characteristic.setValue(value);
                    int interval = (value[0] & 0xFF) | ((value[1] & 0xFF) << 8);
                    int window = (value[2] & 0xFF) | ((value[3] & 0xFF) << 8);
                    log("主机写入 Scan Interval Window：interval=" + interval + "；window=" + window);
                }
            } else {
                status = BluetoothGatt.GATT_WRITE_NOT_PERMITTED;
                log("拒绝对当前未实现的特征写入：" + shortUuid(uuid));
            }

            if (responseNeeded) {
                gattServer.sendResponse(device, requestId, status, offset, null);
                log("特征写入响应 status=" + status);
            }
        }

        @Override
        public void onDescriptorReadRequest(BluetoothDevice device, int requestId, int offset,
                                            BluetoothGattDescriptor descriptor) {
            BluetoothGattCharacteristic parent = descriptor.getCharacteristic();
            byte[] value = descriptor.getValue();
            if (CCCD.equals(descriptor.getUuid())) {
                String id = safeAddress(device);
                if (parent == reportInputCharacteristic) value = cccdValue(reportSubscribers.contains(id));
                else if (parent == bootInputCharacteristic) value = cccdValue(bootSubscribers.contains(id));
                else if (parent == scanRefreshCharacteristic) value = cccdValue(scanRefreshSubscribers.contains(id));
            }
            if (value == null) value = new byte[0];
            log("收到描述符读取：" + shortUuid(descriptor.getUuid())
                    + "；parent=" + (parent == null ? "?" : shortUuid(parent.getUuid()))
                    + "；value=" + bytesToHex(value) + "；device=" + safeDeviceName(device));
            if (offset < 0 || offset > value.length) {
                gattServer.sendResponse(device, requestId, BluetoothGatt.GATT_INVALID_OFFSET, offset, null);
                return;
            }
            byte[] part = Arrays.copyOfRange(value, offset, value.length);
            gattServer.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, part);
        }

        @Override
        public void onDescriptorWriteRequest(BluetoothDevice device, int requestId,
                                             BluetoothGattDescriptor descriptor,
                                             boolean preparedWrite, boolean responseNeeded,
                                             int offset, byte[] value) {
            BluetoothGattCharacteristic parent = descriptor.getCharacteristic();
            int status = BluetoothGatt.GATT_SUCCESS;
            String id = safeAddress(device);
            log("收到描述符写入：" + shortUuid(descriptor.getUuid())
                    + "；parent=" + (parent == null ? "?" : shortUuid(parent.getUuid()))
                    + "；value=" + bytesToHex(value) + "；offset=" + offset
                    + "；prepared=" + preparedWrite + "；device=" + safeDeviceName(device));

            if (preparedWrite || offset != 0) {
                status = BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED;
            } else if (CCCD.equals(descriptor.getUuid())) {
                if (value == null || value.length != 2
                        || (!Arrays.equals(value, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                        && !Arrays.equals(value, BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE))) {
                    status = BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED;
                } else {
                    boolean enabled = Arrays.equals(value, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                    descriptor.setValue(value);
                    if (parent == reportInputCharacteristic) {
                        if (enabled) reportSubscribers.add(id); else reportSubscribers.remove(id);
                        log("Report Input(2A4D) 通知订阅=" + (enabled ? "开启" : "关闭"));
                    } else if (parent == bootInputCharacteristic) {
                        if (enabled) bootSubscribers.add(id); else bootSubscribers.remove(id);
                        log("Boot Keyboard Input(2A22) 通知订阅=" + (enabled ? "开启" : "关闭"));
                    } else if (parent == scanRefreshCharacteristic) {
                        if (enabled) scanRefreshSubscribers.add(id); else scanRefreshSubscribers.remove(id);
                        log("Scan Refresh(2A31) 通知订阅=" + (enabled ? "开启" : "关闭"));
                    } else {
                        log("收到非输入报告 CCCD 写入");
                    }
                }
            } else {
                descriptor.setValue(value);
            }
            if (responseNeeded) {
                gattServer.sendResponse(device, requestId, status, offset, null);
                log("描述符写入响应 status=" + status);
            }
        }

        @Override
        public void onNotificationSent(BluetoothDevice device, int status) {
            if (status == BluetoothGatt.GATT_SUCCESS) {
                log("键盘通知已由 Android 蓝牙栈发送：device=" + safeDeviceName(device));
            } else {
                log("键盘通知发送完成回调失败：status=" + status + "；device=" + safeDeviceName(device));
            }
        }
    };

    private byte[] cccdValue(boolean enabled) {
        return enabled ? BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                : BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE;
    }

    private byte[] getCharacteristicValue(BluetoothDevice device, BluetoothGattCharacteristic c) {
        UUID uuid = c.getUuid();
        if (HID_INFORMATION.equals(uuid)) return HID_INFO_VALUE;
        if (REPORT_MAP.equals(uuid)) return REPORT_MAP_VALUE;
        if (PNP_ID.equals(uuid)) return PNP_ID_VALUE;
        if (c == protocolModeCharacteristic) {
            int mode = protocolModes.getOrDefault(safeAddress(device), 1);
            return new byte[]{(byte) mode};
        }
        byte[] value = c.getValue();
        return value == null ? new byte[0] : value;
    }

    private void stopAdvertisingForConnection() {
        if (advertiser == null || advertiseCallback == null) return;
        try { advertiser.stopAdvertising(advertiseCallback); } catch (Exception ignored) { }
        advertising = false;
        advertiseCallback = null;
    }

    private void startAdvertising() {
        if (gattServer == null || advertiser == null || advertising) return;
        try {
            AdvertiseSettings settings = new AdvertiseSettings.Builder()
                    .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                    .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
                    .setConnectable(true)
                    .setTimeout(0)
                    .build();
            AdvertiseData data = new AdvertiseData.Builder()
                    .addServiceUuid(new ParcelUuid(HID_SERVICE))
                    .setIncludeDeviceName(true)
                    .setIncludeTxPowerLevel(false)
                    .build();
            advertiseCallback = new AdvertiseCallback() {
                @Override public void onStartSuccess(AdvertiseSettings inEffect) {
                    advertising = true;
                    updateScanIdentityText();
                    log("BLE HOGP 广播已启动；主广播包含名称=" + BROADCAST_NAME
                            + "；HID Service UUID=1812；instanceId=" + instanceId);
                }
                @Override public void onStartFailure(int errorCode) {
                    advertising = false;
                    log("BLE HOGP 广播启动失败：errorCode=" + errorCode);
                }
            };
            advertiser.startAdvertising(settings, data, advertiseCallback);
            dumpLocalServices("启动广播时");
        } catch (SecurityException e) {
            log("BLE 广播权限被拒绝：" + e.getMessage());
        } catch (Exception e) {
            log("BLE 广播异常：" + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    boolean sendPageDown() {
        return tapUsage(0x4E, "测试 PageDown");
    }

    /** Maps a captured YYYKQ Android key event to a standard keyboard usage. */
    boolean forwardKeyEvent(KeyEvent event) {
        if (!forwardingEnabled || event == null || activeSubscriberCount() == 0) return false;
        int usage = mapAndroidKeyCode(event.getKeyCode());
        if (usage == 0) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            pressedUsages.add(usage);
            return sendCurrentKeyboardReport("YYYKQ 转发 " + KeyEvent.keyCodeToString(event.getKeyCode()));
        }
        if (event.getAction() == KeyEvent.ACTION_UP) {
            pressedUsages.remove(usage);
            return sendCurrentKeyboardReport("YYYKQ 释放 " + KeyEvent.keyCodeToString(event.getKeyCode()));
        }
        return false;
    }

    private int mapAndroidKeyCode(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_DPAD_UP: return 0x52;
            case KeyEvent.KEYCODE_DPAD_DOWN: return 0x51;
            case KeyEvent.KEYCODE_DPAD_LEFT: return 0x50;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return 0x4F;
            case KeyEvent.KEYCODE_PAGE_UP: return 0x4B;
            case KeyEvent.KEYCODE_PAGE_DOWN: return 0x4E;
            case KeyEvent.KEYCODE_VOLUME_UP: return 0x4B;
            case KeyEvent.KEYCODE_VOLUME_DOWN: return 0x4E;
            case KeyEvent.KEYCODE_ENTER: return 0x28;
            case KeyEvent.KEYCODE_NUMPAD_ENTER: return 0x58;
            case KeyEvent.KEYCODE_DPAD_CENTER: return 0x28;
            case KeyEvent.KEYCODE_BACK: return 0x29;
            case KeyEvent.KEYCODE_MENU: return 0x29;
            default: return 0;
        }
    }

    private boolean tapUsage(int usage, String source) {
        if (activeSubscriberCount() == 0) {
            log(source + "失败：当前没有与主机 Protocol Mode 匹配的输入报告订阅。");
            return false;
        }
        pressedUsages.add(usage);
        boolean downSent = sendCurrentKeyboardReport(source + " 按下");
        mainHandler.postDelayed(() -> {
            pressedUsages.remove(usage);
            sendCurrentKeyboardReport(source + " 释放");
        }, 90);
        return downSent;
    }

    private boolean sendCurrentKeyboardReport(String reason) {
        if (gattServer == null) return false;
        byte[] report = new byte[8];
        int index = 2;
        for (Integer usage : pressedUsages) {
            if (index >= report.length) break;
            report[index++] = (byte) (usage & 0xFF);
        }
        boolean sent = false;
        for (Map.Entry<String, BluetoothDevice> entry : connectedDevices.entrySet()) {
            String id = entry.getKey();
            BluetoothDevice device = entry.getValue();
            if (suspendedDevices.contains(id)) continue;
            int mode = protocolModes.getOrDefault(id, 1);
            BluetoothGattCharacteristic target;
            if (mode == 0) {
                target = bootSubscribers.contains(id) ? bootInputCharacteristic : null;
            } else {
                target = reportSubscribers.contains(id) ? reportInputCharacteristic : null;
            }
            if (target == null) {
                log("当前主机没有订阅与 Protocol Mode 匹配的输入报告：mode="
                        + (mode == 0 ? "BOOT" : "REPORT") + "；device=" + safeDeviceName(device));
                continue;
            }
            try {
                target.setValue(report);
                if (Build.VERSION.SDK_INT >= 33) {
                    int result = gattServer.notifyCharacteristicChanged(device, target, false, report);
                    if (result == 0) {
                        sent = true;
                        log(reason + "；mode=" + (target == bootInputCharacteristic ? "BOOT" : "REPORT")
                                + "；report=" + bytesToHex(report) + "；device=" + safeDeviceName(device));
                    } else {
                        log("notifyCharacteristicChanged 失败：status=" + result + "；device=" + safeDeviceName(device));
                    }
                } else {
                    boolean ok = gattServer.notifyCharacteristicChanged(device, target, false);
                    if (ok) {
                        sent = true;
                        log(reason + "；mode=" + (target == bootInputCharacteristic ? "BOOT" : "REPORT")
                                + "；report=" + bytesToHex(report) + "；device=" + safeDeviceName(device));
                    } else log("notifyCharacteristicChanged 返回 false；device=" + safeDeviceName(device));
                }
            } catch (SecurityException e) {
                log("发送键盘报告被系统拒绝：" + e.getMessage());
            }
        }
        if (!sent && activeSubscriberCount() == 0) {
            log(reason + "失败：主机尚未订阅与所选 Protocol Mode 匹配的输入报告 CCCD。");
        }
        return sent;
    }

    void stop() { stopInternal(true); }

    private void stopInternal(boolean writeLog) {
        try {
            if (advertiser != null && advertiseCallback != null && hasBluetoothPermissions()) {
                advertiser.stopAdvertising(advertiseCallback);
            }
        } catch (Exception ignored) { }
        advertising = false;
        advertiseCallback = null;
        try { if (gattServer != null) gattServer.close(); } catch (Exception ignored) { }
        gattServer = null;
        connectedDevices.clear();
        reportSubscribers.clear();
        bootSubscribers.clear();
        scanRefreshSubscribers.clear();
        protocolModes.clear();
        suspendedDevices.clear();
        pressedUsages.clear();
        unregisterBondStateReceiver();
        restoreAdapterName();
        if (writeLog) log("BLE HOGP GATT Server 与广播已停止；instanceId=" + instanceId);
    }

    private void requestBondIfNeeded(BluetoothDevice device) {
        if (device == null) return;
        String id = safeAddress(device);
        bondTrackedDevices.add(id);
        try {
            int state = device.getBondState();
            log("主机绑定状态=" + bondStateName(state) + "；device=" + safeDeviceName(device));
            if (state == BluetoothDevice.BOND_NONE) {
                boolean requested = device.createBond();
                log("createBond()=" + requested + "；如系统显示配对确认，请允许。");
            }
        } catch (Exception e) {
            log("检查/请求绑定失败：" + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private void registerBondStateReceiver() {
        if (bondReceiverRegistered) return;
        bondStateReceiver = new BroadcastReceiver() {
            @Override public void onReceive(Context receiverContext, Intent intent) {
                if (!BluetoothDevice.ACTION_BOND_STATE_CHANGED.equals(intent.getAction())) return;
                BluetoothDevice device;
                if (Build.VERSION.SDK_INT >= 33) {
                    device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice.class);
                } else {
                    //noinspection deprecation
                    device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                }
                if (device == null || !bondTrackedDevices.contains(safeAddress(device))) return;
                int previous = intent.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE, BluetoothDevice.BOND_NONE);
                int current = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE);
                log("配对状态变化：" + safeDeviceName(device) + "；" + bondStateName(previous)
                        + " -> " + bondStateName(current));
            }
        };
        try {
            IntentFilter filter = new IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
            if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(bondStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            else context.registerReceiver(bondStateReceiver, filter);
            bondReceiverRegistered = true;
        } catch (Exception e) {
            log("注册配对状态接收器失败：" + e.getMessage());
        }
    }

    private void unregisterBondStateReceiver() {
        if (!bondReceiverRegistered || bondStateReceiver == null) return;
        try { context.unregisterReceiver(bondStateReceiver); } catch (Exception ignored) { }
        bondReceiverRegistered = false;
        bondStateReceiver = null;
    }

    private String bondStateName(int state) {
        if (state == BluetoothDevice.BOND_BONDED) return "BOND_BONDED(已绑定)";
        if (state == BluetoothDevice.BOND_BONDING) return "BOND_BONDING(绑定中)";
        if (state == BluetoothDevice.BOND_NONE) return "BOND_NONE(未绑定)";
        return "UNKNOWN(" + state + ")";
    }

    private String safeDeviceName(BluetoothDevice device) {
        try {
            String name = device == null ? null : device.getName();
            return name == null || name.isEmpty() ? "未命名设备" : name;
        } catch (Exception e) { return "设备名称不可读"; }
    }

    private String safeAddress(BluetoothDevice device) {
        try { return device == null ? "unknown" : device.getAddress(); }
        catch (Exception e) { return "unknown"; }
    }

    private String safeAdapterName() {
        try { return adapter == null ? "unknown" : String.valueOf(adapter.getName()); }
        catch (Exception e) { return "unknown"; }
    }

    private void updateScanIdentityText() {
        String addressText;
        try {
            String mac = adapter != null ? adapter.getAddress() : null;
            if (isUsableMac(mac)) {
                addressText = "适配器硬件地址=" + mac + "（不保证等于 BLE 随机广播地址）";
            } else {
                addressText = "BLE 随机广播地址由系统隐私机制管理，普通 APP 无法可靠读取";
            }
        } catch (Exception e) {
            addressText = "BLE 随机广播地址由系统隐私机制管理，普通 APP 无法可靠读取";
        }
        scanIdentityText = "广播名称：" + BROADCAST_NAME + "\nHID Service UUID：1812\n"
                + addressText + "\n本版同时提供 Report 与 Boot Keyboard 两种 HOGP 模式。";
    }

    private boolean isUsableMac(String address) {
        return address != null && !"02:00:00:00:00:00".equalsIgnoreCase(address)
                && address.matches("(?i)[0-9a-f]{2}(:[0-9a-f]{2}){5}");
    }

    private void restoreAdapterName() {
        if (nameChanged && adapter != null && oldAdapterName != null && hasBluetoothPermissions()) {
            try { adapter.setName(oldAdapterName); } catch (Exception ignored) { }
        }
        nameChanged = false;
    }

    private boolean hasBluetoothPermissions() {
        if (Build.VERSION.SDK_INT < 31) return true;
        return context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
                && context.checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED;
    }

    private void log(String message) { LogStore.add(context, "BLE: " + message); }

    private static UUID uuid16(int shortUuid) {
        return UUID.fromString(String.format(Locale.US,
                "0000%04X-0000-1000-8000-00805F9B34FB", shortUuid));
    }

    private static String shortUuid(UUID uuid) {
        String s = uuid.toString().toUpperCase(Locale.US);
        return s.startsWith("0000") ? s.substring(4, 8) : s;
    }

    private static String bytesToHex(byte[] bytes) {
        if (bytes == null) return "null";
        StringBuilder b = new StringBuilder();
        for (byte value : bytes) {
            if (b.length() > 0) b.append(' ');
            b.append(String.format(Locale.US, "%02X", value & 0xFF));
        }
        return b.toString();
    }
}
