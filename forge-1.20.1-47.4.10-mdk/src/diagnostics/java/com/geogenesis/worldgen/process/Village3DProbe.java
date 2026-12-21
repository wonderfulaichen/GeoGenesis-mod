package com.geogenesis.worldgen.process;

import com.geogenesis.client.preview.tree3d.SoftRenderer;
import com.geogenesis.client.preview.tree3d.VoxelScene;
import com.geogenesis.diagnostics.ProbePaths;
import com.mojang.datafixers.util.Either;
import com.mojang.serialization.Lifecycle;
import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.HolderSet;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackResources;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.StructureManager;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.Rotation;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.ChunkGenerator;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.NoiseColumn;
import net.minecraft.world.level.levelgen.NoiseGeneratorSettings;
import net.minecraft.world.level.levelgen.RandomState;
import net.minecraft.world.level.levelgen.WorldGenerationContext;
import net.minecraft.world.level.levelgen.blending.Blender;
import net.minecraft.world.level.levelgen.heightproviders.ConstantHeight;
import net.minecraft.world.level.levelgen.structure.PoolElementStructurePiece;
import net.minecraft.world.level.levelgen.structure.Structure;
import net.minecraft.world.level.levelgen.structure.TerrainAdjustment;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.pools.ListPoolElement;
import net.minecraft.world.level.levelgen.structure.pools.SinglePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructurePoolElement;
import net.minecraft.world.level.levelgen.structure.pools.StructureTemplatePool;
import net.minecraft.world.level.levelgen.structure.structures.JigsawStructure;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplateManager;
import net.minecraft.world.level.levelgen.VerticalAnchor;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.storage.LevelStorageSource;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.Font;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Field;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.IntBinaryOperator;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * R008 村庄规模 3D 预览探针（2026-12-22）。
 *
 * <p>使用原版 {@code JigsawStructure} + 原版村庄模板池（{@code village/plains/town_centers}）
 * 生成真实 jigsaw pieces，按 R008 规模档位 {@code size} 值（6/5/3）生成完整连通的小规模
 * 村庄；再用 {@link SoftRenderer} 渲染成 PNG。对比图：
 * <ul>
 *   <li>100%：平地，size=6；</li>
 *   <li>75%：缓坡，size=5；</li>
 *   <li>55%：较陡，size=3；</li>
 *   <li>0%：太陡不生成（仅地形）。</li>
 * </ul>
 *
 * <p>仅作视觉/结构完整性预览：不启动 MC 客户端，不写存档；地形为探针构造的坡度地面。</p>
 *
 * <pre>{@code gradlew runVillage3DProbe}</pre>
 */
public final class Village3DProbe {

    private static final long SEED = 12345L;
    private static final int PX = 720;
    private static final int BASE_Y = 80;
    private static final int GROUND_DEPTH = 10;

    private Village3DProbe() {
    }

