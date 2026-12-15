# 桌面端设置页复刻 WorkBuddy：左导航分类 + 右卡片布局 + 设置入口移到左下角

- 日期：2026-12-15
- 状态：已实施（2026-12-15）
- 参考：WorkBuddy 设置页（左栏为搜索框 + 分组导航，右栏为卡片式分组，分组内每行 = 标题 + 说明 + 右侧控件，右上角 ✕ 关闭）

## 1. 目标

1. 把设置页从「六个 provider 页签的单层弹窗」改造成 WorkBuddy 风格的**左导航 + 右内容**设置页，模型配置能力完整保留。
2. 把当前散落在输入区、以及核心已有但桌面未暴露的行为/权限配置收拢进设置页（见 §4 盘点）。
3. 设置入口从顶栏右上角移到**左下角**（侧栏底部）。
4. 不造「假设置」：只有项目里**真实存在接缝**的项才进入设置页，其余明确列为非目标。

## 2. 非目标

- 不复制 WorkBuddy 的产品专属分区（个人主页、套餐与积分、设备连接、电脑数据迁移、助手、浏览器、快捷键）。
- 不做语言切换（当前仅简体中文，无 i18n 资源）。
- 不做外观主题 / 字体大小 / 链接打开方式（仅浅色主题、无字体缩放、链接按设计不导航只显示 title）。
- 不做网络代理 / 开机自动启动 / 锁屏运行 / 系统防休眠（当前桌面端无这些能力）。
- 本期不改核心的 env 读取方式：联网搜索 key、并发、超时等仍由 `System.getenv()` 读取，未透传前不做成设置项（见 §4）。
- 不动输入区里的模型选择器（快速切换保留在原位）。

## 3. 现状与已核准的事实依据

| 事实 | 证据 |
| --- | --- |
| 设置入口在顶栏右上角 | `TopBar` 字段 `settings = new Button("⚙ 设置")`，`DesktopLauncher:74 topBar.setOnSettings(this::openSettings)` |
| 当前设置页是 provider 页签弹窗 | `SettingsDialog extends Dialog<Map<String,String>>`，`TabPane` 遍历 `DesktopSettings.PROVIDERS`，每页 `API Key / Base URL / 模型清单`，`content.setPrefWidth(560)` |
| 当前只持久化 provider 三变量 | `DesktopSettings.save` 仅遍历 `PROVIDERS` 写 `keyVar/baseUrlVar/modelsVar`，其它键会被丢弃；`effective` 合并「设置文件 > 环境变量」 |
| 装配的 env 重载只影响 provider 层 | `CodeTuiApplication.assemble(..., Map<String,String> env)` javadoc：联网搜索 key、并发数、钩子等仍读 `System.getenv()` |
| 联网搜索/并发/超时确实读进程环境 | `AgentTools:507-531`（BOCHA/BRAVE/ZHIPU_SEARCH/DEEPSEEK_SEARCH）、`:754`（CODETUI_CO_AUTHOR）、`:901-921`（并发、TaskOutput 超时） |
| 权限引擎具备运行期切档接口 | `PermissionEngine.mode()/setMode(PermissionMode)/cycleMode()`；`PermissionMode` 枚举 `DEFAULT/ACCEPT_EDITS/PLAN/BYPASS` |
| 桌面端当前未暴露权限模式 | 桌面端 main 源码 grep `PermissionMode` 无命中；`assemble` 只从 `--permission-mode` args 或 `permissions.json defaultMode` 取起始档 |
| 回车发送未持久化 | `ComposerPane` 的 `enterToSend` CheckBox 默认选中，仅运行时状态，不读写任何配置文件 |
| 模型选择器另有持久化 | `ModelPicker` 通过 `ModelPreference.write` 落 `model.json`，位于输入区 |
| 侧栏底部当前只有用户区 | `SessionSidebar` 末尾 `userRow`（头像 + 「本地工作区」） |
| 无 key 提示文案写死了「右上角」 | `DesktopController:178` 文案「点右上角「⚙ 设置」…」，移动入口后必须同步改 |

## 4. 设置项盘点与迁移分析

