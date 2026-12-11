#!/usr/bin/env bash
#
# 把 springai-code-tui-desktop 打成自包含桌面包（app-image，含 JRE）。
#
# 产物：springai-code-tui-desktop/target/dist/CodeTui.app（macOS）
#       springai-code-tui-desktop/target/dist/CodeTui/    （Linux，里面是可执行文件 CodeTui）
#
# 为什么需要这个脚本而不是一条 mvn 命令：jpackage 的输入目录要先备好主 jar 与全部依赖，
# 其中 code-tui 那个 jar 必须用刚构建的覆盖本地仓库里的旧版，否则打出来的程序缺最新改动，
# 运行时才报 NoSuchMethodError（详见 CONTRIBUTING.md 的「打桌面端可执行程序」）。
#
# 用法：
#   ./scripts/package-desktop.sh
#   ./scripts/package-desktop.sh --jdk /path/to/jdk-17 --mvn /path/to/mvn
#   ./scripts/package-desktop.sh --skip-build --force
#
set -euo pipefail

VERSION=""
MVN="${MVN:-mvn}"
JDK="${JAVA_HOME:-}"
SKIP_BUILD=0
FORCE=0

usage() {
    cat <<'EOF'
用法：package-desktop.sh [选项]

  -v, --version <版本>   应用版本号，默认读 springai-code-tui-desktop/pom.xml
      --mvn <路径>       mvn 可执行文件，默认用 PATH 上的 mvn
      --jdk <目录>       JDK 安装目录（含 bin/jpackage），默认用 JAVA_HOME，
                         未设置时退回 PATH 上的 jpackage（macOS 常见 /usr/bin/jpackage）
      --skip-build       跳过 Maven 构建，直接用现有 target 产物打包
      --force            发现 CodeTui 在运行时自动结束它（默认报错退出）
  -h, --help             显示本帮助
EOF
}

while [[ $# -gt 0 ]]; do
    case "$1" in
        -v|--version) VERSION="${2:-}"; shift 2 ;;
        --mvn)        MVN="${2:-}";     shift 2 ;;
        --jdk)        JDK="${2:-}";     shift 2 ;;
        --skip-build) SKIP_BUILD=1;     shift ;;
        --force)      FORCE=1;          shift ;;
        -h|--help)    usage; exit 0 ;;
        *) echo "未知参数：$1" >&2; usage; exit 2 ;;
    esac
done

fail() { echo "错误：$*" >&2; exit 1; }
step() { printf '\n==> %s\n' "$*"; }

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
REPO_ROOT="$(dirname "$SCRIPT_DIR")"
MODULE_DIR="$REPO_ROOT/springai-code-tui-desktop"
CORE_DIR="$REPO_ROOT/springai-code-tui"

[[ -f "$MODULE_DIR/pom.xml" ]] || fail "找不到桌面端模块：$MODULE_DIR（本脚本须放在仓库的 scripts/ 下）"

# Maven 的 -pl 按**当前目录**解析 reactor：从仓库外调用脚本时 cwd 不是仓库根，
# 就会报 "Could not find the selected project in the reactor"。
cd "$REPO_ROOT"

if [[ -z "$VERSION" ]]; then
    VERSION="$(sed -n 's:.*<version>[[:space:]]*\([^<[:space:]]*\)[[:space:]]*</version>.*:\1:p' \
        "$MODULE_DIR/pom.xml" | head -n 1)"
fi
[[ -n "$VERSION" ]] || fail "无法从 pom.xml 读取版本号，请用 --version 指定"

if [[ -z "$JDK" ]]; then
    if command -v jpackage >/dev/null 2>&1; then
        JDK="$(dirname "$(dirname "$(command -v jpackage)")")"
    fi
fi
[[ -n "$JDK" && -x "$JDK/bin/jpackage" ]] || \
    fail "找不到 jpackage。它随 JDK 17+ 提供（JRE 里没有）：export JAVA_HOME=<JDK 目录>，或用 --jdk 指定"

JPACKAGE="$JDK/bin/jpackage"

echo "仓库：$REPO_ROOT"
echo "版本：$VERSION"
echo "mvn ：$MVN"
echo "jdk ：$JPACKAGE"

# 正在运行的实例会锁住产物文件
if pgrep -x CodeTui >/dev/null 2>&1; then
    if [[ $FORCE -eq 1 ]]; then
        echo "结束正在运行的 CodeTui"
        pkill -x CodeTui || true
        sleep 2
    else
        fail "CodeTui 正在运行，它的文件被占用会导致打包失败。请先退出，或加 --force。"
    fi
