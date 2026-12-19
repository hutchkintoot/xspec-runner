package io.github.hutchkintoot.xspec.runner.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Runs the command on copies of the Maven plugin's integration-test projects, with the XSpec bundled in the jar.
 */
class EndToEndTest {

    /** The plugin's integration-test projects, shared rather than copied into this module. */
    private static final Path FIXTURES = Path.of("../maven-plugin/src/it").toAbsolutePath().normalize();

    @TempDir
    Path tmp;

    @Test
    void passingProject() throws IOException {
        Path project = fixture("simple-xslt");
        MainTest.Run run = run("-C", project.toString(), "-j", "2");
        assertEquals(0, run.code(), run.out() + run.err());
        assertTrue(run.out().contains("X S P E C   T E S T S"), run.out());
        assertFalse(run.out().contains("[INFO]"), run.out());
        assertTrue(Files.isRegularFile(project.resolve("target/xspec-reports/junit/TEST-hello.xml")));
        assertTrue(Files.isRegularFile(project.resolve("target/xspec-reports/html/index.html")));
        assertTrue(run.err().isEmpty(), run.err());
    }

    @Test
    void failingTestsExitWith1UnlessIgnored() throws IOException {
        Path project = fixture("failing-test");
        MainTest.Run run = run("-C", project.toString());
        assertEquals(1, run.code(), run.out());
        assertTrue(run.out().contains("<<< FAILURE!"), run.out());
        assertTrue(run.out().contains("There are XSpec test failures"), run.out());
        // A failure is printed at its x:expect, for editors and terminals to link to.
        assertTrue(run.out().contains("  src/test/xspec/add.xspec:6:5: failed: add is the sum: Expected Result: 3"),
                run.out());

        assertEquals(0, run("-C", project.toString(), "--ignore-failures", "-q").code());
    }

    @Test
    void scenarioAtRunsOneScenario() throws IOException {
        Path project = fixture("failing-test");
        MainTest.Run run = run("-C", project.toString(), "--scenario-at", "src/test/xspec/add.xspec:8");
        assertEquals(0, run.code(), run.out() + run.err());
        assertTrue(run.out().contains("Tests run: 2, Failures: 0, Errors: 0, Skipped: 1"), run.out());

        MainTest.Run bad = run("-C", project.toString(), "--scenario-at", "src/test/xspec/add.xspec");
        assertEquals(2, bad.code());
        assertTrue(bad.err().contains("FILE:LINE"), bad.err());
    }

    @Test
    void compileErrorsExitWith1AndTheOtherFilesStillRun() throws IOException {
        Path project = fixture("compile-error");
        MainTest.Run run = run("-C", project.toString());
        assertEquals(1, run.code(), run.out());
        assertTrue(Files.isRegularFile(project.resolve("target/xspec-reports/junit/TEST-ok.xml")));
        assertTrue(Files.readString(project.resolve("target/xspec-reports/junit/TEST-broken.xml")).contains("<error"));
        assertTrue(run.out().contains("  src/main/xsl/broken.xsl:"), run.out());
    }

    @Test
    void coverage() throws IOException {
        Path project = fixture("coverage");
        MainTest.Run run = run("-C", project.toString(), "--coverage", "--no-html");
        assertEquals(0, run.code(), run.out());
        assertTrue(run.out().contains("Line coverage:"), run.out());
        String cobertura = Files.readString(project.resolve("target/xspec-reports/coverage/cobertura.xml"));
        assertTrue(cobertura.contains("filename=\"src/main/xsl/main.xsl\""), cobertura);
        assertFalse(Files.exists(project.resolve("target/xspec-reports/html")));
    }

    @Test
    void filterAndNamedFiles() throws IOException {
        Path project = fixture("filter");
        assertEquals(List.of("TEST-query.xml", "TEST-two.hello.xml"),
                junitFiles(project, run("-C", project.toString(), "-t", "two/*,query")));

        Path other = fixture("filter");
        assertEquals(List.of("TEST-one.hello.xml"),
                junitFiles(other, run("-C", other.toString(), "src/test/xspec/one/hello.xspec")));
    }

    @Test
    void aFolderOutsideTheMavenLayout() throws IOException {
        Path project = fixture("filter");
        MainTest.Run run = run("-C", project.toString(), "src/test/xspec/one", "-o", "reports");
        assertEquals(0, run.code(), run.out());
        assertTrue(Files.isRegularFile(project.resolve("reports/junit/TEST-hello.xml")));
    }

    @Test
    void catalogs() throws IOException {
        Path project = fixture("catalog");
        assertEquals(1, run("-C", project.toString()).code(), "without the catalog the URI is not resolved");
        Path again = fixture("catalog");
        MainTest.Run run = run("-C", again.toString(), "--catalog", "catalog.xml");
        assertEquals(0, run.code(), run.out());
    }

    @Test
    void noTests() throws IOException {
        MainTest.Run run = run("-C", tmp.toString());
        assertEquals(0, run.code());
        assertTrue(run.out().contains("No XSpec files found"), run.out());
        assertEquals(1, run("-C", tmp.toString(), "--fail-if-no-tests").code());
    }

    @Test
    void setUpErrorsExitWith2() throws IOException {
        Path project = fixture("simple-xslt");
        MainTest.Run run = run("-C", project.toString(), "-j", "many");
        assertEquals(2, run.code());
        assertTrue(run.err().contains("threads must be a number"), run.err());

        run = run("-C", project.toString(), "--xspec-home", tmp.resolve("nope").toString());
        assertEquals(2, run.code());
        assertTrue(run.err().startsWith("xspec-runner: Cannot unpack XSpec"), run.err());
    }

    private MainTest.Run run(String... args) {
        return MainTest.Run.of(args);
    }

    private int copies;

    /** A fresh copy of a fixture, so that runs do not see each other's reports. */
    private Path fixture(String name) throws IOException {
        Path source = FIXTURES.resolve(name);
        Path target = tmp.resolve(name + "-" + (copies++));
        try (Stream<Path> files = Files.walk(source)) {
            for (Path f : files.toList()) {
                Path out = target.resolve(source.relativize(f).toString());
                if (Files.isDirectory(f)) {
                    Files.createDirectories(out);
                } else {
                    Files.copy(f, out);
                }
            }
        }
        return target;
    }

    private static List<String> junitFiles(Path project, MainTest.Run run) throws IOException {
        assertEquals(0, run.code(), run.out());
        try (Stream<Path> files = Files.list(project.resolve("target/xspec-reports/junit"))) {
            return files.map(f -> f.getFileName().toString()).sorted().toList();
        }
    }
}
