package io.github.hutchkintoot.xspec.runner;

import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.xml.stream.XMLStreamException;
import javax.xml.transform.stream.StreamSource;

import io.github.hutchkintoot.xspec.runner.SaxonEnvironment.SilentErrorReporter;
import io.github.hutchkintoot.xspec.runner.SaxonEnvironment.Tool;
import io.github.hutchkintoot.xspec.runner.coverage.CoverageTraceListener;
import net.sf.saxon.event.StreamWriterToReceiver;
import net.sf.saxon.lib.Logger;
import net.sf.saxon.s9api.Message;
import net.sf.saxon.s9api.QName;
import net.sf.saxon.s9api.SaxonApiException;
import net.sf.saxon.s9api.Serializer;
import net.sf.saxon.s9api.XdmAtomicValue;
import net.sf.saxon.s9api.XdmDestination;
import net.sf.saxon.s9api.XdmNode;
import net.sf.saxon.s9api.XdmNodeKind;
import net.sf.saxon.s9api.XdmValue;
import net.sf.saxon.s9api.XQueryCompiler;
import net.sf.saxon.s9api.XQueryEvaluator;
import net.sf.saxon.s9api.XQueryExecutable;
import net.sf.saxon.s9api.XmlProcessingError;
import net.sf.saxon.s9api.Xslt30Transformer;
import net.sf.saxon.s9api.XsltCompiler;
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

    static final String XSPEC_NS = "http://www.jenitennison.com/xslt/xspec";
    private static final QName MAIN = new QName(XSPEC_NS, "main");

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
     */
    public record Options(Path workDir, Path reportsDir, boolean htmlReports, boolean coverage, boolean measureTime,
            String hostname, List<String> coverageStylesheets) {
    }

    private enum Kind { XSLT, SCHEMATRON, XQUERY, XPROC, UNKNOWN }

    private final SaxonEnvironment env;
    private final Options options;

    public XSpecRunner(SaxonEnvironment env, Options options) {
        this.env = env;
        this.options = options;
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
        StringBuilder messages = new StringBuilder();
        StringBuilder compileErrors = new StringBuilder();
        try {
            Path work = workDir(test);
            Files.createDirectories(work);
            String name = test.baseName();

            XdmNode description = documentElement(env.processor().newDocumentBuilder().build(test.file().toFile()));
            Kind kind = kindOf(description);
            if (kind == Kind.XPROC) {
                return unsupported(test, "XProc XSpec tests are not supported", timestamp);
            }
            if (kind == Kind.UNKNOWN) {
                return unsupported(test, "Not an XSpec file for XSLT, Schematron or XQuery (no "
                        + "x:description/@stylesheet, @schematron or @query)", timestamp);
            }

            Path resultFile = work.resolve(name + "-result.xml");
            boolean coverage = options.coverage() && kind == Kind.XSLT;
            Path traceFile = coverage ? work.resolve(name + "-coverage.xml") : null;
            XdmNode report;
            if (kind == Kind.XQUERY) {
                report = runXQuery(test.file(), work, name, resultFile, messages, compileErrors);
            } else {
                Path xspecToCompile = test.file();
                if (kind == Kind.SCHEMATRON) {
                    String binding = queryBinding(description, messages);
                    if (binding.toLowerCase().contains("xquery")) {
                        return unsupported(test, "Schematron with query binding '" + binding.trim()
                                + "' runs through XQuery (XQS), which is not supported", timestamp);
                    }
                    xspecToCompile = preprocessSchematron(test, work, name, messages);
                }
                report = runXslt(test, xspecToCompile, work, name, resultFile, traceFile, messages, compileErrors);
            }
            env.processor().writeXdmValue(report, serializer(resultFile));

            double seconds = seconds(start);
            XdmNode junit = junitReport(test, report, seconds, timestamp, messages.toString());
            XdmNode suites = documentElement(junit);
            int tests = intAttribute(suites, "tests");
            int failures = intAttribute(suites, "failures");
            int skipped = intAttribute(suites, "skipped");

            if (options.htmlReports()) {
                htmlReport(test, report, messages);
                if (coverage && Files.isRegularFile(traceFile)) {
                    coverageHtmlReport(test, traceFile, messages);
                }
            }
            return new TestResult(test, tests, failures, 0, skipped, seconds(start), null, messages.toString(),
                    traceFile != null && Files.isRegularFile(traceFile) ? traceFile : null, null, false);
        } catch (Exception | LinkageError e) {
            String error = describe(e);
            if (!compileErrors.isEmpty()) {
                error = compileErrors.toString().strip();
            }
            try {
                writeSyntheticJUnit(test, seconds(start), timestamp, messages.toString(), error, e, null);
            } catch (Exception writeFailure) {
                messages.append("Could not write JUnit report: ").append(writeFailure).append('\n');
            }
            return new TestResult(test, 1, 0, 1, 0, seconds(start), error, messages.toString(), null, null, false,
                    e);
        }
    }

    /** Compiles the XSpec file into a stylesheet and runs it; returns XSpec's report. */
    private XdmNode runXslt(XSpecTest test, Path xspecToCompile, Path work, String name, Path resultFile,
            Path traceFile, StringBuilder messages, StringBuilder compileErrors) throws SaxonApiException {
        Path compiled = work.resolve(name + "-compiled.xsl");
        compileTests(Tool.COMPILE_XSLT_TESTS, xspecToCompile, compiled, messages);

        boolean coverage = traceFile != null;
        XsltCompiler xsltCompiler = env.newCompiler();
        xsltCompiler.setCompileWithTracing(coverage);
        xsltCompiler.setErrorReporter(e -> reportCompileError(e, messages, compileErrors));
        XsltExecutable executable = xsltCompiler.compile(new StreamSource(compiled.toFile()));

        Xslt30Transformer runner = executable.load30();
        runner.setErrorReporter(new SilentErrorReporter(e -> append(messages, e)));
        runner.setMessageHandler(m -> append(messages, m));
        runner.setBaseOutputURI(resultFile.toUri().toString());
        if (coverage) {
            runner.setTraceListener(new CoverageTraceListener(env.processor(), traceFile, test.file(),
                    env.xspec().srcDir(), List.of(work)));
        }
        XdmDestination reportDestination = new XdmDestination();
        reportDestination.setBaseURI(resultFile.toUri());
        runner.callTemplate(MAIN, reportDestination);
        return reportDestination.getXdmNode();
    }

    /**
     * Compiles the XSpec file into an XQuery main module and runs it; returns XSpec's report. {@code fn:trace}
     * output goes to the messages, as {@code xsl:message} output does for XSLT.
     */
    private XdmNode runXQuery(Path xspec, Path work, String name, Path resultFile, StringBuilder messages,
            StringBuilder compileErrors) throws SaxonApiException, IOException {
        Path compiled = work.resolve(name + "-compiled.xq");
        compileTests(Tool.COMPILE_XQUERY_TESTS, xspec, compiled, messages);

        XQueryCompiler queryCompiler = env.processor().newXQueryCompiler();
        queryCompiler.setErrorReporter(e -> reportCompileError(e, messages, compileErrors));
        XQueryExecutable executable = queryCompiler.compile(compiled.toFile());

        XQueryEvaluator evaluator = executable.load();
        evaluator.setErrorReporter(new SilentErrorReporter(e -> append(messages, e)));
        evaluator.setTraceFunctionDestination(new Logger() {
            @Override
            public void println(String message, int severity) {
                messages.append(message).append('\n');
            }
        });
        XdmDestination reportDestination = new XdmDestination();
        reportDestination.setBaseURI(resultFile.toUri());
        evaluator.run(reportDestination);
        return reportDestination.getXdmNode();
    }

    /** Runs one of XSpec's compilers ({@code compile-*-tests.xsl}) on an XSpec file. */
    private void compileTests(Tool compilerTool, Path xspec, Path compiled, StringBuilder messages)
            throws SaxonApiException {
        Xslt30Transformer compiler = env.load(compilerTool, e -> append(messages, e));
        compiler.setMessageHandler(m -> append(messages, m));
        if (options.measureTime()) {
            compiler.setStylesheetParameters(Map.of(new QName("measure-time"), new XdmAtomicValue(true)));
        }
        compiler.transform(new StreamSource(xspec.toFile()), serializer(compiled));
    }

    private static void reportCompileError(XmlProcessingError e, StringBuilder messages,
            StringBuilder compileErrors) {
        append(messages, e);
        if (!e.isWarning()) {
            append(compileErrors, e);
        }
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

    private static Kind kindOf(XdmNode description) {
        if (description == null || !"description".equals(description.getNodeName().getLocalName())
                || !XSPEC_NS.equals(description.getNodeName().getNamespace().toString())) {
            return Kind.UNKNOWN;
        }
        if (description.attribute("stylesheet") != null) {
            return Kind.XSLT;
        }
        if (description.attribute("schematron") != null) {
            return Kind.SCHEMATRON;
        }
        if (description.attribute("query") != null || description.attribute("query-at") != null) {
            return Kind.XQUERY;
        }
        if (description.attribute("xproc") != null) {
            return Kind.XPROC;
        }
        return Kind.UNKNOWN;
    }

    private String queryBinding(XdmNode description, StringBuilder messages) throws SaxonApiException {
        Xslt30Transformer t = env.load(Tool.SCHEMATRON_QUERY_BINDING, e -> append(messages, e));
        t.setMessageHandler(m -> append(messages, m));
        t.setGlobalContextItem(description.getParent());
        XdmValue value = t.callTemplate(null);
        StringBuilder binding = new StringBuilder();
        value.forEach(item -> binding.append(item.getStringValue()).append(' '));
        return binding.toString();
    }

    /** XSpec's Schematron preprocessing: Schematron → XSLT, then the XSpec file → an XSLT XSpec file. */
    private Path preprocessSchematron(XSpecTest test, Path work, String name, StringBuilder messages)
            throws SaxonApiException {
        Path schXsl = work.resolve(name + "-sch-preprocessed.xsl");
        Xslt30Transformer toXslt = env.load(Tool.SCHEMATRON_TO_XSLT, e -> append(messages, e));
        toXslt.setMessageHandler(m -> append(messages, m));
        toXslt.transform(new StreamSource(test.file().toFile()), serializer(schXsl));

        XdmNode schXslDoc = env.processor().newDocumentBuilder().build(schXsl.toFile());
        Path schXspec = work.resolve(name + "-sch-preprocessed.xspec");
        Xslt30Transformer toXspec = env.load(Tool.SCHEMATRON_TO_XSPEC, e -> append(messages, e));
        toXspec.setMessageHandler(m -> append(messages, m));
        toXspec.setStylesheetParameters(Map.of(new QName("stylesheet-doc"), schXslDoc));
        toXspec.transform(new StreamSource(test.file().toFile()), serializer(schXspec));
        return schXspec;
    }

    private XdmNode junitReport(XSpecTest test, XdmNode report, double seconds, String timestamp, String systemOut)
            throws SaxonApiException, IOException {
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

    private void htmlReport(XSpecTest test, XdmNode report, StringBuilder messages)
            throws SaxonApiException, IOException {
        Path file = htmlFile(test, "");
        Files.createDirectories(file.getParent());
        Xslt30Transformer t = env.load(Tool.FORMAT_REPORT, w -> { });
        t.setMessageHandler(m -> { }); // only repeats the totals
        t.setStylesheetParameters(Map.of(new QName("inline-css"), new XdmAtomicValue("true")));
        t.applyTemplates(report, t.newSerializer(file.toFile()));
    }

    private void coverageHtmlReport(XSpecTest test, Path traceFile, StringBuilder messages) {
        try {
            Path file = htmlFile(test, "-coverage");
            Files.createDirectories(file.getParent());
            List<String> scope = options.coverageStylesheets();
            Xslt30Transformer t = env.load(scope == null ? Tool.COVERAGE_REPORT : Tool.COVERAGE_REPORT_IN_SCOPE,
                    e -> append(messages, e));
            t.setMessageHandler(m -> append(messages, m));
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
            messages.append("Could not write HTML coverage report: ").append(describe(e)).append('\n');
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

    private static XdmNode documentElement(XdmNode doc) {
        if (doc.getNodeKind() == XdmNodeKind.ELEMENT) {
            return doc;
        }
        for (XdmNode child : doc.children()) {
            if (child.getNodeKind() == XdmNodeKind.ELEMENT) {
                return child;
            }
        }
        return null;
    }

    private static int intAttribute(XdmNode element, String name) {
        String value = element == null ? null : element.attribute(name);
        return value == null || value.isBlank() ? 0 : Integer.parseInt(value.trim());
    }

    private static double seconds(long startNanos) {
        return (System.nanoTime() - startNanos) / 1_000_000_000.0;
    }

    private static void append(StringBuilder messages, Message message) {
        messages.append(message.getStringValue()).append('\n');
    }

    private static void append(StringBuilder messages, XmlProcessingError error) {
        StringBuilder line = new StringBuilder(error.isWarning() ? "Warning" : "Error");
        if (error.getLocation() != null && error.getLocation().getSystemId() != null) {
            line.append(" in ").append(error.getLocation().getSystemId())
                    .append(" line ").append(error.getLocation().getLineNumber());
        }
        line.append(": ").append(error.getMessage());
        messages.append(line).append('\n');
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
