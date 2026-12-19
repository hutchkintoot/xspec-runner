package io.github.hutchkintoot.xspec.runner;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import io.github.hutchkintoot.xspec.runner.SaxonEnvironment.Tool;
import net.sf.saxon.s9api.DocumentBuilder;
import net.sf.saxon.s9api.QName;
import net.sf.saxon.s9api.SaxonApiException;
import net.sf.saxon.s9api.XdmNode;
import net.sf.saxon.s9api.XdmNodeKind;
import net.sf.saxon.s9api.Xslt30Transformer;

/**
 * Where each scenario and expectation of an XSpec file is written, by the id XSpec gives it
 * ({@code scenario1-scenario2-expect1}). The ids are those of XSpec's own compiler, as the map is made by
 * XSpec's own import and numbering steps; scenarios and expectations of imported files are listed under the
 * imported file.
 */
public final class SourceMap {

    private static final String NS = "urn:x-xspec-runner:source-map";

    /**
     * One scenario or expectation.
     *
     * @param id     XSpec's id for it
     * @param kind   {@code scenario} or {@code expect}
     * @param file   the file it is written in
     * @param line   1-based line of its start tag
     * @param column 1-based column of the {@code <} of its start tag
     */
    public record Entry(String id, String kind, Path file, int line, int column) {

        public boolean scenario() {
            return "scenario".equals(kind);
        }
    }

    private static final SourceMap EMPTY = new SourceMap(Map.of());

    private final Map<String, Entry> byId;

    private SourceMap(Map<String, Entry> byId) {
        this.byId = byId;
    }

    public static SourceMap empty() {
        return EMPTY;
    }

    /**
     * Maps the scenarios and expectations of {@code xspec}.
     *
     * @throws SaxonApiException when the file cannot be read, or XSpec rejects it (for example an
     *                           {@code x:like} naming no shared scenario)
     */
    public static SourceMap of(SaxonEnvironment env, Path xspec) throws SaxonApiException {
        DocumentBuilder builder = env.processor().newDocumentBuilder();
        builder.setLineNumbering(true);
        XdmNode doc = builder.build(xspec.toFile());
        Xslt30Transformer t = env.load(Tool.SOURCE_MAP, w -> { });
        t.setMessageHandler(m -> { });
        t.setGlobalContextItem(doc);
        XdmNode map = (XdmNode) t.callTemplate(new QName(NS, "map")).itemAt(0);

        Map<String, Entry> entries = new LinkedHashMap<>();
        Map<Path, List<String>> texts = new HashMap<>();
        for (XdmNode e : map.children()) {
            if (e.getNodeKind() != XdmNodeKind.ELEMENT) {
                continue;
            }
            Path file = toPath(e.attribute("xspec"));
            int line = parse(e.attribute("line"));
            int column = parse(e.attribute("column"));
            if (file != null && line > 0) {
                List<String> lines = texts.computeIfAbsent(file, SourceMap::readLines);
                int[] start = startOfTag(lines, line, column, e.attribute("name"));
                line = start[0];
                column = start[1];
            }
            String id = e.attribute("id");
            entries.putIfAbsent(id, new Entry(id, e.attribute("kind"), file, line, column));
        }
        return new SourceMap(Map.copyOf(entries));
    }

    public Entry get(String id) {
        return byId.get(id);
    }

    public Collection<Entry> entries() {
        return byId.values();
    }

    public boolean isEmpty() {
        return byId.isEmpty();
    }

    /**
     * The ids of the scenario written at {@code line} of {@code file}, or of the nearest one that starts before
     * it: the scenario a line inside it belongs to, unless a nested scenario ended in between. More than one id
     * when a shared scenario is used by several {@code x:like}. Empty when no scenario of the file starts on or
     * before the line.
     */
    public List<String> scenarioIdsAt(Path file, int line) {
        Path wanted = normalize(file);
        int best = 0;
        List<String> ids = new ArrayList<>();
        for (Entry e : byId.values()) {
            if (!e.scenario() || e.file() == null || !e.file().equals(wanted) || e.line() > line
                    || e.line() < best) {
                continue;
            }
            if (e.line() > best) {
                best = e.line();
                ids.clear();
            }
            ids.add(e.id());
        }
        return ids;
    }

    private static Path normalize(Path file) {
        return file.toAbsolutePath().normalize();
    }

    private static Path toPath(String uri) {
        if (uri == null || uri.isBlank()) {
            return null;
        }
        try {
            return normalize(Path.of(URI.create(uri)));
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static int parse(String value) {
        try {
            return value == null ? 0 : Math.max(0, Integer.parseInt(value.trim()));
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    private static List<String> readLines(Path file) {
        try {
            return Files.readAllLines(file, StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException e) {
            return List.of();
        }
    }

    /**
     * The line and column of the {@code <} that starts the element whose start tag ends at {@code line} and
     * {@code column}: Saxon gives the position of the end of the start tag, which is on a later line when its
     * attributes are spread over several lines.
     */
    static int[] startOfTag(List<String> lines, int line, int column, String localName) {
        if (localName == null || line > lines.size()) {
            return new int[] {line, column};
        }
        Pattern tag = Pattern.compile("<(?:[\\p{L}_][\\p{L}\\p{N}_.-]*:)?" + Pattern.quote(localName)
                + "(?![\\p{L}\\p{N}_.:-])");
        for (int l = line; l >= 1 && l > line - 200; l--) {
            String text = lines.get(l - 1);
            int end = l == line && column > 0 ? Math.min(column, text.length()) : text.length();
            Matcher m = tag.matcher(text.substring(0, end));
            int found = -1;
            while (m.find()) {
                found = m.start();
            }
            if (found >= 0) {
                return new int[] {l, found + 1};
            }
        }
        return new int[] {line, column};
    }

    /** For a file that XSpec cannot even map: lets runs go on without locations. */
    static SourceMap orEmpty(SaxonEnvironment env, Path xspec) {
        try {
            return of(env, xspec);
        } catch (SaxonApiException | RuntimeException e) {
            return EMPTY;
        }
    }
}
