# 实施计划：桌面端设置页复刻 WorkBuddy（左导航 + 右卡片 + 入口左下角）

- 日期：2026-12-15
- 对应设计：`docs/superpowers/specs/2026-12-15-desktop-settings-redesign-design.md`
- 总原则：每个任务「先写失败测试 → 跑到红 → 最小实现 → 跑到绿 → 提交」。测试命令用模块作用域：
  - `mvn -pl springai-code-tui-desktop -am test -Dtest='<类>' -Dsurefire.failIfNoSpecifiedTests=false`
  - 桌面全量：`mvn -pl springai-code-tui-desktop -am test`

## 任务 0：确认待定项（不写代码）

对齐设计 §7 的三个决策：
1. 权限模式下拉是否包含 `BYPASS`；
2. 搜索框本期是否实现；
3. 模型页采用纵向卡片还是内部子页签。

## 任务 1：可测的设置目录模型 + 搜索过滤（纯逻辑）

- **红测**：新增 `SettingsCatalogTest`（或并入现有 view 测试）断言：目录包含「通用」「模型」分组；`filter("回车")` 命中回车发送项；`filter("key")` 不命中中文项但命中模型项（按实际关键词）；空查询返回全部；无匹配返回空。
- **实现**：新增 `desktop/view/SettingsCatalog.java`，纯数据 `Spec(id, group, title, description, keywords)` + 分组结构 + `filter(query)`；不依赖 JavaFX。
- **绿**：跑该单测。
- **提交**：`feat: 设置页目录模型与搜索过滤`。

## 任务 2：设置布局复刻（左导航 + 右卡片），模型配置迁入

- **红测**：先验证已有 `SettingsDialog` 的收集语义有测试覆盖（如无则补一个纯函数测试覆盖「只收集非空项」——把 `collect` 逻辑抽成包内静态纯函数以便无 JavaFX 可测）。
- **实现**：
  - `SettingsDialog` 改为 `BorderPane`（左导航 `VBox` + 右 `ScrollPane` 卡片区），尺寸约 960×680，右上角 ✕。
  - 左导航：搜索框 + `设置`/`功能` 分组 + 当前分类高亮。
  - 右栏：按分类渲染卡片；「模型」页六家 provider 渲染为纵向卡片，每行 `API Key / Base URL / 模型清单`，保留原有每页说明与「清空=回落环境变量」。
  - `app.css` 新增 `.settings-card/.settings-row/.settings-row-title/.settings-row-desc/.settings-nav-item/.settings-section-label/.settings-search/.toggle-switch/.settings-combo`。
  - 保留 `setResultConverter` 与 `openSettings` 的落盘/重连流程不变。
- **绿**：相关单测 + `--smoke` 仍通过。
- **提交**：`feat: 设置页改为左导航+右卡片的 WorkBuddy 风格布局`。

## 任务 3：设置入口移到左下角

- **红测**：为 `DesktopLauncherTest` 或新增 `SessionSidebarTest` 补断言（若可无头实例化不可行，则把「底部入口」逻辑抽成可测的接线检查；至少断言 `TopBar` 不再暴露设置按钮相关的旧状态 / 或 `DesktopLauncher` 接线方法存在）。注意 JavaFX 节点测试在本仓库较少，优先把可断言的行为抽成无头纯函数。
- **实现**：
  - `SessionSidebar` 底部新增 `⚙ 设置` 按钮，暴露 `setOnSettings(Runnable)`。
  - `TopBar` 移除 `settings` 按钮与 `setOnSettings`。
  - `DesktopLauncher` 改为 `sidebar.setOnSettings(this::openSettings)`，删除 `topBar.setOnSettings(...)`。
  - `DesktopController:178` 的引导文案改为「点左下角「⚙ 设置」…」。
- **绿**：`DesktopLauncherTest` 等现有单测 + `--smoke`。
- **提交**：`feat: 设置入口移到侧栏左下角`。

## 任务 4：回车发送迁入设置页并持久化

- **红测**（`DesktopSettingsTest` 先补）：
  - 含 `DESKTOP_ENTER_TO_SEND=false` 的文件能被 `load` 读出；
  - `save` 写出该键（非空时），且不破坏 provider 三键；
  - `merge`：设置文件 `false` 覆盖环境变量，空值不覆盖。
  - 新增纯函数测试：缺失/非法值回落默认 `true`。
- **实现**：
  - `DesktopSettings` 增加桌面偏好键常量与白名单写入；新增读取布尔偏好的纯函数。
  - `ComposerPane`：暴露 `setEnterToSend(boolean)` 与变更回调；移除/隐藏输入卡片里的复选框（根据定案），保持默认 `true` 与 `isSendKey` 既有行为。
  - `DesktopLauncher` 启动时读偏好应用到 composer；设置页「通用/常规」渲染开关，保存时写入设置文件并就地通知 composer（不触发 reassemble）。
- **绿**：`DesktopSettingsTest` + `ComposerKeyTest` + 桌面全量。
- **提交**：`feat: 回车发送设置迁入设置页并持久化`。

## 任务 5：权限模式迁入设置页

- **红测**：
  - `DesktopSettingsTest`：`DESKTOP_PERMISSION_MODE=plan` 读写与非法值回落 `DEFAULT`。
  - 新增纯函数测试：根据偏好生成启动参数（如 `--permission-mode plan`；`DEFAULT` 不传参）。
- **实现**：
  - `DesktopLauncher`/`DesktopController.assembleAsync` 支持传入由设置生成的 args（保持 `new String[0]` 的既有调用兼容，新增重载或参数化）。
  - 设置页「通用/权限」渲染下拉（默认/接受编辑/计划，按定案是否含 BYPASS）。
  - 保存后：写盘；若已装配则调用 `assembled.runtime().permissionEngine().setMode(...)` 就地生效；启动时由 args 注入保证首装生效。
- **绿**：相关单测 + 桌面全量 + `--smoke`。
- **提交**：`feat: 权限模式迁入设置页`。

## 任务 6：整体验证

- 运行 `mvn -pl springai-code-tui-desktop -am test`（桌面全量）。
- 运行 `mvn -DskipTests package` 确认全仓编译通过。
- 启动 `--smoke` 冒烟，确认既有断言全绿（回车发送默认 true、追踪按钮等）。
- 手工验收：
  1. 左下角「⚙ 设置」可见并打开新布局；
  2. 左导航切换与搜索过滤正常；
  3. 修改回车发送/权限模式保存后立即生效，重启后保留；
  4. 配置 API Key 保存后仍立即重连。
- 检查 `git diff --check` 与工作树状态。
- 提交：`test: 设置页复刻回归与验证`（或并入对应任务提交）。

## 约束

- 不引入新第三方依赖；CSS 仅用 JavaFX 支持的 `-fx-*` 属性。
- 不把 env-only 项做成假设置（列二期，前置改造另立 spec）。
- 不改核心的 env 读取逻辑；只在桌面端用既有接口（`--permission-mode` args、`PermissionEngine.setMode`）。
- 每一步都跑验证；预期 WARNING 日志按仓库纪律 capture 并断言。
