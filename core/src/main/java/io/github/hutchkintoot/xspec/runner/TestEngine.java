package io.github.hutchkintoot.xspec.runner;

import java.io.IOException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

import javax.xml.transform.stream.StreamSource;

import io.github.hutchkintoot.xspec.runner.SaxonEnvironment.SilentErrorReporter;
import io.github.hutchkintoot.xspec.runner.SaxonEnvironment.Tool;
import net.sf.saxon.lib.Logger;
import net.sf.saxon.lib.TraceListener;
import net.sf.saxon.s9api.QName;
import net.sf.saxon.s9api.SaxonApiException;
import net.sf.saxon.s9api.Serializer;
import net.sf.saxon.s9api.XQueryCompiler;
import net.sf.saxon.s9api.XQueryEvaluator;
import net.sf.saxon.s9api.XQueryExecutable;
import net.sf.saxon.s9api.XdmAtomicValue;
import net.sf.saxon.s9api.XdmDestination;
import net.sf.saxon.s9api.XdmNode;
import net.sf.saxon.s9api.XdmNodeKind;
import net.sf.saxon.s9api.XdmValue;
import net.sf.saxon.s9api.Xslt30Transformer;
import net.sf.saxon.s9api.XsltCompiler;
import net.sf.saxon.s9api.XsltExecutable;

/**
 * XSpec's own steps that turn an XSpec file into XSpec's report: what kind of test it is, the Schematron
 * preprocessing, XSpec's compilers, and running what they make. Holds nothing per run, so one engine serves
 * every thread; each call's messages and problems go to the {@link RunOutput} it is given.
 */
final class TestEngine {

    static final String XSPEC_NS = "http://www.jenitennison.com/xslt/xspec";
    private static final QName MAIN = new QName(XSPEC_NS, "main");

    /** What an XSpec file tests, from its {@code x:description}. */
    enum Kind {
        XSLT, SCHEMATRON, XQUERY, XPROC, UNKNOWN;

        static Kind of(XdmNode description) {
            if (description == null || !"description".equals(description.getNodeName().getLocalName())
                    || !XSPEC_NS.equals(description.getNodeName().getNamespace().toString())) {
                return UNKNOWN;
            }
            if (description.attribute("stylesheet") != null) {
                return XSLT;
            }
            if (description.attribute("schematron") != null) {
                return SCHEMATRON;
            }
            if (description.attribute("query") != null || description.attribute("query-at") != null) {
                return XQUERY;
            }
            if (description.attribute("xproc") != null) {
                return XPROC;
            }
            return UNKNOWN;
        }
    }

    private final SaxonEnvironment env;
    private final boolean measureTime;

    /**
     * @param measureTime ask XSpec's compilers to record scenario start and end times
     */
    TestEngine(SaxonEnvironment env, boolean measureTime) {
        this.env = env;
        this.measureTime = measureTime;
    }

    /** The document element of an XSpec file, normally its {@code x:description}. */
    XdmNode description(Path xspec) throws SaxonApiException {
        return documentElement(env.processor().newDocumentBuilder().build(xspec.toFile()));
    }

    /** The Schematron's query binding, as XSpec reads it; contains "xquery" for XQuery-based Schematron. */
    String queryBinding(XdmNode description, RunOutput out) throws SaxonApiException {
        Xslt30Transformer t = env.load(Tool.SCHEMATRON_QUERY_BINDING, out::error);
        t.setMessageHandler(out::message);
        t.setGlobalContextItem(description.getParent());
        XdmValue value = t.callTemplate(null);
        StringBuilder binding = new StringBuilder();
        value.forEach(item -> binding.append(item.getStringValue()).append(' '));
        return binding.toString();
    }

    /**
     * XSpec's Schematron preprocessing: Schematron → XSLT, then the XSpec file → an XSLT XSpec file.
     *
     * @return the XSLT XSpec file, in {@code work}
     */
    Path preprocessSchematron(Path xspec, Path work, String name, RunOutput out) throws SaxonApiException {
        Path schXsl = work.resolve(name + "-sch-preprocessed.xsl");
        Xslt30Transformer toXslt = env.load(Tool.SCHEMATRON_TO_XSLT, out::error);
        toXslt.setMessageHandler(out::message);
        toXslt.transform(new StreamSource(xspec.toFile()), serializer(schXsl));

        XdmNode schXslDoc = env.processor().newDocumentBuilder().build(schXsl.toFile());
        Path schXspec = work.resolve(name + "-sch-preprocessed.xspec");
        Xslt30Transformer toXspec = env.load(Tool.SCHEMATRON_TO_XSPEC, out::error);
        toXspec.setMessageHandler(out::message);
        toXspec.setStylesheetParameters(Map.of(new QName("stylesheet-doc"), schXslDoc));
        toXspec.transform(new StreamSource(xspec.toFile()), serializer(schXspec));
        return schXspec;
    }

