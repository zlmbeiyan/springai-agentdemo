package io.github.javaside.springai.codetui.agent.llm;

import com.openai.errors.OpenAIServiceException;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * 把服务商的「致命错误」翻译成用户能照做的中文提示（纯函数）。
 *
 * <p><b>为什么需要</b>：原样抛给界面的是
 * {@code com.openai.errors.PermissionDeniedException: 403: Free quota exhausted. To continue
 * accessing the model on a paid basis, please add funds or disable the "use free tier only"
 * mode in the management console.}——一行 200 多字符的英文异常名 + 服务商控制台术语，
 * 用户既看不懂「为什么停」，也不知道「该点哪里」。
 *
 * <p><b>只认「重试也没用」的几类</b>：额度耗尽、Key 无效/无权限、余额不足、模型不存在、
 * 模型不支持流式（如百炼 qwen-mt 翻译系列）。限流（429）不走这里——那是可重试的，
 * 交给 {@code RetryingChatModel} 与限额等待。
 *
 * <p><b>判据用关键词而不是只认状态码</b>：同一条 403 在不同服务商含义不同（有的表示 Key 错，
 * 有的表示免费额度用尽），而各家 message 的措辞是唯一能区分的线索；状态码只作为兜底。
 */
public final class ProviderErrors {

    /** 一条翻译规则：任一关键词命中即采用（关键词一律小写比较）。 */
    private record Rule(List<String> keywords, String friendly) {
    }

    private static final List<Rule> RULES = List.of(
            new Rule(List.of("free quota exhausted", "use free tier only", "free tier only",
                    "free quota", "免费额度"),
                    "模型服务商的免费额度已用尽：请到服务商控制台充值，或关闭「仅用免费额度」模式；"
                            + "也可以在「⚙ 设置」里换成其它 Key / 模型后重发。"),
            new Rule(List.of("insufficient balance", "insufficient_quota", "余额不足", "欠费"),
                    "账户余额或额度不足：请充值后重发。"),
            new Rule(List.of("invalid api key", "incorrect api key", "invalid_api_key",
                    "api key not valid", "unauthorized", "authentication"),
                    "API Key 无效或已失效：请在「⚙ 设置」里重新填写该 provider 的 Key。"),
            new Rule(List.of("model not found", "model not exist", "model_not_exist", "no such model",
                    "does not exist", "unknown model", "invalid model"),
                    "模型不存在或该 Key 无权访问：请在「⚙ 设置」里核对模型名。"),
            new Rule(List.of("permission denied", "permission_denied"),
                    "该 Key 无权访问这个模型（403）：请检查套餐/权限，或在「⚙ 设置」里换用有权限的模型。"),
            // 百炼的 qwen-mt 翻译系列只支持非流式调用；主 agent 走流式，必然会 400。
            // 关键词匹配 message 与响应正文（不同 SDK 抛出的文案略有差异）。
            new Rule(List.of("streaming translation is not supported", "streaming is not supported",
                    "stream not supported", "does not support streaming", "不支持流式"),
                    "当前模型不支持流式输出（如翻译专用模型）：请在「⚙ 设置 → 模型清单」里换成通用对话模型。"));

    /**
     * 翻译致命错误；可重试的（限流、超时、连接失败）返回 empty，调用方保持原有展示。
     */
    public static Optional<String> friendly(Throwable error) {
        if (error == null) {
            return Optional.empty();
        }
        StringBuilder text = new StringBuilder();
        Integer status = null;
        for (Throwable t = error; t != null; t = t.getCause()) {
            if (t.getMessage() != null) {
                text.append(' ').append(t.getMessage());
            }
            // 关键词常常只在响应正文里（DeepSeek 的 400 正文写着 "Model Not Exist"，
            // 异常 message 只有「400 Bad Request from POST ...」）
            String body = bodyOf(t);
            if (!body.isBlank()) {
                text.append(' ').append(body);
            }
            if (status == null && t instanceof OpenAIServiceException svc) {
                status = svc.statusCode();
            }
            if (t.getCause() == t) {
                break;
            }
        }
        String haystack = text.toString().toLowerCase(Locale.ROOT);
        for (Rule rule : RULES) {
            for (String keyword : rule.keywords()) {
                if (haystack.contains(keyword)) {
                    return Optional.of(rule.friendly());
                }
            }
        }
        // 关键词都没命中，但状态码本身已经说明「不是重试能解决的」
        if (status != null && (status == 401 || status == 402 || status == 403)) {
            return Optional.of("模型服务商拒绝了本次请求（HTTP " + status
                    + "）：请检查「⚙ 设置」里的 Key、模型名与套餐额度。");
        }
        return Optional.empty();
    }

    /**
     * 从 4xx 的响应正文里取出服务商给的原因（{@code error.message}），取不到返回空串。
     *
     * <p><b>为什么需要</b>：Spring 的异常 message 只有
     * {@code 400 Bad Request from POST https://api.deepseek.com/chat/completions}——它说明「坏了」，
     * 但真正的原因（{@code Model Not Exist}、{@code Invalid request: ...}）只在响应正文里。
     * 没有这一步，用户和排查者都只能猜。
     *
     * <p><b>正文靠反射取</b>：正文来自 Spring 的 {@code RestClientResponseException} /
     * {@code WebClientResponseException}，两者的 {@code getResponseBodyAsString()} 同名，
     * 但 code-tui 并不直接依赖 spring-web(-flux)，为一个诊断字符串引入编译期依赖不划算。
     */
    public static String responseMessage(Throwable error) {
        for (Throwable t = error; t != null; t = t.getCause()) {
            String body = bodyOf(t);
            if (!body.isBlank()) {
                String message = firstField(body, "message");
                if (message.isBlank()) {
                    message = firstField(body, "detail");
                }
                if (!message.isBlank()) {
                    return message;
                }
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return "";
    }

    private static String bodyOf(Throwable t) {
        try {
            java.lang.reflect.Method method = t.getClass().getMethod("getResponseBodyAsString");
            // 测试里的假异常是私有嵌套类：方法本身 public，但声明类不可访问时 invoke 会抛
            method.trySetAccessible();
            Object value = method.invoke(t);
            return value instanceof String text ? text : "";
        } catch (ReflectiveOperationException | RuntimeException e) {
            return "";
        }
    }

    /**
     * 从 JSON 文本里抠出 {@code "name": "..."} 的值。
     *
     * <p>不引 JSON 库：正文形状随服务商变（有的套 {@code error}，有的直接给 {@code detail}），
     * 抠不到就返回空串、由调用方回退，比为一个诊断字符串多一个解析器划算。
     */
    private static String firstField(String json, String name) {
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("\"" + name + "\"\\s*:\\s*\"((?:[^\"\\\\]|\\\\.)*)\"")
                .matcher(json);
        if (!matcher.find()) {
            return "";
        }
        String raw = matcher.group(1)
                .replace("\\\"", "\"")
                .replace("\\\\", "\\")
                .replace("\\n", " ");
        return raw.length() > 300 ? raw.substring(0, 300) + "…" : raw;
    }

    /**
     * 是否「重试也没用」的致命错误。
     *
     * <p>goal 循环用它决定「立刻暂停」还是「按 {@code errorRetry} 重试几次」——
     * 额度耗尽时连试三次只会多烧三条错误日志与几秒等待，然后照样停。
     */
    public static boolean fatal(Throwable error) {
        return friendly(error).isPresent();
    }

    private ProviderErrors() {
    }
}
