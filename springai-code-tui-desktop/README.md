# springai-code-tui-desktop

[`springai-code-tui`](../springai-code-tui/README.md) 的 JavaFX 桌面前端。

复用 TUI 版的 agent 核心与 `ConversationState`——会话、工具、权限、子 agent、goal、上下文压缩
全部是同一套代码，只把「终端渲染 + 键盘事件」换成 WebView 对话流 + 输入框。TUI 与 headless
（`-p`）两种形态不受本模块影响。

## 与 TUI 版的关系

| | TUI（`springai-code-tui`） | 桌面端（本模块） |
| --- | --- | --- |
| 界面 | TamboUI 终端渲染 | JavaFX，对话流走 WebView 渲染 Markdown |
| 入口 | `CodeTuiApplication.main` | `DesktopMain` → `DesktopLauncher` |
| 模型配置 | `bin/config.env` 或环境变量 | 界面「⚙ 设置」，落 `~/.codetui/desktop-settings.env` |
| 装配 | `CodeTuiApplication.assemble(...)` | 同一个方法，只是把合并后的 env 显式传进去 |

## 环境要求

- JDK 17+（`maven.compiler.release=17`）
- Maven 3.9+
- JavaFX 21.0.5：由 Maven 按操作系统解析分类器（`win` / `mac` / `linux`），不需要手工装 SDK

## 从源码运行

```bash
mvn -pl springai-code-tui-desktop -am package -DskipTests
mvn -pl springai-code-tui-desktop dependency:build-classpath -Dmdep.outputFile=target/cp.txt
```

然后拼 classpath 启动（Windows 用 `;` 分隔，macOS/Linux 用 `:`）：

```bash
# macOS / Linux
java -cp "springai-code-tui/target/classes:springai-code-tui-desktop/target/classes:$(cat springai-code-tui-desktop/target/cp.txt)" \
     io.github.javaside.springai.codetui.desktop.DesktopMain
```

```powershell
# Windows PowerShell
$cp = "F:\path\to\springai-code-tui-desktop\target\classes;F:\path\to\springai-code-tui\target\classes;" +
      (Get-Content springai-code-tui-desktop\target\cp.txt -Raw).Trim()
java -cp $cp io.github.javaside.springai.codetui.desktop.DesktopMain
```

**两个 `target\classes` 必须放在 `cp.txt` 前面**：`cp.txt` 里解析到的是本地仓库里的
`springai-code-tui-<version>.jar`，不含你刚改的代码；不覆盖就会出现「改了没生效」或
`NoSuchMethodError`。

日常开发更省事的做法是直接打包成可执行程序（见下节），一次打包、双击运行。

## 配置模型

首次启动**没有配任何 key 也能进主界面**，对话区会提示点右上角「⚙ 设置」。设置面板按 provider
分页签，每家填三项：

| 字段 | 说明 |
| --- | --- |
| API Key | 必填；**必须属于该页签对应的那一家**，填错页签会直接 401 |
| Base URL | 可选，留空用官方默认端点；走代理/私有网关时填 |
| 模型清单 | 可选，逗号分隔、首项为默认模型；**留空即用该家内置清单**，不要填别家的模型名 |

保存后立即按新配置重连，不用重启进程。配置存在：

```
~/.codetui/desktop-settings.env
```

格式与 TUI 的 `config.env` 一致（`KEY=VALUE`，`#` 开头为注释），可以直接用编辑器改。
与 `config.env` **分开存放**：那个文件是 TUI 启动脚本逐行解析的，桌面端若整份重写会吃掉
用户手写的注释和调优项。

优先级：**设置文件 > 环境变量**，且空值不参与覆盖（面板里清空一项 = 回落到环境变量，
而不是把变量抹成空串）。

## 打包成可执行程序

产物是自包含镜像（内含 JRE，目标机不用装 Java）。

### Windows