### A. 本期可直接迁入（已有接缝）

| 设置项 | 当前来源 | 归属左侧项 | 承接方式 |
| --- | --- | --- | --- |
| 六家 provider 的 API Key / Base URL / 模型清单 | 现有 `SettingsDialog` | 模型 | 仅改布局，读写与合并逻辑不变 |
| 回车发送 | `ComposerPane` 复选框 | 通用 | 迁入设置页 + 扩展 `DesktopSettings` 持久化；输入区移除复选框，新增 setter |
| 权限模式（默认档位） | 核心已有，桌面未暴露 | 通用 | 设置页下拉；存设置文件；启动通过 `--permission-mode` 注入；运行期用 `current.runtime().permissionEngine().setMode(...)` |

### B. 需先扩展核心接线（二期，本期只登记不实现）

以下全部经 `System.getenv()` 读取（见 §3），仅改 UI 不会生效，属「假设置」：

| 设置项 | 变量 |
| --- | --- |
| 联网搜索（博查/Brave/智谱/DeepSeek） | `BOCHA_API_KEY` `BOCHA_SEARCH_COUNT` `BRAVE_API_KEY` `BRAVE_SEARCH_COUNT` `ZHIPU_SEARCH_ENABLED/COUNT/ENGINE` `DEEPSEEK_SEARCH_ENABLED/COUNT` |
| 并发与超时 | `CODETUI_SUBAGENT_CONCURRENCY` `CODETUI_BACKGROUND_CONCURRENCY` `CODETUI_LLM_READ_TIMEOUT_SECONDS` `CODETUI_TASK_OUTPUT_TIMEOUT_SECONDS` `CODETUI_STREAM_RETRY` |
| 视觉输入 | `CODETUI_VISION` `DEEPSEEK_VISION_TRANSPORT` `CODETUI_VISION_*` 预算 |
| 工具限额 | `CODETUI_MAX_CALLS_PER_TOOL` `CODETUI_MAX_TOTAL_TOOL_CALLS` |
| 思考强度 | 核心 `registry.thinkingSettings/saveThinkingSettings` 已有，桌面未接线 |

**前置改造**：让 `assemble(..., env)` 把合并后的 env 透传到 `AgentTools` 与相关 `fromEnv()` 配置（改动面在核心，需单独 spec）。

### C. 不迁移 / 保留原处

- 模型选择器：保留在输入区快速切换。
- 权限规则、hooks、MCP 配置：项目级 `.codetui/*.json`，保留文件与能力面板（`/hooks` 等），不塞进全局设置页。
- Goal 配置与目标循环：运行期交互，保留能力面板。
- WorkBuddy 专属分区及本项目不存在的功能（语言/外观/字体/代理/自启等）。

## 5. 界面设计

### 5.1 整体布局

- **入口**：`SessionSidebar` 底部（左下角）新增 `⚙ 设置` 按钮（默认常显——无 key 时它是唯一出路，沿用 `TopBar` 既有注释的约束）；暴露 `setOnSettings(Runnable)`。`TopBar` 移除 settings 按钮与对应绑定；`DesktopLauncher` 改为 `sidebar.setOnSettings(this::openSettings)`。`DesktopController:178` 的引导文案同步改为「左下角」。
- **设置页**：`SettingsDialog` 改为左右分栏（内部 `BorderPane`：左导航 + 右 `ScrollPane`），窗口适当放大（约 960×680）：
  - 左栏（约 200px）：顶部搜索框「搜索设置项」；下方按 `设置` / `功能` 分组列出导航项；选中项高亮。
  - 右栏：顶部当前分类标题；正文为分组卡片（白底圆角 + 轻投影，配色沿用 app.css 灰阶 + 品牌蓝）；每组有组标题（如「常规」「权限」），组内每行 = 左侧标题 + 灰色说明，右侧控件（下拉/开关/输入）。
  - 右上角 ✕ 关闭；底部保留「保存 / 取消」（沿用现有「保存后写盘 → 立即重连」语义）。
