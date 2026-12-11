package io.github.javaside.springai.codetui.agent.llm;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 服务商致命错误的翻译。
 *
 * <p>用真实报错文案做输入（免费额度那条来自用户实际截图）：翻译规则一旦与真实 message 对不上，
 * 界面上就会继续出现「com.openai.errors.PermissionDeniedException: 403: Free quota exhausted…」
 * 这种用户看不懂的原文，而测试看不出问题。
 */
class ProviderErrorsTest {

    @Test
    @DisplayName("403 免费额度用尽 → 告诉用户去充值或关掉「仅用免费额度」，且判为致命")
    void freeQuotaExhausted() {
        Throwable error = new RuntimeException(
                "403: Free quota exhausted. To continue accessing the model on a paid basis, "
                        + "please add funds or disable the \"use free tier only\" mode in the management console.");

        String friendly = ProviderErrors.friendly(error).orElseThrow();

        assertTrue(friendly.contains("免费额度"), "要说清是免费额度：" + friendly);
        assertTrue(friendly.contains("充值") || friendly.contains("仅用免费额度"),
                "要给出可操作的两条路：" + friendly);
        assertTrue(ProviderErrors.fatal(error), "重试也没用，应判为致命");
    }

    @Test
    @DisplayName("Key 无效 / 余额不足 / 模型不存在 都有可操作提示")
    void otherFatalErrors() {
        assertTrue(ProviderErrors.friendly(new RuntimeException("401 Unauthorized: invalid api key"))
                .orElseThrow().contains("Key"));
        assertTrue(ProviderErrors.friendly(new RuntimeException("402 insufficient balance"))
                .orElseThrow().contains("余额"));
        assertTrue(ProviderErrors.friendly(new RuntimeException("The model `gpt-x` does not exist"))
                .orElseThrow().contains("模型"));
    }

    @Test
    @DisplayName("可重试的错误不翻译：限流与超时要保持「等会儿自己会好」的原样")
    void retryableErrorsAreLeftAlone() {
        Optional<String> rateLimited = ProviderErrors.friendly(
                new RuntimeException("429 Rate limit exceeded, please retry later"));
        Optional<String> timeout = ProviderErrors.friendly(new RuntimeException("Read timed out"));

        assertTrue(rateLimited.isEmpty(), "限流是可重试的：" + rateLimited);
        assertTrue(timeout.isEmpty(), "超时是可重试的：" + timeout);
        assertFalse(ProviderErrors.fatal(new RuntimeException("Read timed out")),
                "超时不该让 goal 立刻暂停");
    }

    @Test
    @DisplayName("沿 cause 链找线索：异常被包装过也要能认出来")
    void findsRootCauseMessage() {
        Throwable wrapped = new RuntimeException("调用模型失败",
                new IllegalStateException("403: Free quota exhausted"));

        assertTrue(ProviderErrors.friendly(wrapped).orElseThrow().contains("免费额度"));
    }
}
