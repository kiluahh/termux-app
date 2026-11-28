package com.termux.app;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Curated catalog of Termux package mirrors shipped with the app.
 *
 * <p>The URLs come from the official {@code termux-tools} mirror metadata
 * (<a href="https://github.com/termux/termux-tools">termux-tools</a>, the {@code mirrors/}
 * directory used by {@code termux-change-repo} and {@code pkg}) and every one of them was
 * verified to serve {@code dists/stable/InRelease} (plus {@code dists/root/InRelease} and
 * {@code dists/x11/InRelease} for the optional channels).
 */
public final class KiluxTermuxMirrors {

    /** Repository channel names as used by Termux APT repositories. */
    public static final String REPO_MAIN = "termux-main";
    public static final String REPO_ROOT = "termux-root";
    public static final String REPO_X11 = "termux-x11";

    /** Id of the {@code packages.termux.dev} (no Cloudflare cache) entry. */
    public static final String ID_OFFICIAL = "official";
    /** Id of the {@code packages-cf.termux.dev} entry, the Termux default mirror. */
    public static final String ID_OFFICIAL_CDN = "official-cdn";

    public static final String OFFICIAL_MAIN_URL = "https://packages.termux.dev/apt/termux-main";
    public static final String OFFICIAL_ROOT_URL = "https://packages.termux.dev/apt/termux-root";
    public static final String OFFICIAL_X11_URL = "https://packages.termux.dev/apt/termux-x11";

    public static final String OFFICIAL_CDN_MAIN_URL = "https://packages-cf.termux.dev/apt/termux-main";
    public static final String OFFICIAL_CDN_ROOT_URL = "https://packages-cf.termux.dev/apt/termux-root";
    public static final String OFFICIAL_CDN_X11_URL = "https://packages-cf.termux.dev/apt/termux-x11";

    public static final KiluxTermuxMirror OFFICIAL = new KiluxTermuxMirror(
        ID_OFFICIAL, "Official CDN", "Global",
        OFFICIAL_MAIN_URL, OFFICIAL_ROOT_URL, OFFICIAL_X11_URL);

    /** The mirror the Termux bootstrap {@code sources.list} points at by default. */
    public static final KiluxTermuxMirror OFFICIAL_CDN = new KiluxTermuxMirror(
        ID_OFFICIAL_CDN, "Official CDN (Cloudflare)", "Global",
        OFFICIAL_CDN_MAIN_URL, OFFICIAL_CDN_ROOT_URL, OFFICIAL_CDN_X11_URL);

    private static final String TUNA_BASE = "https://mirrors.tuna.tsinghua.edu.cn/termux/apt";
    private static final String USTC_BASE = "https://mirrors.ustc.edu.cn/termux";
    private static final String BFSU_BASE = "https://mirrors.bfsu.edu.cn/termux/apt";
    private static final String NJU_BASE = "https://mirrors.nju.edu.cn/termux/apt";
    private static final String PKU_BASE = "https://mirrors.pku.edu.cn/termux/";
    private static final String SUSTECH_BASE = "https://mirrors.sustech.edu.cn/termux/apt";
    private static final String SJTU_BASE = "https://mirror.sjtu.edu.cn/termux/";
    private static final String ALIYUN_BASE = "https://mirrors.aliyun.com/termux";
    private static final String KRNK_BASE = "https://mirrors.krnk.org/apt/termux";
    private static final String FREEDIF_BASE = "https://mirror.freedif.org/termux";
    private static final String TWDS_BASE = "https://mirror.twds.com.tw/termux";
    private static final String ALBONY_BASE = "https://mirror.albony.in/termux";

