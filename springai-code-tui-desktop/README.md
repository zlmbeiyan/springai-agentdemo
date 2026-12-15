# springai-code-tui-desktop

[`springai-code-tui`](../springai-code-tui/README.md) 的 JavaFX 桌面前端。

复用 [`springai-code-tui`](../springai-code-tui/README.md) 的 agent 核心与 `ConversationState`——
会话、工具、权限、子 agent、goal、上下文压缩全部是同一套代码，只把「终端渲染 + 键盘事件」
换成 WebView 对话流 + 输入框。**本模块是仓库唯一交互入口**；命令行 TUI 与 headless（`-p`）
已于 2026-12-10 移除。

## 与 agent 核心的关系

| | agent 核心（`springai-code-tui`，库） | 桌面端（本模块） |
| --- | --- | --- |
| 界面 | 无（不再含终端渲染） | JavaFX，对话流走 WebView 渲染 Markdown |
| 入口 | `CodeTuiApplication.assemble(...)` | `DesktopMain` → `DesktopLauncher` |
| 模型配置 | 环境变量 / `config.env` | 界面「⚙ 设置」，落 `~/.codetui/desktop-settings.env` |
| 装配 | `assemble(...)` | 同一个方法，只是把合并后的 env 显式传进去 |

## 对话区怎么渲染

| 内容 | 行为 | 为什么这么做 |
| --- | --- | --- |
| 助手文本 | 连续的 `ASSISTANT` 行按原换行拼成**一段**再交给 commonmark，表格 / 围栏代码块 / 列表才成立 | `ConversationState` 是行模型（一 OutputLine = 一物理行），逐行解析时表格会退化成带竖线的段落、围栏行变成空代码块 |
| 工具调用 | 连续调用折进一个**默认收起的分组**，一次调用一行「动作 + 具体目标 + 状态」（`读取 a.java 文件`、`执行 mvn test`）；结束事件并入该行；点一行摊开这次调用的入参（逐字段「键: 值」），**原始 JSON 不上屏** | 一轮十几次调用各占一张卡会把对话刷屏；模型给的 JSON 键名对人没有判断价值，要看的是「读的哪个文件、跑的哪条命令」 |
| 思考过程 | 模型返回 reasoning 时出现可折叠块，流式期间自动展开，回合结束收起为「已思考」 | 思考与正文混在一起时用户分不清哪段是「想」 |
| 代码块 | 自带标题条与「复制」按钮，长内容横向滚动 | 真正常被复制的是代码，按消息挂复制按钮只会在长对话里堆噪音 |
| 链接 | 点击不导航，只在 title 里显示地址 | 对话页本身就是一个 WebView，点一下跳走等于把界面弄丢 |
| 审批 / 提问 / 计划 | 对话流内的卡片；审批卡只给**要判断的目标**（命令 / 路径）与按钮，不附原始入参 JSON | 判断「放不放行」看的是那条命令，摊一份 JSON 只会撑高卡片、引开注意力 |

安全底线：模型输出里的原始 HTML 一律转义（`escapeHtml`），不执行。

## 输入区

- **回车发送**（默认开启）：`Enter` 发送、`Shift+Enter` 换行；在「⚙ 设置 → 通用 → 常规」关掉后
  回到 `Enter` 换行、`Ctrl+Enter` 发送（`Ctrl+Enter` 在两种模式下都发送）。
- **不挂 `onInputMethodTextChanged`**：这个属性会顶掉 `TextInputControl` 自带的输入法通路，
  中文输入法下输入框直接打不进字（同一个 `InputMethodEvent`，设了属性的 `TextArea` 收不到提交的文字）。
  代价是组词时按 `Enter` 可能提前发送——宁可这样，也不能让输入框变砖。

## 能力面板

输入框空时打 `/`、按 `Ctrl+K`、或点工具行 ⌘ 打开能力面板。它把核心已有但终端时代藏在
斜杠命令后的能力暴露给鼠标用户：`/context`（token 分桶/缓存/视觉）、`/skills`、`/tasks`
（状态/耗时/结果摘要）、`/goal*`、`/hooks`、`/compact`、`/fork` 等。

- 搜索按标题、描述与中英文关键词匹配；`↑↓` 选中、`Enter` 执行、`Esc` 关闭并还焦点到输入框。
- 命令定义集中在 `CommandCatalog`，忙闲/装配状态决定只读与写操作是否可用；忙时写操作变灰。
- 带参数命令（`/goal`、`/interject`、`/task-kill`）弹输入框收参数，不走模型。
- `/hooks` 只展示事件、matcher、来源与超时——**脚本正文可能含凭据，不进对话流**；要改脚本请直接读配置文件。

## 排错

- 看到「⚠ 出错：请求被服务商拒绝：…」时，冒号后面是**服务商响应正文里的原话**，那就是原因。
  例如 `The supported API model names are deepseek-flash, deepseek-v4-pro, but you passed
  deepseek-v4.1-flash.` —— 设置里 `DEEPSEEK_MODELS` 填了该家不存在的模型名，请求直接被 400 打回。
- 模型清单（`*_MODELS`）必须写**该家真实存在**的模型名，程序不会替你纠正、也不会回退到默认值：
  名字不对就是 400，且每次发送都失败。改完在「⚙ 设置」里重新选一次模型即可。
