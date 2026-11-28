package com.termux.app;

import static org.junit.Assert.assertEquals;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import org.junit.Test;

/**
 * The Built-in plugins page's top-right pill chooses which Agent preset's
 * session plugins to inspect; it does not change the default preset.
 */
public class KiluxBuiltinPluginsFilterTest {

    private static KiluxClient.BuiltinCapability capability(
        String id, String group, String... mountedBy) {
        KiluxClient.BuiltinCapability row = new KiluxClient.BuiltinCapability(
            id, group, id, "", id);
        row.mountedBy.addAll(Arrays.asList(mountedBy));
        return row;
    }

    @Test
    public void choosingAPresetFiltersSessionPluginsButKeepsGlobals() {
        List<KiluxClient.BuiltinCapability> rows = new ArrayList<>();
        rows.add(capability("tool-bash", "session", "standard", "cordis"));
        rows.add(capability("tool-web", "session", "standard", "chat", "cordis"));
        rows.add(capability("context-compaction", "global"));

        List<KiluxClient.BuiltinCapability> chat =
            KiluxBuiltinPluginsPanel.visibleForPreset(rows, "session", "chat");
        assertEquals(1, chat.size());
        assertEquals("tool-web", chat.get(0).id);

        List<KiluxClient.BuiltinCapability> globals =
            KiluxBuiltinPluginsPanel.visibleForPreset(rows, "global", "chat");
        assertEquals(1, globals.size());
        assertEquals("context-compaction", globals.get(0).id);
    }

    @Test
    public void noSelectedPresetShowsEverySessionPlugin() {
        List<KiluxClient.BuiltinCapability> rows = new ArrayList<>();
        rows.add(capability("tool-bash", "session", "standard"));
        rows.add(capability("tool-web", "session", "chat"));
        assertEquals(2, KiluxBuiltinPluginsPanel.visibleForPreset(rows, "session", "").size());
    }
}
