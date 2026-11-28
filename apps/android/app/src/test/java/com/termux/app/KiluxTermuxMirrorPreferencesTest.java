package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import android.content.Context;

import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

/** The chosen mirror must survive process restarts so the settings screen can show it. */
@RunWith(RobolectricTestRunner.class)
public class KiluxTermuxMirrorPreferencesTest {

    private Context context;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
        KiluxTermuxMirrorPreferences.clearSelectedMirror(context);
    }

    @Test
    public void noSelectionUsesTheDefaultMirror() {
        assertNull(KiluxTermuxMirrorPreferences.getSelectedMirrorId(context));
        assertNull(KiluxTermuxMirrorPreferences.getSelectedMirror(context));
        assertEquals(KiluxTermuxMirrors.defaultMirror(), KiluxTermuxMirrorPreferences.getEffectiveMirror(context));
    }

    @Test
    public void selectionIsPersisted() {
        KiluxTermuxMirrorPreferences.setSelectedMirrorId(context, "tuna");

        assertEquals("tuna", KiluxTermuxMirrorPreferences.getSelectedMirrorId(context));
        assertEquals(KiluxTermuxMirrors.TUNA, KiluxTermuxMirrorPreferences.getSelectedMirror(context));
        assertEquals(KiluxTermuxMirrors.TUNA, KiluxTermuxMirrorPreferences.getEffectiveMirror(context));
    }

    @Test
    public void unknownSelectionIsIgnored() {
        KiluxTermuxMirrorPreferences.setSelectedMirrorId(context, "not-a-mirror");

        assertNull(KiluxTermuxMirrorPreferences.getSelectedMirror(context));
        assertEquals(KiluxTermuxMirrors.defaultMirror(), KiluxTermuxMirrorPreferences.getEffectiveMirror(context));
    }

    @Test
    public void selectionCanBeCleared() {
        KiluxTermuxMirrorPreferences.setSelectedMirrorId(context, "ustc");
        KiluxTermuxMirrorPreferences.clearSelectedMirror(context);

        assertNull(KiluxTermuxMirrorPreferences.getSelectedMirrorId(context));
    }

    @Test
    public void effectiveMirrorPrefersDetectedSourcesOverStalePreference() {
        KiluxTermuxMirrorPreferences.setSelectedMirrorId(context, "ustc");

        // e.g. the user switched the mirror with the pkg tool in the terminal
        assertEquals(KiluxTermuxMirrors.TUNA,
            KiluxTermuxMirrorPreferences.resolveEffectiveMirror(context, KiluxTermuxMirrors.TUNA));
        // no detection available: fall back to the stored selection
        assertEquals(KiluxTermuxMirrors.USTC,
            KiluxTermuxMirrorPreferences.resolveEffectiveMirror(context, null));
        KiluxTermuxMirrorPreferences.clearSelectedMirror(context);
        assertEquals(KiluxTermuxMirrors.defaultMirror(),
            KiluxTermuxMirrorPreferences.resolveEffectiveMirror(context, null));
    }

}
