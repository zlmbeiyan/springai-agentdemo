# springai-core-demo —— Spring AI 核心能力（原始 API · 纯 Java）

**不依赖 Spring Boot**，直接用 Spring AI 的原始库。所有对象（`ChatModel`、`ChatClient`、
`EmbeddingModel`）都在 `CoreDemoApplication.main` 里**手动创建**——这正是为了让你看清“东西是怎么一步步造出来的”。
对话模型由 `model-config.yml` 配置：本机 Ollama、DeepSeek、千问等 OpenAI 兼容 API 都只是配置项，
切换时只改 YAML、不碰代码。对照 `springai-boot-demo` 即可体会自动装配省了多少代码。

## 模型配置

所有模型配置都在 `src/main/resources/model-config.yml`（打包进 jar 的默认模板）。
**切换模型只改 `active`**，代码不用动：

```yaml
active: qwen          # local / deepseek / qwen / openai，或你自己加的名字

models:
  qwen:
    type: openai      # 千问走 DashScope 的 OpenAI 兼容模式
    base-url: https://dashscope.aliyuncs.com/compatible-mode/v1
    api-key: ${DASHSCOPE_API_KEY}
    model: qwen4-max
    temperature: 0.7
```

支持的 `type`：

| type | 用途 | 必填 |
| --- | --- | --- |
| `ollama` | 本机模型 | `base-url`、`model` |
| `deepseek` | DeepSeek 原生客户端 | `api-key`、`model` |
| `openai` | 任意 OpenAI 兼容端点（千问 / OpenAI / 自建网关） | `api-key`、`base-url`、`model` |

加一家新平台：在 `models` 下加一条，把 `active` 指过去即可。

## 运行

```bash
# 默认 active: local，需先 ollama pull qwen3:4b
mvn -pl springai-core-demo -am package        # 先构建（生成 jar 与 target/lib）
java -jar springai-core-demo/target/springai-core-demo.jar
```

切到千问：`active` 设为 `qwen`，再提供 key：

```bash
export DASHSCOPE_API_KEY=你的key      # PowerShell: $env:DASHSCOPE_API_KEY="你的key"
java -jar springai-core-demo/target/springai-core-demo.jar
```

环境变量 `MODEL_PROVIDER` 可临时覆盖 `active`（如 `MODEL_PROVIDER=deepseek`），不必改文件。
启动后按菜单输入序号运行。

### 改配置但不想重新打包

`model-config.yml` 按以下顺序查找，前面的优先：

1. `-Dmodel.config=<路径>` 或环境变量 `MODEL_CONFIG`
2. 工作目录下的 `model-config.yml` / `model-config.yaml`
3. jar 同目录下的同名文件
4. jar 内置的默认模板

把模板复制到工作目录或 jar 同目录再改即可；这两个覆盖位置已被 `.gitignore` 忽略。
密钥建议用 `${环境变量名}` 占位符；确实要写明文时，只写在那份被忽略的外部文件里，别写进 `src/main/resources`。

## 示例清单

| 菜单项 | 示例 | 关键类 | 你将学到 |
|------|------|--------|---------|
| 1 | 基础对话 | `ChatDemo` | `ChatClient` 的 `prompt().user().call().content()` 同步调用 |
| 2 | Prompt 模板 | `PromptTemplateDemo` | 用 `{占位符}` + `param()` 组织提示词；`system()` 设定角色 |
| 3 | 流式输出 | `StreamDemo` | 用 `stream()` 获得打字机式的逐段输出（`Flux`，Reactor 的响应式流——逐段到达、逐段打印，不等全文） |
| 4 | 结构化输出 | `StructuredOutputDemo` | 用 `entity(...)` 让模型直接返回 Java 对象 / List |
| 5 | 文本向量化 | `EmbeddingDemo` | 用本地 `EmbeddingModel` 把文字转向量，并算余弦相似度 |
| 6 | RAG 检索增强（手写） | `RagDemo` | 手写「存知识 → 检索 → 拼上下文 → 提问」，看清 RAG 每一步原理 |
| 7 | 模块化 RAG（advisor） | `RagAdvisorDemo` | 用 `RetrievalAugmentationAdvisor`，一行 `.advisors(rag)` 自动完成检索+增强 |