    public static void main(String[] args) throws Exception {
        System.setProperty("java.awt.headless", "true");
        bootstrapWithoutForgeNetwork();

        HolderLookup.Provider lookup = VanillaRegistries.createLookup();
        MappedRegistry<StructureTemplatePool> poolReg = new MappedRegistry<>(Registries.TEMPLATE_POOL,
                Lifecycle.stable(), false);
        lookup.lookupOrThrow(Registries.TEMPLATE_POOL).listElements()
                .forEach(h -> poolReg.register(h.key(), h.value(), Lifecycle.stable()));
        poolReg.freeze();
        RegistryAccess registryAccess = new RegistryAccess.ImmutableRegistryAccess(
                Map.of(Registries.TEMPLATE_POOL, poolReg));

        ZipFile structuresJar = openStructuresJar();
        if (structuresJar == null) {
            throw new IllegalStateException("找不到原版结构模板 jar");
        }
        Path temp = Files.createTempDirectory("geo-village3d-");
        LevelStorageSource.LevelStorageAccess access =
                LevelStorageSource.createDefault(temp).createAccess("probe");
        StructureTemplateManager templateManager = new StructureTemplateManager(
                new ZipResourceManager(structuresJar), access, DataFixers.getDataFixer(),
                BuiltInRegistries.BLOCK.asLookup());

        RandomState randomState = RandomState.create(NoiseGeneratorSettings.dummy(),
                lookup.lookupOrThrow(Registries.NOISE), SEED);
        Holder<StructureTemplatePool> startPool = lookup.lookupOrThrow(Registries.TEMPLATE_POOL)
                .getOrThrow(ResourceKey.create(Registries.TEMPLATE_POOL,
                        new ResourceLocation("village/plains/town_centers")));

        File out = ProbePaths.outputDir("build/village3d");
        List<BufferedImage> panels = new ArrayList<>();
        List<String> summary = new ArrayList<>();
        double[][] cases = {
                // scalePercent, jigsaw size, slope per block (x)
                {100, 6, 0.577},
                {75, 5, 0.70},
                {55, 3, 0.90},
                {0, 0, 1.10},
        };
        for (double[] c : cases) {
            int scale = (int) c[0];
            int size = (int) c[1];
            double slope = c[2];
            // 结构检查用平地进行：坡面整片会遮住村庄细节；坡度的直观对比另出剖面图。
            IntBinaryOperator ground = (x, z) -> BASE_Y;
            ProbeChunkGenerator generator = new ProbeChunkGenerator(ground);
            List<StructurePiece> pieces = List.of();
            if (size > 0) {
                pieces = generateVillage(size, startPool, registryAccess, templateManager,
                        randomState, generator);
            }
            VoxelScene scene = buildScene(ground, pieces, templateManager);
            int[] b = bounds(scene);
            // 四个面板使用同一世界窗口与同一相机，便于直接比较规模差异。
            double cx = 0.0;
            double cy = BASE_Y + 3.0;
            double cz = 0.0;
            SoftRenderer.Camera cam = SoftRenderer.Camera.orbit(cx, cy, cz, PX,
                    35.0, 27.0, 330.0);
            BufferedImage img = SoftRenderer.render(scene, cam).image();
            String title = scale > 0
                    ? String.format("Village %d%%  (size=%d, pieces=%d)",
                    scale, size, pieces.size())
                    : "Too steep -> no village";
            String subtitle = tierText(scale, slope);
            String name = scale > 0 ? "village_" + scale + ".png" : "village_rejected.png";
            ImageIO.write(img, "png", new File(out, name));
            panels.add(decorate(img, title, subtitle));
            String line = String.format("%s blocks=%d pieces=%d bbox=x[%d..%d] y[%d..%d] z[%d..%d]",
                    name, scene.size(), pieces.size(), b[0], b[3], b[1], b[4], b[2], b[5]);
            summary.add(line);
            System.out.println(line);
        }
        ImageIO.write(contactSheet(panels), "png", new File(out, "village_compare.png"));

        // 第二张：真正带坡度的 3D 对比。平地那张用于看结构细节，这张用于看地形。
        List<BufferedImage> slopePanels = new ArrayList<>();
        double[][] slopeCases = {
                {100, 6, 0.58},
                {75, 5, 0.80},
                {55, 3, 1.00},
                {0, 0, 1.10},
        };
        for (double[] c : slopeCases) {
            int scale = (int) c[0];
            int size = (int) c[1];
            double slope = c[2];
            IntBinaryOperator ground = (x, z) -> BASE_Y + (int) Math.floor(x * slope);
            ProbeChunkGenerator generator = new ProbeChunkGenerator(ground);
            List<StructurePiece> pieces = List.of();
            if (size > 0) {
                pieces = generateVillage(size, startPool, registryAccess, templateManager,
                        randomState, generator);
            }
            VoxelScene scene = buildScene(ground, pieces, templateManager, 80, true);
            SoftRenderer.Camera cam = SoftRenderer.Camera.orbit(0.0, BASE_Y + 3.0, 0.0,
                    PX, 250.0, 32.0, 310.0);
            BufferedImage img = SoftRenderer.render(scene, cam).image();
            String title = scale > 0
                    ? String.format("Village %d%% on slope (size=%d, pieces=%d)",
                    scale, size, pieces.size())
                    : "Too steep -> no village";
            String subtitle = tierText(scale, slope) + "  [piece-on-ground preview]";
            String name = scale > 0 ? "village_slope_" + scale + ".png" : "village_slope_rejected.png";
            ImageIO.write(img, "png", new File(out, name));
            slopePanels.add(decorate(img, title, subtitle));
            summary.add(name + " " + subtitle);
        }
        ImageIO.write(contactSheet(slopePanels), "png", new File(out, "village_slope_compare.png"));
        ImageIO.write(slopeProfile(), "png", new File(out, "village_slope_profile.png"));
        Files.writeString(out.toPath().resolve("summary.txt"), String.join("\n", summary) + "\n");
        System.out.println("VILLAGE 3D DONE: " + out.getAbsolutePath());
    }

