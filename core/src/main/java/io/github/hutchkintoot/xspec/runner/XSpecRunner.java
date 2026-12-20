package io.github.hutchkintoot.xspec.runner;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;

import io.github.hutchkintoot.xspec.runner.TestEngine.Kind;
import io.github.hutchkintoot.xspec.runner.coverage.CoverageTraceListener;
import net.sf.saxon.s9api.XdmNode;
import net.sf.saxon.s9api.XQueryExecutable;
import net.sf.saxon.s9api.XsltExecutable;

/**
 * Runs one XSpec file through XSpec's pipeline in-process and writes its reports.
 * <p>
 * Safe to call from several threads at once: everything that is not thread-safe (compilers, transformers,
 * trace listeners, message buffers) is created per call, and every file a run writes lies below folders
 * derived from the test's relative path, so runs never write to the same file.
 *
 * <pre>
 *   [Schematron only]  get-query-binding.xsl, schut-to-xslt.xsl, schut-to-xspec.xsl
 *   compile-xslt-tests.xsl   XSpec file          → work/&lt;path&gt;/&lt;name&gt;-compiled.xsl
 *   run x:main               compiled stylesheet → work/&lt;path&gt;/&lt;name&gt;-result.xml  (+ -coverage.xml)
 *   [XQuery instead]
 *   compile-xquery-tests.xsl XSpec file          → work/&lt;path&gt;/&lt;name&gt;-compiled.xq
 *   run the main module      compiled query      → work/&lt;path&gt;/&lt;name&gt;-result.xml
 *   junit-report.xsl         report              → reports/junit/TEST-&lt;id&gt;.xml
 *   format-xspec-report.xsl  report              → reports/html/&lt;path&gt;/&lt;name&gt;.html
 * </pre>
 *
 * The steps up to XSpec's report are {@link TestEngine}'s, the reports are written by {@link JUnitReports} and
 * {@link HtmlReports}, and each call collects its messages and problems in a {@link RunOutput}.
 */
public final class XSpecRunner {

    /**
     * @param workDir     intermediate files, mirrored by test path
     * @param reportsDir  where {@code junit/}, {@code html/} and {@code coverage/} go
     * @param htmlReports also write XSpec's HTML reports
     * @param coverage    collect coverage for XSLT tests
     * @param measureTime ask XSpec to record scenario start and end times (used for JUnit times)
     * @param hostname    written into the JUnit suites, may be {@code null}
     * @param coverageStylesheets the URIs of the stylesheets in the coverage scope: an HTML coverage report shows
     *                    the tested stylesheet and those of these it reaches; {@code null} to show every
     *                    stylesheet it reaches, as XSpec does
     * @param scenarioAt  the one scenario to run, the others being reported as pending; {@code null} to run them
     *                    all
     */
    public record Options(Path workDir, Path reportsDir, boolean htmlReports, boolean coverage, boolean measureTime,
            String hostname, List<String> coverageStylesheets, ScenarioAt scenarioAt) {

        public Options(Path workDir, Path reportsDir, boolean htmlReports, boolean coverage, boolean measureTime,
                String hostname, List<String> coverageStylesheets) {
            this(workDir, reportsDir, htmlReports, coverage, measureTime, hostname, coverageStylesheets, null);
        }
    }

    /**
     * Runs only the scenario written at a line: the others are reported as pending (XSpec's
     * {@code force-focus}).
     *
     * @param file the XSpec file, or a file it imports
     * @param line 1-based line of the scenario's start tag, or of a line inside it
     */
    public record ScenarioAt(Path file, int line) {

        public ScenarioAt {
            file = file.toAbsolutePath().normalize();
        }

