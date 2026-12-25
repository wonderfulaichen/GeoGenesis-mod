package com.geogenesis.config;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * 并行跑全量 {@link ConfigEffectProbe}：按 key 分批（--batch=i/n）启动独立 JVM。
 *
 * <p>每个 key 要构造一次 V2 地形采样器（构造期约数秒）；顺序跑全量超过 10 分钟。
 * 本 runner 把 key 均匀分到 N 个独立进程并行验证，汇总退出码；任一子批失败即返回非零。</p>
 *
 * <pre>{@code
 * gradlew runConfigEffectProbeAll [-PprobeArgs="--workers=4"]
 * }</pre>
 */
public final class ConfigEffectBatchRunner {

    public static void main(String[] args) throws Exception {
        int workers = Math.min(8, Math.max(2, Runtime.getRuntime().availableProcessors() / 2));
        boolean verbose = false;
        for (String a : args) {
            if (a.startsWith("--workers=")) {
                workers = Math.max(1, Math.min(16, Integer.parseInt(a.substring("--workers=".length()))));
            } else if ("--verbose".equals(a) || "-v".equals(a)) {
                verbose = true;
            }
        }
        String java = Path.of(System.getProperty("java.home"), "bin",
                System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("win")
                        ? "java.exe" : "java").toString();
        String cp = System.getProperty("java.class.path");
        List<Process> processes = new ArrayList<>();
        for (int i = 1; i <= workers; i++) {
            List<String> cmd = new ArrayList<>();
            cmd.add(java);
            cmd.add("-Xmx1536m");
            for (var e : System.getProperties().entrySet()) {
                String k = String.valueOf(e.getKey());
                if (k.startsWith("geogenesis.")) {
                    cmd.add("-D" + k + "=" + e.getValue());
                }
            }
            cmd.add("-cp");
            cmd.add(cp);
            cmd.add(ConfigEffectProbe.class.getName());
            cmd.add("--all");
            cmd.add("--batch=" + i + "/" + workers);
            if (verbose) cmd.add("--verbose");
            ProcessBuilder pb = new ProcessBuilder(cmd).directory(new File(System.getProperty("user.dir")));
            pb.redirectErrorStream(true);
            pb.inheritIO();
            Process p = pb.start();
            processes.add(p);
            System.out.println("[config-effect-batches] started batch " + i + "/" + workers);
        }
        int failed = 0;
        for (int i = 0; i < processes.size(); i++) {
            int code = processes.get(i).waitFor();
            if (code != 0) {
                failed++;
                System.out.println("[config-effect-batches] batch " + (i + 1) + " failed exit=" + code);
            }
        }
        if (failed > 0) {
            System.out.println("CONFIG EFFECT ALL FAIL: " + failed + "/" + workers + " batches failed");
            System.exit(1);
        }
        System.out.println("CONFIG EFFECT ALL PASS (" + workers + " parallel batches)");
    }

    private ConfigEffectBatchRunner() { }
}
