package com.offensive360.intellij.api;

import org.junit.After;
import org.junit.Assume;
import org.junit.Before;
import org.junit.Test;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.Arrays;
import java.util.Collections;
import java.util.Map;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

/**
 * A project is packed without its symbolic links: neither a link nor anything it points to
 * may reach the archive that is uploaded for a scan.
 */
public class ProjectZipperLinkTest {

    private static final String OUTSIDE_FILE_TEXT = "OUTSIDE-FILE-TEXT-5f1c2a";
    private static final String OUTSIDE_DIR_TEXT = "OUTSIDE-DIR-TEXT-9d3e7b";

    private Path base;
    private Path project;
    private Path outside;

    @Before
    public void setUp() throws IOException {
        base = Files.createTempDirectory("o360-links-");
        project = base.resolve("project");
        outside = base.resolve("outside");
        Files.createDirectories(project.resolve("src"));
        Files.createDirectories(outside.resolve("private-dir"));
        write(project.resolve("App.java"), "class App {}\n");
        write(project.resolve("src").resolve("Util.java"), "class Util {}\n");
        write(outside.resolve("private.txt"), OUTSIDE_FILE_TEXT + "\n");
        write(outside.resolve("private-dir").resolve("key.txt"), OUTSIDE_DIR_TEXT + "\n");
    }

    @After
    public void tearDown() throws IOException {
        Files.walkFileTree(base, new SimpleFileVisitor<Path>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException exc) throws IOException {
                Files.deleteIfExists(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                Files.delete(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    @Test
    public void projectWithLinksIsPackedWithoutThem() throws IOException {
        link(project.resolve("link-to-file.txt"), outside.resolve("private.txt"));
        link(project.resolve("link-to-dir"), outside.resolve("private-dir"));
        link(project.resolve("link-inside.java"), project.resolve("App.java"));

        Map<String, String> entries = pack(project);

        assertOnlyTheNormalFiles(entries);
    }

    @Test
    public void linkToFileOutsideIsNotPacked() throws IOException {
        link(project.resolve("link-to-file.txt"), outside.resolve("private.txt"));

        Map<String, String> entries = pack(project);

        assertOnlyTheNormalFiles(entries);
    }

    @Test
    public void linkToDirectoryOutsideIsNotFollowed() throws IOException {
        link(project.resolve("link-to-dir"), outside.resolve("private-dir"));

        Map<String, String> entries = pack(project);

        assertOnlyTheNormalFiles(entries);
    }

    @Test
    public void projectFolderOpenedThroughLinkIsPacked() throws IOException {
        Path opened = base.resolve("opened-project");
        link(opened, project);
        link(project.resolve("link-to-file.txt"), outside.resolve("private.txt"));

        Map<String, String> entries = pack(opened);

        assertOnlyTheNormalFiles(entries);
    }

    @Test
    public void windowsJunctionToDirectoryOutsideIsNotFollowed() throws Exception {
        Assume.assumeTrue("junctions exist on Windows only", File.separatorChar == '\\');
        Process mklink = new ProcessBuilder("cmd", "/c", "mklink", "/J",
                project.resolve("link-to-dir").toString(), outside.resolve("private-dir").toString())
                .redirectErrorStream(true).start();
        try (InputStream output = mklink.getInputStream()) {
            output.readAllBytes();
        }
        Assume.assumeTrue("the junction could not be created", mklink.waitFor() == 0);

        Map<String, String> entries = pack(project);

        assertOnlyTheNormalFiles(entries);
    }

    /** The archive holds the two normal files, no entry for a link and nowhere the text of an outside file. */
    private static void assertOnlyTheNormalFiles(Map<String, String> entries) {
        for (Map.Entry<String, String> entry : entries.entrySet()) {
            assertFalse("entry " + entry.getKey() + " holds text of a file outside the project",
                    entry.getValue().contains(OUTSIDE_FILE_TEXT) || entry.getValue().contains(OUTSIDE_DIR_TEXT));
            assertFalse("the archive has an entry for a link: " + entry.getKey(),
                    entry.getKey().startsWith("link-"));
        }
        assertTrue("normal file App.java is missing from the archive", entries.containsKey("App.java"));
        assertEquals(new TreeSet<>(Arrays.asList("App.java", "src/Util.java")), new TreeSet<>(entries.keySet()));
    }

    /** Runs the packing code of the plugin and returns entry name and entry text of the archive. */
    private static Map<String, String> pack(Path projectDir) throws IOException {
        File archive = ProjectZipper.zipProjectToFile(projectDir.toFile());
        try {
            String raw = new String(Files.readAllBytes(archive.toPath()), StandardCharsets.ISO_8859_1);
            assertFalse("the archive holds text of a file outside the project",
                    raw.contains(OUTSIDE_FILE_TEXT) || raw.contains(OUTSIDE_DIR_TEXT));
            Map<String, String> entries = new TreeMap<>();
            try (ZipFile zip = new ZipFile(archive)) {
                for (ZipEntry entry : Collections.list(zip.entries())) {
                    try (InputStream in = zip.getInputStream(entry)) {
                        entries.put(entry.getName(), new String(in.readAllBytes(), StandardCharsets.UTF_8));
                    }
                }
            }
            return entries;
        } finally {
            Files.deleteIfExists(archive.toPath());
        }
    }

    private static void write(Path file, String text) throws IOException {
        Files.write(file, text.getBytes(StandardCharsets.UTF_8));
    }

    private static void link(Path link, Path target) {
        try {
            Files.createSymbolicLink(link, target);
        } catch (IOException | UnsupportedOperationException e) {
            Assume.assumeNoException("symbolic links cannot be created on this machine", e);
        }
    }
}
