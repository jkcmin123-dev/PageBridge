# PageBridge 0.3.5（Report-only 最小 HID 兼容性探针）

## 这版要回答的问题

0.3.4 的 Windows 日志显示：Windows 已经连接手机，并读取了 HID Report Map、Report Reference 和输入报告特征，但没有向输入报告的 CCCD 写入 `01 00`，因此没有真正订阅键盘报告。

0.3.5 不再同时暴露 Report Protocol、Boot Protocol、Protocol Mode、键盘 LED 输出报告等多种路径，而是缩减为一个最小 Report-Protocol 键盘：

- HID Service `1812`
- HID Information `2A4A`
- Report Map `2A4B`
- HID Control Point `2A4C`
- 唯一的 Report Input `2A4D`（READ + NOTIFY）
- CCCD `2902`
- Report Reference `2908 = 01 01`（Report ID 1 / Input）
- Device Information Service `180A`，含 PnP ID
- Battery Service `180F`，含 Battery Level

本版刻意不提供 Boot Keyboard Input/Output（`2A22`/`2A32`）、Protocol Mode（`2A4E`）和 LED Output Report。目的是减少主机选择协议路径时的歧义，并避免同一个 `2A4D` UUID 出现两个实例。

## 测试步骤

### 先用 Windows 11 做对照

1. 在 Windows「设置 → 蓝牙和设备」中删除以前配对的 PageBridge 0.3.x 设备，避免沿用旧的服务缓存。
2. 在手机 PageBridge 0.3.5 中启动 BLE HID 键盘。
3. 在 Windows 添加蓝牙设备，搜索并配对 `PageBridge 0.3.5`。
4. 配对完成后保持页面停留约 15 秒，再回到 PageBridge 点“发送测试键：PageDown”。
5. 复制完整日志。

### 再测 iReader

Windows 测完后，在 Windows 删除 PageBridge 配对。随后在 iReader 中删除旧的 PageBridge 配对记录，重新搜索并尝试连接 0.3.5。观察是否出现唯一 Report Input 的 CCCD 写入。

## 成功标准

必须出现类似日志：

```text
收到描述符写入请求：descriptor=2902，parent=2A4D，...，value=01 00
主机对唯一 Report Input(2A4D) 的通知订阅=开启
描述符写入响应 status=0
```

随后点击 PageDown，预期出现发送成功日志，Windows 文本窗口或 iReader 应执行翻页。

如果仍然没有 CCCD 写入，重点看：

- 是否有 `收到特征读取请求：2A4B`（Report Map）
- 是否有 `描述符读取响应：2908 ... value=01 01`（Report Reference）
- 是否有 `描述符读取响应：2902 ... value=00 00`（CCCD 初始值）
- Windows 是否保持连接，还是读完后立即断开

## 重要说明

- 0.3.5 不含按键转发或映射；只验证两端输入/输出接口。
- 本版以 Windows 11 对照测试为主，Windows 通过后再回到 iReader。
- Android `AdvertiseData.Builder` 的公开 API 不提供直接设置 Appearance AD 字段的方法；本版仍通过广播 HID Service UUID `1812` 和设备名称进行发现。HOGP 规范建议设备广播 Appearance，但它不是本次日志中 CCCD 未订阅的直接证据。
- PnP ID 中的 VID 仍是原型占位值，不能用于正式产品身份识别。
- 当前交付环境没有 Android SDK，未能在这里实际生成 APK。请通过 GitHub Actions 编译；若编译报错，请把完整报错贴回。
