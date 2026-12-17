/*
 * Ported from XSpec's com.jenitennison.xslt.tests.XSLTCoverageTraceListener
 * (https://github.com/xspec/xspec), which is
 *   Copyright (c) 2008-2017 Jeni Tennison and the XSpec contributors
 *   MIT License (https://opensource.org/licenses/MIT)
 *
 * Changes: the output file, the XSpec file, XSpec's src folder and the folder to ignore are passed to the
 * constructor instead of being read from JVM-wide system properties, so that one listener per transformation
 * can run on several threads at once; modules below any ignored folder are never recorded; nothing is printed;
 * each distinct hit is written once instead of on every trace event, as XSpec's reporters only ask whether a node
 * was hit; each system id is normalized and classified once.
 */
package io.github.hutchkintoot.xspec.runner.coverage;

import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

import javax.xml.stream.XMLStreamException;

import net.sf.saxon.Controller;
import net.sf.saxon.event.StreamWriterToReceiver;
import net.sf.saxon.expr.Component;
import net.sf.saxon.expr.XPathContext;
import net.sf.saxon.expr.instruct.Actor;
import net.sf.saxon.expr.instruct.Instruction;
import net.sf.saxon.expr.instruct.TemplateRule;
import net.sf.saxon.expr.parser.XPathParser;
import net.sf.saxon.lib.Logger;
import net.sf.saxon.lib.TraceListener;
import net.sf.saxon.om.StandardNames;
import net.sf.saxon.s9api.Location;
import net.sf.saxon.s9api.Processor;
import net.sf.saxon.s9api.SaxonApiException;
import net.sf.saxon.s9api.Serializer;
import net.sf.saxon.style.LiteralResultElement;
import net.sf.saxon.style.XSLSequence;
import net.sf.saxon.style.XSLText;
import net.sf.saxon.style.XSLValueOf;
import net.sf.saxon.trace.Traceable;
import net.sf.saxon.tree.AttributeLocation;

/**
 * Records which instructions of the stylesheets under test run, in the trace format XSpec's coverage reporter
 * ({@code coverage-report.xsl}) reads:
 *
 * <pre>{@code
 * <trace xspec="file:/.../test.xspec">
 *   <compiled uri="..."/>
 *   <util utilId="0" uri="..."/>
 *   <module moduleId="0" uri="..."/>
 *   <traceable traceableId="0" class="..." uqname="..."/>
 *   <hit lineNumber="12" columnNumber="5" moduleId="0" traceableId="0"/>   (each distinct hit once)
 * </trace>
 * }</pre>
 *
 * One instance serves one transformation; it is not shared between threads.
 */
public final class CoverageTraceListener implements TraceListener {

    /** What {@link #classify} says about a system id that is not a module under test. */
    private static final int NOT_A_MODULE = -1;

    private final Processor processor;
    private final Path output;
    private final String xspecUri;
    /** XSpec's src folder and the ignored folders, already in {@link #comparable} form. */
    private final String srcDir;
    private final List<String> ignoreDirs;

    private final Map<String, Integer> utils = new HashMap<>();
    private final Map<String, Integer> modules = new HashMap<>();
    private final Map<String, Integer> traceables = new HashMap<>();
    /**
     * System id as Saxon reports it → its module id, or {@link #NOT_A_MODULE}. Trace events come by the
     * million but from a few modules, so each system id is parsed and classified only once.
     */
    private final Map<String, Integer> systemIds = new HashMap<>();
    /**
     * Hits already written. The reporters only ask whether a node was hit, never how often, so each distinct
     * hit is written once; repeating it made traces of hundreds of thousands of identical elements.
     */
    private final Set<Hit> hits = new HashSet<>();
    private int openCount;
    private String compiledStylesheet;
    private StreamWriterToReceiver writer;

    /**
     * @param processor  used only to create the serializer for the trace file
     * @param output     the trace file to write
     * @param xspecFile  the XSpec file being run, recorded as {@code trace/@xspec}
     * @param xspecSrc   XSpec's {@code src} folder; its modules are recorded as {@code util}, not as modules
     * @param ignoreDirs folders whose modules are never recorded; the first module met below one of them is
     *                   taken to be the compiled test stylesheet
     */
    public CoverageTraceListener(Processor processor, Path output, Path xspecFile, Path xspecSrc,
            List<Path> ignoreDirs) {
        this.processor = Objects.requireNonNull(processor);
        this.output = Objects.requireNonNull(output);
        this.xspecUri = xspecFile.toUri().toString();
        this.srcDir = comparable(dirUri(xspecSrc));
        this.ignoreDirs = ignoreDirs.stream().map(d -> comparable(dirUri(d))).toList();
    }

    private record Hit(int moduleId, int traceableId, int lineNumber, int columnNumber) {
    }

    private static String dirUri(Path dir) {
        String uri = dir.toAbsolutePath().normalize().toUri().normalize().toString();
        return uri.endsWith("/") ? uri : uri + "/";
    }

    /**
     * Saxon reports file system ids as {@code file:/x/y}, {@link Path#toUri()} as {@code file:///x/y}; compare
     * in one form.
     */
    private static String comparable(String uri) {
        return uri.startsWith("file:///") ? "file:/" + uri.substring("file:///".length()) : uri;
    }

    @Override
    public void setOutputDestination(Logger stream) {
        // Output goes to the trace file only.
    }

