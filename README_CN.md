# PageBridge 0.3.4（BLE HOGP 兼容性修正版）

## 本版改动

0.3.4 保留 0.3.x 的两项独立验证路线：

- 输入端：Android 无障碍服务捕获系统收到的 YYYKQ 键盘 KeyEvent。
- 输出端：手机作为 BLE GATT Server，提供 HID over GATT（HOGP）键盘服务。

本版针对 0.3.3 的实机日志做了几项协议修正：

- Protocol Mode（0x2A4E）只声明 READ 和 WRITE WITHOUT RESPONSE，去掉了规范未要求的普通 WRITE。
- 移除了可选的 Scan Parameters Service，避免之前把 Scan Interval Window（0x2A4F）错误声明为可读特征；此前 Windows 确实读取了这个被错误声明为可读的特征。
- Report Map 增加常见键盘 LED 输出位图，并增加第二个 Report（0x2A4D）实例，以 Report Reference（01 02）标识为 Output；原有 Input Report 仍为 Report Reference（01 01），保留 CCCD 通知。
- 保留 Boot Keyboard Input/Output（0x2A22/0x2A32）配套特征。
- 增加 Report Map 实际响应内容和描述符所属特征实例的诊断日志。

这些修正提升了规范一致性，但尚不能保证 Windows 或 iReader 一定会接受服务；必须以本次实测结果为准。

## A. 输入端

你此前的日志已经证明魅族 21 能通过无障碍服务捕获 YYYKQ 的 DPAD、PAGE_UP、PAGE_DOWN 和 VOLUME_UP 按键。0.3.4 不改变这一机制。

## B. 输出端：先做 Windows 11 对照测试

Windows 11 内置支持 HOGP 1.0，可用作对照 BLE HID Host。若你手边有带蓝牙 LE 的 Windows 11 电脑，可按以下方式测试：

1. 暂时在 iReader 中删除/断开旧的 PageBridge 配对项，避免它抢先连接手机的 BLE 服务。
2. 在手机上打开 PageBridge 0.3.4，启动 BLE HID 键盘。
3. 在 Windows 11 打开“设置 → 蓝牙和设备 → 添加设备 → 蓝牙”，选择 `PageBridge 0.3.4` 并完成配对。
4. 在 Windows 上打开一个有多行内容的文本编辑器或较长网页，回到手机 PageBridge，点击“发送测试键：PageDown”。
5. 查看手机日志：
   - 若出现 `收到特征读取请求：2A4B` 或 `2A50`，说明 Windows 已开始读取 HID Report Map / PnP ID。
   - 若出现 `收到描述符写入请求`，并显示 `parent=2A4D` 或 `parent=2A22`、`value=01 00`，说明 Windows 已订阅键盘输入报告。
   - 若订阅成功且 Windows 页面滚动，手机 BLE HID 输出端基本打通。

若 Windows 测试成功、iReader 仍然配对但不读取 HID 特征/不订阅，问题就更可能在 iReader 的 BLE HOGP 主机支持或兼容性，而不是手机服务端最基本的报告通知流程。

若 Windows 也只配对、不读取 HID 特征，则仍需继续修正 Android GATT Server 或 HID 服务定义。

若没有可用的 Windows 11 蓝牙设备，可以暂时跳过本节，先把 0.3.4 在 iReader 上的完整日志发回。

## C. iReader 测试

1. 在 iReader 蓝牙列表中删除旧的 PageBridge 记录。
2. 启动手机 PageBridge 0.3.4 的 BLE HID 服务。
3. 在 iReader 中搜索并尝试连接 `PageBridge 0.3.4`。
4. 若手机日志出现 HID 特征读取、CCCD 通知订阅，再点击 PageDown 测试。
5. 如果仍然只有配对、没有 HID 读取或订阅，复制全部诊断日志。

## 重要区分

- `BOND_BONDED`：已完成配对/保存绑定关系；不等同于 HID 键盘已初始化。
- `onConnectionStateChange status=0`：Android GATT Server 收到成功的 LE 连接回调；不等同于 HID 服务已经被主机识别。
- `2A4B` / `2A50` 读取、`2A4D` / `2A22` CCCD 写入：这是主机开始使用 HID 服务的关键证据。

HOGP 主机应执行 HID 服务发现及所需的特征/描述符发现和配置。只有看到对应请求与输入报告通知订阅，才能说 HID 输出链路真正建立。

## 构建

将此文件夹内全部内容上传到 GitHub 仓库根目录，运行 Actions 中的 `Build PageBridge 0.3 APK`。下载 Artifacts：`PageBridge-0.3.4-debug`，解压后安装 `app-debug.apk`。

如果网页上传遗漏 `.github` 隐藏目录，请依照 `GITHUB_ACTIONS_WORKFLOW.txt` 创建工作流。

当前交付为源码包；本环境未运行 Android SDK 完成 APK 编译。APK 以 GitHub Actions 实际构建结果为准。


## 0.3.4 本次协议修正

- Protocol Mode (0x2A4E) 属性修正为 READ + WRITE WITHOUT RESPONSE。
- 移除非必需的 Scan Parameters Service，避免 0x2A4F 被错误声明为可读特征。
- 在 Report Map 中加入标准键盘 LED Output 报告，并增加相应的 Report (0x2A4D) 输出实例及 Report Reference (01 02)。
- 保留 Input Report (Report Reference 01 01) 的 CCCD 通知订阅诊断。
- 新日志会打印 Report Map 实际响应字节，以及读取描述符所属特征和实例号。

重点观察 Windows / iReader 是否开始对 Input Report 的 CCCD 写入 `01 00`。若仍没有该写入，完整日志应包含 Report Map 响应内容，便于继续定位主机未进入订阅阶段的原因。

注意：本版本仍只验证输入/输出端，不包含按键转发或映射；源码尚需通过 GitHub Actions 的实际 Android 编译和设备测试确认。
