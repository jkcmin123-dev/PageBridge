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
import android.content.Context;
import android.content.BroadcastReceiver;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.ParcelUuid;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.UUID;

/**
 * Minimal BLE HID keyboard peripheral for PageBridge 0.3 diagnostics.
 * This intentionally implements the GATT server role; it never connects as a GATT client.
 */
final class BleHidServer {
    private static final UUID HID_SERVICE = uuid16(0x1812);
    private static final UUID HID_INFORMATION = uuid16(0x2A4A);
    private static final UUID REPORT_MAP = uuid16(0x2A4B);
    private static final UUID HID_CONTROL_POINT = uuid16(0x2A4C);
    private static final UUID REPORT = uuid16(0x2A4D);
    private static final UUID REPORT_REFERENCE = uuid16(0x2908);
    private static final UUID CCCD = uuid16(0x2902);
    private static final UUID DEVICE_INFORMATION = uuid16(0x180A);
    private static final UUID PNP_ID = uuid16(0x2A50);
    private static final UUID BATTERY_SERVICE = uuid16(0x180F);
    private static final UUID BATTERY_LEVEL = uuid16(0x2A19);
    private static final String BROADCAST_NAME = "PageBridge 0.3.8";

    private static final byte[] HID_INFO_VALUE = new byte[]{0x11, 0x01, 0x00, 0x02};
    // Diagnostic identity for this Meizu-hosted virtual HID device.
    // Vendor ID Source=Bluetooth SIG (0x01), Vendor ID=Meizu Company Identifier 0xFCA2
    // (little-endian A2 FC), Product ID=0x5042 (local PageBridge test ID),
    // Product Version=0x0036 (BCD 0.3.6). Test identity only; do not ship as a
    // commercial Meizu product identity without an officially assigned product ID.
    private static final byte[] PNP_ID_VALUE = new byte[]{0x01, (byte) 0xA2, (byte) 0xFC, 0x42, 0x50, 0x36, 0x00};
    // Minimal Report-Protocol keyboard descriptor: one 8-byte input report (Report ID 1).
    // No Boot Protocol characteristics and no LED output report in this compatibility probe.
    private static final byte[] REPORT_MAP_VALUE = new byte[]{
            0x05, 0x01,       // Usage Page (Generic Desktop)
            0x09, 0x06,       // Usage (Keyboard)
            (byte) 0xA1, 0x01,// Collection (Application)
            (byte) 0x85, 0x01,//   Report ID (1)
            0x05, 0x07,       //   Usage Page (Keyboard/Keypad)
            0x19, (byte) 0xE0,//   Usage Minimum (Left Control)
            0x29, (byte) 0xE7,//   Usage Maximum (Right GUI)
            0x15, 0x00,       //   Logical Minimum (0)
            0x25, 0x01,       //   Logical Maximum (1)
            0x75, 0x01,       //   Report Size (1)
            (byte) 0x95, 0x08,//   Report Count (8)
            (byte) 0x81, 0x02,//   Input (Data, Variable, Absolute): modifiers
            (byte) 0x95, 0x01,//   Report Count (1)
            0x75, 0x08,       //   Report Size (8)
            (byte) 0x81, 0x01,//   Input (Constant): reserved byte
            (byte) 0x95, 0x06,//   Report Count (6)
            0x75, 0x08,       //   Report Size (8)
            0x15, 0x00,       //   Logical Minimum (0)
            0x25, 0x65,       //   Logical Maximum (101)
            0x05, 0x07,       //   Usage Page (Keyboard/Keypad)
            0x19, 0x00,       //   Usage Minimum (0)
            0x29, 0x65,       //   Usage Maximum (101)
            (byte) 0x81, 0x00,//   Input (Data, Array, Absolute): six keys
            (byte) 0xC0        // End Collection
    };

