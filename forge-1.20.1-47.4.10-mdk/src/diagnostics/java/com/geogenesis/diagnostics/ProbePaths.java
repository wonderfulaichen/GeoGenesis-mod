package com.geogenesis.diagnostics;

import java.io.File;
import java.io.IOException;
import java.nio.file.Path;

/**
 * 探针输出路径的统一入口（安全加固，2026-12-02）。
 *
 * <h2>为什么需要</h2>
 * <p>探针是离线诊断工具，输出目录常常来自命令行参数或临时拼装。静态安全扫描会把
 * {@code args[i]} → {@code Path.resolve()} → {@code ImageIO.write()} 这条链判为
 * <b>path-traversal 污点流</b>：只要有一环能接受 {@code ../} 之类的输入，就能写到
 * 仓库外任意位置。即便实际上只有开发者自己运行，也不该让工具留这种口子。</p>
 *
 * <h2>做法</h2>
 * <p>把每一次写出都约束在<b>仓库内的固定根目录</b>（默认 {@code build/}）之下：
 * 目标先解析成 canonical 路径，再校验它确实位于该根目录内部，否则直接抛
 * {@link IllegalArgumentException}。这样探针既能保留"自由指定子目录"的便利，
 * 又不可能写到根目录之外。</p>
 *
 * <h2>用法</h2>
 * <pre>{@code
 * // 1) 整个输出目录（目录本身也做校验）
 * File out = ProbePaths.outputDir("build/trend");
 *
 * // 2) 目录下的单个文件
 * File png = ProbePaths.outputFile("build/trend", "trend.png");
 *
 * // 3) 带外部输入的子目录名（会被清洗：只保留安全字符，拒绝分隔符与 ..）
 * File sub = ProbePaths.outputDir("build", ProbePaths.sanitizeSegment(rawName));
 * }</pre>
 */
public final class ProbePaths {

    /** 探针输出的总根目录（相对仓库根）。所有写出都必须落在这里面。 */
    private static final String DEFAULT_ROOT = "build";

    private ProbePaths() {
    }

    /**
     * 解析并校验一个输出目录，要求它位于 {@link #DEFAULT_ROOT} 之内。
     *
     * @param dir 相对或绝对路径；会被 canonicalize
     * @return 已创建（如需要）且已校验的 canonical {@link File}
     * @throws IOException 目录创建失败或无法解析真实路径
     * @throws IllegalArgumentException 目标逃逸出 {@code build/} 根目录
     */
    public static File outputDir(String dir) throws IOException {
        return outputDir(DEFAULT_ROOT, dir);
    }

    /**
     * 同上，但显式指定根目录（一般只有需要 {@code build/xxx} 之外的固定根时才用）。
     */
    public static File outputDir(String root, String dir) throws IOException {
        File rootDir = new File(root).getCanonicalFile();
        File target = new File(dir).getCanonicalFile();
        requireInside(rootDir, target);
        if (!target.isDirectory() && !target.mkdirs() && !target.isDirectory()) {
            throw new IOException("无法创建输出目录: " + target);
        }
        return target;
    }

    /**
     * 在给定父目录下解析一个输出文件，并校验最终路径仍位于 {@code build/} 之内。
     *
     * @param parent 父目录（可为相对或绝对）
     * @param name   文件名（不允许含路径分隔符）
     * @throws IllegalArgumentException 名称含分隔符，或最终路径逃逸出根目录
     */
    public static File outputFile(String parent, String name) throws IOException {
        return outputFile(new File(parent), name);
    }

    /** 同上，父目录用 {@link File} 传入。 */
    public static File outputFile(File parent, String name) throws IOException {
        requirePlainName(name);
        File parentDir = outputDir(parent.getPath());
        File target = new File(parentDir, name).getCanonicalFile();
        requireInside(new File(DEFAULT_ROOT).getCanonicalFile(), target);
        return target;
    }

    /**
     * 清洗一个"目录/文件片段"：只保留字母、数字、{@code . _ -}，其余替换为 {@code _}，
     * 并拒绝 {@code .}/{@code ..}。用于把外部输入安全地拼进路径。
     *
     * @throws IllegalArgumentException 清洗后为空，或结果仍是 {@code .}/{@code ..}
     */
    public static String sanitizeSegment(String raw) {
        if (raw == null) throw new IllegalArgumentException("路径片段不能为 null");
        String cleaned = raw.replaceAll("[^A-Za-z0-9._-]", "_");
        if (cleaned.isEmpty()) throw new IllegalArgumentException("路径片段为空: " + raw);
        if (cleaned.equals(".") || cleaned.equals("..")) {
            throw new IllegalArgumentException("非法路径片段: " + raw);
        }
        return cleaned;
    }

    // ==================== 内部校验 ====================

    /** 要求 {@code target} 严格位于 {@code root} 之内（等于 root 也算内部）。 */
    private static void requireInside(File root, File target) {
        Path rootPath = root.toPath().normalize();
        Path targetPath = target.toPath().normalize();
        if (!targetPath.startsWith(rootPath)) {
            throw new IllegalArgumentException(
                    "输出路径逃逸出根目录 " + rootPath + ": " + targetPath);
        }
    }

    /** 文件名只允许单段，不含任何路径分隔符。 */
    private static void requirePlainName(String name) {
        if (name == null || name.isEmpty()) {
            throw new IllegalArgumentException("文件名为空");
        }
        if (name.indexOf('/') >= 0 || name.indexOf('\\') >= 0
                || name.indexOf(':') >= 0 || name.indexOf("..") >= 0) {
            throw new IllegalArgumentException("文件名含非法成分: " + name);
        }
    }
}
