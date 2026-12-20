package com.geogenesis.worldgen.hydrology;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.DeflaterOutputStream;
import java.util.zip.InflaterInputStream;

/**
 * 水文雕刻列的磁盘缓存（运行层，纯 Java）。
 *
 * <p><b>为什么缓存列而不是 Cell</b>：region 求解（窗口内约 256 个侵蚀 tile + 353²
 * 点采样，冷态数分钟）的最终产物就是每 chunk 的 {@link HydrologyBlockCarvedColumn}；
 * 游戏落块与预览都只消费这些列。列是小的扁平记录（每 chunk 约 10~15KB），
 * 序列化简单、不碰 {@code Cell} 的几十个派生字段，命中即可跳过整个 region 求解。</p>
 *
 * <p><b>键</b>：{@code ProcessContext.identity()}（seed/参数/侵蚀配置/后处理位等）
 * 的 SHA-256 目录 + chunk 坐标；格式版本变化时递增 {@link #VERSION}。
 * 只在应用层（游戏 / 独立预览）显式 {@code enable} 时启用；探针不写盘。</p>
 *
 * <p>失败一律降级为 miss/跳过，绝不让缓存 I/O 中断世界生成。</p>
 */
public final class HydrologyColumnDiskCache {

    private static final Logger LOGGER = LogManager.getLogger("geogenesis");
    private static final int MAGIC = 0x47474843; // "GGHC"
    private static final int VERSION = 1;
    private static final int MAX_COLUMNS = 4096;
    private static final int MAX_FILES = 8192;
    private static final int TRIM_EVERY_SAVES = 256;

    private static final boolean ENABLED =
            !"false".equals(System.getProperty("geogenesis.hydroCache"));

    private final Path dir;
    private final AtomicLong saves = new AtomicLong();

    private HydrologyColumnDiskCache(Path dir) {
        this.dir = dir;
    }

    /**
     * 打开缓存；{@code identity} 为空或禁用/创建失败 ⇒ 返回 null（调用方按无缓存运行）。
     */
    public static HydrologyColumnDiskCache open(String identity) {
        if (!ENABLED || identity == null || identity.isBlank()) return null;
        try {
            Path root = Path.of(System.getProperty("geogenesis.hydroCacheDir",
                    "config/geogenesis/hydro_cache"));
            String fingerprint = sha256(identity + "|format=" + VERSION);
            Path dir = root.resolve(fingerprint);
            Files.createDirectories(dir);
            return new HydrologyColumnDiskCache(dir);
        } catch (RuntimeException | IOException e) {
            LOGGER.warn("[HYDRO-CACHE] disabled (open failed): {}", e.toString());
            return null;
        }
    }

