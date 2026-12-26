# JMComic KMP

基于 **Kotlin Multiplatform + Compose Multiplatform** 重构的跨平台 JM 漫画下载与在线/离线阅读客户端，面向 **Windows 11** 与 **Android 15**。当前版本：**`v1.2.1`**。

项目完整复用并重构了 JM 移动端 APP API 协议（含动态域名解密、健康度评分故障切换、图片切片反混淆与加解密签名），桌面端提供免安装便携版，Android 端经自定义轻量图标与 R8 混淆裁剪后 Release APK 仅约 **3.14 MB**。

---

## 核心功能

### 发现与检索
- 支持 **最新更新 / 分类排行 / 每周必看 / 连载日程 / 随机推荐** 五大板块与热门标签快选。
- 支持关键词搜索、排序与时间范围筛选，内置 **JM 车号 / 链接 / 混合文本智能识别**（如粘贴 `350谁还没看过234` 直接识别并直达 `JM350234`）。
- 发现页状态由长生命周期的 `DiscoverStateHolder` 统一管理，切换至下载 / 书架 / 设置 / 详情 / 阅读再切回时，**当前 Tab、搜索词、筛选条件、已加载列表、页码和网格滚动位置**全部原位保留。

### 在线与离线阅读器
- 支持 **条漫下拉 / 单页左→右 / 单页右→左 / 宽屏双页** 四种阅读模式，自动记录阅读进度并支持断点续读。
- 支持双击缩放、双指捏合/平移（Android）、`Ctrl` + 滚轮缩放与键盘翻页（Windows：`←/→/PgUp/PgDn/Space/Esc/+/-/0`）。
- **双端原生 GIF / 动态 WebP 播放**（零新增重依赖，保持漫画原页码顺序）：
  - **Android 15**：通过 `ImageDecoder` + `AnimatedImageDrawable` 流式解码播放（滑出屏幕自动 `stop()` 释放），不拦截 Compose 手势；
  - **Windows 11**：通过内置 Skia `Codec` 解析多帧、按 `requiredFrame` 正确合成增量帧并保留每帧原始延迟（含 48 MB 内存自动降采样与 300 帧上限保护）。
- 遇到超长条漫（边长 > 16,000 px）自动从 WebP 回退为 JPEG，避免编码超限失败。

### 多线程下载与本地书架
- 基于 Kotlin 协程实现结构化并发下载（章节并发数 `1~4`、图片并发数 `1~12` 可调），支持暂停 / 继续 / 失败重试。
- 原子临时文件写入（`.jm_part_*`），自动跳过 `.gif` 切片还原并保留完整动图原文件。
- 可选导出 `ComicInfo.xml`（兼容 Komga / Kavita / Mihon）、`meta_jm.json` 及 `.cbz` 归档文件。
- Android 15 下载时自动拉起 `dataSync` 前台服务保活并展示通知栏进度，下载内容保存于应用外部私有目录（`Android/data/com.jmcomic.kmp.android/files/JMComic`）并自动写入 `.nomedia`，避免出现在系统相册和文件管理「最近文件」中。

### 统一 LRU 磁盘缓存（默认 1 GB）与秒开静默刷新
- 新增统一磁盘缓存引擎 `JmDiskCache`，将两类缓存纳入**同一容量上限管理**：
  - `api/`：发现页列表、热门标签、每周必看元数据、本子详情、评论、章节详情等 JSON 缓存；
  - `images/`：封面图及解混淆后的章节页图片字节缓存。
- 支持在 **设置 → 缓存管理** 实时查看总占用与明细，提供 **256 MB / 512 MB / 1 GB / 2 GB / 4 GB** 快捷档位与滑块（256 MB 步进），超出上限时按 LRU 自动淘汰最久未访问的文件，调小上限立即触发回收。
- 采用 **Stale-While-Revalidate (SWR)** 策略：
  - **从外部点开**页面/本子/章节时，先直接渲染本地缓存实现秒开，同时在后台静默请求最新数据，有变化则刷新并提示；离线或请求失败时保留缓存可继续浏览。
  - **返回上一级页面**（如阅读页返回详情页、子详情页返回父详情页、详情页返回发现页）直接展示缓存与原有状态，**不重复触发网络刷新**；详情页内收藏/喜欢操作会同步回写本地缓存。

### 网络代理与防失联域名
- 支持 **直连（绕过系统代理）/ 跟随系统 / HTTP 代理 / SOCKS5 代理** 四种模式及 **Clash 预设 7890**。
- 切换模式或预设立即持久化生效，编辑主机/端口支持 350 ms 防抖自动保存并在离开页面时同步提交，展示实时生效状态；切换代理后自动驱逐旧连接池并重置节点失败计数。
- 支持从动态域名服务器解密拉取最新 API 域名、健康度评分自动故障切换、全节点测速及手动置顶域名。

