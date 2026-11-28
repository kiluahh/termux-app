package com.termux.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;

import com.termux.R;

/**
 * 上下文占比环：和 DSH 的 ContextMeter 一样是 14px 里 2px 描边的圆环，
 * 只画当前占比，点按归输入卡处理。
 */
public class KiluxRingView extends View {

    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint arc = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF box = new RectF();
    private float fraction;

    public KiluxRingView(Context context) {
        this(context, null);
    }

    public KiluxRingView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        track.setStyle(Paint.Style.STROKE);
        track.setStrokeWidth(dp(2));
        track.setColor(getResources().getColor(R.color.kilux_border, null));
        arc.setStyle(Paint.Style.STROKE);
        arc.setStrokeWidth(dp(2));
        arc.setStrokeCap(Paint.Cap.ROUND);
        arc.setColor(getResources().getColor(R.color.kilux_send, null));
    }

    /** @param percent 0..100 */
    public void setPercent(int percent) {
        fraction = Math.max(0, Math.min(100, percent)) / 100f;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float inset = dp(2);
        box.set(inset, inset, getWidth() - inset, getHeight() - inset);
        canvas.drawOval(box, track);
        if (fraction > 0f) {
            canvas.drawArc(box, -90f, 360f * fraction, false, arc);
        }
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
