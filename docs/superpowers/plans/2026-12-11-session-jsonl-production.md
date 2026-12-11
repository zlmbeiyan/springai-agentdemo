# 会话 JSONL 持久化实现计划

设计依据：[FileSessionRepository 追加日志改造](../specs/2026-12-11-session-jsonl-production-design.md)。

## 全局约束

- Java 17；只改 `springai-code-tui` 会话持久化及其测试。
- 每项先写测试，运行到红，再最小实现并跑绿；预期日志要显式断言。
- 旧 `.json` 文件与版本/CAS/压缩 replace/fork 语义必须兼容。
- 当前工作树改动需持续检查，不覆盖用户文件。

## Task 1：测试契约

- [ ] 在 `FileSessionRepositoryTest` 增加新格式读写/重开、legacy `.json` 读取、追加顺序与版本递增测试。
- [ ] 增加 JSONL 尾部半行恢复与中间损坏记录拒收测试，捕获并断言 warning。
- [ ] 增加 replace 形成重放基线、CAS 命中/冲突、fork/delete 覆盖快照和日志测试。
- [ ] 新测试运行并保留真实失败输出（红）；若测试对旧实现已绿，则重新设计能区分新行为的断言。

## Task 2：格式与读取器

- [ ] 引入版本化 line DTO 与独立 encode/decode 方法；普通旧 JSON 格式保持原解析路径。
- [ ] 实现快照加增量重放；只有末行不完整允许截断恢复，中间坏行整份拒收。
- [ ] 测试红→实现→相关 `FileSessionRepositoryTest` 全绿。

## Task 3：串行追加与内存语义

- [ ] 为会话写操作建立串行化接缝；append 单条记录，不重新序列化历史。
- [ ] 内存事件列表变更和 version 分配与记录顺序一致；查询对内部集合做不可变快照。
- [ ] 文件失败保持既有内存可用行为并显式断言日志/版本结果。
- [ ] 覆盖并发追加、CAS 冲突、并发读取；测试红→实现→全绿。

## Task 4：替换、压实与文件生命周期

- [ ] replace 写完整基线记录；验证 compaction appendEvents 与 replaceEvents 两种路径。
- [ ] 到阈值后压实成临时快照并原子替换；重启恢复须可选择旧快照+日志或新快照。
- [ ] delete/过期删除清理全部关联文件；fork 产生独立快照/日志。
- [ ] 覆盖压实临界故障注入（临时文件写后、替换前、替换后），测试红→实现→全绿。

## Task 5：基准和回归

- [ ] 独立 harness 在固定 JVM/机器上跑 10,000 个小事件与 32–64 KB 事件；预热后至少五轮，报告 P50/P95/P99、总耗时、累计字节。
- [ ] 记录旧实现基线与新实现相同环境结果；不以单次数字宣称数量级改善。
- [ ] `mvn -pl springai-code-tui test`；若本机环境触发与改动无关的 shell 平台用例失败，记录失败并按仓库指南单独确认。
- [ ] 检查 `git diff --check`、状态文件格式与 legacy fixture；提交前确认无用户改动混入。

## 提交

提交信息：`perf: 降低文件会话追加写盘开销`。实现和测试在同一提交；spec/plan 与实现可分开提交。
