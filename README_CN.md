# PageBridge 0.3.6（BLE HOGP PnP ID 修正版）

## 本版目的

0.4.1 已证明 Android 原生经典蓝牙 HID Device 可以向 iReader 发送 PageDown，但注册该 API 时 Android 会禁用 HID Host 服务，导致 YYYKQ 输入端停止产生按键事件。因此最终方案回到 BLE HOGP GATT Server：它不会调用 `BluetoothHidDevice.registerApp()`，目标是在手机继续接收 YYYKQ 按键的同时，向 iReader 提供 BLE 键盘。

本版只针对 0.3.5 中发现的一个确定问题进行修正：PnP ID 的 Vendor ID 原来是 `0xFFFF`。现在改为测试身份：

- Vendor ID Source：`0x01`（Bluetooth SIG）
- Vendor ID：`0xFCA2`（Meizu Technology Company Identifier，按小端返回 `A2 FC`）
- Product ID：`0x5042`（PageBridge 本地诊断产品号）
- Product Version：`0x0036`（BCD 0.3.6）

**注意：这是用于当前魅族手机上的互操作诊断身份，不是可对外发布的正式 Meizu 产品 ID。若将来商业发布，应使用开发者/产品实际拥有的正式 Vendor ID 和产品编号。**

HOGP 要求 HID Device 提供 HID Service、Battery Service、Device Information Service，并要求 Report Host 发现 DIS 的 PnP ID；本版保留 0.3.5 的 Report-only 键盘服务与其他属性，只修正 PnP ID，并在日志中打印主机实际读到的七字节值。

## 编译

1. 解压 `PageBridge-0.3.6-source.zip`。
2. 将 `PageBridge-0.3.6` 文件夹中的全部内容上传到原 GitHub 仓库根目录并覆盖旧文件。
3. 保留 `.github/workflows/build-apk.yml`；如网页上传遗漏隐藏目录，按 `GITHUB_ACTIONS_WORKFLOW.txt` 手动建立工作流。
4. 在 GitHub Actions 运行 `Build PageBridge 0.3 APK`，下载 Artifact `PageBridge-0.3.6-debug`。
5. 安装 APK。本版 versionCode=11，高于 0.4.1 的 versionCode=10，通常可以直接覆盖安装；若签名冲突，先卸载旧版 PageBridge。安装后只启动本版 BLE HID 服务，确保旧版经典 HID 注册已结束。

## 本轮测试顺序

### A. Windows 11 对照测试

1. 在 Windows 蓝牙设置中删除旧的 PageBridge 0.3.x 配对记录。
2. 在手机启动 PageBridge 0.3.6 的 BLE HID 键盘。保持 APP 前台。
3. 在 Windows 重新搜索、配对并连接 PageBridge 0.3.6。
4. 查看手机日志中是否出现 `PnP ID=01 A2 FC 42 50 36 00`。
5. 最关键的是是否出现 `收到描述符写入请求`，且 `parent=2A4D`、`value=01 00`，随后 `通知订阅=开启`。
6. 若订阅成功，点击 PageDown，确认 Windows 页面翻页。

### B. 同时验证 YYYKQ 输入端

在 BLE HID Server 和 Windows 连接期间，按 YYYKQ 的实体按键。日志应继续出现 `KEY EVENT` 且设备为 `YYYKQ Keyboard`。这是本路线相对 0.4.x 的关键优势。

### C. iReader 实机测试

Windows 成功后，在 Windows 删除 PageBridge 0.3.6 配对；在 iReader 删除旧 PageBridge 配对记录，再用 iReader 搜索、配对并连接 PageBridge 0.3.6。重点看 `CCCD` 是否写入 `01 00`。成功订阅后发送 PageDown。

## 日志判断

- `PnP ID=01 A2 FC 42 50 36 00`：主机读到本版修正后的身份值。
- `parent=2A4D，value=01 00`：主机启用了唯一键盘输入报告的通知。
- `主机对唯一 Report Input(2A4D) 的通知订阅=开启`：输出报告通道就绪。
- 若主机读了 PnP ID 但仍不写 CCCD，请复制完整日志；不要再猜测或手动改蓝牙权限。

本版仍然只是技术验证，不包含按键自动转发或映射。当前环境没有 Android SDK，源码尚未在这里编译 APK，最终以 GitHub Actions 构建结果为准。
