# PageBridge 0.3.7（GATT Server 生命周期与服务数据库诊断版）

## 为什么制作本版

0.3.6 的 Bluetooth LE Explorer 结果显示：远端 GATT 数据库中出现了 `1800`、`1801`、`180A`、`180F`，以及一个源码未定义的 `0BD1`，却没有看到标准 HID Service `1812`。但 0.3.6 的源码确实尝试注册 `1812`，并在 `onServiceAdded` 回调中记录了服务添加。

重新检查 0.3.6 源码后发现，`MainActivity.onCreate()` 每次都创建新的 `BleHidServer`，而 Activity 因系统重建时 `onDestroy()` 不会停止 BLE Server。这可能让旧 GATT Server 在失去 Activity 引用后继续运行，新 Activity 又创建另一个管理器/Server，造成多实例和远端看到的服务数据库不一致。

**本版不改 HID Report Map、PnP ID、CCCD 权限或 GAP Appearance。** 只修复服务管理对象的生命周期，并增加服务数据库诊断，先验证 HID Service 1812 是否真实存在于当前 Android GATT Server 和远端看到的 GATT 数据库中。

## 本版改动

1. 新增 `PageBridgeApplication`，在 Application 进程中保存唯一 `BleHidServer` 实例。
2. `MainActivity` 重建时复用同一实例；Activity `onDestroy()` 不再遗弃仍在运行的 GATT Server。
3. 防止对同一个管理器重复调用 `start()` 时关闭并创建新的 GATT Server。
4. 每次 `onServiceAdded` 后调用 Android `BluetoothGattServer.getServices()`，记录服务 UUID、服务内特征 UUID、服务数量以及 `1812` 是否存在。
5. 主机连接时和启动广播时再次记录服务数据库。
6. 增加按钮“打印服务端实际 GATT 服务列表（诊断）”，方便手动获取服务端快照。
7. 为每个 BLE 管理对象增加 `instanceId`，检查 Activity 重建前后是否保持唯一实例。

## 编译

1. 解压 `PageBridge-0.3.7-source.zip`。
2. 将 `PageBridge-0.3.7` 文件夹内全部内容上传到原 GitHub 仓库根目录并覆盖旧文件。
3. 保留 `.github/workflows/build-apk.yml`；若 GitHub 网页漏掉隐藏目录，按 `GITHUB_ACTIONS_WORKFLOW.txt` 补建。
4. 在 Actions 中运行 `Build PageBridge 0.3.7 APK`。
5. 下载 Artifact `PageBridge-0.3.7-debug`。

本版 `versionCode=12`、`versionName=0.3.7`。若签名冲突，先卸载旧版；安装后重新启用无障碍服务。

## 测试步骤

1. 安装 0.3.7，打开 APP，确认 YYYKQ 仍连接，按键能产生 `KEY EVENT`。
2. 点击启动 BLE HID 键盘。
3. 等待 GATT 服务注册完成。日志应出现三条服务添加回调：`1812`、`180A`、`180F`。
4. 点击新按钮“打印服务端实际 GATT 服务列表（诊断）”。
5. 重点检查日志：`Android GATT Server 实际服务数据库`，预期至少包含 `1812`、`180A`、`180F`，并显示 `HID(1812)=存在`。
6. 在 Windows 使用 Bluetooth LE Explorer 连接 PageBridge，检查远端服务表。预期应包含 `1812`，而不是只看到 `0BD1`。
7. 若本机 `getServices()` 显示 1812 存在，但 Bluetooth LE Explorer 仍然显示 0BD1 而无 1812，请同时提供两边完整结果。这时应检查 Android/Flyme GATT 数据库与客户端缓存/服务发现，而不是再改 Report Map。
8. 只有 Windows 远端服务表明确显示 1812 后，再看它是否读取 2A4B、2A4D 并写入 CCCD `01 00`。随后才测试 PageDown 和 iReader。

## 对 0BD1 与 Appearance 的说明

- `0BD1` 不是 PageBridge 0.3.6 源码中定义的服务 UUID，也不是 Bluetooth SIG 标准 HID Service。仅凭该结果无法确认它来自 Android OEM、缓存还是其他服务端实例；不要把它当成 HID 服务。
- `Appearance (2A01)=00 00` 表示 Android GAP 服务报告 Unknown Appearance。键盘 Appearance 为 `0x03C1`，但本版暂不修改系统 GAP Appearance，因为 Android 公共 `AdvertiseData.Builder` 没有公开的 Appearance setter；而且本轮更优先解决 HID Service 1812 在远端服务表中缺失的问题。

本版仍然只是技术验证，不包含自动按键转发/映射。当前构建环境没有 Android SDK，因此源码包完成结构检查后，仍需通过 GitHub Actions 实际编译验证。
