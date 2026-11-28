package com.termux.app;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * 新手引导阶段主动申请悬浮窗权限的策略：只在系统支持、尚未授予、
 * 本轮引导还没问过时弹系统页，避免进了终端 TermuxActivity 再弹一次。
 */
public class KiluxOnboardingOverlayTest {

    @Test
    public void asksOnModernAndroidWhenNotGranted() {
        assertTrue(KiluxPermissionCatalog.shouldRequestOverlay(28, false, false));
    }

    @Test
    public void doesNotAskAgainInTheSameOnboardingSession() {
        assertFalse(KiluxPermissionCatalog.shouldRequestOverlay(28, false, true));
    }

    @Test
    public void doesNotAskWhenAlreadyGranted() {
        assertFalse(KiluxPermissionCatalog.shouldRequestOverlay(28, true, false));
    }

    @Test
    public void doesNotAskBeforeMarshmallow() {
        assertFalse(KiluxPermissionCatalog.shouldRequestOverlay(21, false, false));
    }
}
