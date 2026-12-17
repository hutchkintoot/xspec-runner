package io.github.hutchkintoot.xspec.runner.coverage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.stream.StreamSource;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import net.sf.saxon.s9api.Processor;
import net.sf.saxon.s9api.QName;
import net.sf.saxon.s9api.XdmDestination;
import net.sf.saxon.s9api.XsltCompiler;
import net.sf.saxon.s9api.Xslt30Transformer;

class CoverageTraceListenerTest {

    /** Line of the xsl:value-of that runs once per loop iteration in {@code main/loop.xsl}. */
    private static final int LOOP_BODY_LINE = 5;

    @TempDir
    Path dir;

    private final Processor processor = new Processor(false);
    private Path xspecSrc;
    private Path work;
    private Path loop;
    private Path compiled;

    @BeforeEach
    void stylesheets() throws Exception {
        xspecSrc = Files.createDirectories(dir.resolve("xspec/src"));
        work = Files.createDirectories(dir.resolve("work"));
        Path main = Files.createDirectories(dir.resolve("main"));
        loop = main.resolve("loop.xsl");
        Files.writeString(loop, """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                  <xsl:template name="loop">
                    <xsl:for-each select="1 to 50">
                      <item>
                        <xsl:value-of select=". * 2"/>
                      </item>
                    </xsl:for-each>
                  </xsl:template>
                </xsl:stylesheet>
                """);
        Files.writeString(xspecSrc.resolve("util.xsl"), """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                  <xsl:template name="util"><xsl:sequence select="'util'"/></xsl:template>
                </xsl:stylesheet>
                """);
        compiled = work.resolve("test-compiled.xsl");
        Files.writeString(compiled, """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                  <xsl:include href="../main/loop.xsl"/>
                  <xsl:include href="../xspec/src/util.xsl"/>
                  <xsl:template name="main">
                    <out>
                      <xsl:call-template name="util"/>
                      <xsl:call-template name="loop"/>
                    </out>
                  </xsl:template>
                </xsl:stylesheet>
                """);
    }

    @Test
    void recordsModulesOnceAndEachDistinctHitOnce() throws Exception {
        Path trace = dir.resolve("trace.xml");
        CoverageTraceListener listener = listener(trace);
        run(listener);

        Element root = parse(trace).getDocumentElement();
        assertEquals(dir.resolve("test.xspec").toUri().toString(), root.getAttribute("xspec"));
        assertEquals(List.of(compiled.toUri().toString()), uris(root, "compiled"));
        assertEquals(List.of(xspecSrc.resolve("util.xsl").toUri().toString()), uris(root, "util"));
        assertEquals(List.of(loop.toUri().toString()), uris(root, "module"));

        NodeList hits = root.getElementsByTagName("hit");
        assertTrue(hits.getLength() > 0, "no hits recorded");
        Set<String> distinct = new HashSet<>();
        boolean loopBodyHit = false;
        for (int i = 0; i < hits.getLength(); i++) {
            Element hit = (Element) hits.item(i);
            assertEquals("0", hit.getAttribute("moduleId"), "only main/loop.xsl is a module");
            String key = hit.getAttribute("moduleId") + "/" + hit.getAttribute("traceableId") + "/"
                    + hit.getAttribute("lineNumber") + "/" + hit.getAttribute("columnNumber");
            assertTrue(distinct.add(key), "hit written more than once: " + key);
            loopBodyHit |= Integer.parseInt(hit.getAttribute("lineNumber")) == LOOP_BODY_LINE;
        }
        assertTrue(loopBodyHit, "the loop body is hit");
        // 50 iterations, but each instruction in the loop is recorded once.
        assertTrue(hits.getLength() < 50, "hits are not repeated per iteration: " + hits.getLength());
    }

    @Test
    void aSecondTransformationWritesAFullTrace() throws Exception {
        Path trace = dir.resolve("trace.xml");
        CoverageTraceListener listener = listener(trace);
        run(listener);
        String first = Files.readString(trace);
        run(listener);
        String second = Files.readString(trace);

        assertEquals(first, second);
        Element root = parse(trace).getDocumentElement();
        assertEquals(List.of(loop.toUri().toString()), uris(root, "module"));
        assertFalse(uris(root, "compiled").isEmpty());
        assertTrue(root.getElementsByTagName("hit").getLength() > 0);
    }

    private CoverageTraceListener listener(Path trace) {
        return new CoverageTraceListener(processor, trace, dir.resolve("test.xspec"), xspecSrc, List.of(work));
    }

    private void run(CoverageTraceListener listener) throws Exception {
        XsltCompiler compiler = processor.newXsltCompiler();
        compiler.setCompileWithTracing(true);
        Xslt30Transformer transformer = compiler.compile(new StreamSource(compiled.toFile())).load30();
        transformer.setTraceListener(listener);
        transformer.callTemplate(new QName("main"), new XdmDestination());
    }

    private static Document parse(Path file) throws Exception {
        return DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file.toFile());
    }

    /** The {@code uri} attributes of the given elements, in the form {@link Path#toUri()} gives. */
    private static List<String> uris(Element root, String name) {
        List<String> result = new ArrayList<>();
        NodeList nodes = root.getElementsByTagName(name);
        for (int i = 0; i < nodes.getLength(); i++) {
            result.add(Path.of(java.net.URI.create(((Element) nodes.item(i)).getAttribute("uri"))).toUri()
                    .toString());
        }
        return result;
    }
}
