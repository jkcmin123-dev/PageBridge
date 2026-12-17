# PageBridge 0.3.2（BLE 配对诊断版）

本版是在 0.3.1 基础上的诊断更新，仍然是两项独立技术验证，不包含完整按键转发或映射。

## 这版重点改了什么

0.3.1 的日志显示：iReader 与手机的 GATT 连接成功，HID 服务也注册成功，但没有任何 HID 特征读取或 CCCD 订阅回调。0.3.1 为 HID 特征和 CCCD 设置了加密访问权限，却没有主动请求蓝牙绑定，也没有记录绑定状态。

HOGP 要求 HID 设备处于可绑定状态，HID 特征使用加密链路，HID Host 执行绑定流程。因此，0.3.2 在 iReader 连接后会：

- 记录 iReader 当前 `BOND_NONE / BOND_BONDING / BOND_BONDED` 状态。
- 若当前未绑定，调用 Android `BluetoothDevice.createBond()` 请求启动系统配对流程。
- 监听并记录配对状态变化。
- 更详细记录 GATT 特征读取、特征写入、描述符读取和 CCCD 写入请求。

这不是已经确认的根因，而是针对现有日志最值得先验证的环节。若 iReader 不接受配对、配对未完成，或配对后仍完全不发起 GATT 读取/订阅，就要继续检查 iReader 的 BLE HID Host 兼容性和服务发现行为。

## 测试 A：YYYKQ 输入捕获

1. 在手机系统蓝牙设置中连接 YYYKQ。
2. 在 PageBridge 中开启无障碍按键捕获服务。
3. 按 YYYKQ 实体按键。
4. 查看是否出现 `KEY EVENT`，并确认 `device=YYYKQ Keyboard`。

你此前提供的 0.3.0 日志已经证明这一项成功。0.3.2 不改变输入捕获机制。

## 测试 B：BLE HID 键盘输出

1. 启动 PageBridge BLE HID 键盘服务。
2. 在 iReader 蓝牙设备列表中删除之前保存的 `PageBridge 0.3` 设备记录（若有），然后重新搜索并连接 `PageBridge 0.3.2`。这样可减少旧配对状态或旧 GATT 缓存的干扰。
3. 注意手机或 iReader 是否出现配对/绑定确认提示；出现时选择允许/配对。
4. 返回 PageBridge，等待日志。重点查看：
   - `当前绑定状态=BOND_NONE` 或 `BOND_BONDED`
   - `createBond() 请求结果=true/false`
   - `配对状态变化... -> BOND_BONDED(已绑定)`
   - `收到特征读取请求：2A4B`（Report Map）
   - `收到描述符写入请求... parent=2A4D`（Report）或 `parent=2A22`（Boot Keyboard Input）
   - `主机对 Report(2A4D) 的通知订阅=开启` 或 `主机对 Boot Keyboard Input(2A22) 的通知订阅=开启`
5. 若已绑定但没有特征读取或 CCCD 写入，先在 iReader 中断开设备，再重新连接一次。
6. 当日志明确显示报告订阅已开启后，点击“发送测试键：PageDown”，观察 iReader 是否翻页。

注意：只显示“连接成功”不等于 HOGP 已经可用。必须进一步完成安全绑定/加密、HID 特征发现和输入报告通知订阅。

## 如何编译

项目使用 Java 17、Gradle 8.11.1、Android Gradle Plugin 8.9.2、Android SDK Platform 35。

1. 解压本 ZIP。
2. 将 `PageBridge-0.3.2` 文件夹内全部内容上传到 GitHub 仓库根目录，覆盖旧版本。
3. 保留 `.github/workflows/build-apk.yml`。网页上传若漏掉隐藏目录 `.github`，按 `GITHUB_ACTIONS_WORKFLOW.txt` 重新创建工作流文件。
4. 在 GitHub Actions 中运行 `Build PageBridge 0.3 APK`。
5. 下载 Artifacts：`PageBridge-0.3.2-debug`，解压后安装 `app-debug.apk`。如果 Android 提示签名不一致，先卸载旧 PageBridge 再安装新 APK（卸载会清除 APP 内旧日志，但不会删除手机系统中的 YYYKQ 蓝牙配对）。

## 反馈请提供

请在 APP 中点击“复制全部诊断日志”，完整粘贴回来。特别是从 `BLE HID 主机已连接` 开始到断开/停止之间的全部内容。不要只截取错误提示。

如果 0.3.2 仍然无法订阅，日志将帮助区分：

- 配对没有启动或没有完成；
- 配对已完成，但 iReader 没有读取 HID 服务/特征；
- iReader 已读取 HID 特征，但没有写入 Report/Boot Input 的 CCCD；
- 已订阅，但报告发送或键值解释存在问题。

## 版本记录

- 0.3.0：分开验证系统按键捕获与 BLE HOGP GATT Server 输出。
- 0.3.1：修正 Java 外层类方法引用的编译错误。
- 0.3.2：增加主动绑定请求、配对状态监听及更细的 GATT 读写/描述符日志；未改变两条测试链路的整体架构。
