package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 28)
public class KiluxIconRotationTest {

    @Test
    public void dailyIndexStartsAtZeroAndWraps() {
        assertEquals(0, KiluxIconRotation.indexFor(100, 100));
        assertEquals(1, KiluxIconRotation.indexFor(100, 101));
        assertEquals(19, KiluxIconRotation.indexFor(100, 119));
        assertEquals(0, KiluxIconRotation.indexFor(100, 120));
        assertEquals(19, KiluxIconRotation.indexFor(100, 99));
    }

    @Test
    public void aliasNamesStayInSyncWithTheManifest() {
        assertEquals("com.termux.app.launcher.Icon01", KiluxIconRotation.aliasFor(0));
        assertEquals("com.termux.app.launcher.Icon20", KiluxIconRotation.aliasFor(19));
    }

    @Test
    public void nextTickIsTomorrowAtOneMinutePastMidnight() {
        ZoneId zone = ZoneId.of("Asia/Shanghai");
        ZonedDateTime now = ZonedDateTime.of(2026, 11, 28, 23, 59, 0, 0, zone);
        ZonedDateTime next = Instant.ofEpochMilli(KiluxIconRotation.nextTickMillis(now))
            .atZone(zone);
        assertEquals(LocalDateTime.of(2026, 11, 29, 0, 1), next.toLocalDateTime());
    }

    @Test
    public void manifestDeclaresTwentyLauncherAliases() throws Exception {
        Context context = RuntimeEnvironment.getApplication();
        PackageManager manager = context.getPackageManager();
        PackageInfo info = manager.getPackageInfo(
            context.getPackageName(),
            PackageManager.GET_ACTIVITIES | PackageManager.GET_DISABLED_COMPONENTS);
        int aliases = 0;
        int enabled = 0;
        for (ActivityInfo activity : info.activities) {
            if (activity.name == null
                || !activity.name.startsWith(context.getPackageName() + ".app.launcher.Icon")) {
                continue;
            }
            aliases += 1;
            if (activity.enabled) enabled += 1;
            assertTrue("alias must carry its own icon", activity.icon != 0);
        }
        assertEquals(20, aliases);
        assertEquals("exactly one launcher alias is enabled by default", 1, enabled);
    }
}