    public static final KiluxTermuxMirror TUNA = new KiluxTermuxMirror(
        "tuna", "TUNA (China)", "China",
        TUNA_BASE + "/termux-main", TUNA_BASE + "/termux-root", TUNA_BASE + "/termux-x11");
    public static final KiluxTermuxMirror USTC = new KiluxTermuxMirror(
        "ustc", "USTC (China)", "China",
        USTC_BASE + "/termux-main", USTC_BASE + "/termux-root", USTC_BASE + "/termux-x11");
    public static final KiluxTermuxMirror BFSU = new KiluxTermuxMirror(
        "bfsu", "BFSU (China)", "China",
        BFSU_BASE + "/termux-main", BFSU_BASE + "/termux-root", BFSU_BASE + "/termux-x11");
    public static final KiluxTermuxMirror NJU = new KiluxTermuxMirror(
        "nju", "NJU (China)", "China",
        NJU_BASE + "/termux-main", NJU_BASE + "/termux-root", NJU_BASE + "/termux-x11");
    public static final KiluxTermuxMirror PKU = new KiluxTermuxMirror(
        "pku", "PKU (China)", "China",
        PKU_BASE + "termux-main/", PKU_BASE + "termux-root/", PKU_BASE + "termux-x11/");
    public static final KiluxTermuxMirror SUSTECH = new KiluxTermuxMirror(
        "sustech", "SUSTech (China)", "China",
        SUSTECH_BASE + "/termux-main", SUSTECH_BASE + "/termux-root", SUSTECH_BASE + "/termux-x11");
    public static final KiluxTermuxMirror SJTU = new KiluxTermuxMirror(
        "sjtu", "SJTU (China)", "China",
        SJTU_BASE + "termux-main/", SJTU_BASE + "termux-root/", SJTU_BASE + "termux-x11/");
    public static final KiluxTermuxMirror ALIYUN = new KiluxTermuxMirror(
        "aliyun", "Aliyun (China)", "China",
        ALIYUN_BASE + "/termux-main", ALIYUN_BASE + "/termux-root", ALIYUN_BASE + "/termux-x11");

    public static final KiluxTermuxMirror KRNK = new KiluxTermuxMirror(
        "krnk", "KRNK (Japan)", "Asia",
        KRNK_BASE + "/termux-main", KRNK_BASE + "/termux-root", KRNK_BASE + "/termux-x11");
    public static final KiluxTermuxMirror FREEDIF = new KiluxTermuxMirror(
        "freedif", "Freedif (Singapore)", "Asia",
        FREEDIF_BASE + "/termux-main", FREEDIF_BASE + "/termux-root", FREEDIF_BASE + "/termux-x11");
    public static final KiluxTermuxMirror TWDS = new KiluxTermuxMirror(
        "twds", "TWDS (Taiwan)", "Asia",
        TWDS_BASE + "/termux-main", TWDS_BASE + "/termux-root", TWDS_BASE + "/termux-x11");
    public static final KiluxTermuxMirror ALBONY = new KiluxTermuxMirror(
        "albony", "Albony (India)", "Asia",
        ALBONY_BASE + "/termux-main", ALBONY_BASE + "/termux-root", ALBONY_BASE + "/termux-x11");

    private static final String GRIMLER_BASE = "https://grimler.se/termux";
    private static final String FAU_BASE = "https://ftp.fau.de/termux";
    private static final String ACCUM_BASE = "https://mirror.accum.se/mirror/termux.dev";
    private static final String REPOSITORY_SU_BASE = "https://repository.su/termux";
    private static final String MIDDLENDIAN_BASE = "https://mirrors.middlendian.com/termux";
    private static final String WATERLOO_BASE = "https://mirror.csclub.uwaterloo.ca/termux";
    private static final String UTERMUX_BASE = "https://mirrors.utermux.dev/termux";
    private static final String QUANTUM5_BASE = "https://mirror.quantum5.ca/termux";

    public static final KiluxTermuxMirror GRIMLER = new KiluxTermuxMirror(
        "grimler", "Grimler (Europe)", "Europe",
        GRIMLER_BASE + "/termux-main", GRIMLER_BASE + "/termux-root", GRIMLER_BASE + "/termux-x11");
    public static final KiluxTermuxMirror FAU = new KiluxTermuxMirror(
        "fau", "FAU (Europe)", "Europe",
        FAU_BASE + "/termux-main", FAU_BASE + "/termux-root", FAU_BASE + "/termux-x11");
    public static final KiluxTermuxMirror ACCUM = new KiluxTermuxMirror(
        "accum", "ACCUM (Europe)", "Europe",
        ACCUM_BASE + "/termux-main", ACCUM_BASE + "/termux-root", ACCUM_BASE + "/termux-x11");
    public static final KiluxTermuxMirror REPOSITORY_SU = new KiluxTermuxMirror(
        "repository-su", "Repository.su (Russia)", "Russia",
        REPOSITORY_SU_BASE + "/termux-main/", REPOSITORY_SU_BASE + "/termux-root/",
        REPOSITORY_SU_BASE + "/termux-x11/");
    public static final KiluxTermuxMirror WATERLOO = new KiluxTermuxMirror(
        "waterloo", "Waterloo (North America)", "North America",
        WATERLOO_BASE + "/termux-main", WATERLOO_BASE + "/termux-root", WATERLOO_BASE + "/termux-x11");
    public static final KiluxTermuxMirror UTERMUX = new KiluxTermuxMirror(
        "utermux", "Utermux (North America)", "North America",
        UTERMUX_BASE + "/termux-main", UTERMUX_BASE + "/termux-root", UTERMUX_BASE + "/termux-x11");
    public static final KiluxTermuxMirror QUANTUM5 = new KiluxTermuxMirror(
        "quantum5", "Quantum5 (North America)", "North America",
        QUANTUM5_BASE + "/termux-main", QUANTUM5_BASE + "/termux-root", QUANTUM5_BASE + "/termux-x11");
    public static final KiluxTermuxMirror MIDDLENDIAN = new KiluxTermuxMirror(
        "middlendian", "Middlendian (Oceania)", "Oceania",
        MIDDLENDIAN_BASE + "/termux-main", MIDDLENDIAN_BASE + "/termux-root",
        MIDDLENDIAN_BASE + "/termux-x11");

