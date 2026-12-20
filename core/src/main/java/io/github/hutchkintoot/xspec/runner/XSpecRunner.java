package io.github.hutchkintoot.xspec.runner;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.xml.stream.XMLStreamException;

import io.github.hutchkintoot.xspec.runner.SaxonEnvironment.Tool;
import io.github.hutchkintoot.xspec.runner.TestEngine.Kind;
import io.github.hutchkintoot.xspec.runner.coverage.CoverageTraceListener;
import net.sf.saxon.event.StreamWriterToReceiver;
import net.sf.saxon.s9api.QName;
import net.sf.saxon.s9api.SaxonApiException;
import net.sf.saxon.s9api.Serializer;
import net.sf.saxon.s9api.XdmAtomicValue;
import net.sf.saxon.s9api.XdmDestination;
import net.sf.saxon.s9api.XdmMap;
import net.sf.saxon.s9api.XdmNode;
import net.sf.saxon.s9api.XdmValue;
import net.sf.saxon.s9api.XQueryExecutable;
import net.sf.saxon.s9api.Xslt30Transformer;
import net.sf.saxon.s9api.XsltExecutable;
import net.sf.saxon.trans.XPathException;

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

    public XSpecRunner(SaxonEnvironment env, Options options) {
        this.env = env;
        this.options = options;
        this.engine = new TestEngine(env, options.measureTime());
    }

    public Path junitFile(XSpecTest test) {
        return options.reportsDir().resolve("junit").resolve("TEST-" + test.id() + ".xml");
    }

    public Path htmlFile(XSpecTest test, String suffix) {
        return options.reportsDir().resolve("html").resolve(test.relativePathWithoutExtension() + suffix + ".html");
    }

    public Path workDir(XSpecTest test) {
        return options.workDir().resolve(test.relativePathWithoutExtension());
    }

    public TestResult run(XSpecTest test) {
        long start = System.nanoTime();
        String timestamp = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString();
        RunOutput out = new RunOutput();
        SourceMap sourceMap = SourceMap.empty();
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

            sourceMap = SourceMap.orEmpty(env, test.file());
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
            env.processor().writeXdmValue(report, serializer(resultFile));

            double seconds = seconds(start);
            XdmNode junit = junitReport(test, report, sourceMap, seconds, timestamp, out.messages());
            XdmNode suites = TestEngine.documentElement(junit);
            out.addProblems(failures(test, junit, sourceMap));
            int tests = intAttribute(suites, "tests");
            int failures = intAttribute(suites, "failures");
            int skipped = intAttribute(suites, "skipped");

            if (options.htmlReports()) {
                htmlReport(test, report);
                if (coverage && Files.isRegularFile(traceFile)) {
                    coverageHtmlReport(test, traceFile, out);
                }
            }
            return new TestResult(test, tests, failures, 0, skipped, seconds(start), null, out.messages(),
                    traceFile != null && Files.isRegularFile(traceFile) ? traceFile : null, null, false, null,
                    out.problems());
        } catch (Exception | LinkageError e) {
            String error = out.compileErrorsOr(describe(e));
            try {
                writeSyntheticJUnit(test, seconds(start), timestamp, out.messages(), error, e, null);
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
            out.stopped(test, e, describe(e));
        }
        return out.problems();
    }

    /** The failed test cases of a JUnit report, at the place of their {@code x:expect}. */
    private List<Problem> failures(XSpecTest test, XdmNode junit, SourceMap map) {
        List<Problem> failures = new ArrayList<>();
        Path root = testRoot(test);
        junit.select(net.sf.saxon.s9api.streams.Steps.descendant("testcase")).forEach(testcase -> {
            XdmNode failure = null;
            for (XdmNode child : testcase.children("failure")) {
                failure = child;
            }
            if (failure == null) {
                return;
            }
            String file = testcase.attribute("file");
            Path path = file == null ? test.file() : root.resolve(file).normalize();
            int line = intAttribute(testcase, "line");
            int column = 0;
            for (SourceMap.Entry e : map.entries()) {
                if (e.line() == line && path.equals(e.file())) {
                    column = e.column();
                    break;
                }
            }
            String message = failure.getStringValue().strip();
            failures.add(new Problem(Problem.Kind.FAILURE, testcase.attribute("name"), path, line, column,
                    message.isEmpty() ? failure.attribute("message") : message));
        });
        return failures;
    }

    /** The folder that {@link XSpecTest#relativePath()} is relative to. */
    private static Path testRoot(XSpecTest test) {
        Path root = test.file().toAbsolutePath().normalize().getParent();
        for (int i = test.relativePath().split("/").length - 1; i > 0 && root != null; i--) {
            root = root.getParent();
        }
        return root == null ? test.file().getParent() : root;
    }

    /**
     * Records a file that is not run because fail-fast stopped the run: a JUnit file with one skipped test case,
     * so CI still lists the file.
     */
    public TestResult skipAfterFailure(XSpecTest test, String reason) {
        String timestamp = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString();
        try {
            writeSyntheticJUnit(test, 0, timestamp, "", null, null, reason);
        } catch (Exception e) {
            // The file is listed in the log either way.
        }
        return TestResult.skippedAfterFailure(test, reason);
    }

    private TestResult unsupported(XSpecTest test, String reason, String timestamp) throws Exception {
        writeSyntheticJUnit(test, 0, timestamp, "", null, null, reason);
        return TestResult.unsupported(test, reason);
    }

    private XdmNode junitReport(XSpecTest test, XdmNode report, SourceMap map, double seconds, String timestamp,
            String systemOut) throws SaxonApiException, IOException {
        Xslt30Transformer t = env.load(Tool.JUNIT_REPORT, w -> { });
        t.setMessageHandler(m -> { });
        Map<QName, XdmValue> params = new HashMap<>();
        params.put(new QName("id"), new XdmAtomicValue(test.id()));
        params.put(new QName("file"), new XdmAtomicValue(test.relativePath()));
        params.put(new QName("time"), new XdmAtomicValue(new java.math.BigDecimal(seconds)));
        params.put(new QName("timestamp"), new XdmAtomicValue(timestamp));
        if (options.hostname() != null) {
            params.put(new QName("hostname"), new XdmAtomicValue(options.hostname()));
        }
        params.put(new QName("system-out"), new XdmAtomicValue(systemOut));
        Map<XdmAtomicValue, XdmAtomicValue> lines = new HashMap<>();
        Map<XdmAtomicValue, XdmAtomicValue> files = new HashMap<>();
        Path root = testRoot(test);
        Path self = test.file().toAbsolutePath().normalize();
        for (SourceMap.Entry e : map.entries()) {
            if (e.line() > 0) {
                lines.put(new XdmAtomicValue(e.id()), new XdmAtomicValue(e.line()));
            }
            if (e.file() != null && !e.file().equals(self)) {
                String path = e.file().startsWith(root) ? root.relativize(e.file()).toString() : e.file().toString();
                files.put(new XdmAtomicValue(e.id()), new XdmAtomicValue(path.replace('\\', '/')));
            }
        }
        params.put(new QName("root"), new XdmAtomicValue(root.toString()));
        params.put(new QName("lines"), XdmMap.makeMap(lines));
        params.put(new QName("files"), XdmMap.makeMap(files));
        t.setStylesheetParameters(params);
        XdmDestination destination = new XdmDestination();
        t.applyTemplates(report, destination);
        XdmNode junit = destination.getXdmNode();
        Path file = junitFile(test);
        Files.createDirectories(file.getParent());
        Serializer serializer = serializer(file);
        serializer.setOutputProperty(Serializer.Property.INDENT, "yes");
        env.processor().writeXdmValue(junit, serializer);
        return junit;
    }

    private void htmlReport(XSpecTest test, XdmNode report) throws SaxonApiException, IOException {
        Path file = htmlFile(test, "");
        Files.createDirectories(file.getParent());
        Xslt30Transformer t = env.load(Tool.FORMAT_REPORT, w -> { });
        t.setMessageHandler(m -> { }); // only repeats the totals
        t.setStylesheetParameters(Map.of(new QName("inline-css"), new XdmAtomicValue("true")));
        t.applyTemplates(report, t.newSerializer(file.toFile()));
    }

    private void coverageHtmlReport(XSpecTest test, Path traceFile, RunOutput out) {
        try {
            Path file = htmlFile(test, "-coverage");
            Files.createDirectories(file.getParent());
            List<String> scope = options.coverageStylesheets();
            Xslt30Transformer t = env.load(scope == null ? Tool.COVERAGE_REPORT : Tool.COVERAGE_REPORT_IN_SCOPE,
                    out::error);
            t.setMessageHandler(out::message);
            Map<QName, XdmValue> params = new HashMap<>();
            params.put(new QName("inline-css"), new XdmAtomicValue("true"));
            if (scope != null) {
                params.put(new QName("scope-uris"), new XdmValue(scope.stream().map(XdmAtomicValue::new).toList()));
            }
            t.setStylesheetParameters(params);
            XdmNode trace = env.processor().newDocumentBuilder().build(traceFile.toFile());
            t.setGlobalContextItem(trace);
            t.applyTemplates(trace, t.newSerializer(file.toFile()));
        } catch (Exception e) {
            out.note("Could not write HTML coverage report: " + describe(e));
        }
    }

    /** A JUnit file for a test that could not run (error) or was not run (skipped). */
    private void writeSyntheticJUnit(XSpecTest test, double seconds, String timestamp, String systemOut,
            String error, Throwable cause, String skippedReason) throws SaxonApiException, XMLStreamException,
            IOException {
        Path file = junitFile(test);
        Files.createDirectories(file.getParent());
        Serializer serializer = serializer(file);
        serializer.setOutputProperty(Serializer.Property.INDENT, "yes");
        StreamWriterToReceiver w = serializer.getXMLStreamWriter();
        String time = String.format(java.util.Locale.ROOT, "%.3f", seconds);
        String errors = error != null ? "1" : "0";
        String skipped = skippedReason != null ? "1" : "0";
        w.writeStartDocument();
        w.writeStartElement("testsuites");
        w.writeAttribute("name", test.id());
        w.writeAttribute("tests", "1");
        w.writeAttribute("failures", "0");
        w.writeAttribute("errors", errors);
        w.writeAttribute("skipped", skipped);
        w.writeAttribute("time", time);
        w.writeStartElement("testsuite");
        w.writeAttribute("name", test.id());
        w.writeAttribute("tests", "1");
        w.writeAttribute("failures", "0");
        w.writeAttribute("errors", errors);
        w.writeAttribute("skipped", skipped);
        w.writeAttribute("time", time);
        w.writeAttribute("timestamp", timestamp);
        if (options.hostname() != null) {
            w.writeAttribute("hostname", options.hostname());
        }
        w.writeAttribute("file", test.relativePath());
        w.writeStartElement("properties");
        w.writeStartElement("property");
        w.writeAttribute("name", "xspec.root");
        w.writeAttribute("value", testRoot(test).toString());
        w.writeEndElement();
        w.writeEndElement();
        w.writeStartElement("testcase");
        w.writeAttribute("name", error != null ? "compile and run XSpec" : "XSpec file");
        w.writeAttribute("classname", test.id());
        w.writeAttribute("file", test.relativePath());
        w.writeAttribute("time", time);
        if (error != null) {
            w.writeStartElement("error");
            w.writeAttribute("message", firstLine(error));
            w.writeAttribute("type", cause != null ? cause.getClass().getName() : "error");
            w.writeCharacters(cause == null || !unexpected(cause) ? error : error + "\n\n" + stackTrace(cause));
            w.writeEndElement();
        } else {
            w.writeStartElement("skipped");
            w.writeAttribute("message", skippedReason);
            w.writeEndElement();
        }
        w.writeEndElement(); // testcase
        if (systemOut != null && !systemOut.isBlank()) {
            w.writeStartElement("system-out");
            w.writeCharacters(systemOut);
            w.writeEndElement();
        }
        w.writeEndElement(); // testsuite
        w.writeEndElement(); // testsuites
        w.writeEndDocument();
        w.close();
    }

    private Serializer serializer(Path file) {
        return env.processor().newSerializer(file.toFile());
    }

    private static int intAttribute(XdmNode element, String name) {
        String value = element == null ? null : element.attribute(name);
        return value == null || value.isBlank() ? 0 : Integer.parseInt(value.trim());
    }

    private static double seconds(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000_000.0;
    }

    /**
     * Whether an exception is something other than an ordinary Saxon static or dynamic error: its innermost
     * cause is not a {@link SaxonApiException} or {@link XPathException}. Such exceptions are almost always a
     * bug in Saxon, an extension function or the plugin rather than in the test, so their stack trace matters.
     */
    static boolean unexpected(Throwable e) {
        Throwable root = rootCause(e);
        return !(root instanceof SaxonApiException || root instanceof XPathException);
    }

    /** The innermost cause of an exception. */
    static Throwable rootCause(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root;
    }

    static String describe(Throwable e) {
        String message = e.getMessage();
        return message == null || message.isBlank() ? e.getClass().getName() : message;
    }

    private static String firstLine(String text) {
        int newline = text.indexOf('\n');
        return newline < 0 ? text : text.substring(0, newline);
    }

    private static String stackTrace(Throwable e) {
        StringWriter out = new StringWriter();
        e.printStackTrace(new PrintWriter(out));
        return out.toString();
    }
}
