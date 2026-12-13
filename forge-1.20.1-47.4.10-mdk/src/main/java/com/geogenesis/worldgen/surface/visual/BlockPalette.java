package com.geogenesis.worldgen.surface.visual;

/**
 * 地表方块调试色表（纯 Java）：探针 2D 上色与 3D 软渲染共用。
 *
 * <p>这不是游戏材质，只是「方块 ID → 近似 RGB」的预览映射；不改任何生产数据。</p>
 */
public final class BlockPalette {

    private BlockPalette() {
    }

    public static int rgb(String id) {
        String name = id.startsWith("minecraft:") ? id.substring("minecraft:".length()) : id;
        return switch (name) {
            case "stone" -> 0x7F7F7F;
            case "deepslate" -> 0x4A4A4A;
            case "granite" -> 0x9A6B5A;
            case "diorite" -> 0xBFBFBF;
            case "andesite" -> 0x8C8C8C;
            case "tuff" -> 0x6E6B5C;
            case "calcite" -> 0xDFDFD6;
            case "basalt" -> 0x4E4E4E;
            case "blackstone" -> 0x2E2A2E;
            case "sandstone" -> 0xD5C98A;
            case "red_sandstone" -> 0xB06A45;
            case "terracotta" -> 0x985F43;
            case "gravel" -> 0x8C8378;
            case "sand" -> 0xE0D8A8;
            case "red_sand" -> 0xC06B3A;
            case "clay" -> 0xA0A4B8;
            case "mud" -> 0x5A4A3A;
            case "packed_mud" -> 0x9C7F5A;
            case "dirt" -> 0x8B6A4A;
            case "coarse_dirt" -> 0x7A5C3F;
            case "grass_block" -> 0x6FA84E;
            case "podzol" -> 0x6B4A2E;
            case "mycelium" -> 0x8B7F8F;
            case "moss_block" -> 0x5E7F3E;
            case "snow_block" -> 0xF0F4F8;
            case "powder_snow" -> 0xE8EEF5;
            case "ice" -> 0xA8D0E8;
            case "packed_ice" -> 0x9AC0E0;
            case "blue_ice" -> 0x7AA8D8;
            case "mangrove_roots" -> 0x5A3A2A;
            default -> 0xFF00FF;
        };
    }
}
