# Task 4–7 验证记录

- 日期：2026-12-11（Asia/Shanghai）
- 环境：Windows 11 amd64，Oracle JDK 17.0.7，Maven 3.9.16。

## Task 4：桌面能力可达性

源码审计确认核心有 `SkillCatalog`、`BackgroundTaskRegistry`、`Interjections`、`GoalManager`、会话 fork 能力等；桌面端 `DesktopController` 已使用 GoalManager 做会话恢复/关闭生命周期，但用户可触发的 Goal 控制入口仍不等同于状态恢复接线。`rg` 命中说明存在实现/引用，不能单独证明 UI 可达。桌面端源码搜索中没有找到 `SkillCatalog`、`BackgroundTaskRegistry`、`Interjections`、上下文统计、会话 fork 的明确接线；手动压缩/自动压缩核心能力需从 agent 回调链进一步验证。

本轮未构建 JavaFX 命令面板原型，也未做可用性验证。Task 4 未通过决策门。

## Task 5：Headless runner

仓库已有设计明确删除 `HeadlessRunner`，并将 `CodeTuiApplication` 限定为装配入口。当前检查没有实现 runner spike，未验证完成信号、取消、资源释放、重复运行和退出码。由于这是对既有架构定案的修订，本轮不以静态阅读宣称恢复合理。Task 5 未通过决策门。

## Task 6：Hook 平台

重要修正：当前 `HookExecutor` 并非无平台分支硬编码 `sh`。源码注释指向 `HookShell`：POSIX 使用 `sh -c`；Windows 优先 `sh.exe`/`bash.exe`，缺失时回退 `cmd.exe /c` 并记录 WARN。`HookExecutor` 启动失败会记录 warning 并返回 `HookResult(-1, ..., 启动失败...)`，而不是“静默 catch”；但是否通过 AgentListener/UI 可见尚未确认。

当前环境虽然是 Windows，但没有用干净 Windows jpackage 镜像验证 HookShell 探测、cmd quoting、UI 提示或无 Git Bash 场景。本轮未运行平台契约测试。Task 6 未通过决策门；原始 P2-3 的“必然失败”描述不适用于当前源码，待验证问题收敛为 Windows 解释器语义和 UI 可见性。

## Task 7：汇总

当前可确定：持久化同步全量写盘/复制；桌面 key 纯文本；provider 的六项清单重复；Spring AI 版本 2.1.0；Hook 已有 Windows 回退逻辑。当前未获得：持久化基准数字、异步/JSONL 原型、凭据存储 API 实机成功、ProviderSpec 可执行原型、桌面面板可用性、headless lifecycle spike、干净打包 Hook 验证。

### 附带验证

执行：`mvn -pl springai-code-tui test -Dtest=FileSessionRepositoryTest`

结果：BUILD SUCCESS；14 tests，0 failures/errors/skipped。此结果是当前测试套件基线，不是新写的失败测试，也不构成 JSONL 原型验证。

Windows DPAPI spike 尝试用 .NET `ProtectedData` 执行合成值 round-trip，但当前 PowerShell Add-Type 编译失败：`ProtectedData` 类型未解析。先前命令因 PowerShell 未启用错误终止而错误地打印了 PASS；该输出作废。结论是 DPAPI **未验证**，不是通过。下一次应使用 JDK/JNA 小程序或正确引用 `System.Security.Cryptography.ProtectedData` 的可执行测试，并将失败设为非零退出码。

Task 1–6 均未达到各自决策门，因此不建议据此启动生产实现。后续应继续补齐原计划中的可执行原型与目标系统测试；平台未覆盖时保留“未知”。
