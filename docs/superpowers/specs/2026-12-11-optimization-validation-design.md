# 后续优化方向验证型设计

- 日期：2026-12-11
- 状态：验证阶段；不构成实现批准

## 目标

把会话持久化、密钥存储、Provider 配置单一来源、桌面端能力入口、headless 库入口、跨平台 Hook 六项候选优化变成有证据的决策：先复现现象、测量成本、验证平台能力与兼容路径，再决定是否实现及其边界。

## 已从源码确认的事实

1. `FileSessionRepository.appendEvent` 与 `appendEvents` 在 `store.compute` 中复制整个事件列表并调用 `persist`；`persist` 在同一调用栈序列化整个 `SessionData` 并写临时文件、move。故每次 append 有同步磁盘 IO 且受该 key 的 ConcurrentHashMap 原子更新区间包围。累计字节量随事件历史增长；具体用户卡顿、10,000 条延迟与数量级收益尚未测量。
2. `DesktopSettings.save` 将设置写为 `KEY=VALUE` 明文；`load` 对值原样读回。`PROVIDERS` 独立列出六家 provider，`CodeTuiApplication.createProviderRegistry` 另有构造逻辑。应进一步核对配置清单的实际漂移，不能仅据注释断言当前已漏配。
3. 根 `pom.xml` 写有 `spring-ai.version=2.1.0`；项目级指令 `AGENTS.md` 原称 2.0.x，已于 2026-12-11 修正为 2.1.0，指令与构建文件当前一致。升级/回退原因及其他版本绑定需单独核查。
4. `HookExecutor`、`SkillCatalog`、`BackgroundTaskRegistry`、`GoalManager`、`Interjections`、`ModelContextWindows` 与 `VisionModels` 均存在。桌面端已接入 GoalManager 恢复与状态提示，因此“能力完全未接线”不成立；其余能力是否有间接接线须逐项追踪调用图，不以单纯引用计数代替用户可达性。
5. `2026-12-10-desktop-only-interaction-design.md` 明确将 headless 删除作为已定决策，且 `CodeTuiApplication` 保留 `assemble`。恢复 headless 库 runner 属于推翻/修订该决策，必须由验证结果支持。

## 验证工作包与决策门

### A. 会话持久化

- 建立基线基准：固定 JVM、磁盘、事件形状（小事件与含工具输出的大事件）、预热、重复次数；测 10,000 次 append 的 P50/P95/P99、总耗时、累计写入字节、峰值堆、并发 `findEvents` 延迟。提供现状实现与候选原型同机对照。
- JSONL 原型需验证：既有 `.json` 迁移/读取、尾行截断恢复、replace/压缩/分叉/删除、版本 CAS、多个进程同时访问、磁盘满/权限失败、退出前 flush、后台队列积压上限。
- **暂不采用“在 compute 内复制 List 后异步写盘”作为最终形态**：它仍在锁内 O(n) 复制；若异步落盘，内存可见与崩溃持久性语义也改变。原型比较 append-only log、每会话串行 writer 与快照压实，明确同步 API 的耐久保证。
- 决策门：只有基准确认写盘/复制占主导，且原型在恢复、CAS、替换语义下成立，才定格式与刷盘策略。

### B. API key 存储

- 盘点 Java 17 下各发行平台可用的凭据保护原语、依赖许可/打包体积与无交互启动能力；Windows 原型测试当前用户 DPAPI（禁止 machine scope），验证同用户解密、其他用户/机器失败、乱码/损坏、旧明文兼容与原子迁移。
- macOS Keychain、Linux Secret Service 通过目标平台实机验证；不能以 Windows 原型推断三平台。无安全凭据库时默认拒绝静默明文回退，先比较“阻止保存并提示”与用户显式选择不加密的可用性。
- 决策门：选按平台原生凭据库还是统一加密容器；定义日志脱敏、导入导出与迁移回滚后再实施。

### C. Provider 单一来源

- 盘点六家 provider 的构造参数、默认模型、上下文窗口、视觉与 thinking 能力、别名/特例；绘制现有配置来源矩阵，并对比 `springai-code-tui/src/package/bin/config.env.example`、`springai-code-tui/docs/guide/vision.md`、desktop settings。
- 用 `ProviderSpec` 原型由注册表驱动设置面板和 registry 装配；验证公共字段能统一表达，provider 特例不被过度抽象。测试机器可检查示例 env 的 key 集合，不宜自动生成大段解释性文档。
- 决策门：证明核心与 desktop 可共享该注册表且不会反向依赖 JavaFX 后，再决定注册表归属模块。

### D. 桌面端能力入口

- 逐项追踪 `/context`、手动压缩、后台任务、会话 fork、技能、hooks、goal、插话、自动压缩：核心 API、已存在的桌面接线、UI 可达性、线程模型、授权/错误呈现。
- 做命令面板交互原型（搜索/键盘选择/可访问名称），先只接只读 `/context` 与 `/tasks` 只读视图；再评估会改变会话/启动后台工作的命令。不得直接假设旧 slash command 可原样迁移。
- 决策门：由只读原型验证发现性与 JavaFX 生命周期后，再排写操作命令。

### E. Headless 库 runner

- 先写独立 spike，不恢复 CLI：用 stub 模型验证提交、完成信号、超时、取消、最后消息输出、退出码映射、资源关闭；检查公开 API 是否能不暴露桌面类并支持 CI 重复调用。
- 对照 12-10 已定案的移除决定，调查移除原因及当前测试/装配契约。只有自动化收益明确且资源/取消语义可稳定定义，才提案修订该设计。

### F. Hook 跨平台

- 核实 Hook 配置中的命令是 shell 脚本还是 argv、已有信任/审批语义；在干净 Windows 自包含镜像（无 Git Bash）实测。比较 cmd 与 PowerShell 对引号、环境、退出码、超时、编码的语义，不先选定解释器。
- 验证执行失败可通过现有 `AgentListener`/桌面通知通道呈现，且不会泄漏命令中的秘密。
- 决策门：有 Windows 契约测试及 UI 可见失败反馈后再改默认行为。

## 非目标

本阶段不修改生产行为、不迁移用户密钥、不改会话格式、不增加 provider、不恢复 CLI，也不把当前工作树中未提交改动混入原型。

## 风险与约束

工作树存在大量暂存和未暂存改动，文件归属尚未确认。验证型原型必须隔离在独立目录/分支或仅新增设计产物，不覆盖现有用户改动。所有新增测试按仓库规则先见红；基准不是正确性测试，不得据此声称行为已验证。
