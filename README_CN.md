# PageBridge 0.3.1（技术验证版修正版）

这版不是完整转发器，而是把新路线拆成两个独立实验，避免把输入和输出问题混在一起。

## 两项要验证的能力

### A. 输入端：Android 系统连接 YYYKQ，PageBridge 通过无障碍服务观察 KeyEvent

- APP 不再直接连接 YYYKQ 的 HID GATT 特征，也不再尝试写它的 CCCD。
- YYYKQ 应由 Android/Flyme 系统蓝牙栈作为 HID 键盘连接。
- PageBridge 的 `KeyCaptureService` 声明 `canRequestFilterKeyEvents`，并申请 `FLAG_REQUEST_FILTER_KEY_EVENTS`。
- 每个收到的按键事件会记下 DOWN/UP、KeyCode、设备名、DeviceId、RepeatCount 和 Source。
- 事件返回 `false`，即只观察、不拦截，原按键仍交给系统。

### B. 输出端：PageBridge 创建 BLE HOGP Keyboard GATT Server

- 手机作为 BLE Peripheral + GATT Server 广播 HID Service（UUID 0x1812）并在扫描响应中带设备名。Android 公开的 `AdvertiseData.Builder` 没有提供设置 Appearance AD 字段的方法，因此本测试版不发送 Keyboard Appearance；HID Service UUID 仍会广播。
- 实现 HID Information、Report Map、Protocol Mode、Report、Boot Keyboard Input Report，并附带 HID Report Reference 和 CCCD。
- 同时提供 Device Information（PnP ID）、Battery Service 和 Scan Parameters Service。
- HID 特征和 CCCD 使用加密权限；这是 HOGP 的安全要求，是否能由 iReader 顺利配对仍需实机确认。
- iReader 成功连接并订阅键盘报告后，APP 可以发送一次 PageDown（按下后自动释放）。

## 重要限制

1. 本版**没有**把 YYYKQ 的输入按键自动转发给 iReader，也没有映射表。它只验证两条链路是否分别可行。
2. Android 设备必须支持 BLE 外设广播和本地 GATT Server。`BluetoothLeAdvertiser` 不可用或启动失败，就说明这台手机/系统的 BLE 外设能力可能受限。
3. Android 的按键过滤权同一时间可能被另一个无障碍服务占用；Flyme 也可能限制部分系统按键。测试日志中的 device 名称应能帮助判断事件来自哪里。
4. BLE 键盘服务由 MainActivity 持有。测试时不要从最近任务中划掉 PageBridge；启动广播后切换到 iReader 配对，完成测试后再回到 PageBridge。系统若回收进程，广播也会停止。
5. 为避免误改手机蓝牙名称，APP 启动广播时会暂时将蓝牙名称改为 `PageBridge 0.3`，停止服务或正常退出 APP 时尝试恢复原名称；若系统强行回收进程，名称可能暂时保留，重新打开 APP 并点“停止”通常可恢复。

## 编译 APK（沿用 GitHub Actions）

项目需要 Java 17、Gradle 8.11.1、Android Gradle Plugin 8.9.2、Android SDK Platform 35。

1. 将本项目全部文件上传到 GitHub 仓库根目录。
2. 项目已包含 `.github/workflows/build-apk.yml`。如果网页上传方式漏掉隐藏目录 `.github`，按 `GITHUB_ACTIONS_WORKFLOW.txt` 的说明，在 GitHub 中手动创建该文件。
3. 打开仓库 Actions，运行 `Build PageBridge 0.3 APK`。工作流会安装 Android SDK Platform 35 和 Build Tools 35.0.0。
4. 成功后下载 Artifacts 中的 `PageBridge-0.3.1-debug`，解压得到 `app-debug.apk`，安装到魅族 21。

## 实机测试顺序

### 测试 A：按键捕获

1. 在手机系统蓝牙设置中，确认 YYYKQ 已连接；必要时先断开再重新连接。
2. 打开 PageBridge 0.3，点击“打开无障碍设置并启用 PageBridge 按键捕获”。
3. 在系统无障碍列表中找到“PageBridge 按键捕获”并开启。系统会显示无障碍服务权限提示，这是 Android 正常的授权流程。
4. 返回 PageBridge，按 YYYKQ 的实体按键。
5. 查看“最近按键”和日志。重点看 `KEY EVENT` 行中的 `device=` 是否为 `YYYKQ`，以及 keyCode 是否随按键变化。
6. 如果完全没有 KEY EVENT，也请复制日志发回；若只有部分键有事件，也请说明具体哪些键。

### 测试 B：BLE 键盘输出

1. 保持无障碍服务开启与否都可以；点击“启动 BLE HID 键盘”。
2. 若系统询问“附近设备/蓝牙”权限，请授予。
3. 日志出现“BLE HID 广播已启动”后，切换到 iReader 的蓝牙键盘/蓝牙设备配对界面，搜索并连接 `PageBridge 0.3`。
4. 等待 PageBridge 日志出现“BLE HID 主机已连接”。随后应看到主机读取 HID 特征、开启 `Report(2A4D)` 或 `Boot Keyboard Input(2A22)` 通知订阅。
5. 回到 PageBridge，点击“发送测试键：PageDown”。如果电纸书翻到下一页，输出链路通过。
6. 如果 iReader 找不到设备、配对失败、连接后不订阅报告、或订阅成功但不翻页，请分别记下表现。

## 反馈时请提供

- 测试 A：有没有 `KEY EVENT`？`device=` 显示什么？哪些按键有/没有捕获？
- 测试 B：iReader 能否搜索到 `PageBridge 0.3`？能否连接？日志是否显示报告订阅开启？点击 PageDown 后是否翻页？
- 最后在 APP 内点击“复制全部诊断日志”，把日志粘贴回来。

如果 GitHub 构建失败，请先把 Actions 中最早出现的红色错误行以及前后约 20 行贴回来，不需要自行修改代码。


## 0.3.1 修正记录

修复 BLE GATT Server 客户端断开后的延迟重启广播回调：在匿名 `BluetoothGattServerCallback` 内，明确使用 `BleHidServer.this::startAdvertising` 引用外层 `BleHidServer` 实例的方法，避免误将方法引用解析到回调对象本身。除此之外，本修正版不改变 0.3.0 的两项测试路线。
