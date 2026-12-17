# PageBridge 0.4.1：原生经典蓝牙 HID 键盘验证版

## 0.4.1 针对 0.4.0 的关键修复

0.4.0 的实机日志显示：系统回调曾报告 HID 注册成功，但随后 Activity 再次创建，新的 Activity 持有一个全新的 `ClassicHidKeyboard`，其 `registered=false`、`hidDevice=null`；旧对象仍可能收到主机连接回调。于是 UI 把“系统已注册”误判成“当前对象未注册”，再次调用 `registerApp()` 又因系统只允许一个注册应用而失败。

0.4.1 将 `ClassicHidKeyboard` 移至自定义 `Application`，在同一应用进程的 Activity 重建期间复用同一个管理器、Profile Proxy、Callback 和注册状态。Activity 的 `onDestroy()` 不再关闭 HID Profile Proxy；只有用户点击“停止并注销”才主动注销。日志会输出管理器 id，用于确认 Activity 重建前后是否复用同一对象。

这修复的是状态所有权/生命周期问题；Android 仍会在应用不处于前台时自动注销 HID Device 注册，因此测试期间必须保持 PageBridge 位于前台。

## 这版改变了什么

0.4.1 不再创建 BLE GATT HID Server。输出端改用 Android 9（API 28）开始提供的公开 `BluetoothHidDevice` API，由 Android 系统蓝牙协议栈注册经典蓝牙 HID Device / SDP 服务，并通过 `sendReport()` 发送键盘报告。

输入端继续沿用已经通过实机验证的 Android AccessibilityService 按键捕获方案。本版仍然只是独立验证，不做自动按键转发/映射。

键盘报告是纯键盘集合，不含鼠标、指针、触摸板或摇杆集合。它采用标准 8 字节键盘输入报告：修饰键、保留字节、六个普通按键槽。没有 Report ID，因此发送时使用 reportId=0。PageDown 的 USB HID 键值为 0x4E。

## 一个必须提前知道的 Android 系统限制

Android 官方 `BluetoothHidDevice.registerApp()` 文档说明：

- 注册 HID Device 应用时，系统 HID Host 服务会被禁用，直到应用注销。
- 应用不在前台时，注册可能被系统自动注销。

因此，0.4.1 要验证两个问题：

1. iReader 是否能把手机识别并连接为经典蓝牙 HID 键盘。
2. 注册 HID Device 后，手机是否仍然能够通过无障碍服务捕获 YYYKQ 的 BLE HID 按键。

第二点不能凭文档直接断言一定失败或一定成功，必须在魅族 21 / Flyme 上实测。如果注册后 YYYKQ 按键不再进入日志，请记录；这表示原生 HID 双角色路线可能受系统服务冲突限制。

请在测试时保持 PageBridge 0.4.1 位于手机前台，不要从最近任务中划掉，也不要切换到手机上的其他应用。与手机配对的操作应在 iReader 或 Windows 电脑上完成。

## 编译

1. 解压源码 ZIP。
2. 将 `PageBridge-0.4.1` 文件夹内的全部内容上传到原 GitHub 仓库根目录，覆盖旧项目。
3. 确认 `.github/workflows/build-apk.yml` 已上传；隐藏目录被网页上传遗漏时，按照 `GITHUB_ACTIONS_WORKFLOW.txt` 手动创建。
4. GitHub → Actions → `Build PageBridge 0.4.1 APK`。
5. 下载 Artifact `PageBridge-0.4.1-debug`，解压得到 APK。

如果安装时遇到签名冲突，先卸载手机上的旧 PageBridge，再安装本版。卸载后需要重新启用无障碍服务。

## 0.4.1 这轮重点验证

你之前的日志中，“系统回调：HID 键盘应用注册成功”后不到一秒又出现一次“PageBridge 已启动”。在 0.4.1 中，Activity 重建时应出现 `MainActivity onDestroy` 和新的 `Activity 已创建/重建` 日志，但 `管理器 id` 必须保持一致。HID 注册状态也应继续显示为已注册，不应再次提交第二次 `registerApp()`。

如果 Android 将整个应用进程杀死并重启，Application 会重新创建，管理器 id 会改变；此时旧注册/连接状态不再视为有效，需通过前台界面重新注册。

## 实机测试步骤

### A. 先确认 YYYKQ 输入仍然工作

1. 安装并打开 PageBridge 0.4.1。
2. 在系统蓝牙设置中确认 YYYKQ 已连接。
3. 启用 PageBridge 无障碍按键捕获服务。
4. 返回 APP，按 YYYKQ 任意按键；日志应出现 `KEY EVENT`，设备名应为 `YYYKQ Keyboard`。

这一步成功后，再继续输出端测试。

### B. 启动经典蓝牙 HID 键盘

1. 点击“启动经典蓝牙 HID 键盘（请求可被发现 5 分钟）”。
2. 按系统弹窗中的允许。
3. 等待日志出现“系统回调：HID 键盘应用注册成功”。注意 `registerApp()` 返回 true 只表示请求已提交，不代表注册完成；以 `onAppStatusChanged(registered=true)` 日志为准。
4. 记下日志中的“本机蓝牙名称”。远端扫描列表显示的通常是手机的系统蓝牙名称；SDP 服务名是 `PageBridge Keyboard`，二者可能不同。
5. 保持 PageBridge 在手机前台，在 iReader 的蓝牙设置中搜索手机，配对并连接。
6. 如果 iReader 已显示配对但没有自动连接，回到 PageBridge（仍须保持在前台）点击“尝试连接已配对的 iReader”。
7. 等待日志出现“`HID 主机连接成功`”。
8. 点击“发送测试键：PageDown”。如果 `sendReport()` 返回 true，观察 iReader 是否实际翻页。

### C. 测试双角色冲突

HID Device 注册成功并连接 iReader 后，马上再按几次 YYYKQ：

- 如果日志仍然出现 `KEY EVENT` 且设备名为 YYYKQ，说明本机在这次测试中保留了输入捕获能力。
- 如果不再出现按键事件，或 YYYKQ 连接断开，请记录日志。这可能是注册 HID Device 时系统 HID Host 服务被禁用造成的角色冲突。

### D. Windows 11 可作为备选主机

如果 iReader 没有连接成功，可以用 Windows 11 → 设置 → 蓝牙和设备 → 添加设备 → 蓝牙，搜索手机的系统蓝牙名称并配对。配对后保持 PageBridge 在前台；如仍未自动连接，先看日志中的已配对设备列表是否包含 iReader（Windows 测试时不使用“连接 iReader”按钮）。本版没有实现自动连接 Windows 的按钮。

## 请回传什么

复制并发送 APP 的全部诊断日志。最重要的是：

- `HID_DEVICE Profile Proxy 已连接` 是否出现。
- `registerApp()` 是否被系统接受。
- `onAppStatusChanged` 是否回调 `registered=true`。
- 本机蓝牙名称是什么。
- 是否出现 `HID 主机连接成功`，主机名称是什么。
- `发送 PageDown 按下报告` 是否为 true，之后是否实际翻页。
- 注册 HID 后，YYYKQ 是否仍然有 `KEY EVENT`。

## 技术边界

本项目的源码来自可访问的 PageBridge 0.3.5 工作区：保留了已测试成功的 `KeyCaptureService` / `LogStore`，重新编写经典 HID 输出端。当前工作区没有此前 0.1 原始源码，因此不能声称这是对 0.1 原文件的直接恢复。

当前环境未安装 Android SDK，未在这里完成真实 APK 编译或实机验证。请以 GitHub Actions 的构建结果和你的手机测试为准。
