package io.github.hutchkintoot.xspec.runner.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import io.github.hutchkintoot.xspec.runner.RunRequest;
import io.github.hutchkintoot.xspec.runner.XSpecSource;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import picocli.CommandLine;

/** Option parsing: what run each command line asks for, and the exit codes of wrong command lines. */
class MainTest {

    @TempDir
    Path dir;

    @Test
    void defaultsAreTheMavenLayoutInTheBaseFolder() throws IOException {
        Files.createDirectories(dir.resolve("src/test/xspec"));
        RunRequest r = request("-C", dir.toString());
        assertEquals(dir.resolve("src/test/xspec"), r.testSourceDirectory());
        assertEquals(dir.resolve("target/xspec-reports"), r.reportsDirectory());
        assertEquals(dir.resolve("target/xspec"), r.workDirectory());
        assertEquals(List.of(dir.resolve("src/main")), r.coverageSourceDirectories());
        assertEquals("1C", r.threads());
        assertTrue(r.htmlReports());
        assertTrue(r.measureTime());
        assertFalse(r.coverage());
        assertTrue(r.files().isEmpty());
        assertTrue(r.xspec() instanceof XSpecSource.Resource resource && resource.url() != null,
                "XSpec is bundled: " + r.xspec());
        assertEquals("auto", r.saxonEdition());
        assertFalse(r.wholeProject());
    }

    @Test
    void withoutATestFolderTheWholeProjectIsSearched() {
        RunRequest r = request("-C", dir.toString());
        assertEquals(dir, r.testSourceDirectory());
        assertTrue(r.wholeProject());
    }

    @Test
    void theProjectFileGivesDefaults() throws IOException {
        Files.createDirectories(dir.resolve("xspec"));
        write(".zed/xslt.json", """
                // comments are allowed, and so are other tools' settings
                {
                  "xspec": { "tests": "xspec" },
                  "catalogs": ["catalog.xml", "/etc/xml/catalog"],
                  "classpath": "lib/functions.jar",
                  "initializer": ["a.B", "c.D"],
                  "scenarios": []
                }
                """);
        RunRequest r = request("-C", dir.toString());
        assertEquals(dir.resolve("xspec"), r.testSourceDirectory());
        assertFalse(r.wholeProject());
        assertEquals(List.of(dir.resolve("catalog.xml"), Path.of("/etc/xml/catalog").toAbsolutePath()), r.catalogs());
        assertEquals(List.of(dir.resolve("lib/functions.jar")), r.classpath());
        assertEquals(List.of("a.B", "c.D"), r.initializers());

        // A file named alone gets the same test folder, and so the same id, as in a run of all tests.
        touch("xspec/sub/a.xspec");
        assertEquals(dir.resolve("xspec"), request("-C", dir.toString(), "xspec/sub/a.xspec").testSourceDirectory());
        // Options win.
        r = request("-C", dir.toString(), "--catalog", "other.xml", "--initializer", "e.F", "xspec/sub");
        assertEquals(dir.resolve("xspec/sub"), r.testSourceDirectory());
        assertEquals(List.of(dir.resolve("other.xml")), r.catalogs());
        assertEquals(List.of("e.F"), r.initializers());
        // Found from a folder below, with paths still relative to the folder that holds .zed.
        r = request("-C", dir.resolve("xspec").toString());
        assertEquals(dir.resolve("xspec"), r.testSourceDirectory());
        assertEquals(dir.resolve("catalog.xml"), r.catalogs().get(0));
        // The editor-neutral file wins.
        write(".xslt/scenarios.json", "{\"catalogs\": [\"neutral.xml\"]}");
        assertEquals(List.of(dir.resolve("neutral.xml")), request("-C", dir.toString()).catalogs());
    }

    @Test
    void catalogsFromTheEnvironmentAreTheLastResort() throws IOException {
        Map<String, String> env = Map.of("XML_CATALOG_FILES", "one.xml;two.xml  " + dir.resolve("three.xml").toUri());
        assertEquals(List.of(dir.resolve("one.xml"), dir.resolve("two.xml"), dir.resolve("three.xml")),
                request(env, "-C", dir.toString()).catalogs());
        assertEquals(List.of(dir.resolve("x.xml")), request(env, "-C", dir.toString(), "--catalog", "x.xml").catalogs());
        write(".zed/xslt.json", "{\"catalogs\": [\"project.xml\"]}");
        assertEquals(List.of(dir.resolve("project.xml")), request(env, "-C", dir.toString()).catalogs());
    }

    @Test
    void brokenProjectFilesExitWith2() throws IOException {
        write(".zed/xslt.json", "{\"catalogs\": ");
        assertError("Cannot read the project settings in " + dir.resolve(".zed/xslt.json"), "-C", dir.toString());
        write(".zed/xslt.json", "{\"xspec\": {\"tests\": 3}}");
        assertError("tests must be a string", "-C", dir.toString());
        write(".zed/xslt.json", "{\"xspec\": {\"tests\": \"nowhere\"}}");
        assertError("does not exist", "-C", dir.toString());
    }

