# 后续优化验证与原型计划

> 对应设计：[后续优化方向验证型设计](../specs/2026-12-11-optimization-validation-design.md)。本计划只产出证据和隔离原型，不直接改变发行行为。

## 目标与约束

**目标：**为会话持久化、密钥保护、Provider 单一来源、桌面端能力入口、headless 库 runner、跨平台 Hook 六项候选优化取得可复核证据，形成实现/暂缓/放弃决策。

**约束：**Java 17；遵守仓库先测试后实现且真实见红的要求；不覆盖当前工作树的暂存和未暂存内容；禁止在日志、基准输出或样例中暴露真实 API key。验证用代码置于临时目录或独立分支，只有明确进入实施阶段才合入正式源码。

## Task 0：固定现状基线与隔离验证环境

- [ ] 保存 `git status --short` 与当前 HEAD，逐文件将已有改动归属为用户变更；不 reset、stash、checkout 覆盖这些文件。
- [ ] 查阅 `docs/CONTRIBUTING.md` 和桌面端、headless 历史设计；把本计划及后续证据文档限定为新增文件。
- [ ] 建立验证记录模板：机器/OS/JDK/Maven/commit、命令、输入规模、原始输出、结论与限制。
- [ ] 确认测试和基准使用合成数据；无网络调用、无凭据读取。

**验收：**验证路径与现有改动隔离；所有后续结果可追溯到命令和环境。

## Task 1：会话持久化基准与日志原型

### 1.1 先钉住现有语义

- [ ] 扩充 `FileSessionRepositoryTest`，覆盖追加顺序/version、乐观锁成功与失败、replace、fork、delete、冷启动重载、损坏文件行为。
- [ ] 单独运行新增测试，确认至少一个关键断言在候选实现未满足时真实失败；不得以当前实现全绿替代红测证据。

### 1.2 基准现状实现

- [ ] 增加独立 benchmark harness（不并入普通单测），生成 10,000 事件；分别测小事件与约 32–64 KB 工具输出事件。
- [ ] 预热后重复测量 append 延迟分布、P50/P95/P99、总耗时、文件总写入字节、峰值堆；记录磁盘和 JVM 参数。
- [ ] 加一个竞争读取场景，测 append 期间 `findEvents`/version 查询延迟。
- [ ] 保存当前实现原始基准结果，禁止只提交汇总数字。

### 1.3 原型对照

- [ ] 在隔离原型中实现“每会话单 writer + append-only JSONL + 可重放快照”最小路径；不先做定时线程优化或批量窗口调参。
- [ ] 以同一 harness 对照；另测队列深度、提交到持久化的可见延迟、关闭时 drain、写入失败后的状态。
- [ ] 验证尾行不完整恢复、旧 `.json` 读取兼容、replace/压缩后重放、fork/delete、CAS 竞争及多实例文件冲突。
- [ ] 比较同步逐条 append 与批量 flush，明确何种 durability（返回即落盘/定时落盘/关闭前落盘）对 API 调用者可接受。

**决策门：**给出基准和原型对比证据后，选择是否改造及日志/快照格式、flush、迁移策略。不得以“异步更快”作为唯一判据。

## Task 2：凭据存储平台 spike

- [ ] 核对 desktop settings 保存/装配链、key 在异常与日志中的传播路径，增加测试确保异常和诊断输出不含合成密钥值。
- [ ] Windows spike：用当前用户 DPAPI 保护/解密随机合成凭据；验证重启同用户读取、错误用户或损坏数据失败、明文旧文件仍能读、迁移写入原子性。
- [ ] 分别在 macOS、Linux 目标环境验证 Keychain 与 Secret Service 的可用性、桌面会话缺失时行为、调用超时和错误反馈；无实机时明确标注未验证，不推断结论。
- [ ] 调查 JNA/子进程方案在 jpackage 中的依赖、签名/许可、体积和启动行为；产出三平台矩阵。
- [ ] 原型界定安全存储不可用时行为：默认不静默写明文；记录显式选择降级是否可接受及 UI 警示草图。

**决策门：**平台能力、迁移与失败策略明确后，另行批准实现设计；本任务不改用户现有设置文件。

## Task 3：ProviderSpec 单一注册表原型