### 账号与同步
- 支持账号登录、Cookie 会话持久化与 401 静默续登。
- 支持云端收藏夹（含分组筛选）、观看历史、我的追更、评论浏览与发表、每日签到。

---

## 项目结构

```text
jmcomic-kmp/
├── core/                         # KMP 核心业务逻辑与基础设施层
│   └── src/
│       ├── commonMain/           # 数据模型、常量、加解密契约、文本解析、切片算法
│       ├── jvmSharedMain/        # OkHttp API 客户端、域名管理、LRU 磁盘缓存、下载引擎、CBZ/元数据导出
│       ├── desktopMain/          # Windows Skia 图片编解码、sqlite-jdbc、文件路径/选择器
│       ├── androidMain/          # Android Bitmap 编解码、SQLiteOpenHelper、私有目录/.nomedia、FileProvider
│       └── desktopTest/          # 核心单元测试（6 个测试类，19 项测试）
├── composeApp/                   # Compose Multiplatform 共享 UI 层
│   └── src/
│       ├── commonMain/           # 主题、导航、DiscoverStateHolder、图片/动图加载器、轻量图标集、6 大页面
│       ├── desktopMain/          # Windows 桌面入口（窗口与系统托盘）、Skia Codec 动图解码
│       └── androidMain/          # Android ImageDecoder + AnimatedImageDrawable 动图渲染
├── androidApp/                   # Android 应用壳（Manifest、ForegroundService、自适应图标、R8 规则、签名）
├── gradle/libs.versions.toml     # 集中依赖版本管理
└── release/                      # 打包输出目录（Android APK 与 Windows 便携版）
```

---

## 技术栈与环境要求

| 组件 | 版本 |
| :--- | :--- |
| JDK（Gradle 编译运行时） | **21 LTS**（`jvmToolchain(21)` 自动匹配本地 JDK 21；若系统默认 JDK 版本不同，请在 IDE 中指定 Gradle JVM 或在用户级 `~/.gradle/gradle.properties` 中设置 `org.gradle.java.home`） |
| Gradle Wrapper | `9.9.3` |
| Kotlin | `2.4.21` |
| Android Gradle Plugin | `9.4.1` |
| Compose Multiplatform | `1.12.0`（Material 3 `1.9.0`） |
| OkHttp | `5.5.1` |
| Kotlinx Coroutines | `1.11.0` |
| Kotlinx Serialization | `1.13.0` |
| SQLite-JDBC（桌面端） | `3.55.0.0` |
| Android SDK | `compileSdk 37` / `targetSdk 35` / `minSdk 29` |

> 说明：由于 Compose Multiplatform `1.12.0` 与 OkHttp `5.5.1` 的 AAR 元数据要求，`compileSdk` 需保持为 `37`（`targetSdk` 为 `35`，兼容 Android 10–15+）。

---

## 运行、测试与打包

请在项目根目录下执行以下 Windows 命令：

### 0. 首次拉取配置（`local.properties`）
- **使用 Android Studio / IntelliJ IDEA 打开**：IDE 同步 Gradle 时会自动生成 `local.properties` 并填入本机 `sdk.dir`，通常无需手动配置。
- **纯命令行运行 / 构建**：若系统已配置 `ANDROID_HOME` 环境变量可直接执行；否则请复制 [local.properties.example](local.properties.example) 为 `local.properties` 并修改其中的 `sdk.dir`（Windows 路径建议使用 `/` 或 `\\`）。`local.properties` 已被 `.gitignore` 忽略，不会被提交。
- 签名字段（`jm.signing.*`）为可选项，不配置也能正常运行和构建。

### 1. 运行 Windows 桌面端
- **命令行**：
  ```powershell
  .\gradlew.bat :composeApp:run
  ```
- **IntelliJ IDEA**：在 Gradle 工具栏中展开 `composeApp → Tasks → compose desktop → run`（或 `desktopRun`）运行。

### 2. 运行单元测试
```powershell
.\gradlew.bat :core:desktopTest --no-daemon
```
当前共 **6 个测试类 / 19 项测试**，覆盖加解密签名、文本/车号解析、图片反混淆与超长条漫回退、GIF89a 多帧识别与解码、SQLite 持久化及旧版字段兼容、统一 LRU 磁盘缓存淘汰、API 空节点故障切换与代理模式配置。

