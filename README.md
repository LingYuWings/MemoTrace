<p align="center">
  <img src="assets/memotrace-logo.png" alt="MemoTrace Logo" width="128" height="128" />
</p>

<h1 align="center">MemoTrace · 迹忆</h1>

<p align="center">
  安卓优先的本地旅行足迹日志应用 —— 读取照片原始时间与 GPS，按天回看行程，按地点聚合分组，在地图上连成专属足迹。
</p>

<p align="center">
  <strong>Android 10 (API 29)+</strong> · <strong>Kotlin 2.3</strong> · <strong>Jetpack Compose Material 3</strong> · <strong>Room</strong> · <strong>GPL-3.0</strong>
</p>

---

## 核心特性

- **原图 EXIF 完整读取**
  - 内置应用内相册选择器，申请相册读取权限与 `ACCESS_MEDIA_LOCATION`，通过 `MediaStore.setRequireOriginal()` 读取未脱敏原图的拍摄时间、时区偏移与 WGS84 GPS 坐标。
  - 支持 JPEG、HEIC、PNG，每趟旅行上限 200 张；应用私有目录仅保存最长边 512px 的缩略图副本，原图留在相册原位置。
  - 自动按来源 URI 与流式 SHA-256 去重；无权限或缺失坐标时可退回系统选择器或手动补填 WGS84 经纬度。

- **按天相册时间线**
  - 按拍摄时间从离当前远到近（行程推进顺序）分天展示多列相册网格，同秒保持导入顺序，无拍摄时间照片归入末尾「时间未知」。
  - 点击照片弹出 Material 3 底部详情面板，查看完整预览、时间、时区状态与坐标，并可直接补填或编辑地点。

- **地点组与自定义命名**
  - 自动将 150 米范围内的照片合并为同一「地点组」，以最早照片为组封面图。
  - 旅行内提供独立的「地点组」标签页，支持浏览各组照片、自定义或恢复地点名称（Room 本地持久化），并与地图双向跳转。

- **免密钥地图 + 双引擎地图切换**
  - **无需 API Key 也能看地图**：未填写密钥、处于占位状态或离线时，自动使用免密钥 OpenStreetMap 瓦片底图或离线经纬画布展示照片地点与足迹连线。
  - **缩略图标记与缩放自动聚类**：地图以组封面缩略图显示地点，缩小时重合的地点组自动合并，点击合并标记自动放大并拆分；点击单个地点组直接跳转至「地点组」详情。
  - **高德地图与在线路径规划**：在设置中填写自己的高德 Android Key 后，解锁高德 3D 底图及步行、骑行、驾车、公共交通四种「规划参考」路线（强制 HTTPS，支持 V2/V1 自动回退与错误码诊断）。
  - **Google 地图占位入口**：设置中支持切换「高德地图 / Google 地图（占位）」，隔离供应商路线几何，为后续海外地图与 Routes API 接入做好准备。

- **本地优先与隐私保护**
  - 所有旅行、照片元数据、缩略图、地点组名称与用户填写的 API Key 均仅保存在设备私有存储，排除系统云备份与设备迁移。
  - 构建产物不打包任何开发者 API Key；仅在用户主动同意并开启「在线地图」后才发起地图服务请求。

---

## 应用内配置地图密钥（API Key）

安装包不包含任何内置地图密钥，所有密钥均由用户在应用内自行填写并仅保存在本机：

1. 打开应用右上角 **设置** → 进入 **「地图密钥与配置教程」** 子页面。
2. 直接点击复制页面中自动读取的 **包名（`com.lingyuwings.memotrace`）** 与 **当前安装包签名指纹（SHA-1）**。
3. 前往 [高德开放平台控制台](https://console.amap.com/) 完成个人实名认证，创建应用并添加 **Android 平台** Key，填入复制的包名与 SHA-1。
4. 将生成的 32 位 Key 粘贴到页面中的「高德地图密钥」输入框并保存，返回设置开启 **「在线地图」** 即可使用高德底图与路径规划。

> 不填写任何密钥也可正常导入照片、浏览分天相册与地点组，并在免密钥 OpenStreetMap 地图或离线足迹画布上查看照片地点。

---

## 技术栈与项目结构

| 类别 | 技术选型 |
| --- | --- |
| 语言与构建 | Kotlin 2.3 · AGP 8.13.2 · Gradle 8.13 · JDK 17 字节码（`minSdk = 29`，`compileSdk / targetSdk = 35`） |
| 界面与导航 | Jetpack Compose Material 3 1.4 · Navigation Compose · Material 3 标准动效 · 深浅色与动态取色 |
| 数据持久化 | Room 2.7（KSP，schema 导出位于 `app/schemas/`）· SharedPreferences（排除云备份） |
| 媒体与地图 | AndroidX ExifInterface · 高德 3D 地图 + 定位 + 搜索 SDK · 自研轻量 Compose OpenStreetMap 瓦片视图 |

```text
app/src/main/java/com/lingyuwings/memotrace/
├── MainActivity.kt              # 入口，持久化主题、地图服务商与用户 API Key
├── ui/                          # 导航、旅行列表、旅行详情、分天相册、地点组、应用内相册、设置与密钥教程页
├── photo/                       # 原图 URI 解析、权限检查、媒体库查询、流式导入、EXIF 时间与 512px 缩略图存储
├── trip/                        # Room 数据库（v3）、迁移、Trip / PlaceGroupLabel 实体与仓库
└── map/                         # 坐标与足迹路段派生、地点分组与缩放聚类、OSM 免密钥地图、高德地图与算路、Google 占位
```

---

## 本地构建与真机安装（Windows PowerShell）

只需在项目根目录准备未跟踪的 `local.properties` 并配置本地 `sdk.dir`（无需填写任何 API Key）：

```properties
sdk.dir=C\:/Path/To/android-sdk
```

执行单元测试、Lint 检查并构建 Debug APK：

```powershell
.\gradlew.bat --no-daemon --console=plain :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
```

使用 ADB 覆盖安装到已连接的 Android 10+ 测试设备：

```powershell
adb devices -l
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

---

## 开源许可证

本项目基于 [GNU General Public License v3.0 (GPL-3.0)](LICENSE) 开源。

```text
Copyright (C) 2026 LingYuWings

This program is free software: you can redistribute it and/or modify
it under the terms of the GNU General Public License as published by
the Free Software Foundation, either version 3 of the License, or
(at your option) any later version.
```


