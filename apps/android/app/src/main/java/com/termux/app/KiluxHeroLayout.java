package com.termux.app;

/**
 * 新会话首屏的纵向定位。
 *
 * <p>“Kilux”字样的底边压在黄金分割线上：从屏幕（窗口）底部量 61.8%，
 * 等价于从顶部量 38.2%。整块内容原来垂直居中，看着落在屏幕一半附近，偏低。
 */
final class KiluxHeroLayout {

    /** 黄金分割比例。 */
    static final float GOLDEN = 0.618f;

    private KiluxHeroLayout() {
    }

    /** 黄金分割线在窗口坐标系里的 y（从窗口顶部往下量）。 */
    static int goldenLineY(int windowHeight) {
        return Math.round(windowHeight * (1f - GOLDEN));
    }

    /**
     * 让字样底边落在黄金线上所需的容器上内边距。
     *
     * @param windowHeight     窗口高度（不含系统栏）。
     * @param containerTop     容器顶边在窗口里的 y。
     * @param wordmarkHeight   “Kilux”字样的高度。
     */
    static int wordmarkTopPadding(int windowHeight, int containerTop, int wordmarkHeight) {
        return Math.max(0, goldenLineY(windowHeight) - containerTop - wordmarkHeight);
    }
}
