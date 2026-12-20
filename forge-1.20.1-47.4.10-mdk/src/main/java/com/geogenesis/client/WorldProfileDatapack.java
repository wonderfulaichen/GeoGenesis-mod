package com.geogenesis.client;

import com.geogenesis.worldgen.terrain.HeightProfile;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * 新建世界时生成 GeoGenesis 数据包：覆盖 {@code geogenesis:overworld} 的
 * {@code dimension_type} 与 {@code geogenesis} world preset 的 generator
 * {@code height_profile}，使世界高度/海平面/世界底真正进入 Minecraft。
 *
 * <p>与参考 FTF 的 {@code PresetDimensionTypes} + {@code applyPreset} 同思路：
 * dimension_type 的 height/min_y/logical_height 由当前 {@link HeightProfile} 派生；
 * 生成固定文件名的 zip，交给 {@link WorldPackApplier} 加入创建世界界面的数据包列表。</p>
 */
public final class WorldProfileDatapack {

    public static final String FILE_NAME = "geogenesis-world-profile.zip";

    private WorldProfileDatapack() { }

    /** 把世界纵向 profile 写成数据包 zip（覆盖写入）。 */
    public static void write(Path zipFile, HeightProfile profile) throws IOException {
        Files.createDirectories(zipFile.getParent());
        try (ZipOutputStream zip = new ZipOutputStream(Files.newOutputStream(zipFile))) {
            put(zip, "pack.mcmeta", """
                    {"pack":{"pack_format":15,"description":"GeoGenesis world height profile"}}
                    """);
            put(zip, "data/geogenesis/dimension_type/overworld.json", dimensionType(profile));
            put(zip, "data/geogenesis/worldgen/world_preset/geogenesis.json", worldPreset(profile));
        }
    }

    private static String dimensionType(HeightProfile p) {
        int minY = p.worldMinY();
        int height = p.worldMaxY() - p.worldMinY();
        return """
                {
                  "ambient_light": 0.0,
                  "bed_works": true,
                  "coordinate_scale": 1.0,
                  "effects": "minecraft:overworld",
                  "has_ceiling": false,
                  "has_raids": true,
                  "has_skylight": true,
                  "height": %d,
                  "infiniburn": "#minecraft:infiniburn_overworld",
                  "logical_height": %d,
                  "min_y": %d,
                  "monster_spawn_block_light_limit": 0,
                  "monster_spawn_light_level": {
                    "type": "minecraft:uniform",
                    "value": {
                      "max_inclusive": 7,
                      "min_inclusive": 0
                    }
                  },
                  "natural": true,
                  "piglin_safe": false,
                  "respawn_anchor_works": false,
                  "ultrawarm": false
                }
                """.formatted(height, height, minY);
    }

    private static String worldPreset(HeightProfile p) {
        String id = escape(p.id());
        return """
                {
                  "dimensions": {
                    "minecraft:overworld": {
                      "type": "geogenesis:overworld",
                      "generator": {
                        "type": "geogenesis:generator",
                        "height_profile": "%s",
                        "biome_source": {
                          "type": "geogenesis:biomesource"
                        }
                      }
                    },
                    "minecraft:the_nether": {
                      "type": "minecraft:the_nether",
                      "generator": {
                        "type": "minecraft:noise",
                        "biome_source": {
                          "type": "minecraft:multi_noise",
                          "preset": "minecraft:nether"
                        },
                        "settings": "minecraft:nether"
                      }
                    },
                    "minecraft:the_end": {
                      "type": "minecraft:the_end",
                      "generator": {
                        "type": "minecraft:noise",
                        "biome_source": {
                          "type": "minecraft:the_end"
                        },
                        "settings": "minecraft:end"
                      }
                    }
                  }
                }
                """.formatted(id);
    }

    private static void put(ZipOutputStream zip, String path, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(path));
        zip.write(content.stripLeading().getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