- [ ] 从 `CodeTuiApplication.createProviderRegistry`、`DesktopSettings.PROVIDERS`、`ModelContextWindows`、`VisionModels`、thinking 配置中提取现有六家 provider 差异矩阵。
- [ ] 对比 `springai-code-tui/src/package/bin/config.env.example` 和 `springai-code-tui/docs/guide/vision.md`，记录当前一致/缺项及生成边界。
- [ ] 在临时原型中定义候选 `ProviderSpec`，至少覆盖 id、label、key/baseUrl/models env、模型提示、默认模型、上下文窗口、视觉和 thinking 能力；逐家验证无信息丢失。
- [ ] 试接 registry 构造与 Desktop Settings 列表，检查核心模块不依赖 JavaFX，桌面模块仅消费核心 registry。
- [ ] 新增集合一致性测试原型：注册表关键 env 集合与 example 文件匹配；验证新增/删除 provider 时测试能红。
- [ ] 对文档决定采用生成还是校验：仅对结构化配置生成，人工说明文档优先做链接/关键清单校验，避免生成内容难维护。

**决策门：**确认共享注册表归属模块、特例表达方式及 example 维护机制后，冻结字段模型。

## Task 4：桌面能力可达性审计与命令面板只读原型

- [ ] 针对 `/context`、压缩、tasks、fork、skills、hooks、goal、interjection、自动压缩逐项记录核心 API、桌面依赖/调用链、UI 入口、异步线程和权限要求。
- [ ] 对引用计数结论做源码追踪；已看到 `DesktopController` 恢复 goal 的接线，将 goal 标为部分可达并继续检查 UI 展示与控制操作。
- [ ] 设计 JavaFX 命令面板原型：键盘可选、可搜索、显示说明、Escape 关闭、焦点返回输入区；不先改现有交互协议。
- [ ] 先接只读 `/context` 和 `/tasks` 展示，使用合成 agent 状态及现有测试接缝；覆盖空态、长任务列表、后台更新线程切换和窗口关闭。
- [ ] 由用户可发现性与测试结果决定后续命令排序；写操作（compact/fork/skills reload/hooks）逐项另立设计任务。

**决策门：**只读原型通过交互和生命周期验证后，再规划会改变会话或启动后台工作的命令。

## Task 5：Headless 库 runner 可行性 spike

- [ ] 对照 `2026-12-10-desktop-only-interaction-design.md` 追溯删除 headless 的原因、移除的 API/测试与现有 `assemble` 接缝。
- [ ] 临时 spike 使用 stub 模型验证：提交一次、完成信号等待、总超时、取消、最后消息输出、退出码、资源 dispose。
- [ ] 验证 runner 可在同一 JVM 连续运行两次、不遗留线程/MCP 进程、不依赖 JavaFX、不输出 key。
- [ ] 定义 `--output-last-message` 对应的库 API 是否应为 `Path`/`Writer` 参数，避免把 CLI 参数带回核心 API。
- [ ] 记录 CI smoke 与离线评测的真实需求和可复用替代方案。

**决策门：**若生命周期和调用契约稳定且自动化收益明确，提交修订桌面唯一入口设计的提案；否则保留 CLI/headless 删除决定。

## Task 6：Hook Windows 运行环境验证

- [ ] 盘点 hook 配置格式、信任流程、执行超时、环境变量和 `HookExecutor` 错误回调契约。
- [ ] 构建或准备干净 Windows VM（无 Git Bash），在 jpackage 镜像运行合成 hook，采集启动、stdout/stderr、退出码、编码、超时和取消行为。
- [ ] 比较 `cmd /c` 与 `powershell -NoProfile -Command`：空格/引号、管道、环境继承、退出码与脚本兼容性；用契约用例做决策。
- [ ] 原型把启动失败送入 agent/UI 可见通知，测试通知包含 hook 阶段和可操作错误信息但不暴露命令秘密。
- [ ] macOS/Linux 回归 `sh -c` 行为；无法运行的平台标注待验证。

**决策门：**Windows 命令语义和桌面反馈均可复现后再改生产 executor。

## Task 7：证据审查与后续实施计划

- [ ] 汇总每个工作包的“已证实/否定/未知”表，附命令、原始输出位置、环境和限制。
- [ ] 更新验证型设计中的结论；未实测的平台事实仍标为未知。
- [ ] 只对通过决策门的方向另建实现 spec/plan；每个实现任务先写失败测试、运行见红、最小实现、模块作用域验证。
- [ ] 对未通过项记录暂缓原因及重新评估触发条件。

## 执行顺序

建议按 `0 → 1 → 3 → 2 → 4 → 5 → 6 → 7`。持久化基准、Provider 清单审计可先产出低风险证据；凭据与跨平台原型需目标系统环境；headless 决策依赖已定案文档审阅；桌面命令接线只在审计完成后开展。

## 交付物

- 本计划对应的命令和环境记录（新增 `docs/superpowers/validation/` 证据文件）。
- 临时原型/基准代码及原始输出，不混入生产发行路径。
- 六项各自的决策记录：实施、暂缓或不做，以及证据和剩余风险。
- 对批准实施项另建 spec 与 implementation plan；本计划自身不授权生产改动。