        /** Parses {@code FILE:LINE}, with {@code FILE} relative to {@code basedir}. */
        public static ScenarioAt parse(String value, Path basedir) {
            int colon = value == null ? -1 : value.lastIndexOf(':');
            if (colon <= 0) {
                throw new IllegalArgumentException("Expected FILE:LINE, not '" + value + "'");
            }
            int line;
            try {
                line = Integer.parseInt(value.substring(colon + 1).trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Expected FILE:LINE, not '" + value + "'");
            }
            if (line < 1) {
                throw new IllegalArgumentException("The line in '" + value + "' must be 1 or more");
            }
            return new ScenarioAt(basedir.resolve(value.substring(0, colon)), line);
        }

        @Override
        public String toString() {
            return file + ":" + line;
        }
    }

    private final SaxonEnvironment env;
    private final Options options;
    private final TestEngine engine;
    private final JUnitReports junit;
    private final HtmlReports html;

    public XSpecRunner(SaxonEnvironment env, Options options) {
        this.env = env;
        this.options = options;
        this.engine = new TestEngine(env, options.measureTime());
        this.junit = new JUnitReports(env, options.reportsDir(), options.hostname());
        this.html = new HtmlReports(env, options.reportsDir(), options.coverageStylesheets());
    }

    public Path junitFile(XSpecTest test) {
        return junit.file(test);
    }

    public Path htmlFile(XSpecTest test, String suffix) {
        return html.file(test, suffix);
    }

    public Path workDir(XSpecTest test) {
        return options.workDir().resolve(test.relativePathWithoutExtension());
    }

    /**
     * Runs an XSpec file and writes its reports: the JUnit file always, the HTML reports if asked for. Never
     * throws: a file that cannot be compiled or run gives a result with one error, and a JUnit file that says so.
     */
    public TestResult run(XSpecTest test) {
        long start = System.nanoTime();
        String timestamp = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString();
        RunOutput out = new RunOutput();
        try {
            Path work = workDir(test);
            Files.createDirectories(work);
            String name = test.baseName();

            XdmNode description = engine.description(test.file());
            Kind kind = Kind.of(description);
            if (kind == Kind.XPROC) {
                return unsupported(test, "XProc XSpec tests are not supported", timestamp);
            }
            if (kind == Kind.UNKNOWN) {
                return unsupported(test, "Not an XSpec file for XSLT, Schematron or XQuery (no "
                        + "x:description/@stylesheet, @schematron or @query)", timestamp);
            }

            SourceMap sourceMap = SourceMap.orEmpty(env, test.file());
            String forceFocus = forceFocus(test, sourceMap, out);

            Path resultFile = work.resolve(name + "-result.xml");
            boolean coverage = options.coverage() && kind == Kind.XSLT;
            Path traceFile = coverage ? work.resolve(name + "-coverage.xml") : null;
            XdmNode report;
            if (kind == Kind.XQUERY) {
                XQueryExecutable executable = engine.compileXQuery(test.file(), work.resolve(name + "-compiled.xq"),
                        forceFocus, out);
                report = engine.runXQuery(executable, resultFile, out);
            } else {
                Path xspecToCompile = test.file();
                if (kind == Kind.SCHEMATRON) {
                    String binding = engine.queryBinding(description, out);
                    if (binding.toLowerCase().contains("xquery")) {
                        return unsupported(test, "Schematron with query binding '" + binding.trim()
                                + "' runs through XQuery (XQS), which is not supported", timestamp);
                    }
                    xspecToCompile = engine.preprocessSchematron(test.file(), work, name, out);
                }
                XsltExecutable executable = engine.compileXslt(xspecToCompile, work.resolve(name + "-compiled.xsl"),
                        coverage, forceFocus, out);
                CoverageTraceListener trace = coverage ? new CoverageTraceListener(env.processor(), traceFile,
                        test.file(), env.xspec().srcDir(), List.of(work)) : null;
                report = engine.runXslt(executable, resultFile, trace, out);
            }
            env.processor().writeXdmValue(report, env.processor().newSerializer(resultFile.toFile()));

            XdmNode junitDoc = junit.write(test, report, sourceMap, seconds(start), timestamp, out.messages());
            XdmNode suites = TestEngine.documentElement(junitDoc);
            out.addProblems(JUnitReports.failures(test, junitDoc, sourceMap));
            int tests = JUnitReports.intAttribute(suites, "tests");
            int failures = JUnitReports.intAttribute(suites, "failures");
            int skipped = JUnitReports.intAttribute(suites, "skipped");

            if (options.htmlReports()) {
                html.write(test, report);
                if (coverage && Files.isRegularFile(traceFile)) {
                    html.writeCoverage(test, traceFile, out);
                }
            }
            return new TestResult(test, tests, failures, 0, skipped, seconds(start), null, out.messages(),
                    traceFile != null && Files.isRegularFile(traceFile) ? traceFile : null, null, false, null,
                    out.problems());
        } catch (Exception | LinkageError e) {
            String error = out.compileErrorsOr(Errors.describe(e));
            try {
                junit.writeSynthetic(test, seconds(start), timestamp, out.messages(), error, e, null);
            } catch (Exception writeFailure) {
                out.note("Could not write JUnit report: " + writeFailure);
            }
            out.stopped(test, e, error);
            return new TestResult(test, 1, 0, 1, 0, seconds(start), error, out.messages(), null, null, false,
                    e, out.problems());
        }
    }

