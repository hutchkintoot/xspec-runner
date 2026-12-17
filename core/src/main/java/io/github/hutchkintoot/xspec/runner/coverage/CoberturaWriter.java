package io.github.hutchkintoot.xspec.runner.coverage;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;

import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamWriter;

/**
 * Writes line coverage as Cobertura XML (coverage-04.dtd), the format read by GitLab merge requests, the
 * Jenkins Coverage plugin, Codecov, Azure DevOps and others.
 * <p>
 * Mapping: the project folder is the single {@code <source>}; each directory holding stylesheets is a
 * {@code <package>} (dot-separated relative path); each stylesheet is a {@code <class>} whose {@code filename}
 * is relative to the source. XSpec measures no branches, so branch rates are 0 with no valid branches.
 */
public final class CoberturaWriter {

    /** Totals of a written report. */
    public record Summary(int linesValid, int linesCovered) {
        public double lineRate() {
            return linesValid == 0 ? 0 : (double) linesCovered / linesValid;
        }
    }

    private CoberturaWriter() {
    }

    public static Summary write(Map<Path, SortedMap<Integer, Integer>> coverage, Path sourceRoot, Path output,
            String version, long timestampMillis) throws IOException {
        Path root = sourceRoot.toAbsolutePath().normalize();

        // package name → class file name → lines
        Map<String, Map<String, SortedMap<Integer, Integer>>> packages = new TreeMap<>();
        int valid = 0;
        int covered = 0;
        for (Map.Entry<Path, SortedMap<Integer, Integer>> e : coverage.entrySet()) {
            Path file = e.getKey().toAbsolutePath().normalize();
            String relative = file.startsWith(root) ? slashes(root.relativize(file)) : slashes(file);
            int slash = relative.lastIndexOf('/');
            String pkg = slash < 0 ? "" : relative.substring(0, slash).replace('/', '.');
            packages.computeIfAbsent(pkg, k -> new TreeMap<>()).put(relative, e.getValue());
            valid += e.getValue().size();
            covered += (int) e.getValue().values().stream().filter(h -> h > 0).count();
        }

        Files.createDirectories(output.toAbsolutePath().getParent());
        try (OutputStream out = Files.newOutputStream(output)) {
            XMLStreamWriter w = XMLOutputFactory.newInstance().createXMLStreamWriter(out, "UTF-8");
            w.writeStartDocument("UTF-8", "1.0");
            w.writeCharacters("\n");
            w.writeDTD("<!DOCTYPE coverage SYSTEM \"http://cobertura.sourceforge.net/xml/coverage-04.dtd\">");
            w.writeCharacters("\n");
            w.writeStartElement("coverage");
            w.writeAttribute("line-rate", rate(covered, valid));
            w.writeAttribute("branch-rate", "0");
            w.writeAttribute("lines-covered", String.valueOf(covered));
            w.writeAttribute("lines-valid", String.valueOf(valid));
            w.writeAttribute("branches-covered", "0");
            w.writeAttribute("branches-valid", "0");
            w.writeAttribute("complexity", "0");
            w.writeAttribute("version", version);
            w.writeAttribute("timestamp", String.valueOf(timestampMillis / 1000));

            indent(w, 1);
            w.writeStartElement("sources");
            indent(w, 2);
            w.writeStartElement("source");
            w.writeCharacters(slashes(root));
            w.writeEndElement();
            indent(w, 1);
            w.writeEndElement();

            indent(w, 1);
            w.writeStartElement("packages");
            for (Map.Entry<String, Map<String, SortedMap<Integer, Integer>>> pkg : packages.entrySet()) {
                int pkgValid = 0;
                int pkgCovered = 0;
                for (SortedMap<Integer, Integer> l : pkg.getValue().values()) {
                    pkgValid += l.size();
                    pkgCovered += (int) l.values().stream().filter(h -> h > 0).count();
                }
                indent(w, 2);
                w.writeStartElement("package");
                w.writeAttribute("name", pkg.getKey());
                w.writeAttribute("line-rate", rate(pkgCovered, pkgValid));
                w.writeAttribute("branch-rate", "0");
                w.writeAttribute("complexity", "0");
                indent(w, 3);
                w.writeStartElement("classes");
                for (Map.Entry<String, SortedMap<Integer, Integer>> cls : pkg.getValue().entrySet()) {
                    SortedMap<Integer, Integer> l = cls.getValue();
                    int clsCovered = (int) l.values().stream().filter(h -> h > 0).count();
                    String fileName = cls.getKey().substring(cls.getKey().lastIndexOf('/') + 1);
                    indent(w, 4);
                    w.writeStartElement("class");
                    w.writeAttribute("name", fileName);
                    w.writeAttribute("filename", cls.getKey());
                    w.writeAttribute("line-rate", rate(clsCovered, l.size()));
                    w.writeAttribute("branch-rate", "0");
                    w.writeAttribute("complexity", "0");
                    indent(w, 5);
                    w.writeEmptyElement("methods");
                    indent(w, 5);
                    w.writeStartElement("lines");
                    for (Map.Entry<Integer, Integer> line : l.entrySet()) {
                        indent(w, 6);
                        w.writeEmptyElement("line");
                        w.writeAttribute("number", String.valueOf(line.getKey()));
                        w.writeAttribute("hits", String.valueOf(line.getValue()));
                        w.writeAttribute("branch", "false");
                    }
                    indent(w, 5);
                    w.writeEndElement(); // lines
                    indent(w, 4);
                    w.writeEndElement(); // class
                }
                indent(w, 3);
                w.writeEndElement(); // classes
                indent(w, 2);
                w.writeEndElement(); // package
            }
            indent(w, 1);
            w.writeEndElement(); // packages
            w.writeCharacters("\n");
            w.writeEndElement(); // coverage
            w.writeCharacters("\n");
            w.writeEndDocument();
            w.close();
        } catch (XMLStreamException e) {
            throw new IOException("Cannot write " + output, e);
        }
        return new Summary(valid, covered);
    }

    private static void indent(XMLStreamWriter w, int level) throws XMLStreamException {
        w.writeCharacters("\n" + "  ".repeat(level));
    }

    static String rate(int covered, int valid) {
        return valid == 0 ? "0" : String.format(Locale.ROOT, "%.4f", (double) covered / valid);
    }

    private static String slashes(Path p) {
        return p.toString().replace(p.getFileSystem().getSeparator(), "/");
    }
}