fi

# ── 1. 构建 ───────────────────────────────────────────────────────────────
# 用 install 而不是 package：第 2 步的 dependency:copy-dependencies 是一次独立的 Maven
# 调用，reactor 不跨进程共享，它必须能从本地仓库解析到 springai-code-tui:<version>。
# 那个 artifact 从没发布过，不 install 的话 Maven 会去中央仓库找并失败。
if [[ $SKIP_BUILD -eq 0 ]]; then
    step "1/4 构建并安装到本地仓库（-am 顺带产出最新的 springai-code-tui.jar）"
    "$MVN" -q -pl springai-code-tui-desktop -am install -DskipTests
else
    step "1/4 跳过构建（--skip-build）"
fi

CORE_JAR="$CORE_DIR/target/springai-code-tui.jar"
DESKTOP_JAR="$MODULE_DIR/target/springai-code-tui-desktop-$VERSION.jar"
[[ -f "$CORE_JAR" ]]    || fail "缺少 $CORE_JAR，请去掉 --skip-build 重新构建"
[[ -f "$DESKTOP_JAR" ]] || fail "缺少 $DESKTOP_JAR，请去掉 --skip-build 重新构建"

# ── 2. 收集依赖 ───────────────────────────────────────────────────────────
step "2/4 收集运行期依赖到 target/dist/input"
INPUT_DIR="$MODULE_DIR/target/dist/input"
rm -rf "$INPUT_DIR"
# 依赖从本地仓库解析（第 1 步已 install）。加 -am 也没用：直接调用插件目标不会触发
# 依赖模块的 package 阶段，reactor 里的 code-tui 拿不出 artifact，照样回落到中央仓库。
# 这一步失败且传了 --skip-build 时，多半是本地仓库还没有该版本的 code-tui。
"$MVN" -q -pl springai-code-tui-desktop dependency:copy-dependencies \
    -DoutputDirectory=target/dist/input -DincludeScope=runtime

# ── 3. 覆盖 code-tui jar ──────────────────────────────────────────────────
# copy-dependencies 解析到的是本地仓库里的旧 jar。文件名必须保持仓库里的那个名字，
# 因为 desktop jar 的 MANIFEST Class-Path 按这个名字引用它。
step "3/4 放入主 jar 并用刚构建的 code-tui 覆盖旧版"
cp "$DESKTOP_JAR" "$INPUT_DIR/"
cp "$CORE_JAR" "$INPUT_DIR/springai-code-tui-$VERSION.jar"

# ── 4. jpackage ───────────────────────────────────────────────────────────
step "4/4 生成自包含镜像"
DIST_DIR="$MODULE_DIR/target/dist"
for stale in "$DIST_DIR/CodeTui" "$DIST_DIR/CodeTui.app"; do
    [[ -e "$stale" ]] && rm -rf "$stale"
done

# 图标：Linux 用 png；macOS 需要 .icns（本仓库未提供，跳过而不是传错格式让 jpackage 报错）
ICON_ARGS=()
case "$(uname -s)" in
    Darwin) ;;
    *) [[ -f "$MODULE_DIR/src/main/resources/desktop/app.png" ]] \
        && ICON_ARGS=(--icon "$MODULE_DIR/src/main/resources/desktop/app.png") ;;
esac

"$JPACKAGE" --type app-image --name CodeTui --app-version "$VERSION" \
    --input "$INPUT_DIR" \
    --main-jar "springai-code-tui-desktop-$VERSION.jar" \
    --main-class io.github.javaside.springai.codetui.desktop.DesktopMain \
    --dest "$DIST_DIR" --java-options "-Dfile.encoding=UTF-8" "${ICON_ARGS[@]}"

if [[ -d "$DIST_DIR/CodeTui.app" ]]; then
    TARGET="$DIST_DIR/CodeTui.app"
elif [[ -x "$DIST_DIR/CodeTui/bin/CodeTui" ]]; then
    TARGET="$DIST_DIR/CodeTui"
else
    fail "打包完成但找不到产物（$DIST_DIR）"
fi

printf '\n完成：%s\n' "$TARGET"
printf '体积：%s\n' "$(du -sh "$TARGET" | cut -f1)"
printf '\n提示：jpackage 只支持在目标平台上打包，Windows 需在 Windows 上执行（见 scripts/pack-desktop.ps1）。\n'
