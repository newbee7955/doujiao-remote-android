# 豆角远程协助 Android 控制端 Implementation Plan

> 2026-12-04 的交付范围已调整为先完成模拟器回归。四阶段的版本和实测数据见 [回归记录](../../acceptance.md)。涉及 Android 真机、实际 Windows 输入、物理显示器或公网的原计划条目保留未勾选，便于后续补测。

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** 手机向一台 Windows 电脑请求协助，经电脑使用者同意后观看其选定的屏幕，并在取得控制权限后操作键鼠。

**Architecture:** 独立的单应用工程，Compose 界面只观察会话状态。信令层处理身份、配对与授权，WebRTC 层接收视频并管理数据通道，输入层把触摸转换成桌面协议事件。先让手机看见真实画面，再开放输入。

**Tech Stack:** 原型使用 Kotlin、Jetpack Compose、Material 3、JUnit 4。联网阶段拟使用 OkHttp WebSocket、Kotlin 协程和原生 WebRTC。接入前验证依赖来源、许可证、ABI、体积、硬件解码及 Android 版本覆盖。

## Global Constraints

- 范围为 Android 控制端 → 豆角 Windows 被控端。沿用同级仓库提交 `d857815`，首版按桌面端和服务端不改协议估算。
- 仅允许显式发起、逐次确认的前台会话。不得把历史设备、配对码或重连视为控制授权。手机默认请求仅查看，电脑可降级。任何不明权限均不允许发输入。
- 手机只用有效证书的 WSS。通过注册响应和刷新消息取得短期 TURN 配置。禁止把服务端长期密钥放入应用。日志与崩溃报告不记录配对码、令牌、密钥、SDP、输入内容或画面。
- 原型使用 API 26 起步、编译与目标 API 36。真机覆盖和依赖体积在第一阶段复核。不得以模拟器调试成功代替 Windows 端到端验收。
- 以下以单人开发、现有测试信令与 TURN 可用、有 Windows 测试机和 Android 真机为前提。工作日为估算，不含上架、证书申请、服务改造或等待设备的时间。

---

## 里程碑和交付

| 阶段 | 工作量 | 可直接验收的交付 |
| --- | --- | --- |
| 0 · 离线原型 | 当前工程 | 输入格式、模式选择和调试 APK，无网络权限 |
| 1 · 发起协助 | 2–3 天 | 手机注册，电脑收到请求，双方正确处理批准、降级、拒绝、取消与超时 |
| 2 · 远程看屏 | 3–5 天 | 同一 Wi-Fi 和蜂窝网络两种场景能看到真实画面，可缩放、旋转、断开 |
| 3 · 触控和键盘 | 4–6 天 | 手机上操作 Windows 文件夹、记事本和浏览器，实现完整协助 |
| 4 · 真机回归 | 2–3 天 | 验证弱网、长连接、切后台及多屏缩放，提供测试包和兼容性报告 |

首个能看屏的版本约需 5–8 个工作日，完整 P0 约 11–17 个工作日。若原生库需要自行编译或存在桌面兼容缺口，阶段 1 结束时根据验证结果重估。P1、P2 见[功能清单](../../features.md)，不计入首版。

## 桌面端对照表

路径相对于同级仓库 `../doujiao/`。先阅读这些文件，Android 工程不跨仓库引用源码。

| 所属文件 | 对照内容 |
| --- | --- |
| `services/remote-assist-signal/src/identity.ts`、`services/remote-assist-signal/src/wire-auth.ts` | 设备码派生、注册挑战、对端信令原文和校验规则。信封版本为 1，签名标签为 v2 |
| `apps/host/src/main/services/remote-assist/signaling-client.ts` | 注册、心跳、身份核对、TURN 配置与更新 |
| `apps/host/src/main/services/remote-assist/remote-assist-service.ts` | 配对证明、会话请求、批准、超时与结束 |
| `apps/host/src/renderer/remote-assist/session.js` | 控制端创建 offer、接收视频、屏幕编号、数据通道和输入释放 |
| `apps/host/src/main/services/remote-assist/remote-assist-contract.ts` | 权限、输入类型、坐标范围和负载限制 |
| `apps/host/src/main/container/remote-assist-session-window.ts` | 窗口绑定会话标识，区分通道消息与宿主最终校验对象 |

## 工程分工和验证方法

下文 Kotlin 文件相对于 `app/src/main/java/com/doujiao/remote/`，同名测试放在 `app/src/test/java/com/doujiao/remote/`，测试资源放在 `app/src/test/resources/`。每一项先运行指定的失败测试，完成最小实现后重复测试，再做跨端验收。每个阶段可独立创建本地提交，调试包不入库。

