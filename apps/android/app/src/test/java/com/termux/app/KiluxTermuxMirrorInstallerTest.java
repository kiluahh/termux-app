package com.termux.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * File level behaviour of the mirror switcher: rewrite sources.list and sources.list.d atomically,
 * never corrupt an existing file on failure, and detect the currently configured mirror.
 */
public class KiluxTermuxMirrorInstallerTest {

    private static final String BOOTSTRAP_SOURCES =
        "# The main termux repository, with cloudflare cache\n" +
        "deb https://packages-cf.termux.dev/apt/termux-main/ stable main\n" +
        "# The main termux repository, without cloudflare cache\n" +
        "# deb https://packages.termux.dev/apt/termux-main/ stable main\n";

    private static final String OFFICIAL_ROOT_LINE =
        "deb https://packages-cf.termux.dev/apt/termux-root root main\n";
    private static final String OFFICIAL_X11_LINE =
        "deb https://packages-cf.termux.dev/apt/termux-x11 x11 main\n";
    private static final String SCIENCE_LINE =
        "deb https://packages.termux.dev/apt/termux-science stable main\n";

    @Rule
    public TemporaryFolder temporaryFolder = new TemporaryFolder();

    private final KiluxTermuxMirror tuna = KiluxTermuxMirrors.findById("tuna");
    private final KiluxTermuxMirror ustc = KiluxTermuxMirrors.findById("ustc");

    private File prefix;
    private File aptDir;
    private File sourcesList;
    private File sourcesListD;

    @Before
    public void setUp() throws IOException {
        prefix = temporaryFolder.newFolder("usr");
        aptDir = new File(prefix, "etc/apt");
        assertTrue(aptDir.mkdirs());
        sourcesList = new File(aptDir, "sources.list");
        sourcesListD = new File(aptDir, "sources.list.d");
    }

    private void writeFile(File file, String content) throws IOException {
        if (file.getParentFile() != null) file.getParentFile().mkdirs();
        Files.write(file.toPath(), content.getBytes(StandardCharsets.UTF_8));
    }

    private String readFile(File file) throws IOException {
        return new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
    }

    @Test
    public void applyRewritesSourcesList() throws IOException {
        writeFile(sourcesList, BOOTSTRAP_SOURCES);

        KiluxTermuxMirrorInstaller.Result result = KiluxTermuxMirrorInstaller.apply(prefix, tuna);

        assertTrue(result.errors.toString(), result.success);
        assertNotNull(result.sourcesList);
        String rewritten = readFile(sourcesList);
        assertTrue(rewritten, rewritten.contains("deb " + tuna.mainUrl + " stable main"));
        assertFalse(rewritten, rewritten.contains("deb https://packages-cf.termux.dev"));
        assertTrue("comments are preserved", rewritten.contains("# The main termux repository, with cloudflare cache"));
    }

    @Test
    public void applyRewritesSourcesListDChannelsButLeavesUnknownReposAlone() throws IOException {
        writeFile(sourcesList, BOOTSTRAP_SOURCES);
        assertTrue(sourcesListD.mkdirs());
        writeFile(new File(sourcesListD, "root.list"), "# root\n" + OFFICIAL_ROOT_LINE);
        writeFile(new File(sourcesListD, "x11.list"), OFFICIAL_X11_LINE);
        writeFile(new File(sourcesListD, "science.list"), SCIENCE_LINE);

        KiluxTermuxMirrorInstaller.Result result = KiluxTermuxMirrorInstaller.apply(prefix, tuna);

        assertTrue(result.errors.toString(), result.success);
        assertEquals(2, result.rewrittenExtraFiles.size());
        assertEquals("# root\ndeb " + tuna.rootUrl + " root main\n",
            readFile(new File(sourcesListD, "root.list")));
        assertEquals("deb " + tuna.x11Url + " x11 main\n",
            readFile(new File(sourcesListD, "x11.list")));
        assertEquals("unknown repositories must not be touched", SCIENCE_LINE,
            readFile(new File(sourcesListD, "science.list")));
    }

    @Test
    public void applyFallsBackToOfficialCdnWhenMirrorLacksAChannel() throws IOException {
        KiluxTermuxMirror mainOnly = new KiluxTermuxMirror("main-only", "Main only", "Test",
            "https://main-only.example.org/termux/apt/termux-main", null, null);
        writeFile(sourcesList, BOOTSTRAP_SOURCES);
        assertTrue(sourcesListD.mkdirs());
        writeFile(new File(sourcesListD, "root.list"), "deb " + ustc.rootUrl + " root main\n");

        KiluxTermuxMirrorInstaller.Result result = KiluxTermuxMirrorInstaller.apply(prefix, mainOnly);

        assertTrue(result.errors.toString(), result.success);
        assertEquals("deb " + KiluxTermuxMirrors.OFFICIAL_CDN_ROOT_URL + " root main\n",
            readFile(new File(sourcesListD, "root.list")));
    }

