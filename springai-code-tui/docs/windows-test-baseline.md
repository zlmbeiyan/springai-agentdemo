# Windows 测试基线

> 本文只记录**为什么**有一批用例在 Windows 上被排除、它们各自卡在哪、以及哪些是
> 真问题（不能靠打标签了事）。新增排除项必须在这里补一行 —— 否则下一个人（或三个月后的你）
> 看到 `@Tag("windows-baseline")` 只会以为"这些测试坏了"。

## 一句话

`mvn test` 在 Windows 上此前是**常红**（42 个失败）。测试永远红，等于红没有信息量：
新回归混在旧噪音里，看不出来。所以把 42 个<b>平台前提不成立</b>的用例显式隔离成基线，
让"绿"重新变成可判定的事实。

隔离不等于修好。基线是**记账**，不是**销账**。

## 三条命令

```bash
mvn test                                    # 默认：排除基线（Windows 上应当是绿的）
mvn test -Dexcluded.test.groups=none        # 连基线一起跑：回到 42 红的原始状态
mvn test -Dexcluded.test.groups=none -Dgroups=windows-baseline   # 只跑基线，排查用
```

非 Windows 平台不受影响：`excluded.test.groups` 默认为空，Windows profile
（`springai-code-tui/pom.xml` 的 `windows-test-baseline`）才把它设成 `windows-baseline`。

## 实测清单（2026-12-11，42 条）

合计 `Tests run: 1955, Failures: 35, Errors: 7`。

| 测试类 | 条数 | 卡在哪 |
|---|---|---|
| `DiffRendererTest` | 7 | 把 `Path.toString()` 直接拼进 JSON 字符串，`C:\proj\A.java` 里的 `\p`/`\A` 成了非法 JSON 转义 → 解析失败 → 渲染结果为空列表 |
| `MediaExternalizingCallbackTest` | 6 | 同上（路径进 JSON）+ 断言里硬编码 `/` 分隔符 |
| `PermissionEngineAliasTest` | 6 | 同上，`{"filePath":"C:\Users\..."}` 解析失败 → 目标为 null → 规则不命中 |
| `MediaExternalizingCallbackBudgetTest` | 3 | 同上 |
| `ToolRegistryTest` | 3 | 断言字面量 `/work/proj/~/.ssh/id_rsa`，Windows 上产出 `\work\proj\~\.ssh\id_rsa` |
| `ImageAttachmentDetectorTest` | 4 | 反斜杠/空格路径的重拼逻辑按 POSIX 假设写（`\` 是转义符，Windows 上它是分隔符） |
| `PermissionEnginePlanModeTest` | 2 | 见下「真问题 ①」 |
| `PermissionRuleTest` | 2 | 转义产物 `notes\*.md`：POSIX 上 `\` 是转义，Windows 上 `Path` 把它当分隔符 |
| `DangerousPathsTest` | 2 | 用例给的命令与路径都是 POSIX 形态 |
| `PermissionConfigLoaderTest` | 1 | 见下「真问题 ②」 |
| `PermissionEngineRemoveRuleTest` | 1 | 路径进 JSON |
| `PermissionEngineTest$Suggestions` | 1 | 期望 `Write(C:\...\a.txt)`，实际 `Write(C:\\...\\a.txt)` —— 建议规则的字符串拼接漏了转义 |
| `DangerousPathsTableCoverageTest` | 1 | `SYSTEM_SECRET_PATHS` 全是 `/etc/...`，Windows 上逐条都不命中 |
| `SessionFileExternalizerTest` | 1 | 路径进 JSON |
| `FileReferenceParserTest` | 1 | 用例文件名 `a\|b.png` 在 Windows 上是非法路径字符 |
| `AgentToolsTodoReminderEndToEndTest` | 1 | 路径进 JSON |

**主因只有一个**：Java 字符串拼 JSON 时没转义反斜杠。真要让这 42 条跨平台跑通，
大部分只需加一个 `esc(String)` helper 把 `\` 换 `\\`，不需要改产品代码。

## 真问题（不是 fixture 的锅）

这两条如果只是打标签，等于把护栏漏洞记成"已知失败"。

### ① 入参解析失败时，内置敏感路径护栏不触发

`PermissionEnginePlanModeTest.readingSecretsStillAsks`：期望 ASK，实际 ALLOW。

链条是 `ToolTargets.doExtract` → JSON 解析失败 → 按契约返回 `null`（"无法核实"）→
引擎落到**模式默认**，而 PLAN 模式下 `Read` 的默认是 ALLOW。

POSIX 上路径能正常解析，护栏生效；Windows 上因为反斜杠解析失败，一条 `Read` 敏感文件的
调用**绕过 ASK 直接放行**。这不只是 Windows 的事——任何让目标变成 `null` 的入参都走同一条路。

建议改法：`target == null` 且该工具是路径类（`entry.pathTarget()`）时，结论不得低于 ASK
（"目标无法解析"本身就值得问一次），而不是落模式默认。

### ② `Write(~/**)` 的全覆盖判定在 Windows 上不成立

`PermissionConfigLoaderTest.projectLayerCannotGrantUniversalGlobAllow`：期望"项目层
不能被允许写满整个文件系统"，Windows 上没有识别成全覆盖。

待确认是**无害**（`~` 按契约不展开，`~/**` 在 Windows 上确实覆盖不到 `C:\`，所以拦不拦都安全）
还是**真放行**（某种 glob 展开让它命中一切）。确认方法：在 Windows 上构造
`Write(~/**)` + 目标 `C:\Users\...\x.txt`，看 `PermissionEngine.decide` 是否 ALLOW。
若是后者，这是护栏失效，必须修。

## 一个容易误判的点

`SYSTEM_SECRET_PATHS` 全是 POSIX 路径（`/etc/shadow`、`/etc/sudoers`…），在 Windows 上
一条都不命中。**这本身不是漏洞**——Windows 上没有 `/etc`，那批文件本来就不存在。

真正需要补的是 **Windows 侧的等价清单**（`C:\Windows\System32\config\SAM`、
`%APPDATA%\Microsoft\Credentials`、`%USERPROFILE%\.aws\credentials` 等），这属于功能缺口，
不是测试问题。按段名匹配的那部分（`.ssh` / `.env` / `.git`）在 Windows 上照常生效，不受影响。

## 怎么加新的一条

1. 先在**不排除**的状态下确认它确实因平台假设而失败，而不是产品坏了：
   `mvn test -Dexcluded.test.groups=none -Dtest=你的用例`
2. 加 `@Tag("windows-baseline")`，方法上，别加在类上（同类的其它用例大多是好用的）。
3. 在上表补一行，写清卡在哪。**写不出原因的不许加标签。**
