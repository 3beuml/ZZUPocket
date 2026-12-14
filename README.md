<div align="center">

<img src="docs/assets/icon-light.png" width="104" alt="浅色模式图标">&nbsp;&nbsp;&nbsp;<img src="docs/assets/icon-dark.png" width="104" alt="深色模式图标">

<sub>两套应用图标 · 系统深色模式下自动切换</sub>

# ZZUPocket

**郑州大学校园助手** —— 课表、考试、电费、校园卡、学习记录，收进一个 App 和四个桌面小组件

[![License](https://img.shields.io/github/license/3beuml/ZZUPocket.svg?style=flat)](LICENSE)
[![Release](https://img.shields.io/github/v/release/3beuml/ZZUPocket?style=flat&label=release)](../../releases)
[![Android](https://img.shields.io/badge/Android-12%2B-3ddc84?style=flat&logo=android&logoColor=white)](#下载安装)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0-7f52ff?style=flat&logo=kotlin&logoColor=white)](#技术栈)
[![Tests](https://img.shields.io/badge/unit%20tests-758-brightgreen?style=flat)](#构建)

**[⬇ 下载 APK](../../releases/latest)** · [功能特性](#功能特性) · [隐私与边界](#隐私与边界) · [问题反馈](../../issues)

</div>

> [!WARNING]
> 本项目是**非官方**的学生个人项目，与郑州大学无隶属关系。接口来自公开网页的协议整理与社区项目经验，
> **随时可能失效或被学校调整**。校园账户、教务数据等事项请以学校官方平台为准。

## 目录

[界面预览](#界面预览) · [桌面小组件](#桌面小组件) · [功能特性](#功能特性) · [下载安装](#下载安装) ·
[首次使用](#首次使用) · [隐私与边界](#隐私与边界) · [技术栈](#技术栈) · [构建](#构建) ·
[反馈与贡献](#反馈与贡献) · [文档](#文档) · [致谢](#致谢)


## 界面预览

<table>
<tr>
<td align="center" width="33%"><img src="docs/screenshots/today.png" width="240"><br><b>今天</b><br><sub>时间轴：课程、专注与余额</sub></td>
<td align="center" width="33%"><img src="docs/screenshots/schedule.png" width="240"><br><b>课表</b><br><sub>冲突占位 · 自定义日程混排</sub></td>
<td align="center" width="33%"><img src="docs/screenshots/focus.png" width="240"><br><b>学习记录</b><br><sub>正计时 + 周月年统计</sub></td>
</tr>
<tr>
<td align="center"><img src="docs/screenshots/electricity.png" width="240"><br><b>电费</b><br><sub>照明 / 空调双表计</sub></td>
<td align="center"><img src="docs/screenshots/card.png" width="240"><br><b>校园卡</b><br><sub>消费统计与流水</sub></td>
<td align="center"><img src="docs/screenshots/classroom.png" width="240"><br><b>教室占用</b><br><sub>按楼查空教室</sub></td>
</tr>
</table>

<details>
<summary>更多截图：学习统计、热力图、余额趋势、卡流水</summary>

<table>
<tr>
<td align="center" width="25%"><img src="docs/screenshots/focus_stats.png" width="200"><br><sub>学习统计</sub></td>
<td align="center" width="25%"><img src="docs/screenshots/focus_heatmap.png" width="200"><br><sub>学习热力图</sub></td>
<td align="center" width="25%"><img src="docs/screenshots/electricity_trend.png" width="200"><br><sub>电费余额趋势</sub></td>
<td align="center" width="25%"><img src="docs/screenshots/card_flow.png" width="200"><br><sub>校园卡流水</sub></td>
</tr>
</table>

</details>

> [!NOTE]
> 截图中的课程、教师、教室、房间号、金额等**全部是虚构的演示数据**，由 debug 构建的
> `DemoSeedReceiver` 灌入（`tools/shot-readme.sh` 自动截图），仅用于展示界面。


## 桌面小组件

不联网、只读本地数据，刷新时机由 AlarmManager 在上下课时刻驱动。

<table>
<tr>
<td align="center" width="30%"><img src="docs/screenshots/widgets/next_class.png" width="180"><br><b>下一节课</b>（2×2）</td>
<td align="center" width="70%"><img src="docs/screenshots/widgets/today_classes.png" width="400"><br><b>今明课表</b>（4×2）</td>
</tr>
<tr>
<td align="center" colspan="2"><img src="docs/screenshots/widgets/energy_card.png" width="400"><br><b>电量与校园卡</b>（4×2）</td>
</tr>
</table>

另有一个**一周课表**（4×5）组件：整周一列一天，样式跟随课表页配色，桌面直接看整周安排。


## 功能特性

| | 功能 | 说明 |
| :---: | --- | --- |
| **学习** | 课表 | 学期 / 教学周切换，表头带日期并高亮今天；冲突课程占位与按周显示选择；自定义日程可与教务课混排并提醒撞课；课程总览、背景图、格子密度可调 |
| | 课表日历导出 | 课程与自定义日程写入系统日历（或导出 `.ics`）；重复导入不产生重复事件，「移除已导入」只删本应用写入的日程；日期与课表网格同源 |
| | 考试安排 | 教务发布后列出已排定与待排定的考试，含考场与座位号；课表页按周提示，顶栏图标只在临考 7 天内出现 |
| | 今天 | 时间轴串起上课与专注，附宿舍电量、校园卡余额与今日消费 |
| | 课程与考试提醒 | 课程课前 1–60 分钟弹通知（默认 15）；考试提前一天 20:00 与考前 1 小时各提醒一次。只在本机课表缓存上算，不联网、无常驻服务 |
| | 学习记录 | 正计时 + 前台服务 + 常驻通知；科目与地点可中途切换；记录可补录、编辑、拆分、合并、撤销、导出 CSV；周 / 月 / 年统计与热力图 |
| | 教室占用 | 按楼筛选，每间教室哪几节有课（数据来自教务系统） |
| **生活** | 电费 | 照明 / 空调两套表计的余额、每日用量、电费估算、按日明细、余额趋势；内置 59 栋楼的房间表，也支持手动填 ID |
| | 校园卡 | 余额、日 / 周 / 月 / 年消费、流水明细与筛选 |
| | 图书馆座位 | 内嵌学校原版网页，用统一认证登录态换票后**免登录直达** |
| **工具** | 开发者模式 | 「更多」页页脚或关于页连点版本号 7 次开启；含 8 项接口自检与登录状态数据，关闭后完全隐藏 |


## 下载安装

到 [Releases](../../releases) 下载最新的 `ZZUPocket-<版本号>.apk`（当前为 `0.40.0`），
装到手机上即可，需要 **Android 12 / API 31 及以上**。

- 装在手机上会走系统的"未知来源应用"授权；Flyme / MIUI 这类系统还需要在
  「设置 → 应用 → 权限」里给文件管理器或浏览器放行"安装未知应用"。
- App 之间用同一套签名，所以**后续版本可以直接覆盖安装、数据不丢**。


## 首次使用

1. **登录** —— 更多 → 顶部账号条 / 登录页，走学校统一身份认证（CAS）。
   **App 不保存密码**，只保存加密后的登录令牌。首次登录会让手机上的「豫见郑大」下线一次
   （学校统一认证机制导致），之后不会；建议登录后到统一认证的「安全中心」把本设备设为可信设备，
   以后就不需要短信验证码了。

2. **设置宿舍房间号** —— 电费按房间号查，每个人不一样，所以没有默认值。进「更多 → 电费」，两条路：
   - **从学校账户读取**（省事）：读一次你账号当前绑定的房间直接填进来。
     **内置房间表里没有的楼栋（例如亿达学生公寓）只能这样设**。
   - **选校区 → 选楼栋 → 选房号**：内置房间表覆盖主校区、北校区、东校区、南校区、护理学院、
     洛阳校区六个区域（**房间号第一段就是校区**），选完自动带出照明与空调两套表计。

   <details>
   <summary>房间号为什么这么麻烦？点开看各楼栋的编号规律</summary>

   ⚠️ **房间号规律因楼而异 —— App 已经按每栋楼各算一套，不用你手抄**：

   - 照明和空调是**两套独立电表**，余额不能互抵，两个号都得对；
   - 「空调号 = 照明号加前导 8」只是**主校区的多数派**规律：荷园 2–9 号楼是
     **照明房号 + 一位住户序号**（`302` → `3021/3022/3023`，一间房每人一个空调户，
     界面会让你选自己是哪一个）；北校区 = 房号 + 楼号×1000、南校区同理、东校区是负偏移、
     护理学院 +8000。这些规律是**用照明/空调两侧的真实房号离线算好、覆盖率核过**的
     （见 `assets/rooms.json` 里的 `acRule`），运行时只套用，不再靠猜房号后缀；
   - 数据里**确实没有**对应关系的楼栋（如松园部分楼的 `2222`/`3333` 占位号）会如实说明，
     并建议改用「在线选房间」（那是学校服务器给的确切编号），而不是让你手抄；
   - 有些楼只有一套表（如留学生公寓），只填一路即可，不会一直提示"还没设置"。

   </details>

3. **离线可用** —— 课表、学习记录、电费历史都是本地数据，断网也能看；
   教室占用、图书馆、校园卡需要联网。

4. **课程与考试提醒（可选，默认关）** —— 在「更多 → 学习 → 课程与考试提醒」里打开。
   课程提醒可设提前分钟数；考试提醒固定两个时间点（前一天 20:00、考前 1 小时）。
   首次打开会引导两项权限：

   | 权限 | 用途 | 不给会怎样 |
   | --- | --- | --- |
   | 通知 | 弹提醒 | 提醒不会显示 |
   | 闹钟和提醒（`SCHEDULE_EXACT_ALARM`） | 让提醒准时弹出 | 仍可用，但系统省电时可能延后几分钟 |

   另外用了 `RECEIVE_BOOT_COMPLETED`，仅用于开机后重新排好下一节课的提醒。

5. **日历导出（可选）** —— 在「课程表设置 → 日历与导出」里把课程写进系统日历。
   需要授予**日历**权限；可以把课程写入任一系统日历，或让 App 自建一个本机日历。


## 隐私与边界

- **不保存密码**。登录只走学校统一身份认证，本机仅保存加密后的登录令牌；退出登录会清除。
- **数据只在本机**：课表、学习记录、电费采样、校园卡流水都存在本机数据库，
  **没有自建服务器，也不会上传**。卸载 App 会一并清掉。
- **日历导出是唯一例外**：开启后，课程信息会写入你选择的系统日历；若该日历带账号同步
  （如 Google / Exchange），会随该账号上传——这是日历本身的行为，App 不再经手。
  不开启则完全不涉及。
- **只读接口**：不做电费充值、不做校园卡转账、**不做自动抢座**；教室占用只显示"是否被占用"。
- **不采集**：没有统计 SDK、没有崩溃上报、没有广告；诊断日志只写本机，由用户主动导出。
- 仓库本身**不接收**任何把账号密码、令牌、个人房间号写进代码或文档的提交。


## 技术栈

| 方面 | 选型 |
| --- | --- |
| 语言 / UI | Kotlin 2.0 + Jetpack Compose + Material 3（含 Material You 动态取色与 8 套预设配色） |
| 依赖注入 | 手写容器（`core/AppGraph.kt`）—— 依赖不多，一个对象图足够 |
| 网络 | OkHttp + kotlinx.serialization（**不用 Retrofit**：接口少，且 CAS 登录的 POST 参数走 query string，裸 OkHttp 更直接） |
| 本地存储 | Room（课表 / 学习记录 / 电量采样 / 流水）、DataStore（偏好）、EncryptedSharedPreferences + Tink（令牌） |
| 后台 | WorkManager（每 4 小时采样一次电量）+ 前台服务（学习记录计时）+ AlarmManager（课程考试提醒与小组件刷新） |
| 桌面小组件 | AppWidgetProvider + RemoteViews + XML（**不用 Glance**，理由见 `docs/design/UI与登录设计.md` §2.6） |
| 后端 | **没有**。不经过任何自建中转服务器，账号凭据与数据只在设备和学校系统之间流动 |

<details>
<summary>项目结构</summary>

```
app/src/main/java/com/zzupocket/app/
├── core/            纯逻辑与基础设施：手动依赖容器 AppGraph、加密、HTTP 客户端、
│                    错误文案、课表文本、登录输入体检、学期过滤
├── data/
│   ├── auth/        CAS 统一身份认证（MFA / 短信 / 令牌刷新）
│   ├── calendar/    系统日历读写与 .ics 生成（课表导出）
│   ├── eas/         教务系统（课表、节次、教室占用）
│   ├── ecard/       一卡通（电费、校园卡流水）
│   ├── exam/        考试安排（待考列表、缓存）
│   ├── gms/         研究生课表（合成学期、周次对齐）
│   ├── lib/         图书馆（WebView 会话与原生记录）
│   ├── db/          Room 实体与 DAO
│   ├── prefs/       DataStore（界面偏好、学习记录偏好、登录冷却）+ 加密令牌
│   ├── room/        宿舍楼房间表（assets/rooms.json）
│   ├── repo/        Repository：把接口与本地库缝在一起
│   └── work/        定时采样电量（WorkManager）
├── domain/          纯数据模型与统计口径（课表、考试、日历事件、用电、学习记录、周次对齐）
├── focus/           学习记录计时引擎、通知、前台服务
├── reminder/        课程与考试提醒：计划计算、通知、AlarmManager 幕后唤醒与重排
└── ui/              Compose 界面：today / schedule / exam / focus / campus / library /
                     widget（桌面小组件）/ login / about / diag / theme / nav

app/src/main/res/    资源：布局（含 widget_* 小组件布局）、配色、字符串、预览图
app/src/debug/       仅 debug 构建：README 截图用的演示数据注入器
docs/                项目文档（设计推演、流程规范），见下方「文档」
tools/               开发脚本（应用图标渲染、README 截图、架构护栏）
```

</details>


## 构建

需要 JDK 17+（本项目实际用 JDK 21）。用 Gradle Wrapper 构建（无需预装 Gradle）：

```bash
./gradlew :app:assembleDebug      # 构建调试 APK
./gradlew :app:testDebugUnitTest  # 跑单元测试
./gradlew :app:lintDebug          # 跑 Lint
```

产出在 `app/build/outputs/apk/`。CI（`.github/workflows/ci.yml`）在 push 到 `main` 时自动跑单测 + Lint。


## 反馈与贡献

觉得好用欢迎点一颗 **Star ⭐**；遇到问题或有好想法，欢迎提 [Issue](../../issues) 或 Pull Request。

反馈 Bug 时建议带上：App 版本（更多 → 关于）、Android 系统版本、设备型号、复现步骤。
如果是接口失效，附上当时的报错文案会更快定位；接口问题也可以在
「开发者模式 → 开发者工具 → 接口自检」里跑一份自检报告附上。

各版本的更新内容见 [CHANGELOG.md](CHANGELOG.md) 或 [Releases](../../releases)。


## 文档

| 文档 | 内容 |
| --- | --- |
| [`docs/`](docs/README.md) | 文档索引 |
| [`docs/interfaces/`](docs/interfaces/) | 教务 EAS、研究生 GMS、一卡通、充电桩等接口逆向 |
| [`docs/design/`](docs/design/) | 可行性与开发方案、Android 接入设计、UI 与登录设计、功能与工具清单 |
| [`docs/process/`](docs/process/) | 发版规范、开发流程与阶段计划 |


## 致谢

接口协议（CAS 登录、教务 EAS、一卡通）参考 / 对齐了以下社区项目，均为 MIT 许可：

- [Illustar0/ZZU.Py](https://github.com/Illustar0/ZZU.Py) —— 豫见郑大的 Python API 封装（MIT）
- [Elykia093/ZZU-Electricity-Monitor](https://github.com/Elykia093/ZZU-Electricity-Monitor) ——
  宿舍电量监控（MIT）：**内置房间表（`assets/rooms.json`）由它的 `rooms/99.json` 精简而来**，
  定时采样节奏与低电量阈值也参考了它
- [rimrose/ZZU-Dorm-Electricity-Balance-Base](https://github.com/rimrose/ZZU-Dorm-Electricity-Balance-Base) ——
  宿舍用电记录（MIT）

桌面小组件的版式参考了 [拾光课程表](https://github.com/ShiGuangSchedule/shiguangschedule) 的实现思路
（Apache-2.0；只参考了设计，没有拷贝代码）。

## 许可证

[MIT](LICENSE) © 2026 3beuml
