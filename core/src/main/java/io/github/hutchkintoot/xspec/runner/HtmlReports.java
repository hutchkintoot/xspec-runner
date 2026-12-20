package io.github.hutchkintoot.xspec.runner;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import io.github.hutchkintoot.xspec.runner.SaxonEnvironment.Tool;
import net.sf.saxon.s9api.QName;
import net.sf.saxon.s9api.SaxonApiException;
import net.sf.saxon.s9api.XdmAtomicValue;
import net.sf.saxon.s9api.XdmNode;
import net.sf.saxon.s9api.XdmValue;
import net.sf.saxon.s9api.Xslt30Transformer;

/**
 * XSpec's HTML reports of each XSpec file, in folders below {@code reports/html} that mirror the test tree: the
 * test report, and for XSLT with coverage the coverage report. Holds nothing per run, so it is shared between
 * threads.
 */
final class HtmlReports {

    private final SaxonEnvironment env;
    private final Path dir;
    private final List<String> coverageStylesheets;

    /**
     * @param reportsDir          the reports folder, which {@code html/} is made in
     * @param coverageStylesheets the URIs of the stylesheets in the coverage scope, or {@code null} to show every
     *                            stylesheet a test reaches
     */
    HtmlReports(SaxonEnvironment env, Path reportsDir, List<String> coverageStylesheets) {
        this.env = env;
        this.dir = reportsDir.resolve("html");
        this.coverageStylesheets = coverageStylesheets;
    }

    Path file(XSpecTest test, String suffix) {
        return dir.resolve(test.relativePathWithoutExtension() + suffix + ".html");
    }

    /** XSpec's HTML report of a run, with the CSS inline. */
    void write(XSpecTest test, XdmNode report) throws SaxonApiException, IOException {
        Path file = file(test, "");
        Files.createDirectories(file.getParent());
        Xslt30Transformer t = env.load(Tool.FORMAT_REPORT, w -> { });
        t.setMessageHandler(m -> { }); // only repeats the totals
        t.setStylesheetParameters(Map.of(new QName("inline-css"), new XdmAtomicValue("true")));
        t.applyTemplates(report, t.newSerializer(file.toFile()));
    }

    /**
     * XSpec's HTML coverage report from a trace file. Failing to write it is only noted in the log: the tests
     * have run, and the Cobertura report does not depend on it.
     */
    void writeCoverage(XSpecTest test, Path traceFile, RunOutput out) {
        try {
            Path file = file(test, "-coverage");
            Files.createDirectories(file.getParent());
            List<String> scope = coverageStylesheets;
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
            out.note("Could not write HTML coverage report: " + Errors.describe(e));
        }
    }
}
