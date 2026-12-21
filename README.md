<p align="center">
  <img src="assets/memotrace-logo.png" alt="MemoTrace Logo" width="128" height="128" />
</p>

<h1 align="center">MemoTrace · 迹忆</h1>

<p align="center">
  零账号、纯本地离线优先的安卓旅行足迹日志应用 —— 读取照片原始时间与 GPS，按天回看行程，按地点聚合分组，在地图上绘制曲线足迹并播放行程动画。
</p>

<p align="center">
  <strong>Android 10 (API 29)+</strong> · <strong>Kotlin 2.3</strong> · <strong>Jetpack Compose Material 3</strong> · <strong>Room</strong> · <strong>MIT</strong>
</p>

---

## 核心特性

- **简体中文和英语**
  - 默认按系统语言列表选择支持的语言，都不支持时显示简体中文。进入「设置 → 应用语言」可选择「跟随系统」「简体中文」或「English」。两种语言均可离线使用。
  - Android 13 及以上会与系统的应用语言设置同步。Android 10–12 在本机保存选择，系统升级后首次启动会迁移偏好。
  - 日期、时间、数量和距离随界面语言显示。切换语言保留照片的拍摄时间、时区和坐标，也不会改写旅行标题、地点名称、备注或备份。回放中的距离按地图上的足迹曲线估算。高德和 Google 地图会请求对应语言的标注，实际覆盖取决于底图服务和地图样式。

- **原图 EXIF 完整读取与高速导入**
  - 内置应用内相册选择器（支持切换相册、按天分组全选与长按滑动连续多选），申请相册读取权限与 `ACCESS_MEDIA_LOCATION`，通过 `MediaStore.setRequireOriginal()` 读取未脱敏原图的拍摄时间、时区偏移与 WGS84 GPS 坐标。
  - 支持 JPEG、HEIC、PNG，**不设单趟照片数量上限**；采用并发流式读取与分批写入，应用私有目录仅保存最长边 512px 的缩略图副本，原图留在相册原位置。
  - 自动按来源 URI 与流式 SHA-256 去重；无权限或缺失坐标时可退回系统选择器或手动补填 WGS84 经纬度。
  - 在导入进度旁点「取消导入」可停止后续批次。已保存的照片会保留，重新选择相同文件时会自动去重。

- **按天相册时间线与照片管理**
  - 按拍摄时间从早到晚（行程推进顺序）分天展示多列相册网格，同秒保持导入顺序，无拍摄时间照片归入末尾「时间未知」。
  - 筛选「缺地点」后，补齐最后一张照片的位置会自动返回「全部」。多选时可按系统返回键退出选择。
  - 点击照片弹出全屏预览与详细信息面板（拍摄时间、时区状态、设备/参数、原始或手动坐标），支持编辑/清除定位以及批量删除照片记录（不删除系统相册原图）。

- **旅行笔记**
  - 打开「旅行详情 → 笔记」，点铅笔图标写笔记，选择日期并输入正文。没有照片或定位也能写。笔记按日期从新到旧分组，同日可写多篇，新建的排在前面。
  - 点击摘要查看全文，可修改日期、编辑正文或确认删除。换行和首尾空格会保留。返回时如果有未保存的修改，应用会询问是否放弃。保存失败后可在原页面重试。草稿只在内存中保留，退出应用前请保存。
  - 笔记保存在本机，独立于简介、照片配文和地点备注。删除旅行会一并删除其笔记。

- **旅行日志与封面**
  - 首页按旅行显示照片和笔记数量，纯笔记旅行只显示笔记数。旅行日期优先取自照片，缺少拍摄日期时采用笔记的起止日期。
  - 在小屏大字号或横屏空间有限时，新建旅行、添加照片和写笔记的按钮移到顶栏，避免遮挡内容。
  - 在首页通过「编辑旅行」填写简介。在照片详情中打开「备注与旅行封面」，可添加配文或将这张照片设为旅行封面。取消选择或移除封面照片后，首页恢复自动拼图。
  - 在「地点组」里编辑名称和备注。组内至少有两张照片具备有效拍摄时间时，详情显示首末拍摄时间和估算停留时长。

