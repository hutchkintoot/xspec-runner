package io.github.hutchkintoot.xspec.runner.coverage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

import javax.xml.parsers.DocumentBuilderFactory;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

class CoberturaWriterTest {

    @TempDir
    Path dir;

    @Test
    void writesPackagesClassesAndRates() throws Exception {
        Map<Path, SortedMap<Integer, Integer>> coverage = new TreeMap<>();
        coverage.put(dir.resolve("src/main/xsl/main.xsl"), lines(5, 2, 6, 1, 9, 0));
        coverage.put(dir.resolve("src/main/xsl/lib/util.xsl"), lines(3, 1));
        Path out = dir.resolve("target/cobertura.xml");

        CoberturaWriter.Summary summary = CoberturaWriter.write(coverage, dir, out, "1.0", 1_700_000_000_000L);
        assertEquals(4, summary.linesValid());
        assertEquals(3, summary.linesCovered());

        String xml = Files.readString(out);
        assertTrue(xml.contains("coverage-04.dtd"), xml);

        DocumentBuilderFactory f = DocumentBuilderFactory.newInstance();
        f.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        Document doc = f.newDocumentBuilder().parse(out.toFile());
        Element root = doc.getDocumentElement();
        assertEquals("0.7500", root.getAttribute("line-rate"));
        assertEquals("4", root.getAttribute("lines-valid"));
        assertEquals("3", root.getAttribute("lines-covered"));
        assertEquals("1700000000", root.getAttribute("timestamp"));
        assertEquals(dir.toAbsolutePath().toString().replace('\\', '/'),
                doc.getElementsByTagName("source").item(0).getTextContent());

        NodeList packages = doc.getElementsByTagName("package");
        assertEquals(2, packages.getLength());
        assertEquals("src.main.xsl", ((Element) packages.item(0)).getAttribute("name"));
        assertEquals("src.main.xsl.lib", ((Element) packages.item(1)).getAttribute("name"));

        NodeList classes = doc.getElementsByTagName("class");
        Element main = (Element) classes.item(0);
        assertEquals("main.xsl", main.getAttribute("name"));
        assertEquals("src/main/xsl/main.xsl", main.getAttribute("filename"));
        assertEquals("0.6667", main.getAttribute("line-rate"));
        NodeList lines = main.getElementsByTagName("line");
        assertEquals(3, lines.getLength());
        assertEquals("9", ((Element) lines.item(2)).getAttribute("number"));
        assertEquals("0", ((Element) lines.item(2)).getAttribute("hits"));
    }

    @Test
    void emptyCoverage() throws Exception {
        Path out = dir.resolve("cobertura.xml");
        CoberturaWriter.Summary summary = CoberturaWriter.write(new TreeMap<>(), dir, out, "1.0", 0);
        assertEquals(0, summary.linesValid());
        assertTrue(Files.readString(out).contains("line-rate=\"0\""));
    }

    private static SortedMap<Integer, Integer> lines(int... numberHits) {
        SortedMap<Integer, Integer> m = new TreeMap<>();
        for (int i = 0; i < numberHits.length; i += 2) {
            m.put(numberHits[i], numberHits[i + 1]);
        }
        return m;
    }
}