- **控件样式**：`app.css` 新增 `.settings-card` `.settings-row` `.settings-row-title` `.settings-row-desc` `.settings-nav-item(.selected)` `.settings-section-label` `.settings-search` `.toggle-switch` `.settings-combo`；只用 `-fx-*` 属性，不用 box-shadow。

### 5.2 导航与内容映射（本期）

| 左侧项 | 分组 | 内容行 / 控件 |
| --- | --- | --- |
| 通用 | 常规 | 回车发送（开关） |
| 通用 | 权限 | 权限模式（下拉：默认 / 接受编辑 / 计划；是否含 BYPASS 见 §7 待定项） |
| 模型 | provider 分组（六家） | API Key（密码框）/ Base URL / 模型清单；保留每页说明与「清空 = 回落环境变量」 |

搜索框按标题、说明、关键词过滤导航项/内容行；无匹配给空态提示。

### 5.3 持久化设计

- 复用 `~/.codetui/desktop-settings.env` 作为唯一设置文件（不新增配置文件）。
- `DesktopSettings` 扩展：新增受控的桌面偏好键（如 `DESKTOP_ENTER_TO_SEND`、`DESKTOP_PERMISSION_MODE`）；`load` 已能读任意 `KEY=VALUE`；`save` 由「只写 PROVIDERS」改为「写 PROVIDERS + 受控的桌面偏好键」（白名单，未识别键不写），并补单测覆盖。
- 布尔值约定（如 `true/false`）需在计划里定案并单测；空值 = 使用默认。
- 生效时机：仅改模型相关配置才触发 `controller.reassemble(merged)`；纯偏好项就地生效（回车发送 `composer.setEnterToSend(...)`；权限模式启动通过 args 注入 + 运行期 `setMode`）。
- 权限模式的持久化位置定为桌面设置文件（而不是项目级 `permissions.json defaultMode`）：桌面用户不编辑项目 `.codetui/` 文件，且与其它桌面设置同源。

## 6. 被淘汰的备选

- **保留 TabPane 只加分类**：不符合 WorkBuddy 左导航视觉，淘汰。
- **设置做成独立 Stage / 应用内覆盖页**：先用 Dialog（改动小、复用现有 `showAndWait` 流程），需要非模态时再换，本期不做。
- **把 env-only 项直接做成设置项**：核心读 `System.getenv()`，面板改了不生效，淘汰，列二期并写明前置改造。
- **把权限规则/MCP/hooks 搬进设置页**：项目级文件 + 已有能力面板，淘汰。
- **把模型选择器搬进设置页**：输入区快速切换更顺手，淘汰。
- **独立 `desktop-prefs.env`**：两套文件增加解释成本，本期合并进 `desktop-settings.env`。

## 7. 待确认项

已定案（2026-12-15，按建议执行）：
1. 权限模式下拉**不含 `BYPASS`**（核心 `--permission-mode` 本就拒绝 BYPASS，只能在对话中运行期显式切换）。
2. 搜索框**本期实现**（过滤逻辑在 `SettingsCatalog.filter/matchingCategories`，纯函数单测）。
3. provider **采用纵向卡片**（每张卡一家，内部三行输入）。

## 8. 分期

| 期 | 内容 | 状态 |
| --- | --- | --- |
| 一期 | 左导航 + 右卡片布局复刻（模型配置迁入）、设置入口移到左下角并改文案、回车发送迁入并持久化、权限模式迁入（含启动 args + 运行期 setMode） | 待实施 |
| 二期 | 联网搜索/并发/超时/视觉/工具限额迁入（前置：核心透传 env）、思考强度 UI | 未开始 |
| 非目标 | WorkBuddy 专属分区与当前不存在的功能 | 不做 |

## 9. 验收

- 单测先红后绿：`DesktopSettings` 新键读写/保存不丢偏好/合并规则；回车发送初始值与回调（可测纯函数）；权限模式参数生成纯函数；设置搜索过滤纯函数。
- 桌面端全量测试按仓库约定命令执行并绿。
- `--smoke` 现有断言保持绿（回车发送默认仍为 true）。
- 手工冒烟：左下角设置按钮可见；左导航切换正常；改回车发送/权限模式保存后立即生效且重启保留；配置 key 保存仍立即重连。