- **地点组与自定义命名**
  - 自动将 150 米范围内的照片合并为同一「地点组」，以最早照片为组封面图。
  - 旅行内提供独立的「地点组」标签页，支持浏览各组照片、自定义或恢复地点名称（Room 本地持久化），并与地图双向跳转定位。

- **多底图切换、曲线足迹与行程动画**
  - **无需 API Key 也能看全球地图**：内置免密钥 **Esri ArcGIS Online**（国内多数网络可直连）与 **OpenStreetMap** 瓦片底图，断网或关闭在线地图时自动切换为本地离线足迹画布。
  - **可选高德 3D 底图与 Google 2D 底图**：在设置中填写个人密钥后，可切换至高德 3D 矢量底图或 Google Maps 2D 街道底图（Map Tiles API）。
  - **缩略图标记与缩放自动聚类**：地图以组封面缩略图显示地点，缩小时重合的地点组自动合并，点击合并标记自动放大拆分；点击单个地点组跳转至该组详情。
  - **连续足迹**。同一地点的进站和离站共用标记中心，静态连线与动画使用同一组贝塞尔曲线。可以查看全部日期，也可以按拍摄日筛选，仅连接当天的地点。
  - **镜头随路程调整**。步行短途保持稳定，长途出发后逐渐拉远，接近目的地时平滑拉近。相邻路段共用到站视角，整趟行程结束后回到全景。
  - **行程回放**。拖动进度条回看站点封面、日期和备注，可暂停、重播或切换 `1x` / `2x`。应用切到后台时暂停，关闭系统动画时可逐站查看。
  - **底图显示与缓存**。免密钥底图跟随浅色、深色主题调整配色。缩放时优先用同一底图已加载的相邻层级瓦片填补空白。应用管理的瓦片缓存上限为 128 MiB，可在「设置 → 底图瓦片缓存」清理。该操作不影响旅行、照片或高德 SDK 自有缓存。
  - *注：因中国大陆境内目前暂无免代理直连、免绑卡且稳定覆盖全球的免费路径规划服务，在线路径规划功能已暂时移除，当前聚焦于地图显示、曲线足迹与行程动画。*

- **本地备份与恢复**
  - 在「设置 → 本地备份与恢复」选择「导出 JSON」，通过系统文件选择器将全部旅行保存为一个文件。记录含拍摄时间、原始及手动坐标、地点标签、备注、旅行笔记、封面选择和照片 SHA-256 索引。导出无需相册权限或缩略图。有笔记时导出 JSON v2，无笔记时沿用 v1。详见 [JSON 格式说明](formats/README.md)、[v1 Schema](formats/journal-v1.schema.json) 和 [v2 Schema](formats/journal-v2.schema.json)。
  - 请另行备份原始照片。JSON 不含原图、缩略图、相册访问地址、设备路径、地图密钥或瓦片缓存。默认启用密码保护，密码无法找回。加密文件仍可看到记录数量，明文文件可直接读取拍摄时间、位置、备注和旅行笔记。
  - 在「恢复备份」选择 JSON 或旧版 ZIP。加密文件输入密码，明文文件留空。按旅行稳定标识跳过已有旅行，保留本机编辑。密码错误、文件损坏、版本不兼容或恢复中断都会回滚本次导入。
  - 恢复 JSON 后无需相册权限即可查看时间线、地点组、足迹、备注和封面选择。照片位置显示待关联占位图。恢复旧版 ZIP 时还会读取缩略图。
  - 在「本地备份与恢复 → 批量关联原图」选择原始文件。迹忆只在本机按 SHA-256 匹配所有旅行的待关联记录。文件改名或移动不影响匹配，重新编码、修改 EXIF 或脱敏可能改变文件内容。关联不会添加无关照片或覆盖手动编辑。取消后保留已完成的关联，再次选取文件即可继续。

- **本地优先与隐私保护**
  - 无需账号、无后台定位。应用数据保存在设备私有存储，排除系统云备份与设备迁移。用户主动导出的 JSON 和此前保存的 ZIP 由用户自行保管。
  - 构建产物不打包任何开发者 API Key；仅在用户主动同意并开启「在线地图」后才发起地图底图请求。

---

## 应用内配置地图密钥（可选）

安装包不包含任何内置地图密钥，所有密钥均由用户在应用内自行填写并仅保存在本机：

