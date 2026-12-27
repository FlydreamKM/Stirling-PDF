# Stirling PDF Hybrid (Android)

独立 MIT 许可的混合模式 Android 客户端子工程，基于 **Capacitor 9.2.1 + React + TypeScript + Vite**、原生 **Kotlin + PdfBox-Android** 离线引擎与 **OkHttp** 流式远程 Stirling-PDF 客户端构建。

- **App ID**: `dev.flydreamkm.stirlingpdf`
- **应用名称**: `Stirling PDF Hybrid`
- **许可协议**: MIT（见 [LICENSE](./LICENSE)，`Copyright (c) 2026 FlydreamKM`）

## 已实现功能

### 离线本地能力（`PdfTools` 插件 + `PdfBoxEngine`）
- **零字节跨桥设计**：Web 与原生之间仅传递 Android `content://` URI、标量参数及应用缓存结果路径，**绝不经 JS Bridge 传递 PDF bytes 或 base64**。
- **文件队列管理**：通过系统 `ACTION_OPEN_DOCUMENT` 多选 PDF，支持队列重排、移除与清空。
- **离线合并 / 拆分 / 旋转**：通过 `ContentResolver` 流式读取源 PDF，在后台线程调用解耦的 `PdfBoxEngine`，结果写入 `cacheDir/pdf_outputs/`。
  - 页码严格 1-based 校验，旋转角度仅接受 `90 / 180 / 270`。
  - 无论是否配置远程服务器，`merge / split / rotate` 始终本地离线执行。

### 远程 Stirling-PDF 能力（`RemoteTools` 插件 + `RemoteApiClient`）
- **原生 OkHttp 流式 multipart 通道**：通过 `ContentResolver.openInputStream` 构造流式 `RequestBody` 直接上传，不将整份 PDF 读入内存，也不跨 JS Bridge。
- **已接入的上游接口契约**：
  - `GET /api/v1/info/status`：服务器连通性与版本探活（返回状态、版本与延迟）。
  - `POST /api/v1/misc/compress-pdf`：支持 `fileInput`、`optimizeLevel`（1–9）、`grayscale`、`linearize`。
  - `POST /api/v1/misc/ocr-pdf`：支持 `fileInput`、按上游 `objectToFormData` 与 Spring `@ModelAttribute` 契约重复编码的多值 `languages` 字段、`ocrType`（`skip-text` / `force-ocr` / `Normal`）、`ocrRenderType`（`hocr` / `sandwich`）、`sidecar` 以及可选预处理选项（`deskew` / `rotatePages` / `clean` / `cleanFinal` / `removeImagesAfter`）。
- **认证与安全存储**：
  - 支持可选 `X-API-KEY` 请求头以及**无鉴权服务器模式**。
  - 服务器 URL 与明文局域网开关保存在私有 `SharedPreferences`；`X-API-KEY` 必须经 **Android Keystore (AES-256-GCM)** 加密后存储，不落明文、不回传 WebView、不出现在日志或错误信息中；支持单独清除 API Key 或清除全部服务器配置。
- **URL 与 TLS 安全策略**：
  - 默认仅允许 HTTPS，严格使用系统受信任 CA 证书，**禁止** `acceptInvalidCerts` 或信任全部证书的 `TrustManager`。
  - 明文 HTTP 仅在用户明确勾选开启**且**目标主机为 `localhost`、`*.local` 或私有局域网 IP（`127.0.0.0/8`、`10.0.0.0/8`、`172.16.0.0/12`、`192.168.0.0/16`、`::1`、`fc00::/7`、`fe80::/10`）时放行；公网 HTTP 始终拒绝，且 OkHttp 拦截器同时阻断 HTTPS 降级与携带 `X-API-KEY` 的跨源重定向。
- **结构化中文错误**：对 `400 / 401 / 403 / 413 / 500 / 503`、连接/读取超时、TLS 证书错误与网络不可达返回结构化错误码和中文提示。

### 通用输出、保存与分享闭环（PDF / ZIP / TXT）
- 远程响应流直接写入 `cacheDir/pdf_outputs/<jobId>/` 下的临时文件并执行原子 rename；支持 `application/pdf`、`application/zip`（含服务端 `sidecar=true` 返回的 `application/octet-stream` ZIP）、`text/plain`，自动解析清理 `Content-Disposition` 文件名并按实际 MIME 兜底扩展名。
- `saveToDownloads`（Android 10+ `MediaStore.Downloads` `IS_PENDING` 原子提交）与 `shareResult`（限定在 `cacheDir/pdf_outputs/` 的 `FileProvider` `ACTION_SEND`）均已泛化支持 `.pdf`、`.zip`、`.txt` 对应 MIME 与文件名。

## 当前限制与尚未实现项