    private static List<StructurePiece> generateVillage(int size,
                                                        Holder<StructureTemplatePool> startPool,
                                                        RegistryAccess registryAccess,
                                                        StructureTemplateManager templateManager,
                                                        RandomState randomState,
                                                        ProbeChunkGenerator generator) {
        Structure.StructureSettings settings = new Structure.StructureSettings(
                HolderSet.direct(), Map.of(), GenerationStep.Decoration.SURFACE_STRUCTURES,
                TerrainAdjustment.BEARD_THIN);
        JigsawStructure structure = new JigsawStructure(settings, startPool, Optional.empty(),
                size, ConstantHeight.of(VerticalAnchor.absolute(0)), true,
                Optional.of(Heightmap.Types.WORLD_SURFACE_WG), 80);
        LevelHeightAccessor height = LevelHeightAccessor.create(-64, 384);
        Structure.GenerationContext ctx = new Structure.GenerationContext(registryAccess,
                generator, new EmptyBiomeSource(), randomState, templateManager, SEED,
                new ChunkPos(0, 0), height, biome -> true);
        Optional<Structure.GenerationStub> stub = structure.findGenerationPoint(ctx);
        if (stub.isEmpty()) return List.of();
        return stub.get().getPiecesBuilder().build().pieces();
    }

    private static VoxelScene buildScene(IntBinaryOperator ground,
                                         List<StructurePiece> pieces,
                                         StructureTemplateManager templateManager) {
        return buildScene(ground, pieces, templateManager, 105, false);
    }

    private static VoxelScene buildScene(IntBinaryOperator ground,
                                         List<StructurePiece> pieces,
                                         StructureTemplateManager templateManager,
                                         int halfWindow, boolean followTerrain) {
        // 固定世界窗口：对比使用同一尺寸/相机，只让村庄规模变化。
        int minX = -halfWindow, maxX = halfWindow, minZ = -halfWindow, maxZ = halfWindow;

        VoxelScene scene = new VoxelScene();
        int grass = 0x6FA84E, dirt = 0x8B6A4A, stone = 0x7F7F7F;
        for (int z = minZ; z <= maxZ; z++) {
            for (int x = minX; x <= maxX; x++) {
                int top = ground.applyAsInt(x, z);
                for (int y = top; y >= top - GROUND_DEPTH; y--) {
                    int rgb = y == top ? grass : (y >= top - 2 ? dirt : stone);
                    scene.add(x, y, z, rgb);
                }
            }
        }
        for (StructurePiece piece : pieces) {
            if (!(piece instanceof PoolElementStructurePiece pep)) continue;
            StructurePoolElement element = pep.getElement();
            if (element instanceof ListPoolElement) continue;
            if (!(element instanceof SinglePoolElement single)) continue;
            ResourceLocation templateId = templateLocation(single);
            if (templateId == null) continue;
            StructureTemplate template = templateManager.getOrCreate(templateId);
            int dy = 0;
            if (followTerrain) {
                // 结构 piece 的坡地预览：抬到该 piece 覆盖范围内的最高地面之上，
                // 避免上坡侧地形把建筑“埋住”（真实游戏由 beard 底座处理）。
                var bb = pep.getBoundingBox();
                int maxGy = Integer.MIN_VALUE;
                for (int bx : new int[]{bb.minX(), (bb.minX() + bb.maxX()) / 2, bb.maxX()}) {
                    for (int bz : new int[]{bb.minZ(), (bb.minZ() + bb.maxZ()) / 2, bb.maxZ()}) {
                        maxGy = Math.max(maxGy, ground.applyAsInt(bx, bz));
                    }
                }
                dy = maxGy + 1 - bb.minY();
            }
            addTemplateBlocks(scene, template, pep, templateId.toString(), dy);
        }
        return scene;
    }

