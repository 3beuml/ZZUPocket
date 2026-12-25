#!/usr/bin/env bash
#
# ZZUPocket 发版脚本
#
# 用法：
#   ./scripts/release.sh 0.38.0
#   ./scripts/release.sh 1.0.0-rc1 --body-file docs/release-notes/1.0.0-rc1.md
#
# 自动完成：前置检查 → 单测 + lint → 构建 release → 打 tag + push → 建 Release + 传 APK。
# 规则详见 docs/process/发版规范.md。
#
# 前置约定（脚本会校验，不满足就停）：
#   - 版本号已在 app/build.gradle.kts 改好（versionCode 已 +1、versionName 已定）
#   - 工作区干净（无未提交改动）
#   - 上一个 tag 的 versionCode < 当前 versionCode（防回退/跳号）
#   - 单测与 lint 全绿
#   - GitHub PAT 在 C:/Work/.zzu_token.txt（Contents write 权限）
#   - versionName 带 -rcN 后缀时自动标记为 GitHub 预发布

set -euo pipefail

# ── 参数与路径 ──────────────────────────────────────────────
# 用法：
#   ./scripts/release.sh 0.40.0                      正文从 CHANGELOG 自动提炼
#   ./scripts/release.sh 0.40.0 --body-file 路径.md   正文用手写的文件
#
# 为什么要两种：自动提炼保证「CHANGELOG 改了 Release 不会忘记跟」，
# 但 major 版本或功能特别多的版本，往往需要一段叙述（为什么做这个版本、
# 迁移注意事项、已知问题），这类内容不在于「有哪些改动」，自动提炼表达不了。
# 所以默认自动，需要时用手写覆盖。
VERSION_NAME=""
BODY_FILE=""
while [[ $# -gt 0 ]]; do
  case "$1" in
    --body-file)
      [[ $# -ge 2 ]] || { echo "--body-file 后面要跟文件路径" >&2; exit 1; }
      BODY_FILE="$2"
      shift 2
      ;;
    --body-file=*)
      BODY_FILE="${1#--body-file=}"
      shift
      ;;
    -*)
      echo "未知参数: $1" >&2
      exit 1
      ;;
    *)
      if [[ -z "$VERSION_NAME" ]]; then
        VERSION_NAME="$1"
      else
        echo "多余的参数: $1" >&2
        exit 1
      fi
      shift
      ;;
  esac
done

if [[ -z "$VERSION_NAME" ]]; then
  echo "用法: ./scripts/release.sh <versionName> [--body-file <路径>]" >&2
  echo "  例如: ./scripts/release.sh 0.40.0" >&2
  echo "  例如: ./scripts/release.sh 1.0.0 --body-file docs/release-notes/1.0.0.md" >&2
  exit 1
fi
TAG_NAME="v${VERSION_NAME}"
IS_PRERELEASE="false"
if [[ "$VERSION_NAME" =~ -rc[0-9]+$ ]]; then
  IS_PRERELEASE="true"
fi

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

OWNER_REPO="3beuml/ZZUPocket"
TOKEN_FILE="C:/Work/.zzu_token.txt"
APK_SRC="app/build/outputs/apk/release/app-release.apk"
APK_NAME="ZZUPocket-${VERSION_NAME}.apk"

log()  { printf '\033[1;34m[release]\033[0m %s\n' "$*"; }
warn() { printf '\033[1;33m[release]\033[0m %s\n' "$*"; }
die()  { printf '\033[1;31m[release]\033[0m %s\n' "$*" >&2; exit 1; }

# ── 0. 前置检查 ──────────────────────────────────────────────
log "0/6 前置检查"

# 0.1 工作区干净
if ! git diff --quiet || ! git diff --cached --quiet; then
  die "工作区有未提交改动，请先 commit（版本号应在已提交状态）"
fi

# 0.2 当前在 main
CUR_BRANCH="$(git rev-parse --abbrev-ref HEAD)"
if [[ "$CUR_BRANCH" != "main" ]]; then
  warn "当前分支是 '$CUR_BRANCH'，不是 main；发版应基于 main。按 Ctrl-C 中断，或回车继续。"
  read -r _
fi

