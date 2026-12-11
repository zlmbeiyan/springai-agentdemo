# Task 0–3 验证记录

- 日期：2026-12-11（Asia/Shanghai）
- 基线 HEAD：`e7e9550c20ac1a7f2ae86b8a9d15c4756b5e7fc3`
- 工作树：开始本轮时仅有本对话新增设计稿（暂存）和计划（未暂存）；此前首次盘点时出现的多项改动在本轮开始前已不在工作树，故不能沿用旧盘点结果。
- 本机：Windows；具体 Maven/JDK 版本与性能基准尚未采集。

## Task 0：基线

已记录 HEAD 和初始 status。新增验证产物仅有本记录文件；既有源码未改。本轮没有执行 reset、stash 或清理操作。

## Task 1：持久化

### 源码确认

`FileSessionRepository.appendEvent` 和 `appendEvents` 在 `ConcurrentHashMap.compute` 回调内复制 `base.events()`、构建新 `SessionData`、调用 `persist`。`persist` 序列化完整 DTO，写 `.tmp` 后 move 覆盖原 `.json`。此路径同步执行，因此当前实现确有锁区间内全量序列化和磁盘 IO。

### 尚未完成的实测

没有运行 10,000 事件基准，也没有实现或运行 JSONL 原型。因此本记录不提供 P95、总写入字节、数量级提升或 UI 掉帧结论。依据仓库要求，性能数据未实测前不写估算值。Task 1 未通过决策门。

### 下一步

先新增语义回归测试并确认红，再写可重复的 Java benchmark harness；需要事件构造器、Jackson DTO、磁盘和 JVM 参数全部与生产路径一致，避免用 Python/模拟序列化数据代替实现基准。随后隔离比较同步 JSON、append log 与串行 writer 原型，并记录 crash/flush 语义。

## Task 2：凭据保护

### 源码确认

`DesktopSettings.save` 将非空设置行以 `KEY=VALUE` 形式写到 UTF-8 文件；`load` 将 `=` 之后内容原样放进 map。源码路径确认纯文本行为。没有读取或打印用户实际 settings 文件，也未接触任何真实凭据。

### 尚未完成的实测

本轮没有调用 Windows DPAPI，也未在 macOS Keychain 或 Linux Secret Service 上验证凭据服务；没有新增依赖或修改用户设置。平台方案仍未决，不能宣称 DPAPI/JNA 或 shell 命令可用。

### 下一步

先从合成随机字节开始，做当前用户 DPAPI 独立 spike（保护、重启解密、损坏/错误用户失败），并验证打包 JDK/权限；另外两平台须目标系统实机验证。明确降级策略后才决定产品设计。默认不静默写明文。

## Task 3：Provider 清单

### 源码确认

`DesktopSettings.PROVIDERS` 有六项：DeepSeek、智谱、Qwen、Anthropic、OpenAI、OpenCode Go。`CodeTuiApplication.createProviderRegistry` 手写构造同样六类 provider，故当前 provider 集合一致，但配置事实确实在两个位置重复维护。

`ModelContextWindows` 用运行时环境变量解析自定义窗口与未知模型默认值；它不是逐 provider 静态元数据清单。`VisionModels` 是按模型名前缀的视觉能力 allowlist，粒度是模型而不是 provider。二者不能简单由 ProviderSpec 中一个“context window / vision capability”字段完全替代：需要模型级能力表和自定义覆盖规则。

根 `pom.xml` 声明 Spring AI 2.1.0。仓库 `docs/implementation-map.md` 中 Provider 数量写六家。计划里提到的 `bin/config.env.example` 与 `docs/guide/vision.md` 在仓库根节点不存在，但实际存在于核心模块内：`springai-code-tui/src/package/bin/config.env.example` 与 `springai-code-tui/docs/guide/vision.md`（后者在 `implementation-map.md` 与 `docs/guide/reference.md` 中以模块内相对路径正确引用）。路径已重新定位，待按实际位置核对示例配置与视觉指南的内容漂移。

### 原型/测试状态

本轮没有新增 ProviderSpec 原型，也未跑 Maven 测试。未完成自动一致性测试，不声称注册表方案已验证。初步边界建议：核心 ProviderSpec 只承载 provider 级连接字段及模型默认值；上下文窗口和视觉能力继续为模型级元数据/override，由注册表或独立模型能力表引用 provider id。

### 下一步

已定位实际路径（`springai-code-tui/src/package/bin/config.env.example` 与 `springai-code-tui/docs/guide/vision.md`）；下一步整理六家 provider 的默认模型解析、思考档位、上下文覆盖和视觉前缀来源。原型需要证明 Desktop Settings、registry 构造都能消费核心模块的纯 Java 描述，之后再写集合一致性测试并做反向变异确认。

## 本轮结论

Task 0 完成基线记录；Task 1–3 已完成源码验证与待办收敛，但原计划要求的基准、平台 API 实测和可执行原型尚未完成。当前可以确认实现问题的位置与配置重复点；不能确认性能收益、平台凭据可行性或 ProviderSpec 的最终结构。进入生产实施的决策门均未通过。
