package com.termux.app;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/**
 * 新会话首屏的纵坐标：黄金分割线取屏幕（窗口）高度的 38.2%，
 * 也就是从底部量的 61.8% 处；“Kilux”字样的底边必须压在这条线上。
 * 原来整块内容垂直居中，字号看着落在屏幕一半附近，偏低。
 */
public class KiluxHeroLayoutTest {

    /** 黄金分割线：从底部量 61.8%，等价于从顶部量 38.2%。 */
    @Test
    public void goldenLineIsMeasuredFromTheBottom() {
        assertEquals(764, KiluxHeroLayout.goldenLineY(2000));
        assertEquals(926, KiluxHeroLayout.goldenLineY(2424));
    }

    /** 容器的上内边距 = 目标线 - 容器在窗口里的顶边 - 字样自身高度。 */
    @Test
    public void paddingPutsTheWordmarkBottomOnTheLine() {
        assertEquals(584, KiluxHeroLayout.wordmarkTopPadding(2000, 100, 80));
    }

    /** 屏幕太矮或容器已经在线上方时不能出现负内边距。 */
    @Test
    public void paddingIsClampedAtZero() {
        assertEquals(0, KiluxHeroLayout.wordmarkTopPadding(400, 300, 200));
    }
}
