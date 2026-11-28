package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Every URL in the curated mirror catalog must be one that actually serves the Termux APT repo.
 * The URLs are taken from the official {@code termux-tools} mirror metadata
 * ({@code mirrors/} directory, {@code termux-change-repo}) and were verified with
 * {@code curl <url>/dists/stable/InRelease}.
 */
public class KiluxTermuxMirrorsTest {

    @Test
    public void curatedListContainsRequiredWorldwideMirrors() {
        KiluxTermuxMirror official = KiluxTermuxMirrors.findById(KiluxTermuxMirrors.ID_OFFICIAL);
        KiluxTermuxMirror officialCdn = KiluxTermuxMirrors.findById(KiluxTermuxMirrors.ID_OFFICIAL_CDN);
        KiluxTermuxMirror tuna = KiluxTermuxMirrors.findById("tuna");
        KiluxTermuxMirror ustc = KiluxTermuxMirrors.findById("ustc");
        KiluxTermuxMirror bfsu = KiluxTermuxMirrors.findById("bfsu");
        KiluxTermuxMirror nju = KiluxTermuxMirrors.findById("nju");
        KiluxTermuxMirror grimler = KiluxTermuxMirrors.findById("grimler");
        KiluxTermuxMirror krnk = KiluxTermuxMirrors.findById("krnk");
        KiluxTermuxMirror freedif = KiluxTermuxMirrors.findById("freedif");
        KiluxTermuxMirror twds = KiluxTermuxMirrors.findById("twds");
        KiluxTermuxMirror albony = KiluxTermuxMirrors.findById("albony");
        KiluxTermuxMirror middlendian = KiluxTermuxMirrors.findById("middlendian");
        KiluxTermuxMirror repositorySu = KiluxTermuxMirrors.findById("repository-su");

        assertNotNull("official packages.termux.dev entry is required", official);
        assertNotNull("the default cloudflare CDN entry is required", officialCdn);
        assertNotNull("TUNA is required", tuna);
        assertNotNull("USTC is required", ustc);
        assertNotNull("BFSU is required", bfsu);
        assertNotNull("NJU is required", nju);
        assertNotNull("grimler.se is required", grimler);
        assertNotNull("KRNK (Japan) is required", krnk);
        assertNotNull("Freedif (Singapore) is required", freedif);
        assertNotNull("TWDS (Taiwan) is required", twds);
        assertNotNull("Albony (India) is required", albony);
        assertNotNull("Middlendian (Oceania) is required", middlendian);
        assertNotNull("Repository.su (Russia) is required", repositorySu);

        assertEquals("https://packages.termux.dev/apt/termux-main", official.mainUrl);
        assertEquals("https://packages-cf.termux.dev/apt/termux-main", officialCdn.mainUrl);
        assertEquals("https://mirrors.tuna.tsinghua.edu.cn/termux/apt/termux-main", tuna.mainUrl);
        // USTC uses a shorter path than the other Chinese mirrors.
        assertEquals("https://mirrors.ustc.edu.cn/termux/termux-main", ustc.mainUrl);
        assertEquals("https://mirrors.bfsu.edu.cn/termux/apt/termux-main", bfsu.mainUrl);
        assertEquals("https://mirrors.nju.edu.cn/termux/apt/termux-main", nju.mainUrl);
        assertEquals("https://grimler.se/termux/termux-main", grimler.mainUrl);
        assertEquals("https://mirrors.krnk.org/apt/termux/termux-main", krnk.mainUrl);
        assertEquals("https://mirror.freedif.org/termux/termux-main", freedif.mainUrl);
        assertEquals("https://mirror.twds.com.tw/termux/termux-main", twds.mainUrl);
        assertEquals("https://mirror.albony.in/termux/termux-main", albony.mainUrl);
        assertEquals("https://mirrors.middlendian.com/termux/termux-main", middlendian.mainUrl);
        // The official metadata for these mirrors ends the path with a slash.
        assertEquals("https://repository.su/termux/termux-main/", repositorySu.mainUrl);
        assertEquals("https://mirrors.pku.edu.cn/termux/termux-main/", KiluxTermuxMirrors.PKU.mainUrl);

        assertTrue("TUNA display name should carry its region", tuna.displayName.contains("China"));
        assertTrue("grimler display name should carry its region", grimler.displayName.contains("Europe"));
        assertTrue("krnk display name should carry its region", krnk.displayName.contains("Japan"));
        assertTrue("middlendian display name should carry its region", middlendian.displayName.contains("Oceania"));
    }

    @Test
    public void catalogCoversTheWorldByRegion() {
        Set<String> regions = new HashSet<>();
        for (KiluxTermuxMirror mirror : KiluxTermuxMirrors.ALL) {
            regions.add(mirror.region);
        }
        assertTrue(regions.toString(), regions.contains("Global"));
        assertTrue(regions.toString(), regions.contains("China"));
        assertTrue(regions.toString(), regions.contains("Asia"));
        assertTrue(regions.toString(), regions.contains("Europe"));
        assertTrue(regions.toString(), regions.contains("Russia"));
        assertTrue(regions.toString(), regions.contains("North America"));
        assertTrue(regions.toString(), regions.contains("Oceania"));
    }