以下能力**本阶段尚未实现**，请勿视为已具备：
- **未实现 `ForegroundService`**：大文件远程压缩或长耗时 OCR 当前运行在进程内后台线程池中，若用户切换后台时间过长或系统回收进程，请求可能被中断且无前台通知栏进度条。
- **未实现自签名证书 TOFU（Trust-On-First-Use）或自定义 CA 导入**：HTTPS 仅信任 Android 系统 CA；局域网自签名 HTTPS 服务当前会触发 `TLS_ERROR` 拒绝连接。
- **未实现外部 `ACTION_SEND` / `ACTION_VIEW` Intent 接收**：暂不支持从其他 Android 应用通过系统“分享/打开方式”冷/热启动直接导入 PDF。
- **未实现服务端 OCR 语言列表自动拉取**：OCR 语言当前由用户从常用预设勾选或手动输入服务端已安装的 Tesseract 语言代码。
- **未实现异步任务轮询队列（`async=true`）与离线批处理队列持久化**。

## 目录结构

```text
mobile/
├── LICENSE                         # MIT License (Copyright 2026 FlydreamKM)
├── README.md
├── .gitignore                      # 保留 android/gradle/wrapper/*
├── package.json / package-lock.json
├── capacitor.config.ts
├── src/
│   ├── domain/                     # 混合路由、URL 安全策略、离线与远程参数校验及 Vitest 单测
│   ├── native/                     # Capacitor PdfTools / RemoteTools 插件桥接层
│   └── components/                 # 中文深色紧凑产品风 UI（文件队列、服务器设置、离线与远程表单、结果面板）
└── android/
    ├── app/build.gradle            # AGP 9 内置 Kotlin、PdfBox-Android、OkHttp、BouncyCastle 1.87 加固
    └── app/src/
        ├── main/
        │   ├── res/xml/            # file_paths.xml（限定 pdf_outputs）、network_security_config.xml
        │   └── java/dev/flydreamkm/stirlingpdf/
        │       ├── engine/         # 平台无关离线 PDF 引擎接口与 PdfBox 实现
        │       ├── adapter/        # ContentResolver / Cache / MediaStore / FileProvider（PDF/ZIP/TXT）
        │       ├── remote/         # UrlSecurityPolicy / AndroidKeyStoreCipher / ServerConfigStore / RemoteApiClient
        │       ├── plugin/         # Capacitor PdfToolsPlugin 与 RemoteToolsPlugin
        │       └── MainActivity.java
        └── test/java/dev/flydreamkm/stirlingpdf/
            ├── engine/PdfBoxEngineTest.kt
            ├── adapter/AndroidPdfAdapterTest.kt
            └── remote/
                ├── UrlSecurityPolicyTest.kt
                ├── ServerConfigStoreTest.kt
                └── RemoteApiClientTest.kt   # OkHttp MockWebServer + Robolectric 单测
```

## 依赖安全说明（PdfBox-Android / BouncyCastle）

`com.tom-roush:pdfbox-android:2.0.27.0` 的 Maven POM 声明了以下三个存在已知安全漏洞的旧版传递依赖：

- `org.bouncycastle:bcprov-jdk15to18:1.72`
- `org.bouncycastle:bcpkix-jdk15to18:1.72`
- `org.bouncycastle:bcutil-jdk15to18:1.72`

在 `mobile/android/app/build.gradle` 中，已显式 `exclude` 上述 1.72 传递依赖，并将这三个 `jdk15to18` 工件统一升级锁定至 **`1.87`**，同时在 `packaging.resources.excludes` 中排除多版本 JAR 冲突元数据（`META-INF/versions/9/OSGI-INF/MANIFEST.MF`、`META-INF/DEPENDENCIES`）。

## 构建与测试命令

### 环境要求
- **Android 10 / API 29 或更高版本**
- **Node.js >= 24.0.0**（`@capacitor/cli@9.2.1` 要求）
- **JDK 21**（Capacitor 9 / AGP 9.4.1 / Gradle 9.8.2）
- **Android SDK**（运行 Android Gradle 构建与 Robolectric / MockWebServer 单测需要配置 `ANDROID_HOME`）

### Web 前端开发、测试与同步
```bash
cd mobile
npm install
npm test              # 运行 Vitest 路由、URL 安全策略与参数校验单测
npm run typecheck     # TypeScript 类型检查
npm run build         # 构建 Web 产物至 mobile/dist
npx cap sync android  # 同步 Web 产物与原生配置到 mobile/android
```

### Android 原生单元测试与构建（需本机 Android SDK）
```bash
cd mobile/android
./gradlew :app:testDebugUnitTest   # 运行 JUnit + Robolectric + OkHttp MockWebServer 单测
./gradlew :app:assembleDebug       # 构建 Debug APK
```

## 许可隔离与上游零修改说明

`mobile/` 目录作为独立的 MIT 许可子工程维护：
- 所有前端源码、原生 Kotlin 插件、离线引擎、远程客户端及测试用例均为独立编写。
- **未复制或引用**上游 `frontend/src/editor/desktop`、`proprietary` 或其他非 MIT 受限目录的代码。
- **零修改任何上游仓库既有文件**（所有变更严格限定在 `mobile/**` 内）。