# 0.3 版本号单调递增校验（防回退/跳号）
cur_vc="$(grep -oE 'versionCode\s*=\s*[0-9]+' app/build.gradle.kts | grep -oE '[0-9]+')"
cur_vn="$(grep -oE 'versionName\s*=\s*"[^"]+"' app/build.gradle.kts | grep -oE '"[^"]+"' | tr -d '"')"
if [[ "$cur_vn" != "$VERSION_NAME" ]]; then
  warn "gradle 里 versionName='$cur_vn'，与传入的 '$VERSION_NAME' 不一致。请先改好版本号再跑。"
  die "版本名不一致，终止。"
fi

last_tag="$(git tag --sort=-creatordate | grep -E '^v[0-9]+\.[0-9]+\.[0-9]+$' | head -1 || true)"
if [[ -n "$last_tag" ]]; then
  last_vc="$(git show "$last_tag:app/build.gradle.kts" 2>/dev/null | grep -oE 'versionCode\s*=\s*[0-9]+' | grep -oE '[0-9]+' || echo 0)"
  if [[ "$cur_vc" -le "$last_vc" ]]; then
    die "versionCode $cur_vc 未大于上一正式版 $last_tag 的 $last_vc —— 版本号回退/未+1，终止。"
  fi
  log "versionCode $cur_vc > 上一版 $last_tag($last_vc)，通过。"
fi

# ── 1. 单测 + lint + detekt ───────────────────────────────────────────
log "1/6 单测 + lint + detekt"
./gradlew --console=plain :app:testDebugUnitTest :app:lintDebug :app:detekt

log "2/6 检查 lint 无 error"
LINT_TXT="app/build/intermediates/lint_intermediate_text_report/debug/lintReportDebug/lint-results-debug.txt"
if grep -qE "Error:" "$LINT_TXT"; then
  die "lint 存在 error，请先修复："
  grep -E "Error:" "$LINT_TXT" | head -20 >&2
fi

# ── 2. 构建 release ──────────────────────────────────────────
log "3/6 构建 release APK"
./gradlew --console=plain :app:assembleRelease
[[ -f "$APK_SRC" ]] || die "release APK 未产出：$APK_SRC"

# ── 3. 打 tag + push ─────────────────────────────────────────
log "4/6 打 tag $TAG_NAME 并推送"
if git tag --list | grep -qx "$TAG_NAME"; then
  warn "tag $TAG_NAME 已存在，跳过打 tag（如需重打请先手动删除）。"
else
  if [[ "$IS_PRERELEASE" == "true" ]]; then
    git tag -a "$TAG_NAME" -m "${VERSION_NAME} 预发布"
  else
    git tag -a "$TAG_NAME" -m "${VERSION_NAME} 正式版"
  fi
fi

push_retry() {
  local n
  for n in 1 2 3 4 5; do
    if git push "$@"; then return 0; fi
    warn "第 $n 次 push 失败，稍后重试…"
    sleep 2
  done
  return 1
}
push_retry origin main || die "push main 失败"
push_retry origin "$TAG_NAME" || die "push tag 失败"

# ── 4. 建 Release + 传 APK ───────────────────────────────────
log "5/6 建 GitHub Release 并上传 APK"
[[ -f "$TOKEN_FILE" ]] || die "未找到 PAT：$TOKEN_FILE（需 Contents write 权限）"
TOKEN="$(tr -d '\r\n' < "$TOKEN_FILE")"

# Release 正文：默认从 CHANGELOG.md 的对应条目里提炼**要点**，不整段照搬；
# 传了 --body-file 时用手写文件，完全覆盖自动提炼。
#
# 取舍：CHANGELOG 是完整账本（含技术细节、子项、内部重构）；Release 页是给用户看的，
# 只要「这一版带来什么 + 装之前要知道什么」。所以：
#   - 只取顶层 `- ` 条目（缩进的子项属于细节，不放进 Release）
#   - 跳过「内部」开头的条目（重构、测试数这类与用户无关）
#   - 升级提示（Room 迁移 / 数据保留）单独提到最前
if [[ -n "$BODY_FILE" ]]; then
  [[ -f "$BODY_FILE" ]] || die "正文文件不存在: $BODY_FILE"
  BODY="$(cat "$BODY_FILE")"
  [[ -n "${BODY// /}" ]] || die "正文文件是空的: $BODY_FILE"
  log "Release 正文来自手写文件: $BODY_FILE（${#BODY} 字符）"
else
  log "Release 正文从 CHANGELOG.md 自动提炼"
