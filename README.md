# DSH Ears（Android 系统音频听觉助手）

持续、静默、端侧优先的 Android 系统播放音频识别与上下文记忆应用，专为 Android 14–16（`arm64-v8a`，如 iQOO 15 / API 36）设计。

## 核心能力与架构

- **严格监听状态机**：`IDLE -> REQUESTING_CONSENT -> LISTENING ⇄ PAUSED -> STOPPING -> IDLE`（任意阶段异常进入 `ERROR` 并展示可读原因）。
- **Android 14–16 合规启动顺序**：
  1. 申请 `RECORD_AUDIO` 与 `POST_NOTIFICATIONS` 权限
  2. 发起 `MediaProjectionManager.createScreenCaptureIntent()`
  3. 授权回调中调用 `ContextCompat.startForegroundService()`
  4. `AudioCaptureService.onStartCommand()` **同步**调用 `ServiceCompat.startForeground(..., FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)` 后，再获取 `MediaProjection`
  5. 注册 `MediaProjection.Callback`，`onStop()` 立即释放 `AudioRecord`、识别引擎与前台服务
  6. **Pause / Resume**：暂停时保持 `MediaProjection` 会话存活，仅停止消费/丢弃音频帧并暂停 ASR 推理
- **模块 A（系统音频捕获）**：`AudioPlaybackCaptureConfiguration`（匹配 `USAGE_MEDIA`、`USAGE_GAME`、`USAGE_UNKNOWN`），PCM 16kHz / 16-bit / 单声道转归一化 `FloatArray`，有界环形缓冲 `PcmRingBuffer` 防 OOM，连续全零 > 5 秒触发温和提示（不报错崩溃）。
- **模块 B（端侧 VAD + 双模式 ASR）**：
  - 内置 `assets/silero_vad.onnx`（629 KB，SHA-256 已校验）
  - 统一 `AsrEngine` 接口：
    - `SherpaStreamingAsrEngine`（`OnlineRecognizer` Zipformer 流式，200ms 预滚缓冲防吞首字）
    - `SherpaOfflineSenseVoiceEngine`（`OfflineRecognizer` SenseVoice int8 + Silero VAD 分段 + 周期滑窗准流式预览）
  - `TextPostProcessor`：剥离 SenseVoice `<|...|>` 标签、提取语种、抑制音乐/重复/单字填充误识别、相邻去重、短句合并
  - `ModelManager`：仅在用户点击后下载官方模型并验证 SHA-256（Zip-Slip 安全 `tar.bz2` 解压），支持 SAF `OpenDocumentTree` 本地目录导入
- **模块 C（Context Store + 持久化）**：
  - 严格 `@Serializable` JSON Schema（`session_id`、`listening_status`、`language`、`latest_transcript`、`latest_timestamp`、`rolling_summary`、`notification_policy`、`conversation_context`）
  - Room 可选本地转写历史（仅文本，绝不保存原始音频）+ DataStore Preferences
- **Local Bridge（仅绑定 `127.0.0.1`）**：
  - 零依赖纯 Kotlin `ServerSocket` 内嵌 HTTP/1.1 + RFC 6455 WebSocket 服务（彻底移除 Ktor/HOCON/kotlin-reflect/SLF4J 依赖），CSPRNG Bearer Token 恒定时间校验
  - 内置本地 `CrashReporter`（仅落盘 `filesDir/last_crash.txt`，不上传；异常时弹窗支持复制堆栈）
  - `GET /health`（无敏感数据存活探测）
  - `GET /context`（鉴权，返回 Module C 完整 JSON）
  - `GET /transcripts?limit=50`（鉴权）
  - `POST /control/pause`、`POST /control/resume`、`POST /control/stop`（鉴权；不可在 `IDLE` 下静默启动）
  - `WS /ws`（鉴权，实时推送 `snapshot` / `partial` / `final` / `final_merged` / `state` 事件）

## 已核实的官方依赖与模型校验值

- **Native ASR AAR**：`sherpa-onnx-2.0.4.aar`（`arm64-v8a` 全部 `.so` 均已验证 `0x4000` 16KB 页对齐，放置于 `app/libs/`）
  - 下载源：`https://github.com/k2-fsa/sherpa-onnx/releases/download/v2.0.4/sherpa-onnx-2.0.4.aar`
- **内置 Silero VAD**：`app/src/main/assets/silero_vad.onnx`（643,854 bytes）
  - SHA-256：`9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6`
- **可选官方 ASR 模型**（来源 `k2-fsa/sherpa-onnx` `asr-models/checksum.txt`）：
  1. `sherpa-onnx-streaming-zipformer-small-bilingual-zh-en-2023-02-16-mobile.tar.bz2`（357.6 MB）
     - SHA-256：`fcb4d28973a13d8b32bb363df56e3b15b173c64c00837139b9ea3f212659d14c`
  2. `sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09.tar.bz2`（165.8 MB）
     - SHA-256：`7305f7905bfcf77fa0b39388a313f3da35c68d971661a65475b56fb2162c8e63`
  3. `sherpa-onnx-streaming-zipformer-bilingual-zh-en-2023-02-20-mobile.tar.bz2`（347.0 MB）
     - SHA-256：`45b8d04fe8faf5146397ff2e71d90ca8effdfcbe9adc30fdce769e92cabd6b03`

## 构建与测试

```bash
# 下载官方预编译 sherpa-onnx AAR 与 silero_vad.onnx（如已存在则跳过）
./scripts/fetch-deps.sh

# 运行单元测试
./gradlew testDebugUnitTest

# 构建 arm64-v8a Debug APK（可直接安装至真机）
./gradlew assembleDebug
```

输出路径：`app/build/outputs/apk/debug/app-debug.apk`

> 如所在网络对 `repo.maven.apache.org` 限流（HTTP 429），可附加可选镜像初始化脚本：
> `./gradlew -I scripts/mirror.init.gradle testDebugUnitTest assembleDebug`

## 隐私与系统限制

- 不保存任何原始音频文件；不将音频或转写文本上传至任何外部服务器。
- `android:allowBackup="false"`，并配置 `network_security_config.xml` 仅允许 `127.0.0.1` / `localhost` 使用明文回环连接。
- 严格遵循 Android 平台限制：无法捕获通话音频、DRM 受保护流或声明 `allowAudioPlaybackCapture="false"` 的应用。
