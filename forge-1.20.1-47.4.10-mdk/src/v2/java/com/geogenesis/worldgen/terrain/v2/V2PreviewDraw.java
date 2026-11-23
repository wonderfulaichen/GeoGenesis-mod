package com.geogenesis.worldgen.terrain.v2;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.List;

/** Shared drawing primitives for the V2 diagnostic previews. */
final class V2PreviewDraw {
    private static final Color ARROW_OUTLINE = new Color(8, 9, 11, 220);

    private V2PreviewDraw() {
    }

    static Graphics2D antialiased(Graphics2D graphics) {
        graphics.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        return graphics;
    }

    static void drawEdges(Graphics2D graphics, V2PreviewFrame frame, PlateEdgeSet edgeSet, Color color, float width) {
        graphics.setColor(color);
        graphics.setStroke(new BasicStroke(width));
        for (PlateEdge edge : edgeSet.edges()) {
            if (!edgeIntersects(frame, edge)) continue;
            graphics.drawLine(frame.pixelX(edge.x1()), frame.pixelZ(edge.z1()),
                    frame.pixelX(edge.x2()), frame.pixelZ(edge.z2()));
        }
    }

    static boolean edgeIntersects(V2PreviewFrame frame, PlateEdge edge) {
        return Math.max(edge.x1(), edge.x2()) >= frame.minX() && Math.min(edge.x1(), edge.x2()) <= frame.maxX()
                && Math.max(edge.z1(), edge.z2()) >= frame.minZ() && Math.min(edge.z1(), edge.z2()) <= frame.maxZ();
    }

    static void drawJunctions(BufferedImage image, V2PreviewFrame frame, List<PlateJunction> junctions) {
        Graphics2D graphics = image.createGraphics();
        try {
            antialiased(graphics);
            for (PlateJunction junction : junctions) {
                if (!frame.contains(junction.xBlocks(), junction.zBlocks())) continue;
                int x = frame.pixelX(junction.xBlocks());
                int y = frame.pixelZ(junction.zBlocks());
                graphics.setColor(new Color(20, 22, 24));
                graphics.fillOval(x - 4, y - 4, 9, 9);
                graphics.setColor(new Color(255, 213, 61));
                graphics.fillOval(x - 3, y - 3, 7, 7);
            }
        } finally {
            graphics.dispose();
        }
    }

    /**
     * Draws an arrow from (x, y) whose length grows with speed. A fixed length only encodes
     * direction; this version encodes both direction and relative magnitude.
     */
    static void drawArrow(Graphics2D graphics, int x, int y, double velocityX, double velocityZ,
                          double maxSpeed, double minimumLength, double extraLength, Color color) {
        double speed = Math.hypot(velocityX, velocityZ);
        if (!(speed > 0.0)) return;
        double length = minimumLength + extraLength * Math.min(1.2, speed / maxSpeed);
        int dx = (int) Math.round(length * velocityX / speed);
        int dy = (int) Math.round(length * velocityZ / speed);
        graphics.setStroke(new BasicStroke(3.2f));
        graphics.setColor(ARROW_OUTLINE);
        graphics.drawLine(x, y, x + dx, y + dy);
        graphics.setStroke(new BasicStroke(1.7f));
        graphics.setColor(color);
        graphics.drawLine(x, y, x + dx, y + dy);
        double unitX = velocityX / speed;
        double unitZ = velocityZ / speed;
        int backX = (int) Math.round(x + dx - 5.0 * unitX);
        int backY = (int) Math.round(y + dy - 5.0 * unitZ);
        int sideX = (int) Math.round(3.0 * -unitZ);
        int sideY = (int) Math.round(3.0 * unitX);
        graphics.fillPolygon(new int[]{x + dx, backX + sideX, backX - sideX},
                new int[]{y + dy, backY + sideY, backY - sideY}, 3);
    }
}
