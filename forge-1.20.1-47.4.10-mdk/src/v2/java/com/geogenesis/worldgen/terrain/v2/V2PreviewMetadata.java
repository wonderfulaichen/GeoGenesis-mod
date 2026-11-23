package com.geogenesis.worldgen.terrain.v2;

import java.nio.file.Path;
import java.util.Locale;

/** Shared provenance JSON for V2 previews. Extra lines are complete JSON members. */
final class V2PreviewMetadata {
    private V2PreviewMetadata() {
    }

    static String json(long seed, V2PlateField field, V2PreviewFrame frame, Path outputDirectory,
                       String kind, String layer, String... extraMembers) {
        V2PlateField.Parameters parameters = field.parameters();
        String[] plateMembers = {
                "  \"layout\": \"" + parameters.layout().name() + "\"",
                "  \"spacingBlocks\": " + format(parameters.spacingBlocks()),
                "  \"jitterFraction\": " + format(parameters.jitterFraction()),
                "  \"searchRadiusCells\": " + V2PlateField.searchRadiusCells(),
                "  \"jitterBoundBlocks\": " + format(parameters.spacingBlocks() * parameters.jitterFraction()),
                "  \"motionModel\": \"" + field.motionModel().name() + "\"",
                "  \"maxSpeed\": " + format(parameters.maxSpeed()),
                "  \"angularFraction\": " + format(field.angularFraction())
        };
        return json(seed, frame, outputDirectory, kind, layer, plateMembers, extraMembers);
    }

    static String json(long seed, V2PreviewFrame frame, Path outputDirectory,
                       String kind, String layer, String... extraMembers) {
        return json(seed, frame, outputDirectory, kind, layer, new String[0], extraMembers);
    }

    private static String json(long seed, V2PreviewFrame frame, Path outputDirectory,
                               String kind, String layer, String[] baseMembers, String[] extraMembers) {
        String png = outputDirectory.resolve(layer + ".png").toString().replace('\\', '/');
        StringBuilder text = new StringBuilder();
        text.append("{\n");
        member(text, "kind", quote(kind), false);
        member(text, "seed", Long.toString(seed), true);
        member(text, "originXBlocks", format(frame.originX()), true);
        member(text, "originZBlocks", format(frame.originZ()), true);
        member(text, "size", Integer.toString(frame.size()), true);
        member(text, "blocksPerPixel", format(frame.blocksPerPixel()), true);
        member(text, "sampleAnchor", quote("pixel-center"), true);
        member(text, "layer", quote(layer), true);
        for (String baseMember : baseMembers) member(text, null, baseMember, true);
        for (String extraMember : extraMembers) member(text, null, extraMember, true);
        member(text, "png", quote(png), true);
        text.append("}\n");
        return text.toString();
    }

    private static void member(StringBuilder text, String name, String value, boolean comma) {
        if (comma) text.append(",\n");
        if (name != null) text.append("  ").append(quote(name)).append(": ");
        text.append(value);
    }

    private static String quote(String value) {
        return "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    private static String format(double value) {
        return String.format(Locale.ROOT, "%.6f", value);
    }
}