    @Test
    public void everyEntryHasUniqueIdAndHttpsUrls() {
        Set<String> ids = new HashSet<>();
        Set<String> mainUrls = new HashSet<>();
        List<KiluxTermuxMirror> all = KiluxTermuxMirrors.ALL;

        assertTrue("catalog should be worldwide, not just a few entries", all.size() >= 10);
        for (KiluxTermuxMirror mirror : all) {
            assertTrue("id must be unique: " + mirror.id, ids.add(mirror.id));
            assertTrue("main url must be unique: " + mirror.mainUrl, mainUrls.add(mirror.mainUrl));
            assertNotNull(mirror.displayName);
            assertTrue("display name must not be empty", !mirror.displayName.trim().isEmpty());
            assertTrue("main url must be https: " + mirror.mainUrl, mirror.mainUrl.startsWith("https://"));
            assertTrue("root url must be https: " + mirror.rootUrl,
                mirror.rootUrl == null || mirror.rootUrl.startsWith("https://"));
            assertTrue("x11 url must be https: " + mirror.x11Url,
                mirror.x11Url == null || mirror.x11Url.startsWith("https://"));
        }
    }

    @Test
    public void everyMainUrlDetectsItsOwnMirror() {
        for (KiluxTermuxMirror mirror : KiluxTermuxMirrors.ALL) {
            assertEquals("main url must map back to " + mirror.id,
                mirror, KiluxTermuxMirrors.forMainUrl(mirror.mainUrl));
            assertEquals(KiluxTermuxMirrors.REPO_MAIN, KiluxTermuxMirrors.repoNameForUrl(mirror.mainUrl));
            if (mirror.rootUrl != null)
                assertEquals(KiluxTermuxMirrors.REPO_ROOT, KiluxTermuxMirrors.repoNameForUrl(mirror.rootUrl));
            if (mirror.x11Url != null)
                assertEquals(KiluxTermuxMirrors.REPO_X11, KiluxTermuxMirrors.repoNameForUrl(mirror.x11Url));
        }
    }

    @Test
    public void detectionToleratesTrailingSlash() {
        KiluxTermuxMirror tuna = KiluxTermuxMirrors.findById("tuna");
        assertEquals(tuna, KiluxTermuxMirrors.forMainUrl(tuna.mainUrl + "/"));
    }

    @Test
    public void unknownMirrorIsNotDetected() {
        assertNull(KiluxTermuxMirrors.forMainUrl("https://mirror.example.org/termux/apt/termux-main"));
        assertNull(KiluxTermuxMirrors.forMainUrl(null));
    }

    @Test
    public void repoNameIsDetectedFromPathEvenForUnknownHosts() {
        assertEquals(KiluxTermuxMirrors.REPO_MAIN,
            KiluxTermuxMirrors.repoNameForUrl("https://custom.example.org/termux/apt/termux-main"));
        assertEquals(KiluxTermuxMirrors.REPO_ROOT,
            KiluxTermuxMirrors.repoNameForUrl("https://custom.example.org/termux/apt/termux-root"));
        assertEquals(KiluxTermuxMirrors.REPO_X11,
            KiluxTermuxMirrors.repoNameForUrl("https://custom.example.org/termux/apt/termux-x11"));
        assertNull("unknown repositories must not be remapped",
            KiluxTermuxMirrors.repoNameForUrl("https://packages.termux.dev/apt/termux-science"));
        assertNull(KiluxTermuxMirrors.repoNameForUrl(null));
    }

    @Test
    public void officialFallbackUrlsUseTheOfficialCdn() {
        assertEquals(KiluxTermuxMirrors.OFFICIAL_CDN_MAIN_URL,
            KiluxTermuxMirrors.officialUrlForRepo(KiluxTermuxMirrors.REPO_MAIN));
        assertEquals(KiluxTermuxMirrors.OFFICIAL_CDN_ROOT_URL,
            KiluxTermuxMirrors.officialUrlForRepo(KiluxTermuxMirrors.REPO_ROOT));
        assertEquals(KiluxTermuxMirrors.OFFICIAL_CDN_X11_URL,
            KiluxTermuxMirrors.officialUrlForRepo(KiluxTermuxMirrors.REPO_X11));
        assertNull(KiluxTermuxMirrors.officialUrlForRepo("termux-science"));
    }

    @Test
    public void defaultMirrorMatchesTheBootstrapSourcesList() {
        // Generated bootstrap sources.list points at packages-cf.termux.dev.
        assertEquals(KiluxTermuxMirrors.ID_OFFICIAL_CDN, KiluxTermuxMirrors.defaultMirror().id);
    }

    @Test
    public void urlForRepoReturnsChannelsOnlyWhenMirrorHostsThem() {
        KiluxTermuxMirror tuna = KiluxTermuxMirrors.findById("tuna");
        assertEquals(tuna.mainUrl, tuna.urlForRepo(KiluxTermuxMirrors.REPO_MAIN));
        assertEquals(tuna.rootUrl, tuna.urlForRepo(KiluxTermuxMirrors.REPO_ROOT));
        assertEquals(tuna.x11Url, tuna.urlForRepo(KiluxTermuxMirrors.REPO_X11));
        assertNull(tuna.urlForRepo("termux-science"));
        assertNull(tuna.urlForRepo(null));

        KiluxTermuxMirror mainOnly = new KiluxTermuxMirror("main-only", "Main only", "Test",
            "https://main-only.example.org/termux/apt/termux-main", null, null);
        assertEquals(mainOnly.mainUrl, mainOnly.urlForRepo(KiluxTermuxMirrors.REPO_MAIN));
        assertNull(mainOnly.urlForRepo(KiluxTermuxMirrors.REPO_ROOT));
        assertNull(mainOnly.urlForRepo(KiluxTermuxMirrors.REPO_X11));
    }

}
