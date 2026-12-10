package io.github.javaside.springai.codetui.ui;

import io.github.javaside.springai.codetui.agent.media.ArtifactSource;
import io.github.javaside.springai.codetui.agent.media.FileReference;
import io.github.javaside.springai.codetui.agent.media.MagicSniffer;
import io.github.javaside.springai.codetui.agent.media.MediaArtifact;
import io.github.javaside.springai.codetui.agent.media.MediaArtifactStore;
import io.github.javaside.springai.codetui.agent.media.PathContainment;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;

/**
 * 把识别到的图片渲成 {@code [file reference]} 块追加进待发文本。
 *
 * <p><b>为什么独立成类</b>：TUI 与桌面端必须共用同一份注入逻辑。两份实现一旦分家，
 * 「项目内指原文件 / 项目外复制进 artifacts」这条规则就会在其中一条路径上悄悄失效，
 * 而失效方式是「图静默消失」——{@code FileReferenceParser} 的越界防线整块丢弃且不报错。
 *
 * <p><b>为什么走文本注入而不是新开 API</b>：{@code VisionMaterializer} 已经会处理 user 消息里的
 * 引用块，只是一直没有入口去产生这种消息。走这条则 {@code SubmitHandler} / {@code CodingAgent} /
 * 兑现器 / 预算一行都不用改。与斜杠技能注入同套路：会话持久化「注入后」的文本，
 * 实时 UI 只显示用户原文。
 *
 * <p><b>项目内不复制、项目外必须复制</b>：前者是为了「你更新了 design.png，模型该看到新版」
 * ——复制一份快照会让它永远照着旧稿做；后者是硬约束，按原路径写进引用块会被
 * {@code FileReferenceParser} 的越界防线整块丢弃，<b>且没有任何报错</b>，图就这么静默消失。
 * 复制进 {@code .codetui/artifacts/} 之后 path 落回 root 内，解析器才认。
 */
public final class ImageAttachmentInjector {

    private ImageAttachmentInjector() {
    }

    public static String inject(String text, List<DetectedImage> images, Path root) {
        if (images == null || images.isEmpty()) return text;
        StringBuilder b = new StringBuilder(text);
        for (DetectedImage img : images) {
            MediaArtifact a = img.insideRoot()
                    ? existingFileArtifact(img, root)
                    : copyIntoArtifacts(img, root);
            if (a == null) continue;   // 单张失败不连累其余，也不打断提交
            b.append('\n').append(FileReference.render(
                    a, FileReference.DELIVERY_NOT_IN_VIEW,
                    "user attachment; not currently in view"));
        }
        return b.toString();
    }

    /**
     * 项目内的图：引用<b>指原文件</b>，不复制。
     *
     * <p>sha 用「文件绝对路径的 SHA-256」而非内容哈希——照抄
     * {@code MediaExternalizingCallback#referenceExistingFile}。两边必须一致：同一个文件经
     * 「用户附件」与「Read 工具结果」两条路进来时算出同一个 id，模型才认得出是同一张；
     * 而且原文件随时会被改写，内容哈希会让 id 逐版本漂移（还得整份读盘，附件可能几百 MB）。
     */
    private static MediaArtifact existingFileArtifact(DetectedImage img, Path root) {
        try {
            Path file = img.file();
            MagicSniffer.Sniffed s = MagicSniffer.sniff(readHead(file));
            // 尺寸 0 = 识别器只读了前 64 KiB、没解析出来（见 ImageAttachmentDetector#HEAD_BYTES）。
            // 两个都传 null：render 只在两者非空时才写 dimensions 行，传 0 会渲出 dimensions: 0x0
            // 这种假信息——比不写更糟，模型会据此判断该不该看这张图。
            boolean dimKnown = img.width() > 0 && img.height() > 0;
            return new MediaArtifact(
                    sha256Hex(file.toAbsolutePath().normalize().toString()),
                    // 相对路径直接委托 PathContainment：口径必须与解析器的包含校验逐字一致，
                    // 各算一份的话解链逻辑一改就分家，图会在引用块里静默消失。
                    file, PathContainment.relativeToRoot(file, root),
                    s.mimeType(), null, s.kind(), Files.size(file),
                    dimKnown ? img.width() : null, dimKnown ? img.height() : null, null,
                    ArtifactSource.EXISTING_FILE, false,
                    img.name());
        } catch (RuntimeException | IOException e) {
            return null;
        }
    }

    /** 项目外的图：复制进 artifacts（内容寻址 + 原子写 + 去重都由 store 负责）。 */
    private static MediaArtifact copyIntoArtifacts(DetectedImage img, Path root) {
        try {
            byte[] bytes = Files.readAllBytes(img.file());
            MediaArtifact a = new MediaArtifactStore(
                    root.resolve(".codetui").resolve("artifacts"), root)
                    .put(bytes, null, img.name());
            // store 的宽高来自<b>完整</b>字节，比识别器只读前 64 KiB 的结果更可信，故这里不拿
            // img 的 0 去覆盖它；只兜底「万一算出非正数」，绝不让 dimensions: 0x0 流进引用块。
            boolean dimBogus = a.width() == null || a.height() == null
                    || a.width() <= 0 || a.height() <= 0;
            if (!dimBogus) return a;
            return new MediaArtifact(
                    a.sha(), a.path(), a.relativePath(),
                    a.mimeType(), a.declaredMimeType(), a.kind(), a.size(),
                    null, null, a.lineCount(),
                    a.source(), a.ownedByStore(), a.originalName());
        } catch (RuntimeException | IOException e) {
            return null;
        }
    }

    /** 只读文件头判魔数：附件可能是几百 MB 的原图，整份读盘会把提交卡住（magic 只看前几 KB）。 */
    private static byte[] readHead(Path file) throws IOException {
        try (InputStream in = Files.newInputStream(file)) {
            return in.readNBytes(8 * 1024);
        }
    }

    private static String sha256Hex(String s) {
        try {
            return HexFormat.of().formatHex(
                    MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 不可用", e);
        }
    }
}
