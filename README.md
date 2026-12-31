# 墨叶阅读 (InkLeaf Reader)

一个基于 **Kotlin + Jetpack Compose (Material 3) + Room** 构建的 Android 电子书与漫画阅读器项目，支持本地与在线导入 `TXT` / `EPUB` / `CBZ` / `ZIP` 电子书与漫画包，并自动持久化记录阅读进度。

## 核心功能

1. **导入本地 TXT / EPUB / CBZ / ZIP 文件**
   - 通过 Android 系统文件选择器（Storage Access Framework）或外部「打开方式 / 分享」选取 `.txt`、`.epub`、`.cbz`、`.zip` 文件。
   - 自动识别文件格式（结合魔数校验与扩展名/MIME），计算 SHA-256 防止重复导入，并将书籍拷贝至应用私有目录 `files/books/`。
   - **TXT 解析**：自动识别 UTF-8 / UTF-16 / GB18030(GBK) 中文编码，智能匹配中文章节（`第X章/回/卷`、序章、楔子等）与英文章节（`Chapter X`）；无明显章节标题时按段落自动切分虚拟章节。
   - **EPUB 解析**：解析 `META-INF/container.xml`、`content.opf`、EPUB 2 `toc.ncx` 与 EPUB 3 `nav` 目录，提取书名、作者、封面图片、各章节 XHTML 正文与内嵌插图（支持 `<img>`、`<figure>/<figcaption>` 及 `<svg><image>`，点击插图可全屏缩放预览）。
   - **CBZ / ZIP 漫画包解析**：支持 UTF-8 / GB18030 / Shift_JIS 目录编码、自然数字排序、按子目录自动划分章节、`ComicInfo.xml` 元数据提取、条漫长图自动分片与日漫「从右到左」翻页方向切换。

2. **下载并导入在线 TXT / EPUB / CBZ / ZIP 文件**
   - 基于 OkHttp 流式下载 HTTP / HTTPS 链接的电子书与漫画包，实时展示下载字节数、进度条并支持随时取消。
   - 下载完成后自动解析元数据、提取封面并导入书架（内置公版书示例链接，方便快速测试）。

3. **阅读进度记录与多种翻页体验**
   - 使用 Room 数据库持久化每本书的阅读进度（当前章节索引、章节标题、段落索引、偏移量、全书百分比、最近阅读时间）。
   - 支持 **左右翻页**（基于 `TextMeasurer` 精准分页 + 左右滑动 / 点击左右区域翻页；漫画支持双指缩放、双击放大与从左到右 / 从右到左日漫翻页）与 **上下滚动**（条漫自动无缝长图滚动）两种阅读模式切换。
   - **无缝跨章节**：左右翻页滑至章节首尾自动无缝切换上一章末页/下一章首页；上下滚动到达章节首尾继续下拉/上拉即可跨章节跳转。
   - 支持目录跳转与字号、行距、翻页模式、纸白/羊皮纸/夜间主题设置。

4. **内置检查更新与自动发版**
   - 书架右上角菜单支持手动「检查更新」与「更新设置」，应用启动时支持每 6 小时静默自动检查一次。
   - 默认读取 GitHub Releases 最新版本，支持配置可选的 **GitHub 加速前缀**（支持前缀拼接或 `{url}` 模板，兼顾国内网络），下载时校验 APK 文件头与 SHA-256 完整性，并通过 `FileProvider` 直接唤起系统安装器覆盖升级。

## 自动签名发版（GitHub Actions）

仓库已配置 [`.github/workflows/release.yml`](.github/workflows/release.yml)，推送 `v*` 语义化标签或在 Actions 页面手动触发即可自动跑单元测试、构建签名 Release APK、生成 `update.json` 并发布至 GitHub Releases。

首次使用前，请在 GitHub 仓库 **Settings → Secrets and variables → Actions** 中配置以下 4 个 Secret（请与本地发版使用同一套 Keystore，确保手机端可直接覆盖安装不丢数据）：

