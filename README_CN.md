# PageBridge 0.3.9（最终 iReader 实机测试版）

## 本版目的

这是本轮 BLE HOGP 路线的最后一次直接 iReader 实机验证。请不要再用 Windows 或 Bluetooth LE Explorer 做测试。

本版把此前已验证的两端组合起来：

- 输入：Android 无障碍服务捕获手机系统分发的 YYYKQ 键盘按键。
- 输出：Android `BluetoothGattServer` 模拟 BLE HOGP 键盘，让 iReader 作为 BLE HID Host 连接手机。
- 桥接：当 iReader 已订阅输入报告后，可开启 YYYKQ 按键自动转发。

## 为什么本版同时提供 Report 与 Boot 两种协议

此前 0.3.5–0.3.8 使用 Report-only 键盘。HOGP 规范区分 Report Host 与 Boot Host：Report Host 使用 Report Map、Report characteristics 和输入报告 CCCD；Boot Host 则使用 Protocol Mode、Boot Keyboard Input/Output。不同主机可能采用不同路径，因此本版同时提供两组特征：

- Report：`2A4B` Report Map、`2A4D` Input/Output、`2908` Report Reference、`2902` CCCD。
- Boot：`2A4E` Protocol Mode、`2A22` Boot Keyboard Input、`2A32` Boot Keyboard Output。
- 共用：`2A4A` HID Information、`2A4C` HID Control Point。
- 服务：HID `1812`、Device Information `180A`、Battery `180F`，以及可选 Scan Parameters `1813`。

Scan Parameters Service 中 `2A4F` 仅提供 Write Without Response；`2A31` 提供 Notify + CCCD。

## 主要改动

1. 保留 Application 级唯一 BLE GATT Server，避免 Activity 重建时创建多个服务实例。
2. 同时提供 Report Protocol 与 Boot Protocol，避免只支持一种主机类型。
3. 使用 Report ID 1 的标准 8 字节键盘输入报告；Report Output 负责键盘 LED 状态。
4. Boot Keyboard 输入/输出特征使用标准 8 字节输入和 1 字节输出。
5. PnP ID 使用 `01 A2 FC 42 50 39 00`：Bluetooth SIG Company Identifier source、Meizu Company Identifier `0xFCA2`、本地测试 PID `0x5042`、测试版本 `0x0039`。PID 与版本只是 PageBridge 的本地测试编号，不表示 Meizu 正式产品型号。
6. 广播名称 `PageBridge 0.3.9` 与 HID Service UUID `1812` 放在主广播包中。
7. 增加 YYYKQ 到 iReader 的自动转发开关。只有成功向已订阅的 HID 输入报告发送按键时，按键事件才会被消费；未能发送时按键继续传递给手机系统。
8. 关闭自动转发时发送全零报告，释放可能仍处于按下状态的键。

## 安装与准备

1. 下载并解压 `PageBridge-0.3.9-final-source.zip`。
2. 将 `PageBridge-0.3.9-final` 文件夹内的全部内容上传到原 GitHub 仓库根目录并覆盖旧文件。隐藏目录 `.github` 也必须保留。
3. 在 GitHub Actions 运行 `Build PageBridge 0.3.9 FINAL APK`。
4. 下载 Artifact：`PageBridge-0.3.9-final-debug`，解压得到 APK。
5. 如果安装时提示签名冲突，先卸载旧版，再安装新版。卸载后需要重新启用无障碍服务。

当前制作环境没有 Android SDK，不能在本地声明 APK 已编译成功；最终编译结果以 GitHub Actions 为准。

## 直接连接 iReader 的测试顺序

1. 在 iReader 的蓝牙设置中删除之前保存的所有 PageBridge 旧配对记录。
2. 在魅族 21 上安装并打开 PageBridge 0.3.9。
3. 确保手机系统蓝牙已连接 YYYKQ。
4. 在 PageBridge 中启用无障碍按键捕获。按一下 YYYKQ，确认日志出现 `KEY EVENT`，设备名为 `YYYKQ Keyboard`。
5. 点击“③ 启动 BLE HID 键盘”。页面应显示广播名称 `PageBridge 0.3.9` 与 HID Service UUID `1812`。
6. 在 iReader 蓝牙设置中搜索并连接 `PageBridge 0.3.9`。允许配对/绑定提示。连接后保持 PageBridge 在前台，不要从最近任务中划掉。
7. 回到 PageBridge，观察日志。主机可能采用两种路径之一：
   - Report Host：日志出现 `Report Input(2A4D) 通知订阅=开启`。
   - Boot Host：日志出现 `主机选择 HID Protocol Mode=BOOT`，并出现 `Boot Keyboard Input(2A22) 通知订阅=开启`。
8. 出现任意一种输入报告订阅后，点击“④ 发送测试键：PageDown”。iReader 应翻到下一页。
9. 手动 PageDown 成功后，点击“⑤ 开启 YYYKQ → iReader 自动按键转发”，再按 YYYKQ 测试方向键、PageUp/PageDown 和音量键。

## 默认按键映射

| YYYKQ / Android KeyEvent | 发给 iReader 的 HID 键 |
|---|---|
| DPAD_UP / DOWN / LEFT / RIGHT | 方向上 / 下 / 左 / 右 |
| PAGE_UP、VOLUME_UP | PageUp |
| PAGE_DOWN、VOLUME_DOWN | PageDown |
| ENTER、DPAD_CENTER | Enter |
| NUMPAD_ENTER | Keypad Enter |
| BACK、MENU | Escape |

自动转发默认关闭。请先手动确认 PageDown 成功，再打开自动转发。未识别的按键不会转发，也不会被 PageBridge 消费。

## 这次只需反馈什么

- 如果成功：告诉我 iReader 是否翻页，以及开启自动转发后 YYYKQ 是否能控制翻页。
- 如果失败：复制 PageBridge 完整日志发回即可。重点是 iReader 连接后是否订阅了 `2A4D` 或 `2A22`，以及发送 PageDown 的错误记录。

本版不要求 Windows 测试，也不要求再使用 Bluetooth LE Explorer。

## 已知限制与诚实说明

- Android 公开 BLE 广播 API 没有提供普通应用设置 GAP Appearance 的公开入口；此前实测 `2A01` 返回 `00 00`（Unknown）。HOGP 将 Appearance 列为改善用户体验的建议项，并非强制项。本版不宣称已解决这一点。
- Android 普通应用无法可靠读取系统实际使用的 BLE 随机广播地址；APP 显示名称、HID UUID，以及系统允许时可读到的适配器硬件地址（后者不保证等于广播地址）。
- iReader 是否支持/选择 Report Host 或 Boot Host，仍需本次 iReader 实机连接确认。提供两种协议是为了覆盖这两种 HOGP 主机路径，不代表已证明 iReader 一定支持其中任意一种。
- 本次是最后一次面向 iReader 的验证版。如果 iReader 连接后仍不订阅任一输入报告，或者订阅后仍无法翻页，就以该结果作为结论，不再继续堆叠版本。
