#!/usr/bin/env bash
#
# 分层依赖护栏：
# 检查 app 源码的依赖方向，禁止出现反向依赖。规则：
#   core   ← 不依赖任何业务层（可依赖 JDK/标准库）
#   domain ← 只依赖 core（纯领域模型，禁止依赖 data/ui）
#   data   ← 只依赖 core/domain（禁止依赖 ui）
#   ui     ← 可依赖 core/domain/data（最上层），但**禁止 data.db / data.eas /
#            data.ecard / data.gms / data.lib / data.auth / data.repo / data.update**
#            这些内部实现细节之外的包，一律经 AppGraph 或 domain 模型收口。
#            data.widget 是小组件快照的**窄契约**：ui 只允许 import `WidgetSnapshot`
#            （纯数据模型，由 AppGraph.loadWidgetSnapshot() 产出）；builder / sources /
#            仓库实现类一律留在 data 层，ui 不准直连。
#
#   样式字面量只减不增：ui 里写死的颜色 / 透明度 / 阴影不许再新增，形态数值走 ui/theme/AppStyle.kt。
#
# 本脚本被 CI 调用（见 .github/workflows/ci.yml），也可本地手动运行：
#   bash tools/check-architecture.sh
#
# 返回 0 = 通过；返回 1 = 发现违规。
#
# ⚠️ 两条重要经验（2026-12 加固）：
#  1. 只 grep `^import` 会漏掉**全限定名**写法（`com.zzupocket.app.data.db.Xxx`）。
#     所以匹配的是包前缀本身，而不是 "import …"。当年就是靠全限定名把
#     `data.db.RoomSnapshotSummary` 藏在 ui 里，commit 标题却写着「已清零」。
#  2. 注释里的包名不该算违规（文档链接、历史说明会提到它们），所以先剥掉
#     `//` 与 `*` 开头的注释行。

set -euo pipefail

SRC="app/src/main/java/com/zzupocket/app"

# 去掉注释后再匹配：只保留代码行（行尾注释也一并剥掉）
# 注意先 tr -d '\r'：源码是 CRLF，不去掉的话 $ 锚点会被 \r 顶掉。
code_of() {
  grep -rnE "com\.zzupocket\.app\." "$1" 2>/dev/null \
    | tr -d '\r' \
    | grep -vE ':[0-9]+: *(//|\*)' \
    | sed -E 's://.*::' || true
}

# 1) domain 禁止依赖 data / ui
domain_bad=$(code_of "$SRC/domain" | grep -E "com\.zzupocket\.app\.(data|ui)\." || true)

# 2) data 禁止依赖 ui
data_bad=$(code_of "$SRC/data" | grep -E "com\.zzupocket\.app\.ui\." || true)

# 3) core 禁止依赖 domain / data / ui
core_bad=$(code_of "$SRC/core" | grep -E "com\.zzupocket\.app\.(domain|data|ui)\." || true)

# 4) ui 禁止直接依赖 data 的**内部实现包**（只允许 data.prefs 里的 *Store、data.widget 的 WidgetSnapshot）
#    这是 phase 3 + 模块化准备的成果：以前 ui 直连 Repository/Client/Entity，
#    改完全部经 AppGraph；配置模型（UiPrefs/主题枚举/FocusPrefs）也已下沉 domain，
#    所以 data.prefs 现在只该剩下真正碰 DataStore 的 *Store 类。
#
#    例外：
#    a) **Repository 的 import 与构造注入**是正当需求 —— androidTest 要注入隔离的
#       临时库/拦截器，必须能替换掉 AppGraph 里的真实单例。
#    b) **`*Store` 的构造注入**同理（UiPrefsStore/FocusPrefsStore/CardBalanceStore 等
#       是 data 层真实现，ui 的 ViewModel 需要它们来读写持久化状态）。
#       判据是「类名以 Store 结尾」而不是硬编码 PrefsStore —— 后者在新增
#       CardBalanceStore 时漏掉，逼得 ViewModel 里留一个 AppGraph 硬引用，
#       结果这个 VM 无法单测。
#    c) **`GradSchedulePort` / `GradScheduleGateway`**（旧名 `GmsScheduleGateway`）：
#       研究生课表的可替换边界。给课表页的窄口子是 `GradScheduleGateway`（端口 + DTO→领域映射），
#       `ScheduleViewModel` 只注入它；`TodayTimetable` / 诊断页只依赖更窄的 `GradSchedulePort`。
#       返回值含 `GmsClient.TermDto / WeekEntry` 两个 data.gms 的规范化记录，所以接口只能放
#       data.gms；ui 只 import 边界接口（字段靠类型推断访问，不 import 任何 DTO）。
#       换代时只替换端口实现类 + AppGraph.kt 的绑定（见下面第 3 条护栏）。
#    d) **`data.widget.WidgetSnapshot`**：小组件路线图②的快照模型（纯数据，只依赖 domain）。
#       4 个 widget Renderer 只读快照、不碰 Repository；快照由 AppGraph.loadWidgetSnapshot()
#       经 WidgetSnapshotBuilder 产出，ui 不 import builder/sources。只放行这一个类型，
#       将来 widget 数据模型加类型必须回来显式扩白名单，避免 data.widget 变成新后门。
#    但 Entity / DTO / Client / UpdateCenter 等实现细节仍一律禁止。
ui_bad=$(code_of "$SRC/ui" \
  | grep -E "com\.zzupocket\.app\.data\.(db|eas|ecard|gms|lib|auth|repo|update|room|charge|work|prefs|widget)\." \
  | grep -vE "import com\.zzupocket\.app\.data\.repo\.\w+Repository$" \
  | grep -vE "private val \w+: \w+Repository" \
  | grep -vE "import com\.zzupocket\.app\.data\.prefs\.\w+Store$" \
  | grep -vE "private val \w+: \w+Store" \
  | grep -vE "import com\.zzupocket\.app\.data\.gms\.(GradSchedulePort|GradScheduleGateway|GmsScheduleGateway)$" \
  | grep -vE "private val \w+: (GradSchedulePort|GradScheduleGateway|GmsScheduleGateway)" \
  | grep -vE "import com\.zzupocket\.app\.data\.widget\.WidgetSnapshot$" \
  || true)

