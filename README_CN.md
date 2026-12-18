# PageBridge 0.3.8（主广播名称与设备识别信息版）

## 0.3.7 测试结论

0.3.7 的实机日志已证明：Android GATT Server 最终成功注册三个应用服务，分别是 HID `1812`、Device Information `180A` 和 Battery `180F`。Windows 也连接并读取了 HID Information、Report Input、Report Reference、Report Map 和 PnP ID。问题仍然停留在主机没有向输入报告 CCCD 写入 `01 00`，因此尚未启用键盘输入通知。

启动后立即出现 `getServices() count=0` 是服务异步注册尚未完成时的瞬时快照；后续 `onServiceAdded` 回调显示 `count=3`，所以不能把这个瞬时值误判为最终服务数据库缺失。

## 本版改动

1. BLE 广播名称更新为 `PageBridge 0.3.8`。
2. 将完整设备名称放入**主广播包**，不再只放在 Scan Response。这样 Advertisement Watcher 即使被动扫描、不发送 Scan Request，也应能看到 Complete Local Name。
3. 启动 BLE HID 后，APP 页面新增“扫描识别信息”，显示广播名称、HID Service UUID `1812`，以及 Android 是否允许读取本机蓝牙适配器硬件地址。
4. APP 会尝试调用 `BluetoothAdapter.getAddress()`。Android 现代版本要求隐藏的系统级 `LOCAL_MAC_ADDRESS` 权限，普通应用通常无法获得；即使能读到适配器硬件地址，也不保证等于 BLE 随机广播地址。因此 APP 不会把不可读取的地址编造出来。
5. 保留 0.3.7 已验证的 Application 级单例 GATT Server、三个服务、Report Map、PnP ID 和 CCCD 处理逻辑；不改 HID 报告协议结构，尽量减少变量。

## 为什么不直接显示 BLE MAC？

Android 官方 API 文档说明，`BluetoothAdapter.getAddress()` 除 `BLUETOOTH_CONNECT` 外，还要求系统隐藏权限 `LOCAL_MAC_ADDRESS`。普通第三方 APP 无法自行获得该权限。BLE 外设广播也可能使用隐私随机地址，因此适配器硬件 MAC 不一定等于扫描器显示的地址。

本版采用可验证的替代方式：把名称 `PageBridge 0.3.8` 放进主广播包，并同时广播 HID Service UUID `1812`。请在 Bluetooth LE Explorer 的 Advertisement Watcher 中查找 `Complete Local Name`，不必依赖 Scan Response。

## 编译

1. 解压 `PageBridge-0.3.8-source.zip`。
2. 将 `PageBridge-0.3.8` 文件夹内全部内容上传到原 GitHub 仓库根目录并覆盖旧文件。
3. 保留 `.github/workflows/build-apk.yml`；若网页上传漏掉隐藏目录，按 `GITHUB_ACTIONS_WORKFLOW.txt` 补建。
4. 在 Actions 中运行 `Build PageBridge 0.3.8 APK`。
5. 下载 Artifact `PageBridge-0.3.8-debug`，解压并安装 APK。

本版 `versionCode=13`、`versionName=0.3.8`。若签名冲突，先卸载旧版；安装后重新启用无障碍服务。

## 测试步骤

1. 安装 0.3.8，启用 PageBridge 无障碍服务，手机连接 YYYKQ，按遥控器确认出现 `KEY EVENT`。
2. 点击启动 BLE HID 键盘。
3. 在 APP 的“扫描识别信息”中确认名称与地址读取状态。
4. 打开 Bluetooth LE Explorer 的 Advertisement Watcher，寻找：
   - Complete Local Name：`PageBridge 0.3.8`
   - Complete 16-bit Service UUID：`1812`
5. 连接 Windows 11，检查 GATT 服务是否包含 `1812`，并观察是否读取 `2A4B`、`2A4D`、`2908`、`2902`。
6. 当前最关键的成功标志没有变化：Windows 或 iReader 对唯一 Report Input `2A4D` 写入 CCCD `01 00`，日志出现“通知订阅=开启”。
7. 若仍然不订阅，请保留完整日志和 Advertisement Watcher 主广播截图。不要只凭 Windows 右下角“已连接”判断 HID 已完成初始化。

## 当前已知限制

- 本版仍是技术验证版，不包含 YYYKQ 按键到 iReader 的自动转发和映射。
- Android 普通应用无法保证读取到实际 BLE 随机广播 MAC。
- 上一次测试读取到 GAP Appearance `2A01=00 00`（Unknown）。Bluetooth HOGP 规范建议 HID Device 在广播或扫描响应中包含 Appearance，但这属于改善用户体验的建议项。Android 的公开 `AdvertiseData.Builder` 没有 Appearance setter；本版不宣称已修复该字段。
- 当前环境没有 Android SDK，源码结构、关键 Java 修改、XML、Workflow 和压缩包完成检查，但没有在此处实际编译 APK；最终编译请以 GitHub Actions 为准。