## 两种 RAG 写法对比（示例 6 vs 示例 7）

RAG 在本模块给了**两种写法**，建议对照看：

- **示例 6 `RagDemo`（手写）**：自己 `vectorStore.similaritySearch(...)`、自己把检索到的文本拼进提示词。
  代码长，但每一步都看得见，适合理解 RAG 原理。
- **示例 7 `RagAdvisorDemo`（模块化）**：把检索器交给 `RetrievalAugmentationAdvisor`，业务代码只需
  `.advisors(ragAdvisor)` 一行，检索→拼上下文→增强提问全自动。这才是官方推荐的地道写法。

`RetrievalAugmentationAdvisor` 是“模块化”的——检索（`DocumentRetriever`）、查询改写（`QueryTransformer`）、
查询扩展（`QueryExpander`）、结果合并（`DocumentJoiner`）、提示增强（`QueryAugmenter`）都是可插拔组件，
本示例只用了基于向量库的 `VectorStoreDocumentRetriever`，其余用默认。需要 `spring-ai-rag` 依赖。
示例里用 `LoggingRetriever` 装饰器把“自动检索到了哪些文档”打印出来。参考官方文档
[Retrieval Augmented Generation / RetrievalAugmentationAdvisor](https://docs.spring.io/spring-ai/reference/api/retrieval-augmented-generation.html#_retrievalaugmentationadvisor)。

## 看点：手动接线

打开 `CoreDemoApplication.java`，重点看 `main` 方法里这几步（都是“原始 API”）：

1. `ModelConfigLoader.load()` + `ChatModelFactory.create(config)` —— 读 `model-config.yml` 的 `active`，
   按 `type` 建 Ollama / DeepSeek / OpenAI 兼容模型（加载器负责找文件、解析 YAML、展开 `${环境变量}`）。
   这两个类在公共模块 `springai-model-config` 里，`agent-demo` 共用同一套
2. `ChatClient.builder(chatModel).defaultSystem(...).build()` —— 高层对话入口
3. `new EmbeddingModelProvider(...)` —— 本地向量模型**懒加载**，示例 5/6/7 真正用到时才 `afterPropertiesSet()`
4. 手动把各 Demo 放进 `List<Demo>` 交给 `ConsoleMenu`

> 这一步在 `springai-boot-demo` 里【全部由 starter 自动完成】。

## 关于向量模型

对话可走本机 Ollama、DeepSeek 或千问等 API；**向量始终走本地 ONNX 模型**（`spring-ai-transformers`），
因为这些对话 API 不提供向量能力。

向量模型是**懒加载**的：只有运行示例 5/6/7 时才加载，所以聊天示例不会被首次下载卡住。

**优先用本地文件**：把 `model.onnx` 与 `tokenizer.json` 放到 `~/.spring-ai/all-MiniLM-L6-v2/`，
`embedding` 三个字段留空即可自动使用，完全不联网（下载地址被墙也不影响）。
放在别处时显式配置：

```yaml
embedding:
  model-resource: file:/D:/models/all-MiniLM-L6-v2/model.onnx
  tokenizer-resource: file:/D:/models/all-MiniLM-L6-v2/tokenizer.json
  cache-dir: D:/models/cache      # 可选：改缓存目录
```

都没有本地文件时才回退到库内置的 GitHub 地址，**只下载一次**：缓存在 `~/.spring-ai/model-cache`
（可用 `embedding.cache-dir` 改），之后命中缓存、不再联网。
`file:` / `classpath:` 资源不参与缓存，直接读本地文件。
本机对话模型没 pull 时 Ollama 会返回 404，用 `ollama list` 查已有模型。

## 打包方式说明

本模块不是 Spring Boot 应用，用 `maven-jar-plugin`（写入 Main-Class）+ `maven-dependency-plugin`
（把依赖复制到 `target/lib/`）打成标准可执行 jar。这样原生库（ONNX）能正常加载，`java -jar` 直接运行。
