# 豆角远程协助 · Android 控制端

在手机上查看并操作一台运行豆角远程协助插件的 Windows 电脑。手机只做控制端，每次连接都由电脑使用者确认并选择共享屏幕。

**第四阶段 · 模拟器回归版 0.5.0**。电脑批准后显示实际授权、直连或中继状态，并在统计可用时显示往返延迟与帧率。仅查看时单指平移、双指缩放，点击「复位」恢复全屏适配。点击「断开」或系统返回结束协助。

控制模式下用触控板移动光标，或切换「点按」直接选择位置。轻点左击，长按松开右击，双击后第二次按住拖动。双指同向滑动滚动，捏合缩放。「平移」仅移动手机本地画面。键盘支持单次发送最多 32 个美式键盘字符，快捷键行可横向滚动。修饰键仅作用于下一次点选的键位。未启用剪贴板、文件或整段中文传输。

[功能清单与操作设计](docs/features.md) · [开发计划与验收标准](docs/superpowers/plans/2026-12-04-android-controller.md) · [模拟器回归记录及未测范围](docs/acceptance.md)

## 连接步骤

1. 在 Windows 打开豆角「远程协助」，复制已配置的信令服务地址，例如 `wss://example.org/v1/signal`。
2. 在手机输入同一地址，点击「连接信令服务」。首次注册生成手机设备身份，使用 Android Keystore 保护。成功后仅保存不含查询参数的地址。
3. 输入电脑的 9 位设备码，可选填电脑显示的 6 位一次性配对码。选择模式并请求协助，等待电脑使用者确认。
4. 电脑可以降级授权或拒绝。45 秒未批准会结束请求。手机切到后台时会关闭连接，再次使用需重新请求。

## 本地运行

用 Android Studio 打开当前目录，使用本机 Android SDK 36、JDK 17 或 21 和随项目提供的 Gradle Wrapper。在 `local.properties` 中设置本机的 `sdk.dir`，也可配置 `ANDROID_HOME`。原型最低支持 Android 8.0（API 26），正式兼容范围需完成解码和密钥存储测试后确认。

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

本地调试包位于 `app/build/outputs/apk/debug/app-debug.apk`。使用 `./scripts/package-stage.ps1 -Stage 4` 验证当前阶段并将包和校验值保存在 `delivery/`。交付包仅供测试，升级时使用相同的本地调试签名。

在已启动的 Android 模拟器上运行 `./scripts/test-emulator.ps1 -Serial emulator-5554`，将示例序列号换成实际模拟器编号。脚本安装调试包和 Android 测试包，使用本地接收器验证手势，不连接真实电脑。仅联调中继时可用 `-PrelayTest=true` 构建强制中继的测试包。正常构建默认允许直连和 TURN。

原生视频组件采用 [webrtc-sdk/android](https://github.com/webrtc-sdk/android) 的 144.7559.15 版，Maven 构件 SHA-256 为 `fc7c8d027eb33860ccbb7847988f7f942d44a92d1f575348bba6c0250cde4071`。包中保留 ARM64、ARMv7 和 x86_64。仅接收视频，不请求摄像头或麦克风权限。

## 联调基线

以同级豆角仓库 `doujiao` 的提交 `d857815` 为基准。Android 工程可独立构建，不依赖桌面端源码。联调使用已获授权的测试电脑和同一套 WSS 信令服务，服务地址由使用者填写。仓库不保存生产地址、访问令牌、长期 TURN 密钥或签名文件。
