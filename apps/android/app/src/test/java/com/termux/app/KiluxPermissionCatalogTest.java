package com.termux.app;

import android.Manifest;

import org.junit.Assert;
import org.junit.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

public class KiluxPermissionCatalogTest {

    @Test
    public void coreCoversStorageNotificationBatteryOverlay() {
        Set<String> ids = new HashSet<>();
        for (KiluxPermissionCatalog.Item item : KiluxPermissionCatalog.core()) ids.add(item.id);
        Assert.assertEquals(new HashSet<>(Arrays.asList(
            "storage", "notifications", "battery", "overlay")), ids);
    }

    @Test
    public void advancedRuntimeNeverContainsSpecialOrBackgroundLocation() {
        Set<String> names = new HashSet<>();
        for (KiluxPermissionCatalog.Item item : KiluxPermissionCatalog.advancedRuntime()) {
            names.addAll(Arrays.asList(item.permissions));
        }
        Assert.assertTrue(names.contains(Manifest.permission.CAMERA));
        Assert.assertTrue(names.contains(Manifest.permission.RECORD_AUDIO));
        Assert.assertFalse(names.contains(Manifest.permission.ACCESS_BACKGROUND_LOCATION));
        Assert.assertFalse(names.contains(Manifest.permission.PACKAGE_USAGE_STATS));
        Assert.assertFalse(names.contains(Manifest.permission.WRITE_SETTINGS));
    }

    @Test
    public void blockedPermissionsAreNotRequestable() {
        Set<String> names = new HashSet<>();
        for (KiluxPermissionCatalog.Item item : KiluxPermissionCatalog.advancedRuntime()) {
            names.addAll(Arrays.asList(item.permissions));
        }
        Assert.assertFalse(names.contains(Manifest.permission.READ_LOGS));
        Assert.assertFalse(names.contains(Manifest.permission.DUMP));
        Assert.assertFalse(names.contains(Manifest.permission.WRITE_SECURE_SETTINGS));
        Assert.assertFalse(names.contains("android.permission.READ_PRIVILEGED_PHONE_STATE"));
    }
}