BODY="$(python - "$VERSION_NAME" CHANGELOG.md <<'PY'
import re
import sys

version, path = sys.argv[1], sys.argv[2]
try:
    text = open(path, encoding="utf-8").read()
except OSError:
    print(f"见 CHANGELOG.md 中「{version}」条目。")
    raise SystemExit

pattern = re.compile(
    r"^## " + re.escape(version) + r".*?$(.*?)(?=^## |\Z)",
    re.MULTILINE | re.DOTALL,
)
match = pattern.search(text)
section = match.group(1).strip() if match else ""
if not section:
    print(f"见 CHANGELOG.md 中「{version}」条目。")
    raise SystemExit

# 顶层条目：行首没有缩进的 `- `。子项（两个空格起）连同其续行一起跳过。
top_level = []
current = None
for line in section.splitlines():
    if re.match(r"^- ", line):
        if current:
            top_level.append(current)
        current = line[2:].strip()
    elif current and re.match(r"^  +\S", line):
        continue  # 子项 / 续行：Release 正文不要
    elif current and line.strip():
        current += " " + line.strip()
if current:
    top_level.append(current)

upgrade = next(
    (t for t in top_level
     if any(k in t for k in ("Room", "数据库", "数据保留", "覆盖安装"))),
    "",
)

# 「内部」条目写给维护者，升级提示已单独提前，两者都不进「本次更新」。
highlights = [t for t in top_level if not t.startswith("内部") and t != upgrade]

parts = ["> 下载下方 APK 直接覆盖安装（Android 12+），数据保留。"]
if upgrade:
    parts += ["", "**升级**：" + upgrade]
if highlights:
    parts += ["", "**本次更新**", ""]
    parts += ["- " + t for t in highlights]
print("\n".join(parts))
PY
)"
fi  # --body-file / 自动提炼

create_resp="$(curl -s -X POST "https://api.github.com/repos/${OWNER_REPO}/releases" \
  -H "Authorization: token ${TOKEN}" \
  -H "Accept: application/vnd.github+json" \
  -d "$(python -c 'import json,sys; print(json.dumps({"tag_name": sys.argv[1], "name": sys.argv[1], "body": sys.argv[2], "draft": False, "prerelease": sys.argv[3] == "true"}))' "$TAG_NAME" "$BODY" "$IS_PRERELEASE")")"

release_id="$(echo "$create_resp" | python -c 'import sys,json; print(json.load(sys.stdin).get("id",""))')"
[[ -n "$release_id" ]] || { echo "$create_resp" >&2; die "建 Release 失败"; }
log "Release 已建，id=$release_id"

log "6/6 上传 APK（含 state=uploaded 校验）"
upload_resp="$(curl -s -w '\n%{http_code}' -X POST \
  "https://uploads.github.com/repos/${OWNER_REPO}/releases/${release_id}/assets?name=${APK_NAME}" \
  -H "Authorization: token ${TOKEN}" \
  -H "Content-Type: application/vnd.android.package-archive" \
  -H "Accept: application/vnd.github+json" \
  --data-binary "@${APK_SRC}")"

http_code="$(echo "$upload_resp" | tail -1)"
body_json="$(echo "$upload_resp" | sed '$d')"

# 关键校验：必须 state=uploaded 且带 digest（历史上 state=starter 是空占位、下载 404）
state="$(echo "$body_json" | python -c 'import sys,json; d=json.load(sys.stdin); print(d.get("state",""))' 2>/dev/null || echo "")"
digest="$(echo "$body_json" | python -c 'import sys,json; d=json.load(sys.stdin); print(d.get("digest") or "")' 2>/dev/null || echo "")"

if [[ "$http_code" != "201" || "$state" != "uploaded" || -z "$digest" ]]; then
  echo "上传返回: HTTP $http_code, state=$state, digest=$digest" >&2
  echo "$body_json" >&2
  die "APK 上传未真正成功（判据：HTTP 201 + state=uploaded + 带 digest）。请删除 Release 里的空占位资产后重试。"
fi

log "完成 ✅"
log "Release 页: https://github.com/${OWNER_REPO}/releases/tag/${TAG_NAME}"
log "下载链接: https://github.com/${OWNER_REPO}/releases/download/${TAG_NAME}/${APK_NAME}"
if [[ "$IS_PRERELEASE" == "true" ]]; then
  log "预发布：GitHub Release 已标记 prerelease=true"
fi
