package com.termux.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

import com.termux.R;

/**
 * 会话状态标记，按 DSH 的 StateDot：
 *
 * <ul>
 *   <li>{@code done} 已读回执 / 未读消息：绿色实心点</li>
 *   <li>{@code warning} 等待审批或回答：琥珀色实心点</li>
 *   <li>{@code ongoing} 运行中：灰色圆环 + 旋转弧线（唯一不是实心点的状态）</li>
 *   <li>{@code error} 失败：红色实心点</li>
 *   <li>{@code idle} 空闲：中性灰点</li>
 * </ul>
 */
public class KiluxStatusDotView extends View {

    public static final int STATE_NONE = 0;
    public static final int STATE_DONE = 1;
    public static final int STATE_WARNING = 2;
    public static final int STATE_ONGOING = 3;
    public static final int STATE_ERROR = 4;
    public static final int STATE_IDLE = 5;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final android.graphics.RectF arc = new android.graphics.RectF();
    private int state = STATE_NONE;
    private float phase;
    private boolean animating;

    public KiluxStatusDotView(Context context) {
        this(context, null);
    }

    public KiluxStatusDotView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public KiluxStatusDotView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        paint.setStyle(Paint.Style.FILL);
    }

    /** 设置状态；`STATE_NONE` 时这个视图不占任何可见像素。 */
    public void setState(int next) {
        if (state == next) return;
        state = next;
        animating = next == STATE_ONGOING;
        invalidate();
        if (animating) postInvalidateOnAnimation();
    }

    public int getState() {
        return state;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (state == STATE_NONE) return;
        float size = Math.min(getWidth(), getHeight());
        float stroke = Math.max(1.5f, size / 7f);
        float radius = size / 2f - stroke / 2f;
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;

        if (state == STATE_ONGOING) {
            // 轨道 25% 透明度 + 一段旋转的弧，1.5s 一圈，和 DSH 的节奏一致。
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(stroke);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(getContext().getColor(R.color.kilux_tertiary));
            paint.setAlpha(64);
            canvas.drawCircle(cx, cy, radius, paint);

            paint.setAlpha(255);
            arc.set(cx - radius, cy - radius, cx + radius, cy + radius);
            canvas.drawArc(arc, phase, 70, false, paint);
            phase = (phase + 6f) % 360f;
            postInvalidateOnAnimation();
            return;
        }

        paint.setStyle(Paint.Style.FILL);
        paint.setAlpha(255);
        paint.setColor(colorOf(state));
        float core = size * 0.6f / 2f;
        canvas.drawCircle(cx, cy, core, paint);
    }

    private int colorOf(int value) {
        switch (value) {
            case STATE_DONE:
                return getContext().getColor(R.color.kilux_state_green);
            case STATE_WARNING:
                return getContext().getColor(R.color.kilux_state_amber);
            case STATE_ERROR:
                return getContext().getColor(R.color.kilux_state_red);
            default:
                return getContext().getColor(R.color.kilux_state_idle);
        }
    }
}
