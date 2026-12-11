<#
.SYNOPSIS
    把 springai-code-tui-desktop 打成自包含的 Windows 绿色包（app-image，含 JRE）。

.DESCRIPTION
    产物：springai-code-tui-desktop/target/dist/CodeTui/CodeTui.exe
    分发时整个 CodeTui 目录一起拷走——exe 只是启动器，依赖与 JRE 在子目录里。

    为什么需要这个脚本而不是一条 mvn 命令：jpackage 的输入目录要先备好主 jar 与全部依赖，
    其中 code-tui 那个 jar 必须用**刚构建的**覆盖本地仓库里的旧版，否则打出来的程序缺最新改动，
    运行时才报 NoSuchMethodError（详见 CONTRIBUTING.md 的「打桌面端可执行程序」）。

    前置条件只有两条，缺哪个就报错让你自己去配，脚本不猜路径：
      · mvn 在 PATH 上
      · JAVA_HOME 指向 JDK 17+（jpackage 随完整 JDK 提供，JRE 里没有）
    与 scripts/package-desktop.sh 同一套入口约定：mvn 走 PATH、JDK 优先 JAVA_HOME。

.PARAMETER Version
    应用版本号，默认从 springai-code-tui-desktop/pom.xml 的 parent version 读取。


.PARAMETER Mvn
    临时覆盖 mvn 路径（默认用 PATH 上的那个）。给没进 PATH 的一次性场景用。

.PARAMETER Jdk
    临时覆盖 JDK 目录（默认用 JAVA_HOME）。JRE 或 JRE 化的 JDK 里没有 jpackage。

.PARAMETER SkipBuild
    跳过 Maven 构建，直接用现有的 target 产物打包（只改了资源 / CSS / JS 时最快）。

.PARAMETER Clean
    打包前清掉 target\dist\CodeTui.old.*：Windows 上刚退出的进程会短暂占用文件，
    脚本只能改名留副本，打过几次就是几个几百 MB 的目录。

.PARAMETER Force
    发现 CodeTui.exe 正在运行时自动结束它（不传则直接报错退出）。

.EXAMPLE
    .\scripts\pack-desktop.ps1

.EXAMPLE
    .\scripts\pack-desktop.ps1 -SkipBuild -Clean
#>
[CmdletBinding()]
param(
    [string]$Version = "",
    [string]$Mvn = "",
    [string]$Jdk = "",
    [switch]$SkipBuild,
    [switch]$Clean,
    [switch]$Force
)

$ErrorActionPreference = 'Stop'

function Write-Step([string]$Text) {
    Write-Host ""
    Write-Host "==> $Text" -ForegroundColor Cyan
}

function Fail([string]$Text) {
    Write-Host "错误：$Text" -ForegroundColor Red
    exit 1
}

# ── 路径 ────────────────────────────────────────────────────────────────
$scriptDir = $PSScriptRoot
$repoRoot = Split-Path -Parent $scriptDir
$moduleDir = Join-Path $repoRoot 'springai-code-tui-desktop'
$coreDir = Join-Path $repoRoot 'springai-code-tui'

# Maven 的 -pl 按**当前目录**解析 reactor：用 -File 从别处调用（IDE 的运行按钮、双击、
# 或从 C:\Windows 里跑）时 cwd 不是仓库根，就报 "Could not find the selected project
# in the reactor: springai-code-tui-desktop"。统一切到仓库根，脚本从任何目录调用都能跑。
Set-Location $repoRoot

if (-not (Test-Path (Join-Path $moduleDir 'pom.xml'))) {
    Fail "找不到桌面端模块：$moduleDir（本脚本须放在仓库的 scripts/ 下）"
}

# ── 版本号 ──────────────────────────────────────────────────────────────
if (-not $Version) {
    $pomText = Get-Content (Join-Path $moduleDir 'pom.xml') -Raw -Encoding UTF8
    if ($pomText -match '<version>\s*([^<\s]+)\s*</version>') {
        $Version = $Matches[1]
    }
}
if (-not $Version) {
    Fail "无法从 pom.xml 读取版本号，请用 -Version 指定（如 -Version 2.0.0）"
}

