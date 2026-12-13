package com.geogenesis.worldgen.surface.visual;

/** 树布局的轻量统计（探针摘要/预算用，不参与落块）。 */
public record TreeStats(int height, double canopyRadius, int logBlocks, int leafBlocks) {
}