### 阶段 1 · 身份与协助请求

**1A · 兼容性验证**

- [ ] 在 `app/build.gradle.kts` 的试验构建中验证 ARM64 真机及 x86_64 模拟器能加载原生库、创建接收视频的连接并释放，记录 APK 增量和解码器列表。参考上游 [PeerConnection](https://webrtc.googlesource.com/src/+/refs/heads/main/sdk/android/api/org/webrtc/PeerConnection.java) 和 [DataChannel](https://webrtc.googlesource.com/src/+/refs/heads/main/sdk/android/api/org/webrtc/DataChannel.java)。
- [x] 用桌面端函数和专用测试身份生成 `wire/registration.json`、`wire/peer.json`，覆盖分组设备码、中文名称、空字段和包含换行的 SDP。保留公开验证数据，测试私钥只在测试进程中生成。
- [x] 在 `wire/WireCodecTest.kt` 中逐字节对照桌面端输出。先跑 `.\gradlew.bat :app:testDebugUnitTest --tests '*WireCodecTest'`，未实现时应失败。测试的输入与预期均来自桌面样本，避免两边共用同一套序列化错误。

```kotlin
// 测试方法体，固定挑战只用于本地序列化测试
val challenge = "a".repeat(64)
val expected = """["doujiao-register-v2","123 456 789",1700000000000,"$challenge"]"""
assertEquals(expected, WireCodec.registrationMessage("123 456 789", 1700000000000L, challenge))
```

- [x] 在 `wire/WireCodec.kt` 实现 `registrationMessage(code: String, timestamp: Long, challenge: String): String` 及对端消息编码，使用无额外空白的 JSON 数组，保留字段顺序、类型和转义。加入 `identity/DeviceIdentity.kt` 管理 Ed25519 身份。先验证目标机型的密钥支持，必要时用 [Android Keystore](https://developer.android.com/privacy-and-security/keystore) 中的密钥保护本地身份材料。重启后设备码一致，清除数据后生成新身份。
- [x] 重跑上述测试，再用双方测试身份交叉验签。任何被改动的签名内容都必须被拒绝。能交叉验证后再接屏幕会话。

**1B · 信令和授权**

- [x] 新增 `session/SessionPolicyTest.kt`，测试以下权限交集。执行 `.\gradlew.bat :app:testDebugUnitTest --tests '*SessionPolicyTest'`，确认策略缺失时失败。

```kotlin
assertFalse(canControl(requested = "view", granted = "control"))
assertFalse(canControl(requested = "control", granted = "view"))
assertFalse(canControl(requested = "control", granted = null))
assertTrue(canControl(requested = "control", granted = "control"))
```

- [x] 在 `session/SessionPolicy.kt` 实现 `fun canControl(requested: String, granted: String?) = requested == "control" && granted == "control"`。这只负责权限交集。还需在发送前检查当前会话、屏幕、前台状态与通道。
- [x] 在 `app/src/main/AndroidManifest.xml` 增加网络权限。在 `signal/SignalClient.kt` 完成用户配置 WSS、挑战注册、心跳和短期中继配置更新。在 `session/SessionCoordinator.kt` 串行处理请求、取消与结果。拒绝连接自身，拒绝身份或会话不匹配的应答，超时 45 秒后丢弃迟到批准。
- [x] 将 `MainActivity.kt` 中的离线检查入口改为「请求协助」，展示注册状态、等待确认和取消入口。沿用 `ConnectionForm.kt`，配对码仅在内存中参与校验，电脑端确认成功后失效。决定结束时清空本次状态。
- [ ] 重跑测试。用专用测试电脑逐项验证无配对码、正确码、错误码、拒绝、降级、取消和超时。此阶段未接入媒体时明确提示测试结束并断开，不能显示已看屏。建议提交 `feat: request attended desktop sessions`。

### 阶段 2 · 先交付仅查看

- [x] 在 `media/ViewportTest.kt` 覆盖黑边、中心点和旋转后重算，运行 `.\gradlew.bat :app:testDebugUnitTest --tests '*ViewportTest'`，先确认缺少映射时失败。

```kotlin
val viewport = Viewport.fit(1080, 2400, 1920, 1080)
assertNull(viewport.toRemote(540f, 100f))
assertEquals(0.5f to 0.5f, viewport.toRemote(540f, 1200f))
```

- [x] 在 `media/Viewport.kt` 实现 `fit(width: Int, height: Int, videoWidth: Int, videoHeight: Int): Viewport` 和 `toRemote(x: Float, y: Float): Pair<Float, Float>?`。等比适配取两轴缩放比的较小值，先逆变换本地缩放和平移，再减去黑边偏移，除以实际视频宽高。矩形外或尺寸未知时返回 null。
- [x] 在 `media/RemotePeer.kt` 接入仅接收视频的 transceiver，手机创建 offer，电脑返回 answer。远端描述设置完成前缓存本次会话的 ICE 候选。仅使用通过对端身份验证的消息。建立有序的 `doujiao-input` 控制通道，获取共享屏幕编号。首个看屏版本只请求 view。
- [x] 在 `ui/ViewerScreen.kt` 显示首帧等待、真实视频、权限标记、缩放复位和固定断开入口。渲染器随界面重建，连接由会话持有，旋转不能重复请求。视频首帧到达才显示画面已就绪。
- [ ] 重跑测试。用同一 Wi-Fi 和蜂窝网络各连一次，再用测试配置仅选中继，按选中的 ICE 候选对核对路径。两端分别断开，验证相机和麦克风无权限请求、仅查看时没有键鼠输入。建议提交 `feat: view an approved Windows display`。

### 阶段 3 · 开放获准的键鼠控制

- [x] 在 `input/InputGateTest.kt` 加入下列测试。执行 `.\gradlew.bat :app:testDebugUnitTest --tests '*InputGateTest'`，先确认没有发送门槛时不能通过。

```kotlin
assertFalse(inputEnabled(false, true, true, true, true))
assertFalse(inputEnabled(true, false, true, true, true))
assertFalse(inputEnabled(true, true, false, true, true))
assertFalse(inputEnabled(true, true, true, false, true))
assertFalse(inputEnabled(true, true, true, true, false))
assertTrue(inputEnabled(true, true, true, true, true))
```

- [x] 在 `input/InputGate.kt` 中实现 `fun inputEnabled(control: Boolean, currentSession: Boolean, foreground: Boolean, displayReady: Boolean, channelOpen: Boolean) = control && currentSession && foreground && displayReady && channelOpen`。打开请求控制的入口。没有首帧或有效屏幕编号时屏幕未就绪。
- [x] 实现 `input/GestureRouter.kt`、`input/KeyMapper.kt` 和 `ui/ControlBar.kt`，按[手势表](../../features.md)分离轻点、长按、拖动、滚动与本地缩放。快捷键逐个发送按下，逆序释放。无法映射的文本明确提示，不自动操作剪贴板。
- [x] 在 `input/InputSender.kt` 按当前会话递增 seq，附加已批准的 displayId。移动使用无序、零次重传的 `doujiao-pointer`，积压时只保留最近位置。按钮、滚轮、按键和 `release-input` 使用有序的 `doujiao-input`。手势取消或失焦时先停止新输入，在当前通道仍可用时释放已按下的键鼠，再清除队列，断线后绝不重放。
- [ ] 重跑测试。用 Windows 记事本验证英文、退格、Ctrl+A 和方向键，用文件夹验证拖动、右击和滚动。测试 100%、150%、200% 缩放及副屏四角。降级到仅查看后重新操作，电脑不得产生任何输入。建议提交 `feat: control approved sessions with touch and keyboard`。

### 阶段 4 · 验收与发布候选包

- [x] 在 `session/SessionCoordinatorTest.kt` 使用模拟时钟和假传输记录事件。先重现按键未松开时切后台、取消后迟到批准、结束后旧回调三种情况。断言发送计数在结束后保持不变。
- [x] 在 `session/SessionCoordinator.kt` 统一关闭路径。后台与锁屏结束会话，网络断开后回到可重新请求状态，正常旋转只重建画面。停止定时器、移除视频接收器、关闭通道并释放原生对象。
- [x] 运行 `.\gradlew.bat :app:testDebugUnitTest :app:lintDebug :app:assembleDebug`。确认全部测试通过，无阻断性 lint 报错。记录调试包大小和 SHA-256。
- [ ] 把测试结果写入 `docs/acceptance.md`。至少一台 ARM64 真机、一台 Windows 电脑，覆盖局域网直连、真实中继、Wi-Fi 转蜂窝、锁屏和拒绝请求。每条网络路径至少 5 次，记录批准到首帧耗时、失败原因、帧率和往返延迟。连续使用 30 分钟，再重复连接断开 10 次。
- [ ] 交付条件为授权前及仅查看时零键鼠事件、无粘键、无黑边误击、结束后不再传画面、无崩溃。未测机型和失败路径单列。建议提交 `test: verify Android remote assistance on Windows`。签名发布和外部分发另行安排。
