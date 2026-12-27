# Stirling PDF Hybrid (Android · Phase 1)

独立 MIT 许可的混合模式 Android 子工程，基于 **Capacitor 9.2.1 + React + TypeScript + Vite** 与原生 **Kotlin + PdfBox-Android** 离线引擎构建。

- **App ID**: `dev.flydreamkm.stirlingpdf`
- **应用名称**: `Stirling PDF Hybrid`
- **许可协议**: MIT（见 [LICENSE](./LICENSE)，`Copyright (c) 2026 FlydreamKM`）

## 功能边界（第一阶段）

### 已实现（离线本地能力）
- **独立中文深色 Web UI**：文件队列管理（多选、排序、移除、清空）、离线工具参数表单、任务结果展示、保存到下载目录与系统分享入口。
- **零字节跨桥设计**：Web 与原生之间仅传递 Android `content://` URI、文件名、大小及应用缓存结果路径，**不经 JS Bridge 传递 PDF bytes 或 base64**。
- **原生 Capacitor Kotlin 插件 (`PdfTools`)**：
  - `pickPdfs`：调用 `ACTION_OPEN_DOCUMENT` 多选 PDF，返回 `uri / name / size`。
  - `mergePdfs` / `splitPdf` / `rotatePdf`：通过 `ContentResolver` 流式读取源 PDF，在后台线程执行离线引擎，结果写入 `cacheDir/pdf_outputs/`。
  - `saveToDownloads`：Android 10+ (API 29+) 通过 `MediaStore.Downloads` 写入（`IS_PENDING` 原子提交），API 26–28 回退至公共 Downloads 目录。
  - `shareResult`：通过限定在 `cacheDir/pdf_outputs/` 的 `FileProvider` 发起 `ACTION_SEND` 系统分享。
- **解耦离线 PDF 引擎 (`PdfEngine` / `PdfBoxEngine`)**：
  - 独立于 Android `Uri` / `ContentResolver` / Capacitor，仅依赖 `PdfInputSource` 输入流工厂与输出 `File`。
  - 页码严格 1-based 校验（拒绝 `<= 0`、起始页大于结束页、超出总页数），旋转角度仅接受 `90 / 180 / 270`，所有异常统一映射为结构化 `PdfEngineException(code, message, details)`。
- **混合任务路由与服务器设置占位**：
  - 无服务器配置时，`merge / split / rotate` 依然路由至 `local`；`compress / ocr` 返回 `requires_server`。
  - UI 提供服务器地址设置占位面板，便于验证路由状态。

### 尚未实现（后续阶段，不属本阶段范围）
- **远程 Stirling-PDF 服务端调用尚未实现**：`compress`、`ocr` 及远程服务器鉴权/上传/下载通道目前仅为路由与 UI 占位，请勿视为可用远程能力。
- **冷/热启动 `ACTION_SEND` 外部接收 Intent**：规划在后续阶段接入，不阻塞本阶段。

## 目录结构

```text
mobile/
├── LICENSE                         # MIT License (Copyright 2026 FlydreamKM)
├── README.md
├── .gitignore                      # 保留 android/gradle/wrapper/*
├── package.json / package-lock.json
├── capacitor.config.ts
├── src/
│   ├── domain/                     # 路由策略、参数校验、领域类型与 Vitest 单测
│   ├── native/                     # Capacitor PdfTools 插件桥接层
│   └── components/                 # 中文深色紧凑产品风 UI 组件
└── android/
    ├── app/build.gradle            # AGP 9 内置 Kotlin、PdfBox-Android、BouncyCastle 依赖加固
    └── app/src/
        ├── main/java/dev/flydreamkm/stirlingpdf/
        │   ├── engine/             # 平台无关离线 PDF 引擎接口与 PdfBox 实现
        │   ├── adapter/            # ContentResolver / Cache / MediaStore / FileProvider 适配层
        │   ├── plugin/             # Capacitor PdfToolsPlugin
        │   └── MainActivity.java   # 注册 PdfToolsPlugin
        └── test/java/dev/flydreamkm/stirlingpdf/
            ├── engine/PdfBoxEngineTest.kt     # Robolectric 真实 PDF 合并/拆分/旋转/异常测试
            └── adapter/AndroidPdfAdapterTest.kt
```

## 依赖安全说明（PdfBox-Android / BouncyCastle）

`com.tom-roush:pdfbox-android:2.0.27.0` 的 Maven POM 声明了以下三个存在已知安全漏洞的旧版传递依赖：

- `org.bouncycastle:bcprov-jdk15to18:1.72`
- `org.bouncycastle:bcpkix-jdk15to18:1.72`
- `org.bouncycastle:bcutil-jdk15to18:1.72`

在 `mobile/android/app/build.gradle` 中，已显式 `exclude` 上述 1.72 传递依赖，并将这三个 `jdk15to18` 工件统一升级锁定至 **`1.87`**，同时在 `packaging.resources.excludes` 中排除多版本 JAR 冲突元数据（`META-INF/versions/9/OSGI-INF/MANIFEST.MF`、`META-INF/DEPENDENCIES`）。

## 构建与测试命令

### 环境要求
- **Node.js >= 24.0.0**（`@capacitor/cli@9.2.1` 要求）
- **JDK 21**（Capacitor 9 / AGP 9.4.1 / Gradle 9.8.2）
- **Android SDK**（运行 Android Gradle 构建与 Robolectric 单测需要配置 `ANDROID_HOME`）

### Web 前端开发、测试与同步
```bash
cd mobile
npm install
npm test              # 运行 Vitest 路由与参数校验单测
npm run typecheck     # TypeScript 类型检查
npm run build         # 构建 Web 产物至 mobile/dist
npx cap sync android  # 同步 Web 产物与原生配置到 mobile/android
```

### Android 原生单元测试与构建（需本机 Android SDK）
```bash
cd mobile/android
./gradlew :app:testDebugUnitTest   # 运行 JUnit + Robolectric 真实 PDF 引擎测试
./gradlew :app:assembleDebug       # 构建 Debug APK
```

## 许可隔离说明

`mobile/` 目录作为独立的 MIT 许可子工程维护：
- 所有前端源码、原生 Kotlin 插件、离线引擎及测试用例均为从零独立编写。
- **未复制或引用**上游 `frontend/src/editor/desktop`、`proprietary` 或其他非 MIT 受限目录的代码。
- 未修改任何上游仓库既有文件。
