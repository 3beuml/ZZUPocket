#!/usr/bin/env bash
#
# 分层依赖护栏（阶段 0）：
# 检查 app 源码的依赖方向，禁止出现反向依赖。规则：
#   core   ← 不依赖任何业务层（可依赖 JDK/标准库）
#   domain ← 只依赖 core（纯领域模型，禁止依赖 data/ui）
#   data   ← 只依赖 core/domain（禁止依赖 ui）
#   ui     ← 可依赖 core/domain/data（最上层）
#
# 本脚本被 CI 调用（见 .github/workflows/ci.yml），也可本地手动运行：
#   bash tools/check-architecture.sh
#
# 返回 0 = 通过；返回 1 = 发现违规。

set -euo pipefail

SRC="app/src/main/java/com/zzupocket/app"

# 1) domain 禁止 import data / ui
domain_bad=$(
  grep -rnE "import com\.zzupocket\.app\.(data|ui)\." "$SRC/domain" 2>/dev/null || true
)

# 2) data 禁止 import ui
data_bad=$(
  grep -rnE "import com\.zzupocket\.app\.ui\." "$SRC/data" 2>/dev/null || true
)

# 3) core 禁止 import domain / data / ui
#    例外：AppGraph.kt 是手动依赖注入的组装根（composition root），其职责就是组装
#    各层实例，必然 import data/domain。它只是暂时住在 core 包，阶段 2 会移到顶层
#    com.zzupocket.app 或独立 di 包，届时删除此例外。
core_bad=$(
  grep -rnE "import com\.zzupocket\.app\.(domain|data|ui)\." "$SRC/core" 2>/dev/null \
    | grep -v "core/AppGraph.kt" || true
)

fail=0
if [[ -n "$domain_bad" ]]; then
  echo "❌ 架构违规：domain 层反向依赖了 data/ui ——"
  echo "$domain_bad"
  fail=1
fi
if [[ -n "$data_bad" ]]; then
  echo "❌ 架构违规：data 层反向依赖了 ui ——"
  echo "$data_bad"
  fail=1
fi
if [[ -n "$core_bad" ]]; then
  echo "❌ 架构违规：core 层反向依赖了 domain/data/ui ——"
  echo "$core_bad"
  fail=1
fi

if [[ $fail -eq 0 ]]; then
  echo "✅ 分层依赖方向检查通过（core → domain → data → ui 单向）"
fi

exit $fail