1. **免密钥直接使用**：打开 **设置 → 在线地图**，选择 **Esri ArcGIS Online（免密钥）** 或 **OpenStreetMap（免密钥）**，即可直接查看全球底图、曲线足迹与行程动画。
2. **可选配置高德 / Google 底图密钥**：
   - 在 **设置 → 地图密钥配置教程** 中可直接一键复制本机 **包名（`com.lingyuwings.memotrace`）** 与 **签名指纹（SHA-1）**。
   - 前往 [高德开放平台控制台](https://console.amap.com/) 创建 Android 平台 Key，或前往 Google Cloud Console 启用 **Map Tiles API** 并创建 API Key，粘贴保存后切换对应底图即可。

---

## 技术栈与项目结构

| 类别 | 技术选型 |
| --- | --- |
| 语言与构建 | Kotlin 2.3 · AGP 8.13.2 · Gradle 8.13 · JDK 17 字节码（`minSdk = 29`，`compileSdk / targetSdk = 35`） |
| 界面与导航 | Jetpack Compose Material 3 1.4 · Navigation Compose · Material 3 标准动效 · 深浅色与动态取色 |
| 数据持久化 | Room 2.7（KSP，schema 导出位于 `app/schemas/`，当前 v7）· SharedPreferences（排除云备份） |
| 媒体与地图 | AndroidX ExifInterface · 高德 3D 地图 SDK（可选，支持 `-PenableAmap=false` 纯开源构建）· 自研 Compose 瓦片地图视图（Esri / OSM / Google 2D Tiles） |

```text
app/src/
├── main/java/com/lingyuwings/memotrace/
│   ├── MainActivity.kt              # 入口，持久化主题、地图底图服务商与用户 API Key
│   ├── ui/                          # 导航、旅行列表、旅行详情、分天相册、照片预览、地点组、应用内相册、设置与密钥教程页
│   ├── photo/                       # 原图 URI 解析、权限检查、媒体库查询、并发流式导入、EXIF 时间/参数读取与 512px 缩略图存储
│   ├── trip/                        # Room 数据库（v7）、迁移、Trip / TripNote / PlaceGroupLabel / CachedRoute 实体与仓库
│   ├── backup/                      # JSON 备份与恢复、旧版 ZIP 导入、密码保护和校验
│   └── map/                         # 坐标与足迹派生、地点分组与缩放聚类、曲线平滑、行程动画引擎、Esri/OSM/Google 2D 瓦片视图
├── amap/java/com/lingyuwings/memotrace/map/
│   ├── AmapConfig.kt                # 高德隐私初始化、HTTPS 配置与 WGS84 → GCJ-02 转换（默认启用）
│   └── AmapTrailView.kt             # 高德 3D 底图、标记聚类、曲线足迹与行程动画渲染
└── foss/java/com/lingyuwings/memotrace/map/
    └── AmapStub.kt                  # `-PenableAmap=false` 纯开源构建桩实现（零闭源 SDK 依赖）
```

---

## 本地构建与真机安装（Windows PowerShell）

只需在项目根目录准备未跟踪的 `local.properties` 并配置本地 `sdk.dir`（无需填写任何 API Key）：

```properties
sdk.dir=C\:/Path/To/android-sdk
```

测试包含 JVM 单元测试和 Robolectric 集成测试。首次运行需联网下载 Gradle 依赖与 Android 10、13、14、15 测试运行库，后续可复用本机缓存并为 Gradle 添加 `--offline`。切换标准版和 FOSS 版时，请在任务前加上 `:app:clean`，避免复用旧 APK 的打包结果。

执行测试、Lint 检查并构建标准 Debug APK（含高德 3D 底图，已自动剔除未用定位 `.so`）

```powershell
.\gradlew.bat --no-daemon --console=plain :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

如需构建不含高德闭源 SDK 的**轻量纯开源（FOSS）APK**（仅保留 Esri / OSM / Google 2D 瓦片与离线画布，体积减少约 70 MB）：

```powershell
.\gradlew.bat --no-daemon --console=plain -PenableAmap=false :app:clean :app:testDebugUnitTest :app:assembleDebug
```

使用 ADB 覆盖安装到已连接的 Android 10+ 测试设备：

```powershell
adb devices -l
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

---

## 开源许可证

本项目基于 [MIT License](LICENSE) 开源。

```text
Copyright (c) 2026 LingYuWings
```