    private final Context context;
    private final String instanceId = Integer.toHexString(System.identityHashCode(this));
    private final BluetoothManager bluetoothManager;
    private BluetoothAdapter adapter;
    private BluetoothLeAdvertiser advertiser;
    private BluetoothGattServer gattServer;
    private AdvertiseCallback advertiseCallback;
    private String oldAdapterName;
    private boolean nameChanged;
    private volatile boolean advertising;
    private BluetoothGattCharacteristic reportCharacteristic;
    private BluetoothGattDescriptor reportCccd;
    private volatile String scanIdentityText = "扫描识别信息：BLE HID 尚未启动。";

    private final Map<String, BluetoothDevice> connectedDevices = new ConcurrentHashMap<>();
    private final Set<String> reportSubscribers = ConcurrentHashMap.newKeySet();
    private final Set<String> bondTrackedDevices = ConcurrentHashMap.newKeySet();
    private BroadcastReceiver bondStateReceiver;
    private boolean bondReceiverRegistered;

    BleHidServer(Context context) {
        this.context = context.getApplicationContext();
        this.bluetoothManager = (BluetoothManager) context.getSystemService(Context.BLUETOOTH_SERVICE);
        log("创建 BLE HID 管理器 instanceId=" + instanceId);
    }

    String getInstanceId() { return instanceId; }

    /** Prints the service database owned by this exact BluetoothGattServer instance. */
    void dumpGattDatabase() {
        dumpLocalServices("用户手动请求");
    }

    private void dumpLocalServices(String reason) {
        BluetoothGattServer server = gattServer;
        if (server == null) {
            log("本地 GATT 数据库检查失败：gattServer=null；reason=" + reason
                    + "；instanceId=" + instanceId);
            return;
        }
        try {
            List<BluetoothGattService> services = server.getServices();
            StringBuilder summary = new StringBuilder();
            boolean hasHid = false;
            for (BluetoothGattService service : services) {
                if (summary.length() > 0) summary.append(" | ");
                String serviceUuid = service.getUuid().toString();
                summary.append(serviceUuid).append("[");
                List<BluetoothGattCharacteristic> characteristics = service.getCharacteristics();
                for (int i = 0; i < characteristics.size(); i++) {
                    if (i > 0) summary.append(",");
                    summary.append(shortUuid(characteristics.get(i).getUuid()));
                }
                summary.append("]");
                if (HID_SERVICE.equals(service.getUuid())) hasHid = true;
            }
            log("Android GATT Server 实际服务数据库：reason=" + reason
                    + "；instanceId=" + instanceId
                    + "；count=" + services.size()
                    + "；HID(1812)=" + (hasHid ? "存在" : "缺失")
                    + "；services=" + summary);
            if (!hasHid) {
                log("警告：当前 GATT Server 的 getServices() 未包含标准 HID Service 1812；此实例不能作为 HOGP 键盘提供服务。");
            }
        } catch (SecurityException e) {
            log("读取本地 GATT 服务数据库被系统拒绝：" + e.getMessage());
        } catch (Exception e) {
            log("读取本地 GATT 服务数据库异常：" + e.getClass().getSimpleName()
                    + ": " + e.getMessage());
        }
    }