    /**
     * The value of XSpec's {@code force-focus} parameter for {@link Options#scenarioAt()}: the ids of the scenario
     * at that place, or {@code null} to run every scenario (no {@code scenarioAt}, or none at that place).
     */
    private String forceFocus(XSpecTest test, SourceMap map, RunOutput out) {
        ScenarioAt at = options.scenarioAt();
        if (at == null) {
            return null;
        }
        List<String> ids = map.scenarioIdsAt(at.file(), at.line());
        if (ids.isEmpty()) {
            out.note("No scenario at " + at + " in " + test + "; running every scenario");
            return null;
        }
        return String.join(" ", ids);
    }

    /**
     * Checks an XSpec file without running it: XSpec compiles it, then Saxon compiles the stylesheet or query it
     * makes (and so the stylesheet or query under test). Intermediate files go to {@link #workDir}.
     *
     * @return the errors and warnings, empty when the file compiles cleanly
     */
    public List<Problem> check(XSpecTest test) {
        RunOutput out = new RunOutput();
        try {
            Path work = workDir(test);
            Files.createDirectories(work);
            String name = test.baseName();
            XdmNode description = engine.description(test.file());
            switch (Kind.of(description)) {
                case XSLT -> engine.compileXslt(test.file(), work.resolve(name + "-compiled.xsl"), false, null, out);
                case XQUERY -> engine.compileXQuery(test.file(), work.resolve(name + "-compiled.xq"), null, out);
                case SCHEMATRON -> {
                    if (!engine.queryBinding(description, out).toLowerCase().contains("xquery")) {
                        Path xspec = engine.preprocessSchematron(test.file(), work, name, out);
                        engine.compileXslt(xspec, work.resolve(name + "-compiled.xsl"), false, null, out);
                    }
                }
                default -> {
                    // XProc and unknown files are not checked.
                }
            }
        } catch (Exception | LinkageError e) {
            out.stopped(test, e, Errors.describe(e));
        }
        return out.problems();
    }

    /**
     * Records a file that is not run because fail-fast stopped the run: a JUnit file with one skipped test case,
     * so CI still lists the file.
     */
    public TestResult skipAfterFailure(XSpecTest test, String reason) {
        String timestamp = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString();
        try {
            junit.writeSynthetic(test, 0, timestamp, "", null, null, reason);
        } catch (Exception e) {
            // The file is listed in the log either way.
        }
        return TestResult.skippedAfterFailure(test, reason);
    }

    private TestResult unsupported(XSpecTest test, String reason, String timestamp) throws Exception {
        junit.writeSynthetic(test, 0, timestamp, "", null, null, reason);
        return TestResult.unsupported(test, reason);
    }

    private static double seconds(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000_000.0;
    }
}
