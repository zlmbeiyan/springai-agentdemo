<#
.SYNOPSIS
    一键打包桌面端：自动定位 mvn 与 JDK，参数透传给 package-desktop.ps1。

.DESCRIPTION
    为什么还要一层包装：package-desktop.ps1 只从 PATH 找 mvn.cmd、从 JAVA_HOME 找 jpackage，
    而开发机上这两样常常「装了但没进 PATH」（本机 mvn 在 D:\Java\apache-maven-3.9.16）。
    每次手敲 -Mvn / -Jdk 既啰嗦又容易写错路径，写死在脚本里换台机器又不能跑。
    这里按「PATH → 环境变量 → 常见安装根目录」探测，找不到才报错，并把最终用的路径打出来，
    出问题时能一眼看出打包用的是哪套 mvn / JDK。

    默认带 -Force：打包会占用产物里的 jar，程序开着时 package-desktop.ps1 会直接报错退出。
    强制结束正在运行的 CodeTui 比让用户自己去找进程方便。

.PARAMETER SkipBuild
    跳过 Maven 构建，只重跑 jpackage（只改了资源 / CSS / JS 时最快，几秒级）。

.PARAMETER Clean
    打包前清掉 target\dist\CodeTui.old.*：Windows 上刚退出的进程会短暂占用文件，
    package-desktop.ps1 只能改名留副本，打过几次就是几个几百 MB 的目录。

.PARAMETER Version
    覆盖版本号（默认从 pom.xml 读）。

.EXAMPLE
    .\scripts\pack-desktop.ps1

.EXAMPLE
    .\scripts\pack-desktop.ps1 -SkipBuild -Clean
#>
[CmdletBinding()]
param(
    [switch]$SkipBuild,
    [switch]$Clean,
    [string]$Version = ""
)

$ErrorActionPreference = 'Stop'

$scriptDir = $PSScriptRoot
$repoRoot = Split-Path -Parent $scriptDir
$moduleDir = Join-Path $repoRoot 'springai-code-tui-desktop'

function Find-Mvn {
    foreach ($name in @('mvn.cmd', 'mvn')) {
        $cmd = Get-Command $name -ErrorAction SilentlyContinue
        if ($cmd) { return $cmd.Source }
    }
    # 目录名倒序取第一个：同一台机器装了多个版本时用最新的那个
    foreach ($root in @('D:\Java', 'C:\Program Files', 'C:\Program Files (x86)', $env:USERPROFILE)) {
        if (-not (Test-Path $root)) { continue }
        $hit = Get-ChildItem $root -Directory -Filter 'apache-maven-*' -ErrorAction SilentlyContinue |
               Sort-Object Name -Descending |
               Where-Object { Test-Path (Join-Path $_.FullName 'bin\mvn.cmd') } |
               Select-Object -First 1
        if ($hit) { return (Join-Path $hit.FullName 'bin\mvn.cmd') }
    }
    return ''
}

function Find-Jdk {
    $candidates = @()
    if ($env:JAVA_HOME) { $candidates += $env:JAVA_HOME }
    $java = Get-Command java.exe -ErrorAction SilentlyContinue
    if ($java) { $candidates += (Split-Path -Parent (Split-Path -Parent $java.Source)) }
    # jpackage 随完整 JDK 提供（JRE 没有），所以必须探到 bin\jpackage.exe 才算数
    foreach ($root in @('D:\Java', 'C:\Program Files\Java', 'C:\Program Files\Eclipse Adoptium', "$env:USERPROFILE\.jdks")) {
        if (-not (Test-Path $root)) { continue }
        $candidates += Get-ChildItem $root -Directory -ErrorAction SilentlyContinue |
                       Sort-Object Name -Descending |
                       ForEach-Object { $_.FullName }
    }
    foreach ($dir in $candidates) {
        if ($dir -and (Test-Path (Join-Path $dir 'bin\jpackage.exe'))) { return $dir }
    }
    return ''
}

$mvn = Find-Mvn
$jdk = Find-Jdk

if (-not $mvn) {
    Write-Host "错误：找不到 mvn。装了但没进 PATH 时，把 Maven 放到 D:\Java 或 C:\Program Files 下，" -ForegroundColor Red
    Write-Host "      或直接调用 scripts\package-desktop.ps1 -Mvn <路径>。" -ForegroundColor Red
    exit 1
}
if (-not $jdk) {
    Write-Host "错误：找不到带 jpackage 的 JDK（JRE 里没有 jpackage）。" -ForegroundColor Red
    Write-Host "      设置 JAVA_HOME，或直接调用 scripts\package-desktop.ps1 -Jdk <JDK 目录>。" -ForegroundColor Red
    exit 1
}

Write-Host "mvn: $mvn"
Write-Host "jdk: $jdk"

if ($Clean) {
    $old = Get-ChildItem (Join-Path $moduleDir 'target\dist') -Directory -Filter 'CodeTui.old.*' -ErrorAction SilentlyContinue
    if ($old) {
        $old | Remove-Item -Recurse -Force -ErrorAction SilentlyContinue
        Write-Host "已清理 $($old.Count) 个旧产物目录" -ForegroundColor Yellow
    }
}

$forward = @{}
if ($SkipBuild) { $forward['SkipBuild'] = $true }
if ($Version) { $forward['Version'] = $Version }

# 直接调用而不是再起一个 powershell 进程：参数按命名绑定传给下层脚本，避免手拼命令行时路径带空格出错
& (Join-Path $scriptDir 'package-desktop.ps1') -Mvn $mvn -Jdk $jdk -Force @forward
