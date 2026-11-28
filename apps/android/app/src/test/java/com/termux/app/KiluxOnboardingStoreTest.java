package com.termux.app;

import android.content.Context;

import org.junit.After;
import org.junit.Assert;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

@RunWith(RobolectricTestRunner.class)
public class KiluxOnboardingStoreTest {
    private final Context context = RuntimeEnvironment.getApplication();

    @After
    public void clean() {
        KiluxOnboardingStore.resetForTests(context);
    }

    @Test
    public void doneDefaultsFalseAndPersists() {
        Assert.assertFalse(KiluxOnboardingStore.isDone(context));
        KiluxOnboardingStore.markDone(context);
        Assert.assertTrue(KiluxOnboardingStore.isDone(context));
    }

    @Test
    public void pendingKeyIsTrimmedAndClearable() {
        KiluxOnboardingStore.setPendingDeepSeekKey(context, "  sk-test  ");
        Assert.assertEquals("sk-test", KiluxOnboardingStore.pendingDeepSeekKey(context));
        KiluxOnboardingStore.clearPendingDeepSeekKey(context);
        Assert.assertEquals("", KiluxOnboardingStore.pendingDeepSeekKey(context));
    }
}
