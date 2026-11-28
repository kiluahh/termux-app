package com.termux.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;

import com.termux.R;

/**
 * 开关，照 DSH ui-primitives 的 Switch：36x20dp 胶囊 + 16dp 圆形滑块。
 *
 * <p>关：轨道 = border-l3 rgba(0,0,0,.12)，滑块白；开：轨道 = brand-primary #0F1115，
 * 滑块平移 16dp。没有原生 Switch 的 minWidth/padding，尺寸与网页完全一致。
 */
final class KiluxSwitchView extends View {

    private static final float TRACK_WIDTH = 36f;
    private static final float TRACK_HEIGHT = 20f;
    private static final float THUMB_SIZE = 16f;
    private static final float PADDING = 2f;

    private final Paint track = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumb = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF bounds = new RectF();
    private int thumbOn = 0xFFFFFFFF;
    private int thumbOff = 0xFFFFFFFF;
    private final float density;

    private boolean checked;
    private float position;

    KiluxSwitchView(Context context) {
        this(context, null);
    }

    KiluxSwitchView(Context context, AttributeSet attrs) {
        super(context, attrs);
        density = getResources().getDisplayMetrics().density;
        track.setStyle(Paint.Style.FILL);
        thumb.setStyle(Paint.Style.FILL);
        // 滑块颜色分「开/关」两档：深色主题里轨道变白，滑块必须变深才看得见。
        thumbOn = getContext().getColor(R.color.kilux_switch_thumb_on);
        thumbOff = getContext().getColor(R.color.kilux_switch_thumb);
        setClickable(true);
        setFocusable(true);
    }

    void setChecked(boolean value) {
        checked = value;
        position = value ? 1f : 0f;
        invalidate();
    }

    boolean isChecked() {
        return checked;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        setMeasuredDimension((int) Math.ceil(TRACK_WIDTH * density),
            (int) Math.ceil(TRACK_HEIGHT * density));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float width = TRACK_WIDTH * density;
        float height = TRACK_HEIGHT * density;
        float padding = PADDING * density;
        float thumbSize = THUMB_SIZE * density;

        bounds.set(0f, 0f, width, height);
        track.setColor(checked
            ? getContext().getColor(R.color.kilux_text)
            : getContext().getColor(R.color.kilux_border_l3));
        float radius = height / 2f;
        canvas.drawRoundRect(bounds, radius, radius, track);

        thumb.setColor(checked ? thumbOn : thumbOff);
        float travel = width - thumbSize - 2 * padding;
        float left = padding + travel * position;
        float top = padding;
        canvas.drawCircle(left + thumbSize / 2f, top + thumbSize / 2f, thumbSize / 2f, thumb);
    }

    @Override
    public boolean performClick() {
        checked = !checked;
        animate().setDuration(120).translationX(0f).start();
        position = checked ? 1f : 0f;
        invalidate();
        super.performClick();
        return true;
    }
}
