package com.termux.app;

import android.graphics.Paint;
import android.widget.TextView;

/**
 * 会话正文的行距：行与行之间留字体高度的 2/3，即总行高约为字号的 5/3。
 *
 * <p>不能用 {@code setLineSpacing(0, multiplier)} 直接乘：Android 的 multiplier
 * 乘的是字体自带的行框（Roboto 约 1.17 倍字号），1.71 实际得到接近 2 倍字号的行高，
 * 看起来比 DSH 松。这里按字体真实行框算出额外间距，保证「字高 + 2/3 字高」。
 */
final class KiluxLineSpacing {

    private KiluxLineSpacing() {
    }

    /** 目标总行高：字号 + 2/3 字号。 */
    static float lineHeight(float fontSizePx) {
        return fontSizePx * 5f / 3f;
    }

    /** 扣掉字体自带行框后要补的额外间距。 */
    static float extra(float fontSizePx, float naturalLineHeightPx) {
        return Math.max(0f, lineHeight(fontSizePx) - naturalLineHeightPx);
    }

    /** 按当前字号与字体行框应用会话行距。 */
    static void apply(TextView view) {
        Paint.FontMetrics metrics = view.getPaint().getFontMetrics();
        float natural = metrics.descent - metrics.ascent + metrics.leading;
        view.setLineSpacing(extra(view.getTextSize(), natural), 1f);
    }
}
