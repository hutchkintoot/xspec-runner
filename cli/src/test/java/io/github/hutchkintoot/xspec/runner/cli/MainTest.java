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
    void defaultsAreTheMavenLayoutInTheBaseFolder() {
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
        Path file = dir.resolve(relative);
        Files.createDirectories(file.getParent());
        return Files.writeString(file, "<x/>");
    }

    private static RunRequest request(String... args) {
        Main main = new Main();
        new CommandLine(main).parseArgs(args); // also injects the @Spec
        return main.request();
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
