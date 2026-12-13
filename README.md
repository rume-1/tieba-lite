<div align="center">

# 百度贴吧Lite（净网盾定制版 `v3.1.1-shield`）

**纯净无广告原生 Jetpack Compose 贴吧客户端 · 内置「贴吧净网盾」全自动成分过滤引擎 & 吧内热门排序**

[![License](https://img.shields.io/badge/License-GPL--3.0-blue.svg)](./LICENSE)
![Platform](https://img.shields.io/badge/Platform-Android-3DDC84.svg)
![Version](https://img.shields.io/badge/Version-3.1.1--shield-0F766E.svg)
![minSdk](https://img.shields.io/badge/minSdk-23-orange.svg)
![targetSdk](https://img.shields.io/badge/targetSdk-36-brightgreen.svg)
![Kotlin](https://img.shields.io/badge/Kotlin-2.3.21-7F52FF.svg)

[前往 Releases 下载 APK](../../releases) · [反馈问题](../../issues)

</div>

---

## 项目简介

本项目基于开源 Jetpack Compose 贴吧客户端分支（继承自 [`HuanCheng65/TiebaLite`](https://github.com/HuanCheng65/TiebaLite) -> [`makise2060/FluxTie`](https://github.com/makise2060/FluxTie) -> [`Aur5411/TiebaApp`](https://github.com/Aur5411/TiebaApp)）深度定制构建，保留纯净无广告、轻快跟手的阅读体验，并重点新增 **「贴吧净网盾 v3.1」** 与 **吧内「热门」帖子筛选页签**：

- **独立包名共存**：使用独立 `applicationId`（`com.tieba.csshield`），免 Root 直接安装，可与官方百度贴吧及原版 TiebaLite 并存。
- **吧内「最新 | 热门 | 精华」三栏浏览**：补齐贴吧帖子列表的 **`热门`** 页签（`FrsPage sort_type=3`），并与吧自定义分区全部接入净网盾过滤。

> ⚠️ **声明**：本软件为非官方第三方客户端，与百度公司无任何关联，所有贴吧内容版权归百度及原作者所有。本软件及源码仅限学习交流，严禁用于任何商业用途。

---

## 核心特性（净网盾 `v3.1.0`）

### 1. 全局默认 + 分吧独立规则档案
- **档案切换胶囊**：设置页顶部提供 `[🌐 全局默认]` 与各个生效贴吧档案切换，进入任意吧时点击右上角盾牌或菜单即可快速进入规则中心并自动聚焦当前贴吧。
- **独立定制与模式继承**：任意生效贴吧均可一键开启「独立规则」（从全局默认克隆），黑名单支持 **`追加全局 (extend)`** 或 **`完全独立替换 (replace)`**，且评估时自动豁免当前所在本吧（避免自封）。
- **JSON 规则互通**：支持导出/导入结构化配置 JSON（兼容 `schemaVersion = 3` 分吧档案）。

### 2. 三路成分穿透与多维度门槛
- **关注本吧真实天数 + 未关注路人拦截**：直连名片同源签名接口校验真实 `follow_days`，支持快捷档位（`关闭 / 30 / 90 / 180 / 200 / 365天`）、滑块与自定义天数输入；`最低天数 > 0` 时自动联动拦截「未关注本吧(0天)」路人，也可单独开关仅拦路人。
- **本吧最低等级门槛**：支持 `0(关闭) ~ 18` 级自由调节（真实 0 级正常触发拦截）。
- **可视化黑名单贴吧胶囊池**：内置常见黑名单快捷胶囊，支持点击一键启停与输入任意吧名 `+ 添加 / × 删除`；通过客户端关注列表（支持翻页拉取）、网页名片高阶荣誉 `honor.grade`、公开主页与近期动态容器三路精准识别。
- **锁主页隐藏成分策略**：识别显式隐藏与低等级全藏账号，支持 **`贴 ⚠️ 隐藏成分 提醒` / `一并屏蔽` / `直接放行`** 三档处置。

### 3. 人性化防误伤与高性能本地缓存
- **双展示模式**：支持「折叠为单行灰条（显示命中原因，支持展开看一眼与状态记忆）」或「彻底隐藏（含内嵌楼中楼空容器自动隐藏）」。
- **不可变标识白名单**：长按帖子流、楼层或楼中楼可一键加白/移出白名单，优先记录不可变的 `portrait` / `uid` 防止改名冒充。
- **Room 双层本地缓存 & 风控退避**：`cs_shield.db`（v2）将跨吧共享的全局关注画像与分吧关系解耦存储（24h 有效期），跨吧免重抓全量关注列表、改阈值 **0 毫秒即时重算**；自动识别安全验证/429 并触发指数退避熔断，绝不将失败空结果写入缓存。

---

## 下载安装

请前往仓库右侧 [**Releases**](../../releases) 下载最新签名安装包 `百度贴吧Lite.apk`：

- **当前版本**：`3.1.1-shield`（`versionCode = 311`）
- **应用包名**：`com.tieba.csshield`
- **安装包校验（`百度贴吧Lite.apk`）**：
  - 大小：`11,542,909` 字节（`11.01 MB`）
  - SHA-256：`0B7DBBF4C2BF2998275998E6ACE34AABCE2434D6C955DBA399E9474A8FAC1CDD`

---

## 本地编译构建

### 方式 A：Windows 一键便携构建（自动配置独立 JDK 17 + Android SDK 36，不污染系统环境变量）
```powershell
# 首次运行自动下载便携 JDK 17 与 Android SDK 36 至 .toolchain/ 并编译签名 APK
powershell -ExecutionPolicy Bypass -File .\build_android_apk.ps1

# 后续增量快速编译
powershell -ExecutionPolicy Bypass -File .\build_android_apk.ps1 -BuildOnly
```
产物输出至 `.\release_apk\百度贴吧Lite.apk`。

### 方式 B：标准 Gradle 构建
1. 安装 **JDK 17** 与 **Android SDK**（`compileSdk = 36`，`build-tools = 36.0.0`）。
2. 在项目根目录配置 `local.properties`：
   ```properties
   sdk.dir=/path/to/your/android-sdk
   ```
3. （可选）配置 `keystore.properties` 后执行 Release 打包：
   ```bash
   ./gradlew assembleRelease
   ```
   产物位于 `app/build/outputs/apk/release/`。

---

## 开源协议与致谢

本项目遵循 **GNU General Public License v3.0（GPL-3.0）** 发布，完整条款见 [LICENSE](./LICENSE)。任何基于本项目的修改或二进制分发均须同样以 GPL-3.0 协议开放完整源码，且不可用于商业用途。

特别致谢以下上游与协议参考项目：
- [**HuanCheng65/TiebaLite**](https://github.com/HuanCheng65/TiebaLite) — Jetpack Compose 贴吧客户端基石
- [**makise2060/FluxTie**](https://github.com/makise2060/FluxTie) — 4.0-dev 演进版本
- [**Aur5411/TiebaApp**](https://github.com/Aur5411/TiebaApp) — 本定制版采用的活跃维护上游基座
- [**Starry-OvO/aiotieba**](https://github.com/Starry-OvO/aiotieba) / [**n0099/tbclient.protobuf**](https://github.com/n0099/tbclient.protobuf) — 贴吧协议与 Protobuf 定义参考