    /**
     * XSpec's XSLT compiler on the XSpec file, then Saxon's on the stylesheet it makes.
     *
     * @param compiled   where the stylesheet XSpec makes is written
     * @param tracing    compile for a trace listener (coverage)
     * @param forceFocus XSpec's {@code force-focus} parameter, or {@code null}
     */
    XsltExecutable compileXslt(Path xspec, Path compiled, boolean tracing, String forceFocus, RunOutput out)
            throws SaxonApiException {
        compileTests(Tool.COMPILE_XSLT_TESTS, xspec, compiled, forceFocus, out);
        XsltCompiler xsltCompiler = env.newCompiler();
        xsltCompiler.setCompileWithTracing(tracing);
        xsltCompiler.setErrorReporter(out::compileError);
        return xsltCompiler.compile(new StreamSource(compiled.toFile()));
    }

    /** XSpec's XQuery compiler on the XSpec file, then Saxon's on the query it makes. */
    XQueryExecutable compileXQuery(Path xspec, Path compiled, String forceFocus, RunOutput out)
            throws SaxonApiException, IOException {
        compileTests(Tool.COMPILE_XQUERY_TESTS, xspec, compiled, forceFocus, out);
        XQueryCompiler queryCompiler = env.processor().newXQueryCompiler();
        queryCompiler.setErrorReporter(out::compileError);
        return queryCompiler.compile(compiled.toFile());
    }

    /**
     * Runs compiled XSLT tests; returns XSpec's report.
     *
     * @param resultFile the report's base URI, and the base output URI
     * @param trace      a trace listener for coverage, or {@code null}
     */
    XdmNode runXslt(XsltExecutable executable, Path resultFile, TraceListener trace, RunOutput out)
            throws SaxonApiException {
        Xslt30Transformer runner = executable.load30();
        runner.setErrorReporter(new SilentErrorReporter(out::error));
        runner.setMessageHandler(out::message);
        runner.setBaseOutputURI(resultFile.toUri().toString());
        if (trace != null) {
            runner.setTraceListener(trace);
        }
        XdmDestination reportDestination = new XdmDestination();
        reportDestination.setBaseURI(resultFile.toUri());
        runner.callTemplate(MAIN, reportDestination);
        return reportDestination.getXdmNode();
    }

    /**
     * Runs compiled XQuery tests; returns XSpec's report. {@code fn:trace} output goes to the messages, as
     * {@code xsl:message} output does for XSLT.
     */
    XdmNode runXQuery(XQueryExecutable executable, Path resultFile, RunOutput out) throws SaxonApiException {
        XQueryEvaluator evaluator = executable.load();
        evaluator.setErrorReporter(new SilentErrorReporter(out::error));
        evaluator.setTraceFunctionDestination(new Logger() {
            @Override
            public void println(String message, int severity) {
                out.note(message);
            }
        });
        XdmDestination reportDestination = new XdmDestination();
        reportDestination.setBaseURI(resultFile.toUri());
        evaluator.run(reportDestination);
        return reportDestination.getXdmNode();
    }

    /** Runs one of XSpec's compilers ({@code compile-*-tests.xsl}) on an XSpec file. */
    private void compileTests(Tool compilerTool, Path xspec, Path compiled, String forceFocus, RunOutput out)
            throws SaxonApiException {
        Xslt30Transformer compiler = env.load(compilerTool, out::error);
        compiler.setMessageHandler(out::message);
        Map<QName, XdmValue> params = new HashMap<>();
        if (measureTime) {
            params.put(new QName("measure-time"), new XdmAtomicValue(true));
        }
        if (forceFocus != null) {
            params.put(new QName("force-focus"), new XdmAtomicValue(forceFocus));
        }
        compiler.setStylesheetParameters(params);
        compiler.transform(new StreamSource(xspec.toFile()), serializer(compiled));
    }

    private Serializer serializer(Path file) {
        return env.processor().newSerializer(file.toFile());
    }

    /** The document's element, or the node itself if it is an element; {@code null} if there is none. */
    static XdmNode documentElement(XdmNode doc) {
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
}
