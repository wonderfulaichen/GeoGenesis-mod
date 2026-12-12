package com.geogenesis.worldgen.surface;

/**
 * 第二阶段（后处理）的统一开关。
 *
 * <p><b>口径（用户裁定）</b>：后处理是一个阶段、一个共享环境、一套变化计算
 * （风化供料 → 水蚀 → 水文/湖河 → 风蚀 → 沉积 → 材料落地）。这些过程是<Json>必然作用</Json>，
 * 不是可选的“功能开关”；现象（湖、池塘、小溪、牛轭湖、三角洲…）是它们的<b>输出</b>，
 * 不是要单独实现的子系统。</p>
 *
 * <p>因此这里的语义是：</p>
 * <ul>
 *   <li>{@link #ON} = <b>整体默认开</b>；{@code -Dgeogenesis.postProcess=false} 只用于
 *       开发期 A/B（关掉整条后处理回到旧基线）；</li>
 *   <li>{@link #on(String)} = 单个过程的 dev override，<b>默认随整体开</b>；
 *       只有显式 {@code -Dgeogenesis.<name>=false} 才关闭该过程（排查/对拍用）。</li>
 * </ul>
 *
 * <p>⚠ 不要把这些 override 当成交付形态，也不要在文档里按“现象”列开关；
 * 它们存在的唯一理由是隔离变量做 A/B。</p>
 */
public final class PostProcess {
    /** 整条后处理阶段（默认开）。 */
    public static final boolean ON =
            !"false".equals(System.getProperty("geogenesis.postProcess"));

    private PostProcess() { }

    /** 单个过程的生效状态：默认随整体；显式 {@code =false} 才关闭。 */
    public static boolean on(String key) {
        return ON && !"false".equals(System.getProperty(key));
    }
}