- 只显示 `400 Bad Request from POST …` 而没有正文时，说明服务商没给正文（少数网关如此），
  此时按「模型名 / Key / base URL 是否属于同一家」逐项核对。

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
java -cp "springai-code-tui-desktop/target/classes:springai-code-tui/target/classes:$(cat springai-code-tui-desktop/target/cp.txt)" \
     io.github.javaside.springai.codetui.desktop.DesktopMain
```

```powershell
# Windows PowerShell
$cp = "springai-code-tui-desktop\target\classes;springai-code-tui\target\classes;" +
      (Get-Content springai-code-tui-desktop\target\cp.txt -Raw).Trim()
java -cp $cp io.github.javaside.springai.codetui.desktop.DesktopMain
```

**兄弟模块 `code-tui` 的 `target\classes` 必须排在 `cp.txt` 前面**：`cp.txt` 里它解析到的是
本地仓库里的旧 jar（`-am` 只保证构建顺序，并不安装到本地仓库），不含你刚改的代码；
不覆盖就会出现「改了没生效」或 `NoSuchMethodError`。

日常开发更省事的做法是直接打包成可执行程序（见下节），一次打包、双击运行。

## 配置模型

首次启动**没有配任何 key 也能进主界面**，对话区会提示点左下角「⚙ 设置」。设置页复刻 WorkBuddy 的
左导航 + 右卡片布局：左侧「通用」放回车发送与权限模式（桌面偏好），左侧「模型」按 provider 纵向卡片，
每家填三项：

| 字段 | 说明 |
| --- | --- |
| API Key | 必填；**必须属于该页签对应的那一家**，填错页签会直接 401 |
| Base URL | 可选，留空用官方默认端点；走代理/私有网关时填 |
| 模型清单 | 可选，逗号分隔、首项为默认模型；**留空即用该家内置清单**，不要填别家的模型名 |

保存后 provider 配置变化会立即按新配置重连，不用重启进程；纯桌面偏好（回车发送/权限模式）就地生效。
配置存在：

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
.\scripts\pack-desktop.ps1                     # 完整构建 + 打包
.\scripts\pack-desktop.ps1 -SkipBuild          # 只重跑 jpackage（只改了资源 / CSS / JS）
.\scripts\pack-desktop.ps1 -SkipBuild -Clean   # 顺带清掉 target\dist\CodeTui.old.* 残留
```

前置条件：`mvn` 在 `PATH` 上，`JAVA_HOME` 指向 JDK 17+（`jpackage` 只在完整 JDK 里）。
缺哪个脚本直接报错并打印对应的 `setx` 命令——不做路径猜测，所以换机器时该配的环境变量必须配好。

### macOS / Linux

```bash
./scripts/package-desktop.sh
```

两个脚本入口约定相同（`mvn` 走 PATH、JDK 优先 `JAVA_HOME`），只是按平台分开。

参数（`-Clean` 只有 Windows 脚本有，其余两个平台一致）：

| 参数（ps1 / sh） | 说明 |
| --- | --- |
| `-Version` / `-v` | 应用版本号，默认从 `pom.xml` 读 |
| `-Mvn` / `--mvn` | 临时覆盖 mvn 路径，默认用 PATH 上那个 |
| `-Jdk` / `--jdk` | 临时覆盖 JDK 目录，默认用 `JAVA_HOME` |
| `-SkipBuild` / `--skip-build` | 跳过 Maven 构建，直接用现有 `target` 产物 |
| `-Force` / `--force` | 发现程序在运行时自动结束它（默认报错退出） |
| `-Clean` | 打包前清掉 `target\dist\CodeTui.old.*` 残留（仅 ps1） |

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

体积构成（实测）：`openai-java-core` 71.5 MB + `anthropic-java-core` 41.6 MB 两家厂商 SDK 的
生成代码就占了 35%，`javafx-web`（WebView）31.3 MB，其余是我们的代码与框架，只有十几 MB。

想减体积可以给 jpackage 加 `--add-modules` 做 jlink 精简，但 Spring AI 用了大量反射，
精简后必须逐个 provider 实测，不要凭「看起来只用到 java.base」就砍。`runtime\lib\ct.sym`
（8.5 MB）是编译期签名表，运行时用不到，可安全删除。

## 已知限制

- **没有代码签名**：首次运行 Windows SmartScreen / macOS Gatekeeper 会拦一次，需要手动放行。
- **工作目录就是启动时的当前目录**（`user.dir`）：双击 exe 时它是 `CodeTui` 目录本身。
  会话、记忆、附件、上次用的模型落在用户目录 `~/.codetui/`（按项目分区，
  `~/.codetui/sessions/<项目键>/`），权限规则与 MCP 配置仍在该工作目录的 `.codetui/` 下。
  想让它改某个项目的代码，目前要从那个项目目录启动。
- **打包会失败在文件占用上**：重复打包前先关掉正在运行的程序；不想手动关就加 `-Force`，
  由脚本结束进程。旧产物删不掉时会改名成 `CodeTui.old.<时分秒>` 保留（Windows 上刚退出的
  进程可能仍持有文件句柄），积多了用 `-Clean` 清。
- **设置面板只覆盖模型配置**：联网搜索的 `BOCHA_API_KEY` / `BRAVE_API_KEY`、并发数、
  hook 等进阶开关仍只认环境变量。
