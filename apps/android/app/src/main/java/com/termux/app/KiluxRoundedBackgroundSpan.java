package com.termux.app;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.text.style.ReplacementSpan;

/**
 * 行内代码的圆角底色。TextView 的 BackgroundColorSpan 只能画直角矩形，
 * DSH 的行内代码是 4px 圆角，这里自己画。
 */
public class KiluxRoundedBackgroundSpan extends ReplacementSpan {

    private final int background;
    private final float radius;
    private final float horizontalPadding;
    private final int foreground;

    public KiluxRoundedBackgroundSpan(int background, int foreground, float radius, float padding) {
        this.background = background;
        this.foreground = foreground;
        this.radius = radius;
        this.horizontalPadding = padding;
    }

    @Override
    public int getSize(Paint paint, CharSequence text, int start, int end,
                       Paint.FontMetricsInt metrics) {
        return Math.round(paint.measureText(text, start, end) + horizontalPadding * 2);
    }

    @Override
    public void draw(Canvas canvas, CharSequence text, int start, int end, float x, int top, int y,
                     int bottom, Paint paint) {
        float width = paint.measureText(text, start, end);
        // 不按行边界、也不按字体 descent 画：行高倍率和中文字体的大 descent 都会让底色
        // 往基线下面多伸一截。这里用字号比例贴着字形画一个上下对称的小块。
        float size = paint.getTextSize();
        float boxTop = y - size * 0.80f;
        float boxBottom = y + size * 0.24f;
        int color = paint.getColor();
        Paint.Style style = paint.getStyle();
        float previousWidth = paint.getStrokeWidth();

        paint.setColor(background);
        paint.setStyle(Paint.Style.FILL);
        RectF box = new RectF(x, boxTop, x + width + horizontalPadding * 2, boxBottom);
        canvas.drawRoundRect(box, radius, radius, paint);

        paint.setColor(foreground);
        canvas.drawText(text, start, end, x + horizontalPadding, y, paint);

        paint.setColor(color);
        paint.setStyle(style);
        paint.setStrokeWidth(previousWidth);
    }
}