    private static void addTemplateBlocks(VoxelScene scene, StructureTemplate template,
                                          PoolElementStructurePiece pep, String tag, int dy) {
        try {
            Field pf = StructureTemplate.class.getDeclaredField("palettes");
            pf.setAccessible(true);
            @SuppressWarnings("unchecked")
            List<StructureTemplate.Palette> palettes = (List<StructureTemplate.Palette>) pf.get(template);
            if (palettes == null || palettes.isEmpty()) return;
            StructureTemplate.Palette palette = palettes.get(0);
            Rotation rotation = pep.getRotation();
            StructurePlaceSettings settings = new StructurePlaceSettings().setRotation(rotation);
            BlockPos origin = pep.getPosition();
            for (StructureTemplate.StructureBlockInfo info : palette.blocks()) {
                BlockState state = info.state();
                if (state.isAir() || state.is(Blocks.JIGSAW) || state.is(Blocks.STRUCTURE_BLOCK)
                        || state.is(Blocks.BARRIER) || state.is(Blocks.VOID_AIR)
                        || state.is(Blocks.CAVE_AIR)) {
                    continue;
                }
                BlockPos rel = StructureTemplate.calculateRelativePosition(settings, info.pos());
                BlockPos pos = rel.offset(origin);
                BlockState rotated = state.rotate(rotation);
                int rgb = mapColor(rotated);
                int wy = pos.getY() + dy;
                scene.add(pos.getX(), wy, pos.getZ(), rgb);
                scene.setTag(pos.getX(), wy, pos.getZ(), tag);
            }
        } catch (ReflectiveOperationException ignored) {
        }
    }

    private static int mapColor(BlockState state) {
        int col = state.getBlock().defaultMapColor().col;
        if (col == 0) col = 0xB8B8B8;
        // 轻微压暗/增亮保留块面可读性（同一颜色仍统一）
        return col;
    }

