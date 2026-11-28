package com.termux.app;

/**
 * An immutable entry of the curated Termux APT mirror catalog.
 *
 * <p>Every mirror entry maps the Termux repository channels ({@code termux-main},
 * {@code termux-root}, {@code termux-x11}) to the base URL under which that mirror serves them.
 * A channel is optional: when a mirror does not host it, the sources rewriter keeps the
 * repository on the official Termux CDN instead of breaking it.
 */
public final class KiluxTermuxMirror {

    /** Stable id used to persist the user selection. */
    public final String id;

    /** Short label shown in the settings list, e.g. {@code "TUNA (China)"}. */
    public final String displayName;

    /** Region label, e.g. {@code "China"} or {@code "Europe"}. */
    public final String region;

    /** Base URL of the {@code termux-main} repository. Never {@code null}. */
    public final String mainUrl;

    /** Base URL of the {@code termux-root} repository, or {@code null} if not hosted. */
    public final String rootUrl;

    /** Base URL of the {@code termux-x11} repository, or {@code null} if not hosted. */
    public final String x11Url;

    public KiluxTermuxMirror(String id, String displayName, String region,
                             String mainUrl, String rootUrl, String x11Url) {
        this.id = id;
        this.displayName = displayName;
        this.region = region;
        this.mainUrl = mainUrl;
        this.rootUrl = rootUrl;
        this.x11Url = x11Url;
    }

    /** Returns the base URL for a repository channel, or {@code null} if this mirror lacks it. */
    public String urlForRepo(String repoName) {
        if (repoName == null) return null;
        switch (repoName) {
            case KiluxTermuxMirrors.REPO_MAIN:
                return mainUrl;
            case KiluxTermuxMirrors.REPO_ROOT:
                return rootUrl;
            case KiluxTermuxMirrors.REPO_X11:
                return x11Url;
            default:
                return null;
        }
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof KiluxTermuxMirror)) return false;
        KiluxTermuxMirror other = (KiluxTermuxMirror) o;
        return id != null && id.equals(other.id);
    }

    @Override
    public int hashCode() {
        return id != null ? id.hashCode() : 0;
    }

    @Override
    public String toString() {
        return displayName + " (" + mainUrl + ")";
    }

}
