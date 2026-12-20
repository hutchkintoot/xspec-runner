package io.github.hutchkintoot.xspec.runner;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import javax.xml.stream.XMLStreamException;

import io.github.hutchkintoot.xspec.runner.SaxonEnvironment.Tool;
import net.sf.saxon.event.StreamWriterToReceiver;
import net.sf.saxon.s9api.QName;
import net.sf.saxon.s9api.SaxonApiException;
import net.sf.saxon.s9api.Serializer;
import net.sf.saxon.s9api.XdmAtomicValue;
import net.sf.saxon.s9api.XdmDestination;
import net.sf.saxon.s9api.XdmMap;
import net.sf.saxon.s9api.XdmNode;
import net.sf.saxon.s9api.XdmValue;
import net.sf.saxon.s9api.Xslt30Transformer;
import net.sf.saxon.s9api.streams.Steps;

/**
 * The JUnit XML file of each XSpec file, in {@code reports/junit/TEST-<id>.xml}: made from XSpec's report by
 * {@code junit-report.xsl}, or written directly for a file that could not run or was not run. Holds nothing per
 * run, so it is shared between threads.
 */
final class JUnitReports {

    private final SaxonEnvironment env;
    private final Path dir;
    private final String hostname;

    /**
     * @param reportsDir the reports folder, which {@code junit/} is made in
     * @param hostname   written into the suites, may be {@code null}
     */
    JUnitReports(SaxonEnvironment env, Path reportsDir, String hostname) {
        this.env = env;
        this.dir = reportsDir.resolve("junit");
        this.hostname = hostname;
    }

    Path file(XSpecTest test) {
        return dir.resolve("TEST-" + test.id() + ".xml");
    }

    /**
     * Writes the JUnit file of a run from XSpec's report, with the line and file of each test case from the
     * source map.
     *
     * @return the JUnit document
     */
    XdmNode write(XSpecTest test, XdmNode report, SourceMap map, double seconds, String timestamp,
            String systemOut) throws SaxonApiException, IOException {
        Xslt30Transformer t = env.load(Tool.JUNIT_REPORT, w -> { });
        t.setMessageHandler(m -> { });
        Map<QName, XdmValue> params = new HashMap<>();
        params.put(new QName("id"), new XdmAtomicValue(test.id()));
        params.put(new QName("file"), new XdmAtomicValue(test.relativePath()));
        params.put(new QName("time"), new XdmAtomicValue(new java.math.BigDecimal(seconds)));
        params.put(new QName("timestamp"), new XdmAtomicValue(timestamp));
        if (hostname != null) {
            params.put(new QName("hostname"), new XdmAtomicValue(hostname));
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
        Path file = file(test);
        Files.createDirectories(file.getParent());
        Serializer serializer = env.processor().newSerializer(file.toFile());
        serializer.setOutputProperty(Serializer.Property.INDENT, "yes");
        env.processor().writeXdmValue(junit, serializer);
        return junit;
    }

    /**
     * Writes a JUnit file with one test case for a test that could not run ({@code error}) or was not run
     * ({@code skippedReason}).
     *
     * @param cause the exception that stopped the run, may be {@code null}; its stack trace is added when it is
     *              {@linkplain Errors#unexpected unexpected}
     */
    void writeSynthetic(XSpecTest test, double seconds, String timestamp, String systemOut, String error,
            Throwable cause, String skippedReason) throws SaxonApiException, XMLStreamException, IOException {
        Path file = file(test);
        Files.createDirectories(file.getParent());
        Serializer serializer = env.processor().newSerializer(file.toFile());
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
        if (hostname != null) {
            w.writeAttribute("hostname", hostname);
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
            w.writeAttribute("message", Errors.firstLine(error));
            w.writeAttribute("type", cause != null ? cause.getClass().getName() : "error");
            w.writeCharacters(cause == null || !Errors.unexpected(cause) ? error
                    : error + "\n\n" + Errors.stackTrace(cause));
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

    /** The failed test cases of a JUnit document, at the place of their {@code x:expect}. */
    static List<Problem> failures(XSpecTest test, XdmNode junit, SourceMap map) {
        List<Problem> failures = new ArrayList<>();
        Path root = testRoot(test);
        junit.select(Steps.descendant("testcase")).forEach(testcase -> {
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
    static Path testRoot(XSpecTest test) {
        Path root = test.file().toAbsolutePath().normalize().getParent();
        for (int i = test.relativePath().split("/").length - 1; i > 0 && root != null; i--) {
            root = root.getParent();
        }
        return root == null ? test.file().getParent() : root;
    }

    /** An integer attribute, 0 when it is missing or blank. */
    static int intAttribute(XdmNode element, String name) {
        String value = element == null ? null : element.attribute(name);
        return value == null || value.isBlank() ? 0 : Integer.parseInt(value.trim());
    }
}
