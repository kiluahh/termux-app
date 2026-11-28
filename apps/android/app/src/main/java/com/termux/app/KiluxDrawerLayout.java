package com.termux.app;

import android.content.Context;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ViewConfiguration;

import androidx.drawerlayout.widget.DrawerLayout;

/**
 * DrawerLayout with an explicit left-edge swipe. Some ROMs let the system or a
 * scrolling child eat the built-in edge gesture; Agent pages use this class,
 * the terminal activity does not.
 */
public class KiluxDrawerLayout extends DrawerLayout {

    private final int touchSlop;
    private float downX;
    private float downY;
    private boolean armed;

    public KiluxDrawerLayout(Context context) {
        this(context, null);
    }

    public KiluxDrawerLayout(Context context, AttributeSet attrs) {
        super(context, attrs);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getX();
                downY = event.getY();
                // 侧栏呼出不再限制在屏幕边缘：任意位置的横向右滑都能打开，
                // 避免和系统返回手势抢左边缘。竖直滚动仍交给列表。
                armed = !isDrawerOpen(Gravity.START);
                break;
            case MotionEvent.ACTION_MOVE:
                if (armed) {
                    float dx = event.getX() - downX;
                    float dy = Math.abs(event.getY() - downY);
                    if (dx > Math.max(touchSlop, dp(56)) && dx > dy * 1.6f) {
                        armed = false;
                        post(() -> openDrawer(Gravity.START));
                        return true;
                    }
                }
                break;
            case MotionEvent.ACTION_UP:
                // Some injected/ROM gestures arrive as DOWN + UP without MOVEs.
                if (armed
                    && event.getX() - downX > Math.max(touchSlop, dp(56))
                    && event.getX() - downX > Math.abs(event.getY() - downY) * 1.6f) {
                    armed = false;
                    post(() -> openDrawer(Gravity.START));
                    return true;
                }
                armed = false;
                break;
            default:
                armed = false;
                break;
        }
        return super.onInterceptTouchEvent(event);
    }

    private float dp(float value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