    @Test
    public void applyIsIdempotentAndLeavesNoTemporaryFiles() throws IOException {
        writeFile(sourcesList, BOOTSTRAP_SOURCES);

        assertTrue(KiluxTermuxMirrorInstaller.apply(prefix, tuna).success);
        String first = readFile(sourcesList);
        assertTrue(KiluxTermuxMirrorInstaller.apply(prefix, tuna).success);
        assertEquals(first, readFile(sourcesList));

        assertTrue(findTempFiles(prefix).isEmpty());
    }

    @Test
    public void applyDetectsAndPersistsTheCurrentMirrorFromTheSourcesList() throws IOException {
        writeFile(sourcesList, BOOTSTRAP_SOURCES);
        assertEquals(KiluxTermuxMirrors.OFFICIAL_CDN, KiluxTermuxMirrorInstaller.detectCurrentMirror(prefix));

        assertTrue(KiluxTermuxMirrorInstaller.apply(prefix, ustc).success);
        assertEquals(ustc, KiluxTermuxMirrorInstaller.detectCurrentMirror(prefix));
        assertEquals(ustc.mainUrl, KiluxTermuxMirrorInstaller.detectCurrentMainUrl(prefix));
    }

    @Test
    public void detectCurrentMirrorReturnsNullForUnknownOrMissingSources() throws IOException {
        assertNull("no sources.list yet", KiluxTermuxMirrorInstaller.detectCurrentMirror(prefix));
        writeFile(sourcesList, "deb https://mirror.example.org/termux/apt/termux-main stable main\n");
        assertNull(KiluxTermuxMirrorInstaller.detectCurrentMirror(prefix));
    }

    @Test
    public void applyFailsCleanlyWhenPrefixIsMissing() {
        File missing = new File(temporaryFolder.getRoot(), "does-not-exist");

        KiluxTermuxMirrorInstaller.Result result = KiluxTermuxMirrorInstaller.apply(missing, tuna);

        assertFalse(result.success);
        assertFalse(result.errors.isEmpty());
        assertFalse("must say what is missing", result.errors.get(0).isEmpty());
    }

    @Test
    public void applyFailsCleanlyForInvalidMirrorUrl() throws IOException {
        writeFile(sourcesList, BOOTSTRAP_SOURCES);
        KiluxTermuxMirror invalid = new KiluxTermuxMirror("invalid", "Invalid", "Test",
            "not-a-url", null, null);

        KiluxTermuxMirrorInstaller.Result result = KiluxTermuxMirrorInstaller.apply(prefix, invalid);

        assertFalse(result.success);
        assertFalse(result.errors.isEmpty());
        assertEquals("invalid mirror must not rewrite anything", BOOTSTRAP_SOURCES, readFile(sourcesList));
    }

    @Test
    public void applyDoesNotCorruptSourcesListWhenTargetIsNotARegularFile() throws IOException {
        // Simulate an unexpected layout: sources.list is a directory.
        File child = new File(sourcesList, "child");
        assertTrue(sourcesList.mkdirs());
        writeFile(child, "keep me");

        KiluxTermuxMirrorInstaller.Result result = KiluxTermuxMirrorInstaller.apply(prefix, tuna);

        assertFalse(result.success);
        assertFalse(result.errors.isEmpty());
        assertTrue("the unexpected layout is left intact", sourcesList.isDirectory());
        assertTrue(child.isFile());
        assertEquals("keep me", readFile(child));
        assertTrue(findTempFiles(prefix).isEmpty());
    }

    @Test
    public void applyCreatesAptDirectoryWhenItIsMissing() throws IOException {
        File emptyPrefix = temporaryFolder.newFolder("usr-empty");

        KiluxTermuxMirrorInstaller.Result result = KiluxTermuxMirrorInstaller.apply(emptyPrefix, tuna);

        assertTrue(result.errors.toString(), result.success);
        File created = new File(emptyPrefix, "etc/apt/sources.list");
        assertTrue(created.isFile());
        assertTrue(readFile(created).contains(tuna.mainUrl));
    }

    private List<File> findTempFiles(File root) {
        List<File> found = new ArrayList<>();
        collectTempFiles(root, found);
        return found;
    }

    private void collectTempFiles(File dir, List<File> found) {
        File[] children = dir.listFiles();
        if (children == null) return;
        for (File child : children) {
            if (child.getName().endsWith(KiluxTermuxMirrorInstaller.TEMP_FILE_SUFFIX)) {
                found.add(child);
            } else if (child.isDirectory()) {
                collectTempFiles(child, found);
            }
        }
    }

}
