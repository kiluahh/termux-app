package com.termux.app;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure rewrite logic for Termux APT source files.
 *
 * <p>A sources line looks like {@code deb https://packages.termux.dev/apt/termux-main stable main}.
 * Only lines that belong to a known Termux repository channel are rewritten; everything else
 * (comments, unrelated lines, repositories the mirror does not host) is preserved or mapped back
 * to the official CDN. When a chosen mirror does not host an optional channel such as
 * {@code termux-root}, the line is pointed at the official CDN instead of being dropped, so the
 * repository never breaks.
 */
public final class KiluxTermuxSourcesRewriter {

    static final String DEFAULT_SUITE = "stable";
    static final String DEFAULT_COMPONENT = "main";

    /** {@code [indent][deb|deb-src][spaces][optional [options] ][url][rest]} */
    private static final Pattern DEB_LINE = Pattern.compile(
        "^(\\s*)(deb|deb-src)(\\s+)(\\[[^\\]]*\\]\\s+)?(\\S+)(\\s+.*)?$");

    private KiluxTermuxSourcesRewriter() {
    }

    /** Standard single line sources.list content pointing at the official Cloudflare CDN. */
    public static String defaultSourcesListContent() {
        return defaultSourcesListContent(KiluxTermuxMirrors.defaultMirror());
    }

    /** Standard single line sources.list content pointing at {@code mirror}. */
    public static String defaultSourcesListContent(KiluxTermuxMirror mirror) {
        String url = mirror != null && mirror.mainUrl != null
            ? mirror.mainUrl : KiluxTermuxMirrors.defaultMirror().mainUrl;
        return "deb " + url + " " + DEFAULT_SUITE + " " + DEFAULT_COMPONENT + "\n";
    }

    /**
     * Returns the {@code termux-main} base URL of the first active {@code deb} line in
     * {@code content}, without a trailing slash, or {@code null} if there is none.
     */
    public static String currentMainUrl(String content) {
        if (content == null) return null;
        for (String line : splitLines(content)) {
            Matcher matcher = DEB_LINE.matcher(line);
            if (matcher.matches()) return normalizeUrl(matcher.group(5));
        }
        return null;
    }

    /**
     * Rewrites every Termux repository line in {@code content} to {@code mirror}.
     *
     * <p>If the content has no {@code deb} line at all (empty or comment-only file), a standard
     * line for the mirror is appended. If it has {@code deb} lines but none of them belongs to a
     * known Termux channel, the content is returned unchanged.
     *
     * @return the rewritten content (always terminated by a newline), or the input when it cannot
     *         be rewritten.
     */
    public static String rewriteSources(String content, KiluxTermuxMirror mirror) {
        if (content == null || content.isEmpty()) return defaultSourcesListContent(mirror);
        if (mirror == null || mirror.mainUrl == null) return content;

        StringBuilder out = new StringBuilder(content.length() + 128);
        boolean hasDebLine = false;
        boolean changed = false;

        for (String line : splitLines(content)) {
            Matcher matcher = DEB_LINE.matcher(line);
            if (matcher.matches()) {
                hasDebLine = true;
                String rewritten = rewriteDebLine(matcher, mirror);
                if (!rewritten.equals(line)) changed = true;
                out.append(rewritten).append('\n');
            } else {
                out.append(line).append('\n');
            }
        }

        if (!hasDebLine) {
            out.append(defaultSourcesListContent(mirror));
            return out.toString();
        }

        return changed ? out.toString() : content;
    }

    private static String rewriteDebLine(Matcher matcher, KiluxTermuxMirror mirror) {
        String repoName = KiluxTermuxMirrors.repoNameForUrl(matcher.group(5));
        if (repoName == null) return matcher.group(0);

        String targetUrl = mirror.urlForRepo(repoName);
        if (targetUrl == null) targetUrl = KiluxTermuxMirrors.officialUrlForRepo(repoName);
        if (targetUrl == null) return matcher.group(0);

        return matcher.group(1) + matcher.group(2) + matcher.group(3)
            + (matcher.group(4) != null ? matcher.group(4) : "")
            + targetUrl
            + (matcher.group(6) != null ? matcher.group(6) : "");
    }

    /** Splits content into lines, dropping the empty line caused by a trailing newline. */
    private static String[] splitLines(String content) {
        String[] lines = content.split("\n", -1);
        if (lines.length > 1 && lines[lines.length - 1].isEmpty()) {
            String[] trimmed = new String[lines.length - 1];
            System.arraycopy(lines, 0, trimmed, 0, trimmed.length);
            return trimmed;
        }
        return lines;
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
