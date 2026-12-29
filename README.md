<div align="center">

<img src="docs/assets/icon-light.png" width="104" alt="浅色模式图标">&nbsp;&nbsp;&nbsp;<img src="docs/assets/icon-dark.png" width="104" alt="深色模式图标">

# ZZUPocket

郑州大学校园助手：课表、考试、电费、校园卡、学习记录，外加四个桌面小组件

[![License](https://img.shields.io/github/license/3beuml/ZZUPocket.svg?style=flat)](LICENSE)
[![Release](https://img.shields.io/github/v/release/3beuml/ZZUPocket?style=flat&label=release)](../../releases)
[![Android](https://img.shields.io/badge/Android-12%2B-3ddc84?style=flat&logo=android&logoColor=white)](#下载安装)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.0-7f52ff?style=flat&logo=kotlin&logoColor=white)](#技术栈)
[![CI](https://github.com/3beuml/ZZUPocket/actions/workflows/ci.yml/badge.svg?branch=main)](../../actions/workflows/ci.yml)

**[下载 APK](../../releases/latest)** · [功能](#功能特性) · [隐私](#隐私与边界) · [反馈](../../issues)

</div>

> [!WARNING]
> 非官方的学生个人项目，与郑州大学无隶属关系。接口来自公开网页的协议整理与社区项目经验，
> 随时可能失效或被学校调整。账户、教务等事项请以学校官方平台为准。

## 目录

[界面预览](#界面预览) · [桌面小组件](#桌面小组件) · [功能特性](#功能特性) · [下载安装](#下载安装) ·
[首次使用](#首次使用) · [隐私与边界](#隐私与边界) · [技术栈](#技术栈) · [构建](#构建) ·
[反馈与贡献](#反馈与贡献) · [文档](#文档) · [致谢](#致谢)


## 界面预览

<table>
<tr>
<td align="center" width="33%"><img src="docs/screenshots/today.png" width="240"><br><b>今天</b><br><sub>时间轴：课程、日程与余额摘要</sub></td>
<td align="center" width="33%"><img src="docs/screenshots/schedule.png" width="240"><br><b>课表</b><br><sub>冲突占位 · 自定义日程混排</sub></td>
<td align="center" width="33%"><img src="docs/screenshots/focus.png" width="240"><br><b>学习记录</b><br><sub>正计时 + 周期统计与热力图</sub></td>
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
> 截图里的课程、教师、教室、房间号、金额都是虚构的演示数据，由 debug 构建的
> `DemoSeedReceiver` 灌入（`tools/shot-readme.sh` 自动截图），仅用于展示界面。


## 桌面小组件

数据都在本机，不联网；上下课时刻由 AlarmManager 唤醒刷新。

<table>
<tr>
<td align="center" width="30%"><img src="docs/screenshots/widgets/next_class.png" width="180"><br><b>下一节课</b>（2×2）</td>
<td align="center" width="70%"><img src="docs/screenshots/widgets/today_classes.png" width="400"><br><b>今明课表</b>（4×2）</td>
</tr>
<tr>
<td align="center" colspan="2"><img src="docs/screenshots/widgets/energy_card.png" width="400"><br><b>电量与校园卡</b>（4×2）</td>
</tr>
</table>

另有一个**一周课表**（4×5）：整周排在一屏，配色跟课表页走。


## 功能特性

| | 功能 | 说明 |
| :---: | --- | --- |
| **学习** | 课表 | 学期 / 教学周切换，表头带日期、高亮今天；撞课占位、按周选择显示哪门；自定义日程与教务课混排；课程总览、背景图、格子密度可调 |
| | 日历导出 | 课程和日程写进系统日历（或导出 `.ics`）；重复导入不会重复，移除时只删本应用写入的 |
| | 考试安排 | 列出已排定与待排定的考试，含考场座位号；本周有考试时课表页出横条，临考 7 天内顶栏出图标 |
| | 今天 | 时间轴只画课程与日程，顶部显示今日学习摘要；另有电费与校园卡余额 |
| | 提醒 | 课前 1–60 分钟弹通知（默认 15）；考试提醒两个时间点都可调：考前一天（默认 20:00）和考前提前量（1–180 分钟，默认 60）。全在本机算，不联网 |
| | 闹铃 | 按当天最早一节课叫起床，五档独立开关（第 1-2 / 3-4 / 5-6 / 7-8 / 9-10 节）。默认时刻按你的课表算：该时段第一节课前 30 分钟，点一下可改任意固定时刻。考试日可单独设提前量（0–180 分钟） |
| | 上课免打扰 / 静音 | 课程时段自动开勿扰，或切到静音（不振动），下课还原；相邻课（课间 25 分钟内）算一整段，不会课间反复切换。你中途手动改过状态，这一节就不再干预 |
| | 明日预告 | 每晚固定时刻（默认 22:00，可调）推一条通知，提示次日第一节课的课名、时间、地点。默认关 |
| | 学习记录 | 正计时 + 常驻通知；记录可补录、拆分、合并、撤销、导出 CSV；日 / 周 / 月 / 年 / 全部 / 自定周期统计，学科环形图、每日柱状图、明细表与热力图 |
| | 学习记录备份 | 设置 → 应用 → 学习记录备份：导出本地版本化 JSON；恢复前自动在本机留快照（最多 5 份），可回滚 |
| | 教室占用 | 按楼看每间教室哪几节有课；点教室号记一次到访，「我的空教室」统计常去的教室与楼栋 |
| **生活** | 电费 | 照明 / 空调两套表计：余额、每日用量、能用几天、余额趋势；内置 59 栋楼的房间表，也可以手动填 ID |
| | 校园卡 | 余额、消费统计、流水筛选 |
| | 图书馆 | 内嵌学校原版网页，统一认证换票后免登录直达；预约记录逐页拉全历史，含「在馆习惯」（常去时段、星期分布、常去区域）与在馆时长热力图 |
| **工具** | 检测更新 | 支持「正式版 / 预发布」双通道（默认正式版，正式版通道不会提示 RC）；预发布通道可提前收到候选版 |
| | 反馈与诊断 | 设置 → 应用 → 反馈与诊断：导出诊断日志、复制环境信息、去 GitHub 新建反馈；日志只在本机、导出前已脱敏 |
| | 开发者模式 | 连点版本号 7 次开启；含接口自检、小组件几何、退出开发者模式，关闭后隐藏 |


## 下载安装

到 [Releases](../../releases) 下载最新版 `ZZUPocket-<版本号>.apk`，
需要 **Android 12 及以上**。

- 系统会提示"未知来源应用"；Flyme / MIUI 还要到「设置 → 应用 → 权限」里
  给浏览器或文件管理器放行安装。
- 各版本签名一致，直接覆盖安装，数据不丢。


## 首次使用

1. **登录** —— 设置 → 顶部账号条，走学校统一身份认证（CAS）。
   为在校园网安全网关过期后自动恢复访问，登录时会把统一认证的账号与密码**加密保存在本机**
   （不进系统备份/换机迁移，退出登录即清除）；此外只存加密后的令牌。首次登录会把手机上的「豫见郑大」挤下线一次
   （学校认证机制如此），之后不会；建议登录后到统一认证「安全中心」把本设备设为可信设备，
   以后不用再收短信验证码。

2. **设置宿舍房间号** —— 电费按房间号查，每个人不一样。进「电费」页（首页的电量卡，或首页功能宫格里的「电费」），点右上角齿轮，两条路：
   - **从学校账户读取**：读一次你账号绑定的房间直接填进来。
     内置房间表里没有的楼栋（如亿达学生公寓）只能这样设。
   - **选校区 → 楼栋 → 房号**：内置房间表覆盖主校区、北校区、东校区、南校区、
     护理学院、洛阳校区（房间号第一段就是校区），选完自动带出两套表计。

   <details>
   <summary>房间号为什么这么麻烦？点开看各楼栋的编号规律</summary>

   ⚠️ **房间号规律因楼而异 —— App 已经按每栋楼各算好一套，不用手抄**：

   - 照明和空调是两套独立电表，余额不能互抵，两个号都得对；
   - 「空调号 = 照明号加前导 8」只是主校区的多数派规律：荷园 2–9 号楼是
     照明房号 + 一位住户序号（`302` → `3021/3022/3023`，一间房每人一个空调户，
     界面会让你选自己是哪一个）；北校区 = 房号 + 楼号×1000，南校区同理，
     东校区是负偏移，护理学院 +8000。这些规律是用两侧真实房号离线算好、核过覆盖率的
     （见 `assets/rooms.json` 的 `acRule`），运行时直接套用；
   - 确实没有对应关系的楼栋（如松园部分楼的 `2222`/`3333` 占位号）会如实说明，
     建议改用「在线选房间」——那是学校服务器给的确切编号；
   - 有些楼只有一套表（如留学生公寓），只填一路即可。

   </details>

3. **离线可用** —— 课表、学习记录、电费历史都在本机，断网也能看；
   教室占用、图书馆、校园卡需要联网。

4. **提醒（可选，默认关）** —— 在「设置 → 通知与提醒 → 课程与考试提醒」里打开。
   课程提醒可设提前分钟数；考试提醒可设考前一天的时刻（默认 20:00）与考前提前量（默认 60 分钟）。
   首次打开会引导两项权限：

   | 权限 | 用途 | 不给会怎样 |
   | --- | --- | --- |
   | 通知 | 弹提醒 | 提醒不显示 |
   | 闹钟和提醒（`SCHEDULE_EXACT_ALARM`） | 让提醒准时弹 | 仍可用，省电时可能晚几分钟 |
   | 勿扰访问（`ACCESS_NOTIFICATION_POLICY`） | 上课自动免打扰 / 上课静音 | 只影响这两个功能，其余正常 |

   另外用了 `RECEIVE_BOOT_COMPLETED`，开机后重排提醒用的。

   「勿扰访问」是系统设置里的**特殊权限**，需要手动授予（点开关时会跳到设置页）；
   不给只影响上课免打扰与上课静音。国产 ROM 对它的支持不一，若开关打开后勿扰仍不生效，
   多半是机型限制——应用不会因此崩溃，也不会把手机卡在勿扰里（开机与启动时都会对账还原）。

5. **日历导出（可选）** —— 在「课程表设置 → 日历与导出」里把课程写进系统日历。
   要授予**日历**权限；可以写进任一系统日历，或让 App 自建一个本机日历。


## 隐私与边界

- **密码只加密存在本机，用于网关自动续期**。登录走学校统一身份认证；为在校园网安全网关过期后自动恢复访问，
  登录时会把统一认证账号与密码加密保存在 `EncryptedSharedPreferences`（不进系统备份/换机迁移，退出登录即清除），
  其余只保存加密令牌。不上传到任何服务器。
- **数据只在本机**：课表、学习记录、电费采样、校园卡流水都存本机数据库，
  没有自建服务器，也不上传。卸载即清除。
- **唯一的例外是日历导出**：开启后课程会写进你选的系统日历；如果那个日历带账号同步
  （如 Google / Exchange），会随账号上传——那是日历自己的行为，App 不再经手。
  不开启就完全不涉及。
- **只读接口**：不充值、不转账、不自动抢座；教室占用只显示"是否被占用"。
- **「在馆习惯」「我的空教室」只在本机计算**：由预约记录 / 到访记录聚合，不上传。
- **不采集**：没有统计 SDK、崩溃上报、广告；诊断日志只在本机，用户主动导出。
- **诊断日志只在本机**：崩溃与关键事件（接口失败、闹钟/免打扰触发等）写在应用私有目录，
  不联网、不上报。写盘前已脱敏：令牌、cookie、`Authorization`、学号、手机号都会被抹掉。
  需要排障时在「设置 → 应用 → 反馈与诊断」里主动导出，导出走系统分享面板，你自己选择发给谁。
- 不接收任何把账号密码、令牌、个人房间号写进代码或文档的提交。


## 技术栈

| 方面 | 选型 |
| --- | --- |
| 语言 / UI | Kotlin 2.0 + Jetpack Compose + Material 3（Material You 动态取色 + 8 套预设配色） |
| 依赖注入 | 手写容器（`core/AppGraph.kt`）——依赖不多，一个对象图够用 |
| 网络 | OkHttp + kotlinx.serialization。不用 Retrofit：接口少，且 CAS 登录的参数走 query string，裸 OkHttp 更直接 |
| 本地存储 | Room（课表 / 学习记录 / 电量采样 / 流水）、DataStore（偏好）、EncryptedSharedPreferences + Tink（令牌、网关自动认证凭据） |
| 后台 | WorkManager（每 4 小时采样电量）+ 前台服务（学习计时）+ AlarmManager（提醒与小组件刷新） |
| 桌面小组件 | AppWidgetProvider + RemoteViews + XML。不用 Glance，理由见 `docs/design/UI与登录设计.md` §2.6 |
| 后端 | 没有。数据只在设备和学校系统之间流动 |

<details>
<summary>项目结构</summary>

```
app/src/main/java/com/zzupocket/app/
├── automation/      上课免打扰 / 上课静音 / 起床闹钟 / 考试日闹铃的排程与控制
├── core/            纯逻辑与基础设施：手动依赖容器 AppGraph、加密、HTTP 客户端、
│                    统一失败呈现、日志、课表文本、登录输入体检、学期过滤
├── data/
│   ├── ai/          AI 摘要（OpenAI 兼容配置与客户端）
│   ├── auth/        CAS 统一身份认证（MFA / 短信 / 令牌刷新）
│   ├── calendar/    系统日历读写与 .ics 生成（课表导出）
│   ├── eas/         教务系统（课表、节次、教室占用）
│   ├── ecard/       一卡通（电费、校园卡流水）
│   ├── exam/        考试安排（待考列表、缓存）
│   ├── gms/         研究生课表（合成学期、周次对齐）
│   ├── lib/         图书馆（WebView 会话与原生记录）
│   ├── news/        校园资讯抓取、解析与本地快照
│   ├── db/          Room 实体与 DAO
│   ├── prefs/       DataStore（界面偏好、学习记录偏好、登录冷却）+ 加密令牌
│   ├── room/        宿舍楼房间表（assets/rooms.json）
│   ├── repo/        Repository：把接口与本地库缝在一起
│   ├── update/      检测更新（GitHub Releases 读取与通道选择）
│   ├── widget/      小组件数据快照（按域超时降级）
│   └── work/        定时采样电量（WorkManager）
├── domain/          纯数据模型与统计口径（课表、考试、日历事件、用电、学习记录、周次对齐）
├── focus/           学习记录计时引擎、通知、前台服务
├── reminder/        课程与考试提醒：计划计算、通知、AlarmManager 幕后唤醒与重排
└── ui/              Compose 界面：today / schedule / exam / focus / news / campus / library /
                     settings / widget（桌面小组件）/ login / about / diag / theme / nav

app/src/main/res/    资源：布局（含 widget_* 小组件布局）、配色、字符串、预览图
app/src/debug/       仅 debug 构建：README 截图用的演示数据注入器
docs/                项目文档（设计推演、流程规范），见下方「文档」
tools/               开发脚本（应用图标渲染、README 截图、架构护栏）
scripts/             发版脚本（release.sh）
```

</details>


## 构建

需要 JDK 17+（本项目实际用 JDK 21）。用 Gradle Wrapper 构建（无需预装 Gradle）：

```bash
./gradlew :app:assembleDebug      # 构建调试 APK
./gradlew :app:testDebugUnitTest  # 跑单元测试
./gradlew :app:lintDebug          # 跑 Lint
./gradlew :app:detekt             # 静态分析（detekt，基线见 app/detekt-baseline.xml）
```

产出在 `app/build/outputs/apk/`。CI（`.github/workflows/ci.yml`）在 push 到 `main` 时自动跑单测 + Lint + detekt。`detekt` 只拦**新增**告警：存量已冻结在 baseline 里。


## 反馈与贡献

觉得好用欢迎点颗 **Star ⭐**；遇到问题或有好想法，欢迎提 [Issue](../../issues) 或 PR。

报 Bug 时带上：App 版本（设置 → 应用 → 关于）、Android 版本、机型、复现步骤。
「设置 → 应用 → 反馈与诊断」里可以一键「复制环境信息」和「去 GitHub 新建反馈」，
也可以导出诊断日志一起附上（日志已脱敏，只在本机）。接口失效的话请附上报错文案。

各版本的更新内容见 [CHANGELOG.md](CHANGELOG.md) 或 [Releases](../../releases)。


## 文档

| 文档 | 内容 |
| --- | --- |
| [`docs/`](docs/README.md) | 文档索引 |
| [`docs/interfaces/`](docs/interfaces/) | 公开数据源与第三方服务的功能说明（资讯源、AI 提供商、图书馆 WebView）；接口逆向细节按隐私规则不入库 |
| [`docs/design/`](docs/design/) | 可行性与开发方案、Android 接入设计、UI 与登录设计、功能与工具清单 |
| [`docs/process/`](docs/process/) | 发版规范、开发流程与阶段计划 |


## 致谢

接口协议（CAS 登录、教务 EAS、一卡通）参考 / 对齐了以下社区项目，均为 MIT 许可：

- [Illustar0/ZZU.Py](https://github.com/Illustar0/ZZU.Py) —— 豫见郑大的 Python API 封装
- [Elykia093/ZZU-Electricity-Monitor](https://github.com/Elykia093/ZZU-Electricity-Monitor) ——
  宿舍电量监控。内置房间表（`assets/rooms.json`）由它的 `rooms/99.json` 精简而来，
  采样节奏与低电量阈值也参考了它
- [rimrose/ZZU-Dorm-Electricity-Balance-Base](https://github.com/rimrose/ZZU-Dorm-Electricity-Balance-Base) ——
  宿舍用电记录

桌面小组件的版式参考了 [拾光课程表](https://github.com/ShiGuangSchedule/shiguangschedule)
的实现思路（Apache-2.0；只参考设计，没有拷贝代码）。

### 贡献者

感谢所有让这个项目变得更好的人。

<a href="https://github.com/3beuml/ZZUPocket/graphs/contributors">
  <img src="https://contrib.rocks/image?repo=3beuml/ZZUPocket" alt="贡献者" />
</a>

## 许可证

[MIT](LICENSE) © 2026 3beuml