    private void registerBondStateReceiver() {
        if (bondReceiverRegistered) return;
        bondStateReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context receiverContext, Intent intent) {
                if (!BluetoothDevice.ACTION_BOND_STATE_CHANGED.equals(intent.getAction())) return;
                BluetoothDevice device;
                if (Build.VERSION.SDK_INT >= 33) {
                    device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice.class);
                } else {
                    //noinspection deprecation
                    device = intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
                }
                if (device == null) return;
                String id = safeAddress(device);
                if (!bondTrackedDevices.contains(id)) return;
                int previous = intent.getIntExtra(BluetoothDevice.EXTRA_PREVIOUS_BOND_STATE,
                        BluetoothDevice.BOND_NONE);
                int current = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE,
                        BluetoothDevice.BOND_NONE);
                log("配对状态变化：" + safeDeviceName(device) + "，"
                        + bondStateName(previous) + " -> " + bondStateName(current));
                if (current == BluetoothDevice.BOND_BONDED) {
                    log("iReader 已完成蓝牙绑定。若尚未出现 HID 特征读取/CCCD 订阅，请在 iReader 中断开 PageBridge 后重新连接。");
                } else if (current == BluetoothDevice.BOND_NONE
                        && previous == BluetoothDevice.BOND_BONDING) {
                    log("蓝牙绑定未完成或被拒绝；请检查手机/iReader 是否出现配对确认提示。");
                }
            }
        };
        IntentFilter filter = new IntentFilter(BluetoothDevice.ACTION_BOND_STATE_CHANGED);
        try {
            if (Build.VERSION.SDK_INT >= 33) {
                context.registerReceiver(bondStateReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            } else {
                context.registerReceiver(bondStateReceiver, filter);
            }
            bondReceiverRegistered = true;
        } catch (Exception e) {
            log("注册蓝牙配对状态监听失败：" + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private void unregisterBondStateReceiver() {
        if (!bondReceiverRegistered || bondStateReceiver == null) return;
        try {
            context.unregisterReceiver(bondStateReceiver);
        } catch (Exception ignored) { }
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
            String name = device != null ? device.getName() : null;
            return name != null && !name.isEmpty() ? name : "未命名设备";
        } catch (Exception e) {
            return "设备名称不可读";
        }
    }

    private void requestBondIfNeeded(BluetoothDevice device) {
        if (device == null) return;
        String id = safeAddress(device);
        bondTrackedDevices.add(id);
        try {
            int state = device.getBondState();
            log("连接设备=" + safeDeviceName(device) + "；当前绑定状态=" + bondStateName(state));
            if (state == BluetoothDevice.BOND_NONE) {
                log("HOGP 的 HID 特征需要加密链路；设备尚未绑定，正在请求 Android 启动蓝牙配对流程。");
                boolean requested = device.createBond();
                log("createBond() 请求结果=" + requested + "；若手机或 iReader 出现确认提示，请允许配对。");
                if (!requested) {
                    log("系统未能立即启动配对。请在 iReader 的蓝牙列表中删除 PageBridge，再重新搜索连接；同时检查手机是否弹出配对提示。");
                }
            } else if (state == BluetoothDevice.BOND_BONDING) {
                log("设备正在进行蓝牙绑定，等待系统完成配对。");
            } else {
                log("设备已绑定；接下来应建立加密链路并读取 HID 特征。");
            }
        } catch (SecurityException e) {
            log("读取/请求蓝牙绑定状态被系统拒绝：" + e.getMessage());
        } catch (Exception e) {
            log("请求蓝牙绑定时异常：" + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
    }

    private static UUID uuid16(int shortUuid) {
        return UUID.fromString(String.format(java.util.Locale.US,
                "0000%04X-0000-1000-8000-00805F9B34FB", shortUuid));
    }

    boolean isAdvertising() { return advertising; }
    String getScanIdentityText() { return scanIdentityText; }
    int connectedCount() { return connectedDevices.size(); }
    int subscriberCount() { return reportSubscribers.size(); }

    boolean start() {
        if (gattServer != null) {
            log("start() 被重复调用：保留现有 GATT Server，不再创建第二个实例；instanceId=" + instanceId);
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
        updateScanIdentityText();
        advertiser = adapter.getBluetoothLeAdvertiser();
        if (advertiser == null) {
            log("BluetoothLeAdvertiser 为 null：手机/系统可能不支持 BLE 外设广播");
            return false;
        }

        try {
            registerBondStateReceiver();
            oldAdapterName = adapter.getName();
            try {
                nameChanged = adapter.setName(BROADCAST_NAME);
                if (!nameChanged) log("系统未接受蓝牙名称修改，将继续使用原名称进行广播");
                updateScanIdentityText();
            } catch (SecurityException e) {
                nameChanged = false;
                log("设置 BLE 显示名称失败，将使用手机原名称：" + e.getMessage());
            }

            log("正在打开 Android BluetoothGattServer；instanceId=" + instanceId);
            gattServer = bluetoothManager.openGattServer(context, gattCallback);
            if (gattServer == null) {
                log("openGattServer 返回 null");
                unregisterBondStateReceiver();
                restoreAdapterName();
                return false;
            }
            buildServices();
            boolean accepted = gattServer.addService(hidService);
            if (!accepted) {
                log("添加 HID Service 失败（addService=false）");
                stopInternal(false);
                return false;
            }
            log("已提交 HID GATT 服务，等待 onServiceAdded；手机将作为 BLE HID 键盘外设；instanceId=" + instanceId);
            return true;
        } catch (SecurityException e) {
            log("启动 GATT Server 被系统拒绝：" + e.getMessage());
            stopInternal(false);
            return false;
        } catch (Exception e) {
            log("启动 BLE 键盘时异常：" + e.getClass().getSimpleName() + ": " + e.getMessage());
            stopInternal(false);
            return false;
        }
    }

    private BluetoothGattService hidService;
    private BluetoothGattService disService;
    private BluetoothGattService batteryGattService;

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
                BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED, new byte[]{0x00});

        // Deliberately expose one Report-Protocol input report only.
        // Removing Boot characteristics, Protocol Mode and LED Output removes host-mode ambiguity
        // and avoids duplicate 0x2A4D instances during this compatibility probe.
        reportCharacteristic = characteristic(REPORT,
                BluetoothGattCharacteristic.PROPERTY_READ | BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED, new byte[8]);
        reportCccd = addCccd(reportCharacteristic);
        BluetoothGattDescriptor reportRef = new BluetoothGattDescriptor(REPORT_REFERENCE,
                BluetoothGattDescriptor.PERMISSION_READ);
        reportRef.setValue(new byte[]{0x01, 0x01}); // Report ID 1, Input Report
        reportCharacteristic.addDescriptor(reportRef);

        hidService.addCharacteristic(hidInfo);
        hidService.addCharacteristic(reportMap);
        hidService.addCharacteristic(controlPoint);
        hidService.addCharacteristic(reportCharacteristic);
        log("HID Report 配置：Report-only；唯一输入报告=2A4D，READ|NOTIFY，CCCD=2902，ReportRef=01 01；"
                + "不提供 Boot Keyboard(2A22/2A32)、Protocol Mode(2A4E) 或 LED Output Report。");

        disService = new BluetoothGattService(DEVICE_INFORMATION,
                BluetoothGattService.SERVICE_TYPE_PRIMARY);
        disService.addCharacteristic(characteristic(PNP_ID, BluetoothGattCharacteristic.PROPERTY_READ,
                BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED, PNP_ID_VALUE));

        batteryGattService = new BluetoothGattService(BATTERY_SERVICE,
                BluetoothGattService.SERVICE_TYPE_PRIMARY);
        batteryGattService.addCharacteristic(characteristic(BATTERY_LEVEL, BluetoothGattCharacteristic.PROPERTY_READ,
                BluetoothGattCharacteristic.PERMISSION_READ_ENCRYPTED, new byte[]{100}));
    }

    private void addNextService(BluetoothGattService service) {
        if (gattServer == null || service == null) return;
        boolean accepted = gattServer.addService(service);
        if (!accepted) {
            log("提交 GATT 服务失败：" + service.getUuid());
            stopInternal(false);
        }
    }

    private BluetoothGattCharacteristic characteristic(UUID uuid, int properties, int permissions, byte[] value) {
        BluetoothGattCharacteristic c = new BluetoothGattCharacteristic(uuid, properties, permissions);
        c.setValue(value);
        return c;
    }

    private BluetoothGattDescriptor addCccd(BluetoothGattCharacteristic characteristic) {
        BluetoothGattDescriptor d = new BluetoothGattDescriptor(CCCD,
                BluetoothGattDescriptor.PERMISSION_READ_ENCRYPTED
                        | BluetoothGattDescriptor.PERMISSION_WRITE_ENCRYPTED);
        d.setValue(BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE);
        characteristic.addDescriptor(d);
        return d;
    }

    private final BluetoothGattServerCallback gattCallback = new BluetoothGattServerCallback() {
        @Override
        public void onServiceAdded(int status, BluetoothGattService service) {
            if (gattServer == null) {
                log("收到迟到的 onServiceAdded 回调，但 GATT Server 已关闭；忽略。instanceId=" + instanceId);
                return;
            }
            if (status != BluetoothGatt.GATT_SUCCESS) {
                log("GATT 服务添加失败：status=" + status + " uuid=" + service.getUuid());
                stopInternal(false);
                return;
            }
            log("GATT 服务添加回调：status=" + status + "；uuid=" + service.getUuid()
                    + "；instanceId=" + instanceId);
            dumpLocalServices("onServiceAdded " + shortUuid(service.getUuid()));
            // Android registers GATT services asynchronously. Queue them one by one.
            if (HID_SERVICE.equals(service.getUuid())) {
                addNextService(disService);
            } else if (DEVICE_INFORMATION.equals(service.getUuid())) {
                addNextService(batteryGattService);
            } else if (BATTERY_SERVICE.equals(service.getUuid())) {
                startAdvertising();
            }
        }

        @Override
        public void onConnectionStateChange(BluetoothDevice device, int status, int newState) {
            String id = safeAddress(device);
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                connectedDevices.put(id, device);
                stopAdvertisingForConnection();
                log("BLE HID 主机已连接，status=" + status + "；设备=" + safeDeviceName(device)
                        + "；instanceId=" + instanceId);
                dumpLocalServices("主机连接");
                requestBondIfNeeded(device);
                log("等待主机完成安全配对、发现 HID 服务并订阅键盘报告");
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                connectedDevices.remove(id);
                reportSubscribers.remove(id);
                log("BLE HID 主机已断开，status=" + status + "；尝试重新开放广播供再次配对");
                new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(BleHidServer.this::startAdvertising, 500);
            } else {
                log("GATT 连接状态变化：state=" + newState + " status=" + status);
            }
        }

        @Override
        public void onMtuChanged(BluetoothDevice device, int mtu) {
            log("GATT MTU=" + mtu);
        }

        @Override
        public void onCharacteristicReadRequest(BluetoothDevice device, int requestId,
                                                int offset, BluetoothGattCharacteristic characteristic) {
            log("收到特征读取请求：" + shortUuid(characteristic.getUuid()) + "，offset=" + offset);
            byte[] value = getCharacteristicValue(characteristic);
            if (offset > value.length) {
                gattServer.sendResponse(device, requestId, BluetoothGatt.GATT_INVALID_OFFSET, offset, null);
                return;
            }
            byte[] part = Arrays.copyOfRange(value, offset, value.length);
            gattServer.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, part);
            log("主机读取特征：" + shortUuid(characteristic.getUuid()) + "，offset=" + offset
                    + "，响应长度=" + part.length
                    + (REPORT_MAP.equals(characteristic.getUuid()) ? "，Report Map=" + bytesToHex(part) : "")
                    + (PNP_ID.equals(characteristic.getUuid()) ? "，PnP ID=" + bytesToHex(part) : ""));
        }

        @Override
        public void onCharacteristicWriteRequest(BluetoothDevice device, int requestId,
                                                 BluetoothGattCharacteristic characteristic,
                                                 boolean preparedWrite, boolean responseNeeded,
                                                 int offset, byte[] value) {
            log("收到特征写入请求：" + shortUuid(characteristic.getUuid())
                    + "，value=" + bytesToHex(value) + "，offset=" + offset
                    + "，prepared=" + preparedWrite);
            int status = BluetoothGatt.GATT_SUCCESS;
            if (HID_CONTROL_POINT.equals(characteristic.getUuid())) {
                log("主机写入 HID Control Point="
                        + (value != null && value.length > 0 ? (value[0] & 0xFF) : -1));
            }
            if (responseNeeded) {
                gattServer.sendResponse(device, requestId, status, offset, null);
            }
        }

        @Override
        public void onNotificationSent(BluetoothDevice device, int status) {
            if (status != BluetoothGatt.GATT_SUCCESS) log("主机通知发送回调失败：status=" + status);
        }

        @Override
        public void onDescriptorReadRequest(BluetoothDevice device, int requestId, int offset,
                                            BluetoothGattDescriptor descriptor) {
            BluetoothGattCharacteristic parent = descriptor.getCharacteristic();
            UUID parentUuid = parent != null ? parent.getUuid() : null;
            int parentInstance = parent != null ? parent.getInstanceId() : -1;
            String id = safeAddress(device);
            byte[] value;
            if (CCCD.equals(descriptor.getUuid()) && REPORT.equals(parentUuid)) {
                value = reportSubscribers.contains(id)
                        ? BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                        : BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE;
            } else {
                value = descriptor.getValue();
                if (value == null) value = new byte[0];
            }
            log("收到描述符读取请求：" + shortUuid(descriptor.getUuid())
                    + "，parent=" + (parentUuid != null ? shortUuid(parentUuid) : "unknown")
                    + "，instance=" + parentInstance + "，offset=" + offset);
            if (offset > value.length) {
                gattServer.sendResponse(device, requestId, BluetoothGatt.GATT_INVALID_OFFSET, offset, null);
                log("描述符读取响应失败：INVALID_OFFSET");
                return;
            }
            byte[] part = Arrays.copyOfRange(value, offset, value.length);
            gattServer.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, part);
            log("描述符读取响应：" + shortUuid(descriptor.getUuid())
                    + "，parent=" + (parentUuid != null ? shortUuid(parentUuid) : "unknown")
                    + "，value=" + bytesToHex(part));
        }

        @Override
        public void onDescriptorWriteRequest(BluetoothDevice device, int requestId,
                                             BluetoothGattDescriptor descriptor,
                                             boolean preparedWrite, boolean responseNeeded,
                                             int offset, byte[] value) {
            BluetoothGattCharacteristic parent = descriptor.getCharacteristic();
            UUID parentUuid = parent != null ? parent.getUuid() : null;
            int parentInstance = parent != null ? parent.getInstanceId() : -1;
            log("收到描述符写入请求：descriptor=" + shortUuid(descriptor.getUuid())
                    + "，parent=" + (parentUuid != null ? shortUuid(parentUuid) : "unknown")
                    + "，instance=" + parentInstance + "，value=" + bytesToHex(value)
                    + "，offset=" + offset + "，prepared=" + preparedWrite);

            int status = BluetoothGatt.GATT_SUCCESS;
            if (CCCD.equals(descriptor.getUuid()) && REPORT.equals(parentUuid)) {
                if (value == null || value.length != 2
                        || (!Arrays.equals(value, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                        && !Arrays.equals(value, BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE))) {
                    status = BluetoothGatt.GATT_REQUEST_NOT_SUPPORTED;
                    log("拒绝无效的 Report CCCD 值；预期 01 00（通知开启）或 00 00（关闭）");
                } else {
                    descriptor.setValue(value);
                    String id = safeAddress(device);
                    boolean enabled = Arrays.equals(value, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE);
                    if (enabled) reportSubscribers.add(id); else reportSubscribers.remove(id);
                    log("主机对唯一 Report Input(2A4D) 的通知订阅=" + (enabled ? "开启" : "关闭"));
                }
            } else if (CCCD.equals(descriptor.getUuid())) {
                log("收到非键盘输入报告的 CCCD 写入请求");
            } else {
                descriptor.setValue(value);
            }
            if (responseNeeded) {
                gattServer.sendResponse(device, requestId, status, offset, null);
                log("描述符写入响应 status=" + status);
            }
        }

    };

    private byte[] getCharacteristicValue(BluetoothGattCharacteristic c) {
        UUID id = c.getUuid();
        if (HID_INFORMATION.equals(id)) return HID_INFO_VALUE;
        if (REPORT_MAP.equals(id)) return REPORT_MAP_VALUE;
        if (PNP_ID.equals(id)) return PNP_ID_VALUE;
        byte[] value = c.getValue();
        return value != null ? value : new byte[0];
    }

    private void stopAdvertisingForConnection() {
        if (advertiser == null || advertiseCallback == null) return;
        try {
            advertiser.stopAdvertising(advertiseCallback);
        } catch (Exception ignored) {}
        advertising = false;
        advertiseCallback = null;
    }

    private void startAdvertising() {
        // A delayed disconnect callback must not restart advertising after stopInternal() closed the server.
        if (gattServer == null || advertiser == null || advertising) return;
        try {
            AdvertiseSettings settings = new AdvertiseSettings.Builder()
                    .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                    .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_MEDIUM)
                    .setConnectable(true)
                    .setTimeout(0)
                    .build();

            // Put the complete local name in the PRIMARY advertisement packet.
            // This makes the device identifiable even to passive scanners that do not
            // issue an active scan request and therefore never receive Scan Response data.
            // Flags (added by Android) + 16-bit HID UUID + 16-byte name fit in the legacy
            // 31-byte advertisement payload.
            AdvertiseData data = new AdvertiseData.Builder()
                    .addServiceUuid(new ParcelUuid(HID_SERVICE))
                    .setIncludeDeviceName(true)
                    .setIncludeTxPowerLevel(false)
                    .build();

            advertiseCallback = new AdvertiseCallback() {
                @Override
                public void onStartSuccess(AdvertiseSettings settingsInEffect) {
                    advertising = true;
                    updateScanIdentityText();
                    log("BLE HID 广播已启动；主广播包含 Complete Local Name=" + safeAdapterName()
                            + " 和 HID Service UUID=1812；无需等待 Scan Response。");
                }

                @Override
                public void onStartFailure(int errorCode) {
                    advertising = false;
                    log("BLE HID 广播启动失败：errorCode=" + errorCode + "（请把完整日志发回）");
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
        if (gattServer == null || connectedDevices.isEmpty()) {
            log("发送 PageDown 失败：尚无 BLE 主机连接");
            return false;
        }
        final byte[] down = new byte[]{0, 0, 0x4E, 0, 0, 0, 0, 0}; // HID Keyboard Page Down usage 0x4E
        final byte[] up = new byte[8];
        boolean sent = notifyReport(down);
        if (!sent) return false;
        new android.os.Handler(android.os.Looper.getMainLooper()).postDelayed(() -> notifyReport(up), 90);
        log("已发送测试键 PageDown（按下后自动释放）");
        return true;
    }

    private boolean notifyReport(byte[] value) {
        if (gattServer == null) return false;
        boolean any = false;
        for (Map.Entry<String, BluetoothDevice> entry : connectedDevices.entrySet()) {
            String id = entry.getKey();
            BluetoothDevice device = entry.getValue();
            if (!reportSubscribers.contains(id)) continue;
            try {
                reportCharacteristic.setValue(value);
                int status;
                if (Build.VERSION.SDK_INT >= 33) {
                    status = gattServer.notifyCharacteristicChanged(device, reportCharacteristic, false, value);
                    if (status == 0) any = true;
                    else log("Report Input 通知发送失败：status=" + status);
                } else {
                    reportCharacteristic.setValue(value);
                    boolean ok = gattServer.notifyCharacteristicChanged(device, reportCharacteristic, false);
                    any |= ok;
                    if (!ok) log("Report Input 通知发送失败（notifyCharacteristicChanged=false）");
                }
            } catch (SecurityException e) {
                log("发送 Report Input 通知被系统拒绝：" + e.getMessage());
            }
        }
        if (!any) log("未发送键盘报告：Report Host 尚未订阅唯一输入报告 2A4D 的 CCCD 通知");
        return any;
    }

    void stop() {
        stopInternal(true);
    }

    private void stopInternal(boolean writeLog) {
        try {
            if (advertiser != null && advertiseCallback != null && hasBluetoothPermissions()) {
                advertiser.stopAdvertising(advertiseCallback);
            }
        } catch (Exception ignored) {}
        advertising = false;
        advertiseCallback = null;
        try {
            if (gattServer != null) gattServer.close();
        } catch (Exception ignored) {}
        gattServer = null;
        connectedDevices.clear();
        reportSubscribers.clear();
        bondTrackedDevices.clear();
        unregisterBondStateReceiver();
        restoreAdapterName();
        if (writeLog) log("BLE HID GATT Server 与广播已停止；instanceId=" + instanceId);
    }

    private void restoreAdapterName() {
        if (nameChanged && adapter != null && oldAdapterName != null && hasBluetoothPermissions()) {
            try { adapter.setName(oldAdapterName); } catch (Exception ignored) {}
        }
        nameChanged = false;
    }

    private boolean hasBluetoothPermissions() {
        if (Build.VERSION.SDK_INT < 31) return true;
        return context.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED
                && context.checkSelfPermission(Manifest.permission.BLUETOOTH_ADVERTISE) == PackageManager.PERMISSION_GRANTED;
    }

    private void updateScanIdentityText() {
        String name = safeAdapterName();
        String addressInfo;
        try {
            // BluetoothAdapter.getAddress() is protected by Android's hidden
            // LOCAL_MAC_ADDRESS permission on modern Android. A regular app may be denied
            // or receive the masked placeholder. Even a readable adapter MAC is not
            // guaranteed to equal the BLE advertiser's privacy address.
            String address = adapter != null ? adapter.getAddress() : null;
            if (isUsableMac(address)) {
                addressInfo = "蓝牙适配器硬件地址：" + address
                        + "（仅供参考；它不保证等于 BLE 广播使用的随机地址）";
                log("本机蓝牙适配器硬件地址可读：" + address
                        + "；注意这不保证等于 BLE 广播随机地址。");
            } else {
                addressInfo = "BLE 广播地址：Android 返回隐藏值/不可用；普通 APP 无法读取实际广播随机地址。";
                log("本机 BLE 广播地址不可读取：Android 未向普通应用公开有效 MAC 地址。");
            }
        } catch (SecurityException e) {
            addressInfo = "BLE 广播地址：Android 隐私限制，读取需要系统级 LOCAL_MAC_ADDRESS 权限；普通 APP 无法读取。";
            log("本机蓝牙地址读取被系统拒绝（预期的隐私限制）：" + e.getMessage());
        } catch (Exception e) {
            addressInfo = "BLE 广播地址：当前 Android 系统未提供可读取的地址。";
            log("读取本机蓝牙地址失败：" + e.getClass().getSimpleName() + ": " + e.getMessage());
        }
        scanIdentityText = "扫描识别名称：" + name
                + "\nHID Service UUID：1812"
                + "\n" + addressInfo
                + "\n本版已把完整设备名称放入主广播包；Advertisement Watcher 被动扫描时也应能看到名称。";
    }

    private boolean isUsableMac(String address) {
        if (address == null || "02:00:00:00:00:00".equalsIgnoreCase(address)) return false;
        return address.matches("(?i)[0-9a-f]{2}(:[0-9a-f]{2}){5}");
    }

    private String safeAdapterName() {
        try { return adapter != null ? String.valueOf(adapter.getName()) : "unknown"; }
        catch (Exception e) { return "unknown"; }
    }

    private String safeAddress(BluetoothDevice device) {
        try { return device != null ? device.getAddress() : "unknown"; }
        catch (Exception e) { return "unknown"; }
    }

    private String shortUuid(UUID uuid) {
        return uuid.toString().substring(4, 8).toUpperCase(java.util.Locale.US);
    }

    private String bytesToHex(byte[] value) {
        if (value == null) return "null";
        StringBuilder out = new StringBuilder();
        for (byte b : value) {
            if (out.length() > 0) out.append(' ');
            out.append(String.format(java.util.Locale.US, "%02X", b & 0xFF));
        }
        return out.toString();
    }

    private void log(String message) {
        LogStore.add(context, "BLE: " + message);
    }
}