# ── 前置条件：不做路径探测，缺就让人去配环境变量 ────────────────────────
if (-not $Mvn) {
    $mvnCmd = Get-Command mvn.cmd -ErrorAction SilentlyContinue
    if (-not $mvnCmd) { $mvnCmd = Get-Command mvn -ErrorAction SilentlyContinue }
    if (-not $mvnCmd) {
        Fail ("PATH 里找不到 mvn。请把 Maven 的 bin 目录加入 PATH（用户级即可，改完要新开终端）：`n" +
              "      setx PATH `"%PATH%;D:\Java\apache-maven-3.9.16\bin`"`n" +
              "      或本次临时用 -Mvn 指定，例如：-Mvn `"D:\Java\apache-maven-3.9.16\bin\mvn.cmd`"")
    }
    $Mvn = $mvnCmd.Source
}

$jdkDir = $Jdk
if (-not $jdkDir) {
    $jdkDir = $env:JAVA_HOME
    if (-not $jdkDir) {
        Fail ("未设置 JAVA_HOME。请指向 JDK 17+（jpackage 只在完整 JDK 里，JRE 没有）：`n" +
              "      setx JAVA_HOME `"D:\Java\jdk17.0.7`"`n" +
              "      或本次临时用 -Jdk 指定目录。")
    }
}
$jpackage = Join-Path $jdkDir 'bin\jpackage.exe'
if (-not (Test-Path $jpackage)) {
    Fail ("$jdkDir 下没有 bin\jpackage.exe：JRE 不带 jpackage，请让 JAVA_HOME 指向完整 JDK 17+，" +
          "或用 -Jdk 指定。")
}

Write-Host "仓库：$repoRoot"
Write-Host "版本：$Version"
Write-Host "mvn ：$Mvn"
Write-Host "jdk ：$jdkDir"

# ── 清残留旧产物 ────────────────────────────────────────────────────────
if ($Clean) {
    $old = Get-ChildItem (Join-Path $moduleDir 'target\dist') -Directory -Filter 'CodeTui.old.*' -ErrorAction SilentlyContinue
    if ($old) {
        $old | Remove-Item -Recurse -Force -ErrorAction SilentlyContinue
        Write-Host "已清理 $($old.Count) 个旧产物目录" -ForegroundColor Yellow
    }
}

# ── 正在运行的实例会锁住产物文件 ────────────────────────────────────────
$running = Get-Process -Name 'CodeTui' -ErrorAction SilentlyContinue
if ($running) {
    if (-not $Force) {
        Fail ("CodeTui 正在运行（PID " + ($running.Id -join ', ') + "），" +
              "它的 jar 被占用会导致打包失败。请先关闭窗口，或加 -Force 让脚本自动结束它。")
    }
    Write-Host "结束正在运行的 CodeTui：PID $($running.Id -join ', ')" -ForegroundColor Yellow
    $running | Stop-Process -Force
    Start-Sleep -Seconds 2
}

# ── 1. 构建 ─────────────────────────────────────────────────────────────
# 用 install 而不是 package：第 2 步的 dependency:copy-dependencies 是一次独立的 Maven
# 调用，reactor 不跨进程共享，它必须能从**本地仓库**解析到 springai-code-tui:<version>。
# 那个 artifact 从没发布过，不 install 的话 Maven 会去中央仓库找，报
# "was not found in https://repo.maven.apache.org/maven2"（且失败会被缓存）。
if (-not $SkipBuild) {
    Write-Step "1/4 构建并安装到本地仓库（-am 顺带产出最新的 springai-code-tui.jar）"
    & $Mvn -q -pl springai-code-tui-desktop -am install -DskipTests
    if ($LASTEXITCODE -ne 0) { Fail "Maven 构建失败（exit $LASTEXITCODE）" }
} else {
    Write-Step "1/4 跳过构建（-SkipBuild）"
}

$coreJar = Join-Path $coreDir 'target\springai-code-tui.jar'
$desktopJar = Join-Path $moduleDir "target\springai-code-tui-desktop-$Version.jar"
if (-not (Test-Path $coreJar)) { Fail "缺少 $coreJar，请去掉 -SkipBuild 重新构建" }
if (-not (Test-Path $desktopJar)) { Fail "缺少 $desktopJar，请去掉 -SkipBuild 重新构建" }

