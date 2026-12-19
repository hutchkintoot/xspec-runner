package io.github.hutchkintoot.xspec.runner;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SourceMapTest {

    @TempDir
    static Path dir;

    static SaxonEnvironment env;

    @BeforeAll
    static void setUp() throws Exception {
        String zip = System.getProperty("xspec.zip");
        env = new SaxonEnvironment(XSpecDistribution.unpack(Path.of(zip), dir.resolve("xspec")),
                new SaxonEnvironment.Settings(true, null, null, null));
    }

    static final String STYLESHEET = """
            <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform"
                            xmlns:f="urn:f">
              <xsl:function name="f:add">
                <xsl:param name="a"/>
                <xsl:param name="b"/>
                <xsl:sequence select="$a + $b"/>
              </xsl:function>
            </xsl:stylesheet>
            """;

    /** Lines matter: the assertions below name them. */
    static final String MAIN = """
            <x:description xmlns:x="http://www.jenitennison.com/xslt/xspec" xmlns:f="urn:f"
                           stylesheet="add.xsl">
              <x:import href="other.xspec"/>
              <x:scenario label="outer">
                <x:scenario
                    label="adds">
                  <x:call function="f:add"><x:param select="1"/><x:param select="2"/></x:call>
                  <x:expect label="is three" select="3"/>
                  <x:expect label="is four" select="4"/>
                </x:scenario>
                <x:like label="shared"/>
              </x:scenario>
              <x:scenario label="shared" shared="yes">
                <x:call function="f:add"><x:param select="0"/><x:param select="0"/></x:call>
                <x:expect label="is zero" select="0"/>
              </x:scenario>
            </x:description>
            """;

    static final String OTHER = """
            <x:description xmlns:x="http://www.jenitennison.com/xslt/xspec" xmlns:f="urn:f"
                           stylesheet="add.xsl">
              <x:scenario label="imported">
                <x:call function="f:add"><x:param select="5"/><x:param select="5"/></x:call>
                <x:expect label="is ten" select="10"/>
              </x:scenario>
            </x:description>
            """;

    static Path write(Path folder) throws IOException {
        Files.createDirectories(folder);
        Files.writeString(folder.resolve("add.xsl"), STYLESHEET);
        Files.writeString(folder.resolve("other.xspec"), OTHER);
        return Files.writeString(folder.resolve("main.xspec"), MAIN);
    }

    @Test
    void mapsXSpecIdsToTheirStartTags() throws Exception {
        Path main = write(dir.resolve("map"));
        Path other = main.resolveSibling("other.xspec");
        SourceMap map = SourceMap.of(env, main);
        Map<String, String> places = map.entries().stream().collect(Collectors.toMap(SourceMap.Entry::id,
                e -> e.file().getFileName() + ":" + e.line() + ":" + e.column()));

        assertEquals("main.xspec:4:3", places.get("scenario1"), places.toString());
        // The start tag spans two lines: the place is where it starts.
        assertEquals("main.xspec:5:5", places.get("scenario1-scenario1"), places.toString());
        assertEquals("main.xspec:8:7", places.get("scenario1-scenario1-expect1"), places.toString());
        assertEquals("main.xspec:9:7", places.get("scenario1-scenario1-expect2"), places.toString());
        // x:like copies the shared scenario's children, so its expectation is written in the shared scenario.
        assertEquals("main.xspec:15:5", places.get("scenario1-expect1"), places.toString());
        assertEquals("other.xspec:3:3", places.get("scenario2"), places.toString());
        assertEquals("other.xspec:5:5", places.get("scenario2-expect1"), places.toString());

        assertEquals(List.of("scenario1-scenario1"), map.scenarioIdsAt(main, 5));
        assertEquals(List.of("scenario1-scenario1"), map.scenarioIdsAt(main, 8));
        assertEquals(List.of("scenario1"), map.scenarioIdsAt(main, 4));
        assertEquals(List.of(), map.scenarioIdsAt(main, 2));
        assertEquals(List.of("scenario2"), map.scenarioIdsAt(other, 4));
    }

    @Test
    void startOfTagLooksBackOverAttributes() {
        List<String> lines = List.of("<x:a>", "  <x:scenario", "     label=\"x\">", "<x:scenarios/>");
        assertArrayEquals(new int[] {2, 3}, SourceMap.startOfTag(lines, 3, 15, "scenario"));
        assertArrayEquals(new int[] {9, 9}, SourceMap.startOfTag(lines, 9, 9, "scenario"));
    }

    @Test
    void runReportsFailuresAtTheirExpectations() throws Exception {
        Path main = write(dir.resolve("run"));
        XSpecRunner runner = new XSpecRunner(env, new XSpecRunner.Options(dir.resolve("run-work"),
                dir.resolve("run-reports"), false, false, false, null, null));
        XSpecTest test = new XSpecTest(main, "main.xspec", "main");
        TestResult result = runner.run(test);

        assertEquals(4, result.tests());
        assertEquals(1, result.failures());
        List<Problem> failures = result.problems().stream().filter(p -> p.kind() == Problem.Kind.FAILURE)
                .toList();
        assertEquals(1, failures.size(), failures.toString());
        Problem failure = failures.get(0);
        assertEquals(main, failure.file());
        assertEquals(9, failure.line());
        assertEquals(7, failure.column());
        assertEquals("outer adds is four", failure.name());

        String junit = Files.readString(runner.junitFile(test));
        assertTrue(junit.contains("line=\"9\""), junit);
        assertTrue(junit.contains("file=\"other.xspec\""), junit);
        assertTrue(junit.contains("<property name=\"xspec.root\" value=\"" + main.getParent() + "\""), junit);
    }

    @Test
    void scenarioAtRunsOnlyThatScenario() throws Exception {
        Path main = write(dir.resolve("focus"));
        XSpecRunner runner = new XSpecRunner(env, new XSpecRunner.Options(dir.resolve("focus-work"),
                dir.resolve("focus-reports"), false, false, false, null, null,
                new XSpecRunner.ScenarioAt(main, 5)));
        TestResult result = runner.run(new XSpecTest(main, "main.xspec", "main"));

        assertEquals(4, result.tests());
        assertEquals(1, result.failures());
        assertEquals(2, result.skipped(), "the other scenarios are pending");
    }

    @Test
    void checkReportsCompileErrorsWithoutRunning() throws Exception {
        Path folder = dir.resolve("check");
        write(folder);
        Files.writeString(folder.resolve("add.xsl"), STYLESHEET.replace("$a + $b", "$a + $c"));
        XSpecRunner runner = new XSpecRunner(env, new XSpecRunner.Options(dir.resolve("check-work"),
                dir.resolve("check-reports"), false, false, false, null, null));
        List<Problem> problems = runner.check(new XSpecTest(folder.resolve("main.xspec"), "main.xspec", "main"));

        Problem error = problems.stream().filter(p -> p.kind() == Problem.Kind.ERROR).findFirst().orElseThrow();
        assertEquals(folder.resolve("add.xsl"), error.file(), problems.toString());
        assertEquals(6, error.line(), problems.toString());
        assertTrue(error.message().contains("$c"), error.message());
        assertTrue(Files.notExists(dir.resolve("check-reports")), "nothing is run or reported");
    }
}
