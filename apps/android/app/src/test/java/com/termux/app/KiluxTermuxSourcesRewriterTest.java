package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * Rewriting rules for {@code $PREFIX/etc/apt/sources.list} and {@code sources.list.d/*.list}.
 *
 * <p>Only lines that belong to a known Termux repository channel (termux-main, termux-root,
 * termux-x11) are remapped. Unknown repositories such as termux-science are kept untouched so
 * that a mirror switch can never break a repository the chosen mirror does not host.
 */
public class KiluxTermuxSourcesRewriterTest {

    private static final String BOOTSTRAP_SOURCES =
        "# The main termux repository, with cloudflare cache\n" +
        "deb https://packages-cf.termux.dev/apt/termux-main/ stable main\n" +
        "# The main termux repository, without cloudflare cache\n" +
        "# deb https://packages.termux.dev/apt/termux-main/ stable main\n";

    private static final KiluxTermuxMirror TUNA = KiluxTermuxMirrors.findById("tuna");
    private static final KiluxTermuxMirror USTC = KiluxTermuxMirrors.findById("ustc");

    @Test
    public void defaultContentUsesTheOfficialCdn() {
        assertEquals("deb https://packages-cf.termux.dev/apt/termux-main stable main\n",
            KiluxTermuxSourcesRewriter.defaultSourcesListContent());
        assertEquals("deb " + TUNA.mainUrl + " stable main\n",
            KiluxTermuxSourcesRewriter.defaultSourcesListContent(TUNA));
    }

    @Test
    public void currentMainUrlIsDetectedFromBootstrapSources() {
        assertEquals("https://packages-cf.termux.dev/apt/termux-main",
            KiluxTermuxSourcesRewriter.currentMainUrl(BOOTSTRAP_SOURCES));
    }

    @Test
    public void currentMainUrlIgnoresCommentsAndReturnsNullWhenMissing() {
        assertNull(KiluxTermuxSourcesRewriter.currentMainUrl("# deb https://packages.termux.dev/apt/termux-main stable main\n"));
        assertNull(KiluxTermuxSourcesRewriter.currentMainUrl(""));
        assertNull(KiluxTermuxSourcesRewriter.currentMainUrl(null));
    }

    @Test
    public void rewriteToTunaReplacesOnlyTheActiveDebLine() {
        String rewritten = KiluxTermuxSourcesRewriter.rewriteSources(BOOTSTRAP_SOURCES, TUNA);

        assertTrue(rewritten.contains("deb " + TUNA.mainUrl + " stable main"));
        assertTrue("old active URL must be gone", !rewritten.contains("deb https://packages-cf.termux.dev"));
        assertTrue("comments must be preserved", rewritten.contains("# The main termux repository, with cloudflare cache"));
        assertTrue("commented fallback lines must not be rewritten", rewritten.contains("# deb https://packages.termux.dev/apt/termux-main/ stable main"));
        assertTrue(rewritten.endsWith("\n"));
    }

    @Test
    public void rewriteFromOneMirrorToAnotherKeepsSuiteAndComponents() {
        String tunaSources = "deb " + TUNA.mainUrl + " stable main\n";
        String rewritten = KiluxTermuxSourcesRewriter.rewriteSources(tunaSources, USTC);
        assertEquals("deb " + USTC.mainUrl + " stable main\n", rewritten);
    }

    @Test
    public void rewritePreservesCustomSuiteAndComponents() {
        String sources = "deb https://packages.termux.dev/apt/termux-main testing main universe\n";
        String rewritten = KiluxTermuxSourcesRewriter.rewriteSources(sources, TUNA);
        assertEquals("deb " + TUNA.mainUrl + " testing main universe\n", rewritten);
    }

    @Test
    public void rewriteFallsBackToTheOfficialUrlWhenMirrorLacksAChannel() {
        KiluxTermuxMirror mainOnly = new KiluxTermuxMirror("main-only", "Main only", "Test",
            "https://main-only.example.org/termux/apt/termux-main", null, null);

        String extras = "deb https://packages.termux.dev/apt/termux-root stable main\n" +
            "deb https://packages.termux.dev/apt/termux-x11 stable main\n";
        String rewritten = KiluxTermuxSourcesRewriter.rewriteSources(extras, mainOnly);

        assertEquals("deb " + KiluxTermuxMirrors.OFFICIAL_CDN_ROOT_URL + " stable main\n" +
            "deb " + KiluxTermuxMirrors.OFFICIAL_CDN_X11_URL + " stable main\n", rewritten);
    }

    @Test
    public void rewriteRemapsKnownChannelsOnCustomHostsByPath() {
        String extras = "deb https://my-custom-mirror.example.org/termux/apt/termux-root stable main\n";
        String rewritten = KiluxTermuxSourcesRewriter.rewriteSources(extras, TUNA);
        assertEquals("deb " + TUNA.rootUrl + " stable main\n", rewritten);
    }

    @Test
    public void rewriteLeavesUnknownRepositoriesUntouched() {
        String extras = "deb https://packages.termux.dev/apt/termux-science stable main\n" +
            "deb https://packages.termux.dev/apt/termux-game stable main\n";
        assertEquals(extras, KiluxTermuxSourcesRewriter.rewriteSources(extras, TUNA));
    }

    @Test
    public void rewriteAppendsStandardLineWhenNoDebLineExists() {
        String onlyComments = "# custom comment\n";
        String rewritten = KiluxTermuxSourcesRewriter.rewriteSources(onlyComments, TUNA);
        assertEquals("# custom comment\ndeb " + TUNA.mainUrl + " stable main\n", rewritten);

        assertEquals("deb " + TUNA.mainUrl + " stable main\n",
            KiluxTermuxSourcesRewriter.rewriteSources("", TUNA));
    }

    @Test
    public void rewriteLeavesOtherLinesUntouched() {
        String sources = "# comment\n\n" +
            "deb [arch=all] https://packages.termux.dev/apt/termux-main stable main\n" +
            "some other line\n";
        String rewritten = KiluxTermuxSourcesRewriter.rewriteSources(sources, TUNA);
        assertTrue(rewritten.contains("# comment"));
        assertTrue(rewritten.contains("some other line"));
        // Options in brackets are kept, only the URL is replaced.
        assertTrue(rewritten.contains("deb [arch=all] " + TUNA.mainUrl + " stable main"));
    }

    @Test
    public void rewriteHandlesMultipleDebLines() {
        String sources = "deb https://packages.termux.dev/apt/termux-main stable main\n" +
            "deb https://packages.termux.dev/apt/termux-science stable main\n" +
            "deb https://packages.termux.dev/apt/termux-main stable main\n";
        String rewritten = KiluxTermuxSourcesRewriter.rewriteSources(sources, USTC);
        assertEquals("deb " + USTC.mainUrl + " stable main\n" +
            "deb https://packages.termux.dev/apt/termux-science stable main\n" +
            "deb " + USTC.mainUrl + " stable main\n", rewritten);
    }

    @Test
    public void trailingSlashMirrorUrlsAreHandledWithoutDoubleSlashes() {
        // The official metadata of these mirrors ends the repository path with a slash.
        String pkuSources = "deb " + KiluxTermuxMirrors.PKU.mainUrl + " stable main\n";
        String repositorySuSources = "deb " + KiluxTermuxMirrors.REPOSITORY_SU.mainUrl + " stable main\n";

        String rewrittenToPku = KiluxTermuxSourcesRewriter.rewriteSources("", KiluxTermuxMirrors.PKU);
        assertEquals("deb " + KiluxTermuxMirrors.PKU.mainUrl + " stable main\n", rewrittenToPku);
        assertTrue("no doubled slash: " + rewrittenToPku,
            !rewrittenToPku.contains("https://mirrors.pku.edu.cn/termux/termux-main//"));

        String rewrittenToRepositorySu =
            KiluxTermuxSourcesRewriter.rewriteSources("", KiluxTermuxMirrors.REPOSITORY_SU);
        assertEquals("deb " + KiluxTermuxMirrors.REPOSITORY_SU.mainUrl + " stable main\n",
            rewrittenToRepositorySu);

        // Detection and switching must work for a source line that already has the trailing slash.
        assertEquals(KiluxTermuxMirrors.PKU,
            KiluxTermuxMirrors.forMainUrl(KiluxTermuxSourcesRewriter.currentMainUrl(pkuSources)));
        assertEquals("deb " + USTC.mainUrl + " stable main\n",
            KiluxTermuxSourcesRewriter.rewriteSources(pkuSources, USTC));
        assertEquals("deb " + USTC.mainUrl + " stable main\n",
            KiluxTermuxSourcesRewriter.rewriteSources(repositorySuSources, USTC));
    }

}
