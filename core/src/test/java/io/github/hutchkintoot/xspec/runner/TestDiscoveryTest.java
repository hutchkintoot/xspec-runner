package io.github.hutchkintoot.xspec.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class TestDiscoveryTest {

    @TempDir
    Path dir;

    @Test
    void idIsDerivedFromThePath() {
        assertEquals("orders.v2.transform", TestDiscovery.idFor("orders/v2/transform.xspec"));
        assertEquals("transform", TestDiscovery.idFor("transform.xspec"));
        assertEquals("my_dir.a_b", TestDiscovery.idFor("my dir/a.b.xspec"));
        assertEquals("noext", TestDiscovery.idFor("noext"));
    }

    @Test
    void namedFilesAreTakenExactlyWhateverTheIncludesSay() throws IOException {
        touch("a/test.xspec");
        touch("b/a/test.xspec");
        touch("c/other.xml");
        List<XSpecTest> tests = TestDiscovery.discover(dir, List.of("**/*.xspec"), List.of("c/**"), List.of(),
                List.of(dir.resolve("a/test.xspec"), dir.resolve("c/other.xml"), dir.resolve("a/../a/test.xspec")),
                w -> { });
        assertEquals(List.of("a/test.xspec", "c/other.xml"), tests.stream().map(XSpecTest::relativePath).toList());
        assertEquals(List.of("a.test", "c.other"), tests.stream().map(XSpecTest::id).toList());
    }

    @Test
    void namedFilesMustBeInTheTestFolder() {
        assertThrows(IllegalArgumentException.class, () -> TestDiscovery.discover(dir.resolve("sub"), List.of(),
                List.of(), List.of(), List.of(dir.resolve("x.xspec")), w -> { }));
    }

    @Test
    void sameNameInDifferentFoldersGetsDifferentIds() throws IOException {
        touch("a/test.xspec");
        touch("b/test.xspec");
        touch("test.xspec");
        List<XSpecTest> tests = discover(List.of(), List.of(), new ArrayList<>());
        assertEquals(List.of("a/test.xspec", "b/test.xspec", "test.xspec"),
                tests.stream().map(XSpecTest::relativePath).toList());
        assertEquals(List.of("a.test", "b.test", "test"), tests.stream().map(XSpecTest::id).toList());
    }

    @Test
    void dotsInNamesDoNotCollideWithFolders() throws IOException {
        touch("a.b/c.xspec");
        touch("a/b.c.xspec");
        List<String> warnings = new ArrayList<>();
        assertEquals(List.of("a_b.c", "a.b_c"), discover(List.of(), List.of(), warnings).stream().map(XSpecTest::id).toList());
        assertTrue(warnings.isEmpty());
    }

    @Test
    void idsThatStillCollideAreMadeUnique() throws IOException {
        touch("a b/c.xspec");
        touch("a_b/c.xspec");
        List<String> warnings = new ArrayList<>();
        List<XSpecTest> tests = discover(List.of(), List.of(), warnings);
        assertEquals(2, tests.size());
        assertNotEquals(tests.get(0).id(), tests.get(1).id());
        assertTrue(tests.get(0).id().startsWith("a_b.c-"), tests.get(0).id());
        assertEquals(2, warnings.size());
    }

    @Test
    void includesExcludesAndFilters() throws IOException {
        touch("x/one.xspec");
        touch("y/two.xspec");
        touch("y/skip-me.xspec");
        touch("y/notes.txt");

        assertEquals(List.of("x/one.xspec", "y/two.xspec"),
                rel(TestDiscovery.discover(dir, List.of("**/*.xspec"), List.of("**/skip-*"), List.of(), w -> { })));
        assertEquals(List.of("y/two.xspec"), rel(discover(List.of("two"), List.of(), new ArrayList<>())));
        assertEquals(List.of("y/skip-me.xspec", "y/two.xspec"), rel(discover(List.of("y/*"), List.of(), new ArrayList<>())));
        assertEquals(List.of("x/one.xspec"), rel(discover(List.of("one.xspec"), List.of(), new ArrayList<>())));
    }

    @Test
    void skippedFoldersAreNotSearchedButNamedFilesInThemAreTaken() throws IOException {
        touch("a/test.xspec");
        touch("work/home/templates/xquery.xspec");
        touch("work-other/test.xspec");
        Path work = dir.resolve("work");
        assertEquals(List.of("a/test.xspec", "work-other/test.xspec"), rel(TestDiscovery.discover(dir,
                List.of("**/*.xspec"), List.of(), List.of(), List.of(), work::equals, false, w -> { })));
        Path named = work.resolve("home/templates/xquery.xspec");
        assertEquals(List.of("work/home/templates/xquery.xspec"), rel(TestDiscovery.discover(dir,
                List.of("**/*.xspec"), List.of(), List.of(), List.of(named), work::equals, false, w -> { })));
        // Asked for by name, the folder itself is searched.
        assertEquals(List.of("home/templates/xquery.xspec"), rel(TestDiscovery.discover(work,
                List.of("**/*.xspec"), List.of(), List.of(), List.of(), work::equals, false, w -> { })));
    }

    @Test
    void topLevelFilesMatchDoubleStarPatterns() throws IOException {
        touch("top.xspec");
        assertEquals(List.of("top.xspec"), rel(discover(List.of(), List.of(), new ArrayList<>())));
    }

    @Test
    void missingFolderGivesNoTests() throws IOException {
        assertTrue(TestDiscovery.discover(dir.resolve("nope"), List.of("**/*.xspec"), List.of(), List.of(), w -> { })
                .isEmpty());
    }

    private List<XSpecTest> discover(List<String> filters, List<String> excludes, List<String> warnings)
            throws IOException {
        return TestDiscovery.discover(dir, List.of("**/*.xspec"), excludes, filters, warnings::add);
    }

    private static List<String> rel(List<XSpecTest> tests) {
        return tests.stream().map(XSpecTest::relativePath).toList();
    }

    private void touch(String relative) throws IOException {
        Path p = dir.resolve(relative);
        Files.createDirectories(p.getParent());
        Files.writeString(p, "<x/>");
    }
}