#
# 2) src/main 禁止裸 Log.*，必须走 AppLog
#
# 为什么：Log.* 只进 logcat，用户导出诊断日志时拿不到。而用户报障时真正需要的
# 证据（CAS 跳转、网关拦截、GMS 探测）恰好都在这些调用里 —— 「失败可解释」的
# 承诺就断在这一步。
#
# AppLog 的规则：w/e 落盘、d/i 只 logcat（过程日志全落盘会淹没关键事件，
# 512KB 的滚动窗口几天就满）。所以这里只禁裸 Log，不要求把每一条都改成落盘。
#
# 例外：
#  a) AppLog / RollingLog / CrashCapture 自身 —— 它们就是日志出口的实现；
#  b) **诊断工具**（*Probe.kt / DiagReportSink / GmsProbeDialog / WebViewVhFix）——
#     它们的输出是给"用户此刻在开发者工具里看"的现场信息，不是事后回溯的事件。
#     这些调用往往一次自检就写几十上百条（例如 GmsProbe 把整段原始响应打出来），
#     落盘会把真正的关键事件挤掉，反而降低日志价值。所以豁免，保持只进 logcat。
#  c) 注入进 WebView 的 JavaScript 字符串里的 console.log（不是 Kotlin 调用）——
#     grep 只认 Kotlin 的 `Log.x(` 形式，JS 的 `console.log(` 不会命中。
log_bad=$(grep -rnE '\bLog\.(v|d|i|w|e)\(' "$SRC" --include='*.kt' 2>/dev/null \
  | grep -vE '/core/log/(AppLog|RollingLog|CrashCapture)\.kt:' \
  | grep -vE '/(data/(eas/RoomProbe|ecard/EcardProbe|lib/(LibProbe|LibRecordsProbe))|ui/diag/(DiagReportSink|GmsProbeDialog)|ui/web/WebViewVhFix)\.kt:' \
  || true)

#
# 5) 小组件 Renderer 只读快照、不碰 Repository（路线图②的验收边界）
#
# 真正画 RemoteViews 的 4 个 provider 文件（NextClass / TodayClasses / WeekClasses / EnergyCard）
# 只允许接收 `WidgetSnapshot` 并调用纯映射/纯计划函数；不得引用 AppGraph / 旧 WidgetData /
# 任何 Repository。取数与快照构建在 `data/widget`，刷新编排在 `ui/widget/Widgets.kt`（协调者），
# 边界才不会随时间又退化成"每个组件各自查库"。
#
# 去注释后再匹配（与 code_of 同一口径），注释里提到历史实现不算违规。
render_bad=$(grep -nE '\b(AppGraph|WidgetData|Repository)\b' \
  "$SRC/ui/widget/"{NextClassWidget,TodayClassesWidget,WeekClassesWidget,EnergyCardWidget}.kt 2>/dev/null \
  | tr -d '\r' \
  | grep -vE ':[0-9]+: *(//|\*)' \
  | sed -E 's://.*::' || true)