### 3. 打包 Windows 11 便携版（免安装）
```powershell
.\gradlew.bat :composeApp:createDistributable --no-daemon
```
输出目录位于 `composeApp\build\compose\binaries\main\app\JMComic\`，运行其中的 `JMComic.exe` 即可使用（无需 `.msi` 安装包）。

### 4. 打包 Android Release APK
确保根目录 `local.properties`（可参考 [local.properties.example](local.properties.example)）已正确配置 `sdk.dir` 或已设置 `ANDROID_HOME`，然后执行：
```powershell
.\gradlew.bat :androidApp:assembleRelease --no-daemon
```
输出文件位于 `androidApp\build\outputs\apk\release\androidApp-release.apk`（已启用 R8 代码混淆与资源压缩）。

如需使用自定义正式签名，请在根目录 `local.properties` 中配置以下字段（或设置对应的环境变量 `JM_SIGNING_*`）；未配置时 `assembleRelease` 会自动回退为 debug 签名，方便直接本地构建：
```properties
jm.signing.storeFile=你的签名文件路径.jks
jm.signing.storePassword=keystore密码
jm.signing.keyAlias=密钥别名
jm.signing.keyPassword=密钥密码
```

校验签名与版本信息：
```powershell
apksigner.bat verify --verbose --print-certs release\JMComic-v1.2.1-Android.apk
aapt2.exe dump badging release\JMComic-v1.2.1-Android.apk
```

> 提示：若在修改 `:core` 数据类或 `@Serializable` 枚举后遇到 Kotlin 增量编译快照异常，可在 Gradle 命令中附加 `"-Pkotlin.incremental=false"` 执行一次完整重编。

---

## 数据与下载路径

| 数据类型 | Windows 11 | Android 15 |
| :--- | :--- | :--- |
| 数据库 (`jmcomic.db`) | `%LOCALAPPDATA%\JMComic\jmcomic.db` | 应用内部 `filesDir` |
| 统一磁盘缓存（默认 1 GB） | `%LOCALAPPDATA%\JMComic\cache\`（`api/` 与 `images/`） | 应用 `cacheDir\jmcomic_images\`（`api/` 与 `images/`） |
| 默认下载目录 | `%USERPROFILE%\Downloads\JMComic\` | `Android/data/com.jmcomic.kmp.android/files/JMComic/`（含 `.nomedia`，不进入相册/最近文件） |

---

## 更新日志

### `v1.2.1`（`versionCode = 4`）
- **修复**：Android 端下载目录改为应用外部私有目录（`Android/data/com.jmcomic.kmp.android/files/JMComic`）并在下载目录/专辑/章节内自动创建 `.nomedia`，停用 `MediaStore` 公共目录镜像写入，避免下载的 `.webp` / `.gif` 出现在系统相册与文件管理「最近文件」中。
- **优化**：启动时自动将旧版默认的公共 `Download/JMComic` 下载路径迁移至私有目录，更新设置页提示文案。

### `v1.2.0`（`versionCode = 3`）
- **新增**：双端原生 GIF / 动态 WebP 播放（Android `ImageDecoder` + `AnimatedImageDrawable`；Windows Skia `Codec`），保持漫画原始页码顺序。
- **精简**：移除原 PDF 导出功能及相关开关、按钮与依赖（保留旧版 SQLite 数据库向后兼容）。
- **测试**：补充两帧 GIF89a 多帧解码与旧版 JSON 兼容单元测试。

### `v1.1.0`（`versionCode = 2`）
- **新增**：统一 LRU 磁盘缓存引擎（默认 1 GB，设置页支持 256 MB–4 GB 调整与明细统计）与 SWR 秒开静默刷新。
- **优化**：保存「发现」页全部浏览状态与滚动位置；返回上一级页面不再重复刷新缓存，详情页收藏/喜欢操作同步回写缓存。
- **修复**：修复 Android 端非首页标题栏上方双重状态栏空白问题。
- **修复**：修复代理设置未保存导致切换页面恢复直连的问题，新增「跟随系统」代理模式与窄屏 `FlowRow` 按钮布局。

### `v1.0.0`（`versionCode = 1`）
- 首个 KMP + Compose Multiplatform 跨平台正式版本，完成 Windows 11 便携版与 Android 15 签名的 Release 打包、轻量自定义图标集与 R8 混淆裁剪、镜像空数据自动故障切换与阅读器首帧布局修复。

---

## 免责声明

本项目仅供学习与技术交流（Kotlin Multiplatform / Compose Multiplatform 跨平台客户端开发实践）使用，请遵守当地法律法规及目标站点条款。