```powershell
powershell -ExecutionPolicy Bypass -File scripts\package-desktop.ps1
```

本机的 mvn / JDK 没进 `PATH` 时用这层包装脚本：它按 `PATH → JAVA_HOME → 常见安装目录` 自动探测，
默认带 `-Force`（先结束占用 jar 的实例），并打印最终使用的 mvn / JDK 路径。

```powershell
.\scripts\pack-desktop.ps1                    # 完整构建 + 打包
.\scripts\pack-desktop.ps1 -SkipBuild          # 只重跑 jpackage（只改了资源 / CSS / JS）
.\scripts\pack-desktop.ps1 -SkipBuild -Clean   # 顺带清掉 target\dist\CodeTui.old.* 残留
```

cmd 里用同参数调用 `scripts\pack-desktop.cmd`，也可以直接双击它。

### macOS / Linux

```bash
./scripts/package-desktop.sh
```

两个脚本参数一致：

| 参数（ps1 / sh） | 说明 |
| --- | --- |
| `-Version` / `-v` | 应用版本号，默认从 `pom.xml` 读 |
| `-Mvn` / `--mvn` | mvn 可执行文件，默认从 PATH 找 |
| `-Jdk` / `--jdk` | JDK 目录（含 `bin/jpackage`），默认用 `JAVA_HOME` |
| `-SkipBuild` / `--skip-build` | 跳过 Maven 构建，直接用现有 `target` 产物 |
| `-Force` / `--force` | 发现程序在运行时自动结束它（默认报错退出） |

`jpackage` 只随完整 JDK 提供（JRE 没有），且**不支持交叉打包**：Windows 上产出 `.exe`，
macOS 产出 `.app`，Linux 产出可执行目录，各自在对应系统上跑。

### 脚本做的四件事

1. `mvn -pl springai-code-tui-desktop -am package -DskipTests`
2. `mvn dependency:copy-dependencies` 把运行期依赖收进 `target/dist/input`
3. 放入主 jar，并用**刚构建的** `springai-code-tui.jar` 覆盖本地仓库里的同名旧 jar
4. `jpackage --type app-image` 生成自包含镜像

第 3 步不能省：`copy-dependencies` 解析到的是本地仓库里的旧 jar，不覆盖的话打出来的程序
缺最新改动，运行时才报 `NoSuchMethodError`。覆盖时文件名必须保持仓库里的那个名字，
因为主 jar 的 `MANIFEST` 里 `Class-Path` 按这个名字引用它。

### 产物结构

```
springai-code-tui-desktop/target/dist/CodeTui/
  CodeTui.exe        ← 双击运行（Windows；macOS 是 CodeTui.app）
  app/               ← 约 200 MB，全部依赖 jar
  runtime/           ← 约 126 MB，jpackage 生成的 JRE
```

**分发时整个目录一起拷走**——exe 只是启动器。整个目录约 320 MB。

想减体积可以给 jpackage 加 `--add-modules` 做 jlink 精简，但 Spring AI 用了大量反射，
精简后必须逐个 provider 实测，不要凭「看起来只用到 java.base」就砍。

## 已知限制

- **没有代码签名**：首次运行 Windows SmartScreen / macOS Gatekeeper 会拦一次，需要手动放行。
- **工作目录就是启动时的当前目录**（`user.dir`）：双击 exe 时它是 `CodeTui` 目录本身，
  会话、权限规则、MCP 配置都落在那个目录的 `.codetui/` 下。想让它改某个项目的代码，
  目前要从那个项目目录启动。
- **打包会失败在文件占用上**：重复打包前先关掉正在运行的程序。脚本会尝试删除旧产物，
  删不掉时改名保留并提示（Windows 上刚退出的进程可能仍持有文件句柄）。
- **设置面板只覆盖模型配置**：联网搜索的 `BOCHA_API_KEY` / `BRAVE_API_KEY`、并发数、
  hook 等进阶开关仍只认环境变量。