    /** All catalog entries. The official entries come first, then China, Europe, North America. */
    public static final List<KiluxTermuxMirror> ALL = Collections.unmodifiableList(new ArrayList<>(
        Arrays.asList(
            // Global
            OFFICIAL, OFFICIAL_CDN,
            // China
            TUNA, USTC, BFSU, NJU, PKU, SUSTECH, SJTU, ALIYUN,
            // Asia (excluding China)
            KRNK, FREEDIF, TWDS, ALBONY,
            // Europe
            GRIMLER, FAU, ACCUM,
            // Russia
            REPOSITORY_SU,
            // North America
            WATERLOO, UTERMUX, QUANTUM5,
            // Oceania
            MIDDLENDIAN)));

    private KiluxTermuxMirrors() {
    }

    /** Returns the mirror with the given id, or {@code null} if it is not in the catalog. */
    public static KiluxTermuxMirror findById(String id) {
        if (id == null) return null;
        for (KiluxTermuxMirror mirror : ALL) {
            if (id.equals(mirror.id)) return mirror;
        }
        return null;
    }

    /** The default mirror used when no selection is stored: the official Cloudflare CDN. */
    public static KiluxTermuxMirror defaultMirror() {
        return OFFICIAL_CDN;
    }

    /**
     * Finds the catalog entry a {@code termux-main} URL belongs to. Trailing slashes are ignored.
     * Returns {@code null} for mirror URLs that are not part of the catalog (custom mirrors).
     */
    public static KiluxTermuxMirror forMainUrl(String mainUrl) {
        String normalized = normalizeUrl(mainUrl);
        if (normalized == null) return null;
        for (KiluxTermuxMirror mirror : ALL) {
            if (normalized.equals(normalizeUrl(mirror.mainUrl))) return mirror;
        }
        return null;
    }

    /**
     * Returns the Termux repository channel a base URL belongs to ({@code termux-main},
     * {@code termux-root} or {@code termux-x11}), or {@code null} for any other repository.
     *
     * <p>Known catalog URLs are matched first. As a fallback the repository name is derived from
     * the URL path, so that a custom mirror host serving the standard Termux layout is remapped
     * too. Repositories without a standard Termux channel (for example {@code termux-science})
     * are never remapped.
     */
    public static String repoNameForUrl(String url) {
        String normalized = normalizeUrl(url);
        if (normalized == null) return null;

        for (KiluxTermuxMirror mirror : ALL) {
            if (normalized.equals(normalizeUrl(mirror.mainUrl))) return REPO_MAIN;
            if (normalized.equals(normalizeUrl(mirror.rootUrl))) return REPO_ROOT;
            if (normalized.equals(normalizeUrl(mirror.x11Url))) return REPO_X11;
        }

        for (String repoName : new String[]{REPO_MAIN, REPO_ROOT, REPO_X11}) {
            if (normalized.endsWith("/" + repoName)) return repoName;
        }
        return null;
    }

    /** Official Cloudflare CDN base URL for the given repository channel, or {@code null}. */
    public static String officialUrlForRepo(String repoName) {
        if (repoName == null) return null;
        switch (repoName) {
            case REPO_MAIN:
                return OFFICIAL_CDN_MAIN_URL;
            case REPO_ROOT:
                return OFFICIAL_CDN_ROOT_URL;
            case REPO_X11:
                return OFFICIAL_CDN_X11_URL;
            default:
                return null;
        }
    }

    private static String normalizeUrl(String url) {
        if (url == null) return null;
        String normalized = url.trim();
        while (normalized.endsWith("/")) {
            normalized = normalized.substring(0, normalized.length() - 1);
        }
        return normalized.isEmpty() ? null : normalized;
    }

}