    @Test
    void optionsMapToTheRequest() {
        RunRequest r = request("-C", dir.toString(), "-j", "4", "-t", "a,b/**", "--test", "c",
                "--include", "**/*.xspec,**/*.test.xml", "--exclude", "drop/**", "--fail-fast", "-o", "out",
                "--work-dir", "/tmp/work", "--no-html", "--no-measure-time", "--coverage", "--coverage-source",
                "xsl,lib", "--coverage-exclude", "vendor/**", "--catalog", "catalog.xml", "--initializer",
                "a.B", "--saxon-config", "saxon.xml", "--saxon-edition", "HE", "--license", "saxon.lic",
                "--xspec-home", "xspec");
        assertEquals("4", r.threads());
        assertEquals(List.of("a", "b/**", "c"), r.test());
        assertEquals(List.of("**/*.xspec", "**/*.test.xml"), r.includes());
        assertEquals(List.of("drop/**"), r.excludes());
        assertTrue(r.failFast());
        assertEquals(dir.resolve("out"), r.reportsDirectory());
        assertEquals(Path.of("/tmp/work").toAbsolutePath(), r.workDirectory());
        assertFalse(r.htmlReports());
        assertFalse(r.measureTime());
        assertTrue(r.coverage());
        assertEquals(List.of(dir.resolve("xsl"), dir.resolve("lib")), r.coverageSourceDirectories());
        assertEquals(List.of("vendor/**"), r.coverageExcludes());
        assertEquals(List.of(dir.resolve("catalog.xml")), r.catalogs());
        assertEquals(List.of("a.B"), r.initializers());
        assertEquals(dir.resolve("saxon.xml"), r.configurationFile());
        assertEquals("HE", r.saxonEdition());
        assertEquals(dir.resolve("saxon.lic"), r.licenseFile());
        assertEquals(new XSpecSource.Home(Path.of("xspec")), r.xspec());
    }

    @Test
    void aFolderReplacesTheTestFolder() throws IOException {
        Files.createDirectories(dir.resolve("tests"));
        RunRequest r = request("-C", dir.toString(), "tests");
        assertEquals(dir.resolve("tests"), r.testSourceDirectory());
        assertTrue(r.files().isEmpty());
    }

    @Test
    void filesInTheTestFolderKeepTheirPathsInIt() throws IOException {
        Path file = touch("src/test/xspec/orders/a.xspec");
        RunRequest r = request("-C", dir.toString(), "src/test/xspec/orders/a.xspec");
        assertEquals(dir.resolve("src/test/xspec"), r.testSourceDirectory());
        assertEquals(List.of(file), r.files());
    }

    @Test
    void filesElsewhereAreNamedFromTheBaseFolder() throws IOException {
        Path file = touch("tests/a.xspec");
        RunRequest r = request("-C", dir.toString(), "tests/a.xspec");
        assertEquals(dir, r.testSourceDirectory());
        assertEquals(List.of(file), r.files());
    }

    @Test
    void filesAndAFolderTogether() throws IOException {
        Path file = touch("tests/sub/a.xspec");
        RunRequest r = request("-C", dir.toString(), "tests", "tests/sub/a.xspec");
        assertEquals(dir.resolve("tests"), r.testSourceDirectory());
        assertEquals(List.of(file), r.files());
    }

    @Test
    void wrongCommandLinesExitWith2() throws IOException {
        Files.createDirectories(dir.resolve("a"));
        Files.createDirectories(dir.resolve("b"));
        touch("outside/x.xspec");
        assertError("Unknown option", "--no-such-option");
        assertError("No such file or folder", "-C", dir.toString(), "missing.xspec");
        assertError("at most one folder", "-C", dir.toString(), "a", "b");
        assertError("is not in", "-C", dir.toString(), "a", "outside/x.xspec");
        assertError("does not exist", "-C", dir.resolve("nowhere").toString());
    }

    @Test
    void helpAndVersion() {
        Run help = Run.of("--help");
        assertEquals(0, help.code);
        assertTrue(help.out.contains("Usage: xspec-runner"), help.out);
        assertTrue(help.out.contains("--coverage"), help.out);
        assertTrue(help.out.contains("Exit codes:"), help.out);

        Run version = Run.of("--version");
        assertEquals(0, version.code);
        assertTrue(version.out.startsWith("xspec-runner "), version.out);
        assertTrue(version.out.contains("XSpec 4."), version.out);
        assertTrue(version.out.contains("Saxon-HE"), version.out);
    }

    private void assertError(String expected, String... args) {
        Run run = Run.of(args);
        assertEquals(2, run.code, run.err);
        assertTrue(run.err.contains(expected), run.err);
    }

    private Path touch(String relative) throws IOException {
        return write(relative, "<x/>");
    }

    private Path write(String relative, String content) throws IOException {
        Path file = dir.resolve(relative);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, content);
    }

    private static RunRequest request(String... args) {
        return request(Map.of(), args);
    }

    private static RunRequest request(Map<String, String> env, String... args) {
        Main main = new Main();
        main.env = env;
        new CommandLine(main).parseArgs(args); // also injects the @Spec
        return main.request(new ConsoleLog(new PrintWriter(new StringWriter()), false, false));
    }

    record Run(int code, String out, String err) {
        static Run of(String... args) {
            StringWriter out = new StringWriter();
            StringWriter err = new StringWriter();
            int code = Main.run(new PrintWriter(out), new PrintWriter(err), args);
            return new Run(code, out.toString(), err.toString());
        }
    }
}