    @SuppressWarnings("unchecked")
    private static ResourceLocation templateLocation(SinglePoolElement element) {
        try {
            Field f = SinglePoolElement.class.getDeclaredField("template");
            f.setAccessible(true);
            Either<ResourceLocation, StructureTemplate> either =
                    (Either<ResourceLocation, StructureTemplate>) f.get(element);
            return either.left().orElse(null);
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    private static int[] bounds(VoxelScene scene) {
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (long k : scene.blocks().keySet()) {
            int x = VoxelScene.keyX(k), y = VoxelScene.keyY(k), z = VoxelScene.keyZ(k);
            minX = Math.min(minX, x); minY = Math.min(minY, y); minZ = Math.min(minZ, z);
            maxX = Math.max(maxX, x); maxY = Math.max(maxY, y); maxZ = Math.max(maxZ, z);
        }
        return new int[]{minX, minY, minZ, maxX, maxY, maxZ};
    }

    private static BufferedImage decorate(BufferedImage img, String title, String subtitle) {
        int header = 54;
        BufferedImage out = new BufferedImage(img.getWidth(), img.getHeight() + header,
                BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setColor(new Color(245, 247, 250));
        g.fillRect(0, 0, out.getWidth(), out.getHeight());
        g.drawImage(img, 0, header, null);
        g.setColor(new Color(25, 30, 40));
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 18));
        g.drawString(title, 12, 23);
        g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 14));
        g.setColor(new Color(70, 78, 90));
        g.drawString(subtitle, 12, 44);
        g.dispose();
        return out;
    }

    /** 档位说明：同时给 tan 值、角度和“每 100 格抬升”。 */
    private static String tierText(int scale, double nominalSlope) {
        return switch (scale) {
            case 100 -> "tier: avg <= 0.58 (30.1 deg), max <= 0.80 (38.7 deg)";
            case 75 -> "tier: avg <= 0.80 (38.7 deg), max <= 1.00 (45.0 deg)";
            case 55 -> "tier: avg <= 1.00 (45.0 deg), max <= 1.20 (50.2 deg)";
            default -> String.format(java.util.Locale.ROOT,
                    "above avg 1.00 (45.0 deg) / max 1.20 (50.2 deg): rejected  (this=%s)",
                    slopeText(nominalSlope));
        };
    }

    private static String slopeText(double slope) {
        if (slope <= 0.0) return "0 deg";
        return String.format(java.util.Locale.ROOT, "%.1f deg / %.1f blocks per 100",
                Math.toDegrees(Math.atan(slope)), slope * 100.0);
    }

    /** 四档坡度剖面图：帮助建立“这个 tan 值到底有多陡”的直观比较。 */
    private static BufferedImage slopeProfile() {
        int w = 1200, h = 360, gap = 10, panelW = (w - gap * 5) / 4;
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setColor(new Color(245, 247, 250));
        g.fillRect(0, 0, w, h);
        double[][] cases = {{0.58, 100}, {0.80, 75}, {1.00, 55}, {1.10, 0}};
        for (int i = 0; i < cases.length; i++) {
            int x0 = gap + i * (panelW + gap);
            int y0 = 55, ph = h - 95;
            g.setColor(new Color(30, 36, 48));
            g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, 15));
            g.drawString(cases[i][1] > 0
                    ? String.format("Scale %d%%", (int) cases[i][1])
                    : "Rejected", x0 + 6, 26);
            g.setFont(new Font(Font.SANS_SERIF, Font.PLAIN, 12));
            g.drawString(String.format(java.util.Locale.ROOT,
                    "avg slope %.3f = %s", cases[i][0], slopeText(cases[i][0])), x0 + 6, 43);
            g.setColor(new Color(225, 230, 238));
            g.fillRect(x0, y0, panelW, ph);
            g.setColor(new Color(110, 160, 80));
            double slope = cases[i][0];
            int xLeft = x0 + 10, xRight = x0 + panelW - 10;
            int yLeft = y0 + ph - 20;
            int rise = (int) Math.round((xRight - xLeft) * slope * 0.55);
            int yRight = Math.max(y0 + 12, yLeft - rise);
            int[] px = {xLeft, xRight, xRight, xLeft};
            int[] py = {yLeft, yRight, y0 + ph - 4, y0 + ph - 4};
            g.fillPolygon(px, py, 4);
            g.setColor(new Color(35, 42, 55));
            g.drawLine(xLeft, yLeft, xRight, yRight);
        }
        g.dispose();
        return out;
    }

    private static BufferedImage contactSheet(List<BufferedImage> panels) {
        int cols = 2, rows = 2, gap = 12;
        int w = panels.get(0).getWidth(), h = panels.get(0).getHeight();
        BufferedImage out = new BufferedImage(cols * w + (cols - 1) * gap,
                rows * h + (rows - 1) * gap, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        g.setColor(new Color(30, 34, 42));
        g.fillRect(0, 0, out.getWidth(), out.getHeight());
        for (int i = 0; i < panels.size(); i++) {
            int x = (i % cols) * (w + gap);
            int y = (i / cols) * (h + gap);
            g.drawImage(panels.get(i), x, y, null);
        }
        g.dispose();
        return out;
    }

    private static ZipFile openStructuresJar() throws Exception {
        String cp = System.getProperty("java.class.path", "");
        for (String part : cp.split(File.pathSeparator)) {
            if (!part.endsWith(".jar")) continue;
            try {
                File f = new File(part);
                if (!f.isFile()) continue;
                ZipFile z = new ZipFile(f);
                if (z.getEntry("data/minecraft/structures/village/plains/town_centers/plains_fountain_01.nbt") != null) {
                    return z;
                }
                z.close();
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static final class ZipResourceManager implements ResourceManager {
        private final ZipFile zip;

        ZipResourceManager(ZipFile zip) { this.zip = zip; }

        @Override public Set<String> getNamespaces() { return Set.of("minecraft"); }

        @Override
        public Optional<Resource> getResource(ResourceLocation id) {
            // StructureTemplateManager 已经传入 structures/...nbt 转换后的 ResourceLocation
            String path = "data/" + id.getNamespace() + "/" + id.getPath();
            ZipEntry e = zip.getEntry(path);
            if (e == null) return Optional.empty();
            return Optional.of(new Resource((PackResources) null,
                    () -> zip.getInputStream(e)));
        }

        @Override
        public List<Resource> getResourceStack(ResourceLocation id) {
            return getResource(id).map(List::of).orElse(List.of());
        }

        @Override
        public Map<ResourceLocation, Resource> listResources(String path, java.util.function.Predicate<ResourceLocation> filter) {
            return Map.of();
        }

        @Override
        public Map<ResourceLocation, List<Resource>> listResourceStacks(String path, java.util.function.Predicate<ResourceLocation> filter) {
            return Map.of();
        }

        @Override public Stream<PackResources> listPacks() { return Stream.empty(); }
    }

    private static final class EmptyBiomeSource extends BiomeSource {
        @Override protected com.mojang.serialization.Codec<? extends BiomeSource> codec() {
            return null;
        }

        @Override protected Stream<Holder<Biome>> collectPossibleBiomes() {
            return Stream.empty();
        }

        @Override public Holder<Biome> getNoiseBiome(int x, int y, int z,
                                                     net.minecraft.world.level.biome.Climate.Sampler sampler) {
            return null;
        }
    }

    private static final class ProbeChunkGenerator extends ChunkGenerator {
        private final IntBinaryOperator ground;
        private final LevelHeightAccessor height = LevelHeightAccessor.create(-64, 384);

        ProbeChunkGenerator(IntBinaryOperator ground) {
            super(new EmptyBiomeSource());
            this.ground = ground;
        }

        @Override protected com.mojang.serialization.Codec<? extends ChunkGenerator> codec() {
            return null;
        }

        @Override public java.util.concurrent.CompletableFuture<ChunkAccess> fillFromNoise(
                java.util.concurrent.Executor e, Blender b, RandomState r, StructureManager s, ChunkAccess c) {
            return null;
        }

        @Override public int getSeaLevel() { return 63; }

        @Override public int getMinY() { return -64; }

        @Override public int getGenDepth() { return 384; }

        @Override public int getBaseHeight(int x, int z, Heightmap.Types type,
                                           LevelHeightAccessor accessor, RandomState randomState) {
            return ground.applyAsInt(x, z) + 1;
        }

        @Override public NoiseColumn getBaseColumn(int x, int z, LevelHeightAccessor accessor,
                                                   RandomState randomState) {
            return new NoiseColumn(getMinY(), new BlockState[0]);
        }

        @Override public void addDebugScreenInfo(List<String> info, RandomState randomState, BlockPos pos) {
        }

        @Override public void spawnOriginalMobs(net.minecraft.server.level.WorldGenRegion level) {
        }

        @Override public void buildSurface(net.minecraft.server.level.WorldGenRegion level,
                                           StructureManager structures, RandomState random,
                                           ChunkAccess chunk) {
        }

        @Override public void applyCarvers(net.minecraft.server.level.WorldGenRegion level, long seed,
                                           RandomState random,
                                           net.minecraft.world.level.biome.BiomeManager biomeManager,
                                           StructureManager structures, ChunkAccess chunk,
                                           GenerationStep.Carving carving) {
        }
    }

    private static void bootstrapWithoutForgeNetwork() throws Exception {
        SharedConstants.tryDetectVersion();
        Field f = net.minecraft.server.Bootstrap.class.getDeclaredField("isBootstrapped");
        f.setAccessible(true);
        f.setBoolean(null, true);
        Class<?> bir = Class.forName("net.minecraft.core.registries.BuiltInRegistries");
        bir.getField("REGISTRY").get(null);
        String[] bootstraps = {
                "net.minecraft.world.level.block.FireBlock",
                "net.minecraft.world.level.block.ComposterBlock",
                "net.minecraft.world.item.alchemy.PotionBrewing",
                "net.minecraft.commands.arguments.selector.options.EntitySelectorOptions",
                "net.minecraft.core.dispenser.DispenseItemBehavior",
                "net.minecraft.core.cauldron.CauldronInteraction",
                "net.minecraft.core.registries.BuiltInRegistries"
        };
        for (String cn : bootstraps) {
            try {
                Class<?> c = Class.forName(cn);
                var m = c.getDeclaredMethod("bootStrap");
                m.setAccessible(true);
                m.invoke(null);
            } catch (NoSuchMethodException ignored) {
            }
        }
    }
}