# ── 2. 收集依赖 ─────────────────────────────────────────────────────────
Write-Step "2/4 收集运行期依赖到 target/dist/input"
$inputDir = Join-Path $moduleDir 'target\dist\input'
if (Test-Path $inputDir) {
    Remove-Item $inputDir -Recurse -Force -ErrorAction SilentlyContinue
}
# 依赖从本地仓库解析（第 1 步已 install）。加 -am 也没用：直接调用插件目标不会触发
# 依赖模块的 package 阶段，reactor 里的 code-tui 拿不出 artifact，照样回落到中央仓库。
& $Mvn -q -pl springai-code-tui-desktop dependency:copy-dependencies `
    "-DoutputDirectory=$inputDir" "-DincludeScope=runtime"
if ($LASTEXITCODE -ne 0) {
    if ($SkipBuild) {
        Fail ("依赖收集失败。最常见的原因是本地仓库里还没有 springai-code-tui:$Version —— " +
              "-SkipBuild 跳过了 install，去掉它完整构建一次再试。")
    }
    Fail "依赖收集失败（exit $LASTEXITCODE）"
}

# ── 3. 覆盖 code-tui jar ────────────────────────────────────────────────
# copy-dependencies 解析到的是本地仓库里的旧 jar。文件名必须保持仓库里的那个名字，
# 因为 desktop jar 的 MANIFEST Class-Path 按这个名字引用它。
Write-Step "3/4 放入主 jar 并用刚构建的 code-tui 覆盖旧版"
Copy-Item $desktopJar $inputDir -Force
Copy-Item $coreJar (Join-Path $inputDir "springai-code-tui-$Version.jar") -Force

# ── 4. jpackage ─────────────────────────────────────────────────────────
Write-Step "4/4 生成自包含镜像"
$distDir = Join-Path $moduleDir 'target\dist'
$appDir = Join-Path $distDir 'CodeTui'
if (Test-Path $appDir) {
    try {
        [System.IO.Directory]::Delete($appDir, $true)
    } catch {
        # Windows 上刚退出的进程仍可能短暂持有文件句柄；改名比删除容易成功，
        # 留一个带时间戳的备份让用户稍后手动删，不要让整条打包流程卡在这里。
        $backup = "$appDir.old." + (Get-Date -Format 'HHmmss')
        try {
            Rename-Item $appDir $backup
        } catch {
            Fail "无法清理旧产物目录 $appDir：$($_.Exception.Message)"
        }
        # 改名之后句柄通常就释放了，紧接着再删一次——不删的话每打一次包就多留 300 MB。
        Start-Sleep -Milliseconds 800
        try {
            [System.IO.Directory]::Delete($backup, $true)
        } catch {
            Write-Host "旧产物被占用，已改名为 $(Split-Path -Leaf $backup)（内容已尽量清理，残留可稍后手动删除）" -ForegroundColor Yellow
        }
    }
}

# 图标：Windows 只认 .ico（src/package/app.ico 是多尺寸 DIB）。文件缺失时退回 jpackage
# 生成的默认图标，不让缺资源把整条打包流程拦死。
$icon = Join-Path $moduleDir 'src\package\app.ico'
$iconArgs = @()
if (Test-Path $icon) { $iconArgs = @('--icon', $icon) }

& $jpackage --type app-image --name CodeTui --app-version $Version `
    --input $inputDir `
    --main-jar "springai-code-tui-desktop-$Version.jar" `
    --main-class io.github.javaside.springai.codetui.desktop.DesktopMain `
    --dest $distDir --java-options "-Dfile.encoding=UTF-8" @iconArgs
if ($LASTEXITCODE -ne 0) { Fail "jpackage 失败（exit $LASTEXITCODE）" }

# ── 结果 ────────────────────────────────────────────────────────────────
$exe = Join-Path $appDir 'CodeTui.exe'
if (-not (Test-Path $exe)) { Fail "打包完成但找不到 $exe" }

$sizeMb = [math]::Round(((Get-ChildItem $appDir -Recurse -File | Measure-Object Length -Sum).Sum / 1MB), 0)
Write-Host ""
Write-Host "完成：$exe" -ForegroundColor Green
Write-Host "体积：约 $sizeMb MB（整个 CodeTui 目录一起分发）"
Write-Host ""
Write-Host "提示：jpackage 只支持在目标平台上打包，macOS / Linux 用 scripts/package-desktop.sh。" -ForegroundColor DarkGray
