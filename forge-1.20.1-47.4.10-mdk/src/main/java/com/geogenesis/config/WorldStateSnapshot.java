package com.geogenesis.config;

import com.geogenesis.worldgen.cave.CaveBiomeSelector;
import com.geogenesis.worldgen.cave.CaveShape;
import com.geogenesis.worldgen.generator.VanillaDecorationFilter;
import com.geogenesis.worldgen.generator.WorldHeightSettings;
import com.geogenesis.worldgen.generator.WorldRuntimeParams;
import com.geogenesis.worldgen.hydrology.model.ContinuousRiverNetwork;
import com.geogenesis.worldgen.ore.OreVeins;
import com.geogenesis.worldgen.spawn.SpawnSelection;
import com.geogenesis.worldgen.structure.StructureGateTuning;

/**
 * 全局静态世界状态快照（应用层聚合；多世界/预览隔离用）。
 *
 * <p>本类把散落在核心/运行层各处的静态可变状态打包成一个显式快照，提供
 * {@link #capture()} / {@link #restore(Snapshot)} 与 try-with-resources 风格的
 * {@link #isolate()}，使同进程内的预览、探针或世界切换（先保存 → 改动 → 恢复）
 * 不会把种子/配置/实验开关泄漏到后续运行。</p>
 *
 * <p><b>不包含</b>：{@code GeoGenesisGenerator.WORLD_LIFECYCLE} 里的地形实例引用
 * （涉及 {@code GeoGenesisTerrain} 的回收/关闭与并发线程池，应用层用
 * {@code GeoGenesisGenerator.snapshotWorldParams()/restoreWorldParams()} 管理其参数部分）；
 * 每个类自身的快照字段见各自的 {@code snapshot()/restore()}。</p>
 */
public final class WorldStateSnapshot {

    private WorldStateSnapshot() { }

    /** 全部静态状态快照（字段均为值/不可变引用；恢复顺序由 {@link #restore} 固定）。 */
    public record Snapshot(CaveShape.Snapshot cave,
                           OreVeins.Snapshot ore,
                           CaveBiomeSelector.Snapshot caveBiome,
                           WorldHeightSettings.Snapshot height,
                           VanillaDecorationFilter.Snapshot decorationFilter,
                           StructureGateTuning.Snapshot structureGate,
                           ContinuousRiverNetwork.Snapshot river,
                           WorldRuntimeParams.Snapshot runtimeParams,
                           SpawnSelection.Pending spawnSelection) { }

    /** 捕获当前静态世界状态。 */
    public static Snapshot capture() {
        return new Snapshot(
                CaveShape.snapshot(),
                OreVeins.snapshot(),
                CaveBiomeSelector.snapshot(),
                WorldHeightSettings.snapshot(),
                VanillaDecorationFilter.snapshot(),
                StructureGateTuning.snapshot(),
                ContinuousRiverNetwork.snapshot(),
                WorldRuntimeParams.snapshot(),
                SpawnSelection.snapshot());
    }

    /** 恢复静态世界状态（与 {@link #capture()} 对称）。 */
    public static void restore(Snapshot s) {
        if (s == null) return;
        WorldRuntimeParams.restore(s.runtimeParams());
        CaveShape.restore(s.cave());
        OreVeins.restore(s.ore());
        CaveBiomeSelector.restore(s.caveBiome());
        WorldHeightSettings.restore(s.height());
        StructureGateTuning.restore(s.structureGate());
        VanillaDecorationFilter.restore(s.decorationFilter());
        ContinuousRiverNetwork.restore(s.river());
        SpawnSelection.restore(s.spawnSelection());
    }

    /** 作用域隔离：进入时捕获，关闭时恢复（即使作用域内抛异常）。 */
    public static Scope isolate() {
        return new Scope(capture());
    }

    /** 自动恢复作用域（请用 try-with-resources）。 */
    public static final class Scope implements AutoCloseable {
        private final Snapshot snapshot;
        private boolean closed;

        private Scope(Snapshot snapshot) {
            this.snapshot = snapshot;
        }

        @Override
        public void close() {
            if (closed) return;
            closed = true;
            restore(snapshot);
        }
    }
}
