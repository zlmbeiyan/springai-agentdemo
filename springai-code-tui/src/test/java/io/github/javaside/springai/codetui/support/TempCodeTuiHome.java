package io.github.javaside.springai.codetui.support;

import io.github.javaside.springai.codetui.agent.storage.CodeTuiHome;
import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtensionContext;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;

/**
 * 每个测试方法一个独立的 {@code ~/.codetui}。
 *
 * <p><b>为什么必须隔离</b>：运行时状态（会话、记忆、model.json、thinking.json）现在落在
 * {@code ~/.codetui}，不隔离的话测试会往开发者真实的家目录里写数据——既污染用户目录，
 * 又让测试之间通过共享的 {@code model.json} 互相干扰（一个用例写进去，另一个断言「没有偏好」就红了）。
 *
 * <p>通过 {@code META-INF/services} + {@code junit-platform.properties} 全局自动注册，
 * 这样新写的用例默认就是隔离的，不需要记得加注解。
 */
public final class TempCodeTuiHome implements BeforeEachCallback, AfterEachCallback {

    private static final ExtensionContext.Namespace NS =
            ExtensionContext.Namespace.create(TempCodeTuiHome.class);
    private static final String KEY = "saved-home";

    private record Saved(String previous, Path dir) {
    }

    @Override
    public void beforeEach(ExtensionContext context) throws IOException {
        Path dir = Files.createTempDirectory("codetui-home-");
        String previous = System.getProperty(CodeTuiHome.HOME_PROPERTY);
        System.setProperty(CodeTuiHome.HOME_PROPERTY, dir.toString());
        context.getStore(NS).put(KEY, new Saved(previous, dir));
    }

    @Override
    public void afterEach(ExtensionContext context) {
        Saved saved = context.getStore(NS).remove(KEY, Saved.class);
        if (saved == null) {
            return;
        }
        if (saved.previous() == null) {
            System.clearProperty(CodeTuiHome.HOME_PROPERTY);
        } else {
            System.setProperty(CodeTuiHome.HOME_PROPERTY, saved.previous());
        }
        deleteTree(saved.dir());
    }

    private static void deleteTree(Path dir) {
        if (!Files.exists(dir)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(dir)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException ignored) {
                    // 临时目录清理失败不影响测试结论
                }
            });
        } catch (IOException ignored) {
            // 同上
        }
    }
}