# 3) 研究生课表的可替换边界（GradSchedulePort）：
#    南软 2025-12 中标、合同 180 天 → 2026 年内 gmsstu 有换代风险，验收是「换实现只改 1 个文件」。
#    规则：gms 的协议/解析/映射/周次反推实现类只能出现在 data/gms/ 内部，以及组装根
#    AppGraph.kt 的唯一绑定点；其他文件（TodayTimetable、ScheduleRepository、
#    ScheduleViewModel、诊断页、日历导出…）只许经 GradSchedulePort / GradScheduleGateway
#    与 domain.ScheduleSources 的常量使用研究生课表。
#    注意：GmsProbe / GmsProbeDialog 是独立的开发期接口自检工具（不进课表数据链路），
#    不在本规则范围内；`GmsProbe` 这个名字也是 AppGraph 上的探针属性，故不列入名单。
gms_impl_bad=$(grep -rnE '\b(GmsScheduleSource|GmsScheduleMapper|GmsClient|GmsWeekAlign|GmsCookieJar|GmsCookie|GmsScheduleParser|GmsRedact|DefaultGradSchedulePort|GmsSourcePort|DefaultGmsScheduleGateway)\b' "$SRC" --include='*.kt' 2>/dev/null \
  | tr -d '\r' \
  | grep -vE "^$SRC/data/gms/" \
  | grep -vE "^$SRC/AppGraph\.kt:" \
  | grep -vE ':[0-9]+: *(//|\*)' \
  | sed -E 's://.*::' \
  | grep -vE ':[0-9]+: *\*' \
  || true)

fail=0
report() { # $1=标题 $2=内容
  if [[ -n "$2" ]]; then
    echo "❌ $1"
    echo "$2"
    fail=1
  fi
}

report "架构违规：domain 层反向依赖了 data/ui ——" "$domain_bad"
report "架构违规：data 层反向依赖了 ui ——" "$data_bad"
#
# 7) 样式字面量只减不增（风格系统的地基，2026-12-20）
#
# 圆角、透明度、描边、阴影这些"形态"决定以后统一走 ui/theme/AppStyle.kt 的 tokens：
# 基础容器（GlassCard / FloatingDock）读 tokens，功能页面只用 MaterialTheme 和组件。
# 现有页面里还散着一批写死的值（课表、图书馆、时间轴…），一次全换风险大、也看不出差别，
# 所以这里只守"不要再新增"：每清掉一处，就把下面的基线减一。
#
# 匹配代码行（先去掉注释）里的：颜色字面量、纯白纯黑、透明度覆写、阴影。
# 例外是"本来就该写数值"的地方：tokens 本身与两个基础容器、配色算法、壁纸图层（给图片加遮罩）。
# 路径分隔符在 Windows 上可能是反斜杠，所以匹配时两种都认。
STYLE_ALLOW='ui[\\/](theme[\\/](AppStyle|AppTokens|AppSemanticColors|AppSurfaceColors|AppScheduleColors|AppOverlayColors|AppPlanColors|MaterialYouScheme)|components[\\/](GlassCard|FloatingDock)|schedule[\\/]WallpaperLayers)\.kt:'
STYLE_BASELINE=0
style_hits=$(grep -rnE 'Color\(0x|Color\.(White|Black)|\.copy\(alpha|\.shadow\(' "$SRC/ui" --include='*.kt' 2>/dev/null \
  | tr -d '\r' \
  | grep -vE ':[0-9]+: *(//|\*)' \
  | sed -E 's://.*::' \
  | grep -vE "$STYLE_ALLOW" \
  || true)
style_count=$(printf '%s\n' "$style_hits" | grep -c . || true)
style_extra=""
if [[ $style_count -gt $STYLE_BASELINE ]]; then
  style_extra="现有 $style_count 处、基线 $STYLE_BASELINE 处。新增的形态数值请写进 ui/theme/AppStyle.kt，或先把旧的那处换成 tokens：
$style_hits"
fi

report "架构违规：core 层反向依赖了 data/ui ——" "$core_bad"
report "架构违规：ui 层直连了 data 的内部实现包（应经 AppGraph 或 domain 模型）——" "$ui_bad"
report "日志违规：src/main 出现裸 Log.*（只进 logcat，用户导不出）—— 改用 AppLog" "$log_bad"
report "小组件渲染违规：Renderer 直连 AppGraph/Repository/旧 WidgetData（应只读 WidgetSnapshot）——" "$render_bad"
report "架构违规：研究生课表 gms 实现细节泄漏到边界外（应只经 GradSchedulePort / 领域常量）——" "$gms_impl_bad"
report "样式字面量新增了 ——" "$style_extra"

if [[ $fail -eq 0 ]]; then
  echo "✅ 分层依赖方向检查通过（core → domain → data → ui 单向，ui 不碰 data 实现包）"
  echo "✅ 日志出口检查通过（业务日志统一走 AppLog）"
  echo "✅ 小组件渲染边界检查通过（4 个 Renderer 只读 WidgetSnapshot，不碰 Repository）"
  echo "✅ 研究生课表可替换边界检查通过（gms 实现只在 data/gms 与 AppGraph 绑定点）"
  echo "✅ 样式字面量未新增（$style_count/$STYLE_BASELINE，只减不增）"
fi

exit $fail