    /** 读一 chunk 的列；未命中/版本不符/损坏 ⇒ null。 */
    public List<HydrologyBlockCarvedColumn> load(int chunkX, int chunkZ) {
        Path file = fileFor(chunkX, chunkZ);
        if (!Files.exists(file)) return null;
        try (DataInputStream in = new DataInputStream(
                new InflaterInputStream(Files.newInputStream(file)))) {
            if (in.readInt() != MAGIC) return null;
            if (in.readInt() != VERSION) return null;
            if (in.readInt() != chunkX || in.readInt() != chunkZ) return null;
            int n = in.readInt();
            if (n < 0 || n > MAX_COLUMNS) return null;
            List<HydrologyBlockCarvedColumn> out = new ArrayList<>(n);
            for (int i = 0; i < n; i++) {
                int x = in.readInt();
                int z = in.readInt();
                double original = in.readDouble();
                double carved = in.readDouble();
                double water = in.readDouble();
                double lip = in.readDouble();
                double erosion = in.readDouble();
                double erosionMask = in.readDouble();
                double lakeLevel = in.readDouble();
                int flags = in.readUnsignedByte();
                out.add(new HydrologyBlockCarvedColumn(x, z, original, carved, water, lip,
                        erosion, erosionMask, (flags & 1) != 0, (flags & 2) != 0,
                        null, lakeLevel));
            }
            return out;
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    /** 写一 chunk 的列；含 legacy lakeNode 时跳过（model 链恒 null）。 */
    public void save(int chunkX, int chunkZ, List<HydrologyBlockCarvedColumn> columns) {
        if (columns == null) return;
        for (HydrologyBlockCarvedColumn c : columns) {
            if (c.lakeNode() != null) return;
        }
        Path target = fileFor(chunkX, chunkZ);
        Path tmp = dir.resolve(target.getFileName() + ".tmp."
                + ProcessHandle.current().pid() + "." + Thread.currentThread().getId());
        try (DataOutputStream out = new DataOutputStream(
                new DeflaterOutputStream(Files.newOutputStream(tmp,
                        StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING)))) {
            out.writeInt(MAGIC);
            out.writeInt(VERSION);
            out.writeInt(chunkX);
            out.writeInt(chunkZ);
            out.writeInt(columns.size());
            for (HydrologyBlockCarvedColumn c : columns) {
                out.writeInt(c.blockX());
                out.writeInt(c.blockZ());
                out.writeDouble(c.originalGroundY());
                out.writeDouble(c.carvedGroundY());
                out.writeDouble(c.waterSurfaceY());
                out.writeDouble(c.lipSurfaceY());
                out.writeDouble(c.erosion());
                out.writeDouble(c.erosionMask());
                out.writeDouble(c.lakeLevelY());
                int flags = (c.fillWater() ? 1 : 0) | (c.lakePlan() ? 2 : 0);
                out.writeByte(flags);
            }
        } catch (IOException | RuntimeException e) {
            deleteQuietly(tmp);
            return;
        }
        try {
            Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            try {
                Files.move(tmp, target, StandardCopyOption.REPLACE_EXISTING);
            } catch (IOException failure) {
                deleteQuietly(tmp);
            }
        } catch (IOException e) {
            deleteQuietly(tmp);
        }
        if (saves.incrementAndGet() % TRIM_EVERY_SAVES == 0) trim();
    }

    /** 水文磁盘缓存统计。 */
    public record Stats(int files, long bytes) {
        public static final Stats EMPTY = new Stats(0, 0);
    }

    /** 当前水文缓存目录占用统计。 */
    public static Stats stats() {
        Path root = Path.of(System.getProperty("geogenesis.hydroCacheDir",
                "config/geogenesis/hydro_cache")).toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) return Stats.EMPTY;
        int files = 0;
        long bytes = 0;
        try (var walk = Files.walk(root)) {
            var it = walk.iterator();
            while (it.hasNext()) {
                Path p = it.next();
                if (!Files.isRegularFile(p)) continue;
                files++;
                try { bytes += Files.size(p); } catch (IOException ignored) { }
            }
        } catch (IOException | RuntimeException ignored) { }
        return new Stats(files, bytes);
    }

    /**
     * 清空全部水文磁盘缓存（所有 identity 目录及其 chunk 文件/临时文件）。
     * 可从配置屏缓存页调用；运行中的访问按 miss 重建。
     *
     * @return 删除的文件数
     */
    public static int clearAll() {
        Path root = Path.of(System.getProperty("geogenesis.hydroCacheDir",
                "config/geogenesis/hydro_cache")).toAbsolutePath().normalize();
        if (!Files.isDirectory(root)) return 0;
        int deleted = 0;
        try (var walk = Files.walk(root)) {
            List<Path> paths = walk.sorted(Comparator.reverseOrder()).toList();
            for (Path p : paths) {
                if (p.equals(root)) continue;
                try {
                    if (Files.isRegularFile(p)) {
                        if (Files.deleteIfExists(p)) deleted++;
                    } else if (Files.isDirectory(p)) {
                        deleteIfEmpty(p);
                    }
                } catch (IOException e) {
                    LOGGER.warn("[HYDRO-CACHE] failed to delete {}", p, e);
                }
            }
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("[HYDRO-CACHE] failed to clear {}", root, e);
        }
        LOGGER.info("[HYDRO-CACHE] cleared {} files from {}", deleted, root);
        return deleted;
    }

    private static void deleteIfEmpty(Path dir) {
        try {
            try (var entries = Files.list(dir)) {
                if (entries.findAny().isPresent()) return;
            }
            Files.deleteIfExists(dir);
        } catch (IOException ignored) {
            // 并发写入时目录非空，留给下次清理
        }
    }

    /** 目录条目上限：超出时删除最久未使用的 .bin（缓存可重建，删了只是 miss）。 */
    private void trim() {
        try (var files = Files.list(dir)) {
            List<Path> bins = files
                    .filter(p -> p.getFileName().toString().endsWith(".bin"))
                    .sorted(Comparator.comparingLong(p -> p.toFile().lastModified()))
                    .toList();
            int over = bins.size() - MAX_FILES;
            for (int i = 0; i < over; i++) deleteQuietly(bins.get(i));
        } catch (IOException | RuntimeException ignored) {
            // 清理失败不影响正确性
        }
    }

    private Path fileFor(int chunkX, int chunkZ) {
        return dir.resolve("c." + chunkX + "." + chunkZ + ".bin");
    }

    private static void deleteQuietly(Path p) {
        try { Files.deleteIfExists(p); } catch (IOException ignored) { }
    }

    private static String sha256(String text) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(text.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