| Secret 名称 | 说明 |
| :--- | :--- |
| `ANDROID_KEYSTORE_BASE64` | Keystore 文件的 Base64 编码（`base64 -w 0 your.jks`） |
| `ANDROID_KEYSTORE_PASSWORD` | Keystore 密码（`storePassword`） |
| `ANDROID_KEY_ALIAS` | 密钥别名（`keyAlias`） |
| `ANDROID_KEY_PASSWORD` | 密钥密码（`keyPassword`） |

发版命令示例：

```bash
git tag v1.2.0
git push origin v1.2.0
```

## 项目结构

```text
app/src/main/java/com/inkleaf/reader/
├── MainActivity.kt                  # Compose Navigation 入口（书架 <-> 阅读器）
├── ReaderApplication.kt             # Application 与手动依赖注入容器
├── di/AppContainer.kt               # Room、OkHttp、Parser、Repository 装配
├── model/                           # BookFormat, BookChapter, ReaderSettings, DownloadState 等领域模型
├── data/
│   ├── local/                       # Room Entity / DAO / Database / ReaderPreferences
│   ├── network/BookDownloader.kt    # OkHttp 流式下载与进度/取消控制
│   ├── parser/                      # CharsetDetector, TxtParser, EpubParser, ProgressCalculator
│   └── repository/BookRepository.kt # 导入、下载、去重、章节加载、进度保存协调层
└── ui/
    ├── bookshelf/                   # BookshelfScreen, BookshelfViewModel, OnlineDownloadDialog
    ├── reader/                      # ReaderScreen, ReaderViewModel（目录、设置、进度恢复）
    └── theme/                       # Material 3 主题与阅读器护眼配色
```

## 构建与运行环境要求

- **Android Studio**：Ladybug (2024.2) 或更高版本
- **JDK**：Java 17（项目 `.sdkmanrc` 固定为 `17.0.21.1+2-tem`）
- **Android SDK**：Compile SDK 35 / Min SDK 26 / Target SDK 35
- **Gradle**：8.9（已生成完整 `gradlew` 与 `gradle/wrapper/gradle-wrapper.jar`）

### 独立隔离环境使用说明（不污染系统默认 JDK 8）

本机已通过 SDKMAN! (`~/.sdkman`) 安装并固定了项目独立的构建工具链，同时系统默认 `java` 仍保持为 JDK 8 (`TencentKona-8.0.20-432`)，互不冲突：

- **`.sdkmanrc`**：声明项目专属 `java=17.0.21.1+2-tem` 与 `gradle=8.9`
- **`.local-env/android-sdk/`**：项目本地隔离的 Android SDK 35（由 `local.properties` 指向）
- **`.local-env/gradle-home/`**：项目本地隔离的 Gradle 缓存目录
- **`./run-gradle.sh`**：在独立子 Shell 中自动加载环境并运行 `./gradlew`，不修改当前 Shell 变量
- **`source ./env.sh`**：仅在当前终端会话中激活项目专属的 JDK 17、Gradle 8.9 和 `ANDROID_HOME`

常用命令：

```bash
# 运行全部 JVM 单元测试（不污染当前 Shell 环境）
./run-gradle.sh testDebugUnitTest

# 构建 Debug APK（输出至 app/build/outputs/apk/debug/app-debug.apk）
./run-gradle.sh assembleDebug

# 构建已签名的 Release 正式包（输出至 app/build/outputs/apk/release/app-release.apk）
./run-gradle.sh assembleRelease
```

### Android Studio 打开方式

1. 使用 Android Studio 打开项目根目录 `/data/prod/antigravity/inkleaf-reader`。
2. 等待 Gradle Sync 完成。
3. 连接真机或启动 Android 8.0 (API 26)+ 模拟器，点击 **Run** 运行。

## License

本项目原创软件代码采用 MIT License。通过应用导入或下载的电子书及其他第三方内容不属于本项目授权范围，其版权和许可仍归各自权利人所有。
