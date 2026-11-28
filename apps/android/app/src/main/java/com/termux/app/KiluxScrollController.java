package com.termux.app;

import android.view.View;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

/**
 * 跟随状态机 + 尾部滚动 + 内容身份锚点。
 *
 * <p>约定：following=true 时贴底；false 时内容增长不得移动视口。
 * 只有 onUserTouch() 退出跟随；程序化滚动不改变意图。
 */
final class KiluxScrollController {

    static final class Anchor {
        final ChatItem item;
        final int offset;
        final int position;

        Anchor(ChatItem item, int offset, int position) {
            this.item = item;
            this.offset = offset;
            this.position = position;
        }
    }

    private final RecyclerView list;
    private final KiluxChatAdapter adapter;
    private boolean following = true;
    private boolean tailScheduled;
    private long tailToken;

    KiluxScrollController(RecyclerView list, KiluxChatAdapter adapter) {
        this.list = list;
        this.adapter = adapter;
    }

    boolean isFollowing() {
        return following;
    }

    void follow() {
        following = true;
        scrollToTail();
    }

    /** 手指按下：不改跟随意图，只取消排队中的贴底，避免和手指抢滚动。 */
    void onTouchDown() {
        tailToken += 1;
    }

    /** 用户真正开始拖动/惯性：交出跟随权。 */
    void onUserTouch() {
        following = false;
        tailToken += 1;
    }

    /** 只改意图，不滚动；用于回放定位到历史位置。 */
    void setFollowing(boolean value) {
        following = value;
    }

    /** 手指离开后，如果已经回到底部，恢复跟随（DSH 的 reading intent 回正）。 */
    void onScrollIdle() {
        if (following || adapter.size() == 0) return;
        // 不能再往下滚就是底部；比“最后一行可见”更稳（长消息可能比视口高）。
        if (!list.canScrollVertically(1)) following = true;
    }

    Anchor record() {
        LinearLayoutManager manager = manager();
        if (manager == null) return null;
        int first = manager.findFirstVisibleItemPosition();
        if (first == RecyclerView.NO_POSITION) return null;
        View view = manager.findViewByPosition(first);
        ChatItem item = adapter.itemAt(first);
        if (view == null || item == null) return null;
        return new Anchor(item, view.getTop() - list.getPaddingTop(), first);
    }

    void restore(Anchor anchor) {
        if (following) {
            scrollToTail();
            return;
        }
        if (anchor == null) return;
        afterNextLayout(() -> {
            if (following) {
                scrollToTail();
                return;
            }
            LinearLayoutManager manager = manager();
            if (manager == null) return;
            int position = adapter.visibleIndexOf(anchor.item);
            if (position < 0) {
                // 原来那行可能被折叠掉了（例如用户正停在工具行上）；退回原位置。
                position = Math.min(anchor.position, adapter.size() - 1);
            }
            if (position >= 0) manager.scrollToPositionWithOffset(position, anchor.offset);
        });
    }

    /** 把最后一行底边贴到视口底边（扣掉 paddingBottom）。 */
    void scrollToTail() {
        if (adapter.size() == 0 || tailScheduled) return;
        tailScheduled = true;
        final long token = tailToken;
        afterNextLayout(() -> {
            tailScheduled = false;
            if (token != tailToken || !following) return;
            if (!list.isAttachedToWindow()) return;
            LinearLayoutManager manager = manager();
            if (manager == null) return;
            int last = adapter.size() - 1;
            View view = manager.findViewByPosition(last);
            if (view == null) {
                // 列表还在顶部、最后一条没有 attached：先把它顶到视口顶部让它完成布局，
                // 再按它的真实底边贴底。直接 scrollToPositionWithOffset(last, height)
                // 会把最后一条放到视口下方，看到的是倒数几屏之前的内容。
                KiluxScrollTrace.log("tail:fallback", "last=" + last,
                    "size=" + adapter.size(), "height=" + list.getHeight());
                manager.scrollToPositionWithOffset(last, 0);
                alignTailWhenLaidOut(manager, last, 6);
                return;
            }
            int delta = tailDelta(view.getBottom(), list.getHeight(), list.getPaddingBottom());
            if (delta > 0) list.scrollBy(0, delta);
        });
    }

    /** 等最后一条完成布局再对齐；避免一次 post 撞在布局之前就放弃。 */
    private void alignTailWhenLaidOut(LinearLayoutManager manager, int last, int attempts) {
        if (!following) return;
        View view = manager.findViewByPosition(last);
        if (view != null) {
            alignTail(manager, last);
            return;
        }
        if (attempts <= 0) return;
        list.postDelayed(() -> alignTailWhenLaidOut(manager, last, attempts - 1), 32);
    }

    /** 最后一条已经布局后，把它的底边贴到视口底边（可上可下）。 */
    private void alignTail(LinearLayoutManager manager, int last) {
        if (!following) return;
        View view = manager.findViewByPosition(last);
        if (view == null) return;
        int delta = tailDelta(view.getBottom(), list.getHeight(), list.getPaddingBottom());
        if (delta != 0) list.scrollBy(0, delta);
    }

    static int tailDelta(int lastBottom, int viewportHeight, int paddingBottom) {
        return lastBottom - (viewportHeight - paddingBottom);
    }

    private LinearLayoutManager manager() {
        RecyclerView.LayoutManager manager = list.getLayoutManager();
        return manager instanceof LinearLayoutManager ? (LinearLayoutManager) manager : null;
    }

    /** 等下一次布局完成再执行；action 幂等，布局回调和 32ms 兜底都只生效一次。 */
    private void afterNextLayout(Runnable action) {
        final boolean[] done = {false};
        Runnable once = () -> {
            if (done[0]) return;
            done[0] = true;
            action.run();
        };
        list.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override
            public void onLayoutChange(View view, int left, int top, int right, int bottom,
                                       int oldLeft, int oldTop, int oldRight, int oldBottom) {
                list.removeOnLayoutChangeListener(this);
                // 布局回调里直接滚动/requestLayout 会触发 "improperly called during layout"，
                // 排到下一轮消息队列再执行。
                list.post(once);
            }
        });
        // 没有新的布局时（例如只是在布局回调里排了贴底）也能在下一帧执行。
        list.postDelayed(once, 32);
    }
}
