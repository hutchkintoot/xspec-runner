package io.github.hutchkintoot.xspec.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

import java.nio.file.Path;
import java.util.List;

import org.junit.jupiter.api.Test;

class RunRequestTest {

    private static final Path BASE = Path.of("/project").toAbsolutePath();
    private static final XSpecSource XSPEC = new XSpecSource.Home(Path.of("xspec"));

    @Test
    void defaultsFollowTheMavenLayoutBelowTheBaseFolder() {
        RunRequest r = RunRequest.builder(BASE, XSPEC).build();
        assertEquals(BASE.resolve("src/test/xspec"), r.testSourceDirectory());
        assertEquals(BASE.resolve("target/xspec-reports"), r.reportsDirectory());
        assertEquals(BASE.resolve("target/xspec"), r.workDirectory());
        assertEquals(List.of(BASE.resolve("src/main")), r.coverageSourceDirectories());
        assertEquals(List.of("**/*.xspec"), r.includes());
        assertEquals(List.of("**/*.xsl", "**/*.xslt"), r.coverageIncludes());
        assertEquals("1C", r.threads());
        assertEquals(true, r.htmlReports());
        assertEquals(true, r.measureTime());
        assertNull(r.configurationFile());
    }

    @Test
    void relativePathsAreResolvedAgainstTheBaseFolder() {
        Path elsewhere = Path.of("/elsewhere/reports").toAbsolutePath();
        RunRequest r = RunRequest.builder(BASE, XSPEC)
                .testSourceDirectory(Path.of("tests"))
                .reportsDirectory(elsewhere)
                .catalogs(List.of(Path.of("catalog.xml")))
                .coverageSourceDirectories(List.of(Path.of("xsl/../lib")))
                .configurationFile(Path.of("saxon.xml"))
                .build();
        assertEquals(BASE.resolve("tests"), r.testSourceDirectory());
        assertEquals(elsewhere, r.reportsDirectory());
        assertEquals(List.of(BASE.resolve("catalog.xml")), r.catalogs());
        assertEquals(List.of(BASE.resolve("lib")), r.coverageSourceDirectories());
        assertEquals(BASE.resolve("saxon.xml"), r.configurationFile());
    }
}