    @Override
    public void open(Controller controller) {
        openCount++;
        if (openCount > 1) {
            return;
        }
        // A new trace file: forget what the previous one recorded, or its modules and hits would be left out.
        utils.clear();
        modules.clear();
        traceables.clear();
        systemIds.clear();
        hits.clear();
        compiledStylesheet = null;
        try {
            Serializer serializer = processor.newSerializer(output.toFile());
            serializer.setOutputProperty(Serializer.Property.INDENT, "yes");
            writer = serializer.getXMLStreamWriter();
            writer.writeStartDocument();
            writer.writeStartElement("trace");
            writer.writeAttribute("xspec", xspecUri);
        } catch (SaxonApiException | XMLStreamException e) {
            throw new IllegalStateException("Cannot write coverage trace " + output, e);
        }
    }

    @Override
    public void close() {
        openCount--;
        if (openCount > 0 || writer == null) {
            return;
        }
        try {
            writer.writeEndElement();
            writer.writeEndDocument();
            writer.close();
        } catch (XMLStreamException e) {
            throw new IllegalStateException("Cannot write coverage trace " + output, e);
        } finally {
            writer = null;
        }
    }

    @Override
    public void enter(Traceable traceable, Map<String, Object> properties, XPathContext context) {
        if (writer == null) {
            return;
        }
        Location location = getLocation(traceable);
        String rawSystemId = location.getSystemId();
        if (rawSystemId == null) {
            return;
        }
        try {
            Integer cached = systemIds.get(rawSystemId);
            if (cached == null) {
                cached = classify(rawSystemId);
                systemIds.put(rawSystemId, cached);
            }
            int moduleId = cached;
            if (moduleId == NOT_A_MODULE) {
                return;
            }

            String className = traceable.getClass().getName();
            Integer traceableId = traceables.get(className);
            if (traceableId == null) {
                traceableId = traceables.size();
                traceables.put(className, traceableId);
                writer.writeStartElement("traceable");
                writer.writeAttribute("traceableId", String.valueOf(traceableId));
                writer.writeAttribute("class", className);
                String uqname = constructName(traceable);
                if (uqname != null) {
                    writer.writeAttribute("uqname", uqname);
                }
                writer.writeEndElement();
            }

            int lineNumber = location.getLineNumber();
            int columnNumber = location.getColumnNumber();
            if (!hits.add(new Hit(moduleId, traceableId, lineNumber, columnNumber))) {
                return;
            }
            writer.writeStartElement("hit");
            writer.writeAttribute("lineNumber", String.valueOf(lineNumber));
            writer.writeAttribute("columnNumber", String.valueOf(columnNumber));
            writer.writeAttribute("moduleId", String.valueOf(moduleId));
            writer.writeAttribute("traceableId", String.valueOf(traceableId));
            writer.writeEndElement();
        } catch (XMLStreamException e) {
            throw new IllegalStateException("Cannot write coverage trace " + output, e);
        }
    }

    /**
     * Sorts a system id the first time it is met: XSpec's own modules are recorded as {@code util}, the first
     * module below an ignored folder as {@code compiled}, and other modules as {@code module}.
     *
     * @return the module id for a module under test, else {@link #NOT_A_MODULE}
     */
    private int classify(String rawSystemId) throws XMLStreamException {
        String systemId;
        try {
            systemId = new URI(rawSystemId).normalize().toString();
        } catch (URISyntaxException e) {
            return NOT_A_MODULE;
        }
        String cmp = comparable(systemId);

        if (cmp.startsWith(srcDir)) {
            if (!utils.containsKey(systemId)) {
                int utilId = utils.size();
                utils.put(systemId, utilId);
                writer.writeStartElement("util");
                writer.writeAttribute("utilId", String.valueOf(utilId));
                writer.writeAttribute("uri", systemId);
                writer.writeEndElement();
            }
            return NOT_A_MODULE;
        }
        for (String ignore : ignoreDirs) {
            if (cmp.startsWith(ignore)) {
                if (compiledStylesheet == null) {
                    compiledStylesheet = systemId;
                    writer.writeStartElement("compiled");
                    writer.writeAttribute("uri", systemId);
                    writer.writeEndElement();
                }
                return NOT_A_MODULE;
            }
        }

        Integer moduleId = modules.get(systemId);
        if (moduleId == null) {
            moduleId = modules.size();
            modules.put(systemId, moduleId);
            writer.writeStartElement("module");
            writer.writeAttribute("moduleId", String.valueOf(moduleId));
            writer.writeAttribute("uri", systemId);
            writer.writeEndElement();
        }
        return moduleId;
    }

    private static String constructName(Traceable traceable) {
        int constructType = -1;
        if (traceable instanceof Actor actor) {
            Component component = actor.getDeclaringComponent();
            if (component != null) {
                constructType = component.getComponentKind();
            }
        } else if (traceable instanceof Instruction instruction) {
            constructType = instruction.getInstructionNameCode();
        } else if (traceable instanceof TemplateRule rule) {
            constructType = rule.getComponentKind();
        }
        if (constructType > 0 && constructType <= 1023) {
            return StandardNames.getUnprefixedQName(constructType).getEQName();
        }
        return null;
    }

    /**
     * For some expressions inside instructions, the location that XSpec's reporter can match to a node is the
     * one of the containing instruction or attribute.
     */
    static Location getLocation(Traceable traceable) {
        Location location = traceable.getLocation();
        if (location instanceof XPathParser.NestedLocation nested) {
            Location containing = nested.getContainingLocation();
            if (containing instanceof AttributeLocation) {
                return containing;
            }
            if (containing instanceof LiteralResultElement
                    || containing instanceof XSLSequence
                    || containing instanceof XSLText
                    || containing instanceof XSLValueOf) {
                return containing;
            }
        }
        return location;
    }
}
