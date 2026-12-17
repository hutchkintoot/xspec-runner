package io.github.hutchkintoot.xspec.runner.coverage;

import java.io.IOException;
import java.io.StringReader;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.SortedMap;
import java.util.TreeMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Predicate;

import javax.xml.transform.stream.StreamSource;

import io.github.hutchkintoot.xspec.runner.SaxonEnvironment;
import io.github.hutchkintoot.xspec.runner.SaxonEnvironment.Tool;
import net.sf.saxon.s9api.QName;
import net.sf.saxon.s9api.SaxonApiException;
import net.sf.saxon.s9api.XdmAtomicValue;
import net.sf.saxon.s9api.XdmDestination;
import net.sf.saxon.s9api.XdmNode;
import net.sf.saxon.s9api.XdmValue;
import net.sf.saxon.s9api.Xslt30Transformer;
import net.sf.saxon.s9api.streams.Steps;

/**
 * Merges the coverage of all test runs into one hit count per stylesheet line.
 * <p>
 * Each run's trace is reduced to line statuses with XSpec's own rules ({@code coverage-lines.xsl}); a line's hit
 * count is the number of runs that hit it. Stylesheets in the coverage source folders that no run reached are
 * added with every countable line missed.
 * <p>
 * {@link #addTrace} may be called from several threads at once, so each run's trace can be added as soon as the
 * run ends; the counts do not depend on the order.
 */
public final class CoverageAggregator {

    private final SaxonEnvironment env;
    private final Predicate<Path> inScope;
    private final Consumer<String> warnings;
    /** Stylesheet → line number → hits. */
    private final Map<Path, SortedMap<Integer, Integer>> lines = new TreeMap<>();

    /**
     * @param inScope  which stylesheet files to report; others (XSpec itself, libraries) are dropped
     * @param warnings receives problems that do not stop the build
     */
    public CoverageAggregator(SaxonEnvironment env, Predicate<Path> inScope, Consumer<String> warnings) {
        this.env = env;
        this.inScope = inScope;
        this.warnings = warnings;
    }

    /** Adds one run's trace. Thread-safe. */
    public void addTrace(Path traceFile) {
        try {
            XdmNode trace = env.processor().newDocumentBuilder().build(traceFile.toFile());
            merge(lineStatuses(trace, List.of()));
        } catch (Exception e) {
            warnings.accept("Could not read coverage trace " + traceFile + ": " + e.getMessage());
        }
    }

    /**
     * Adds the stylesheets among {@code candidates} that no trace reported, with all countable lines missed. Call
     * after every trace has been added. Each stylesheet is a task of its own on {@code executor}.
     */
    public void addUncovered(Collection<Path> candidates, Executor executor) {
        List<Path> missing = new ArrayList<>();
        for (Path p : candidates) {
            Path file = p.toAbsolutePath().normalize();
            boolean reported;
            synchronized (lines) {
                reported = lines.containsKey(file);
            }
            if (!reported && inScope.test(file)) {
                missing.add(file);
            }
        }
        if (missing.isEmpty()) {
            return;
        }
        // A trace that lists the modules but holds no hits.
        StringBuilder xml = new StringBuilder("<trace xspec=\"urn:none\">");
        List<String> uris = new ArrayList<>();
        for (int i = 0; i < missing.size(); i++) {
            String uri = missing.get(i).toUri().toString();
            uris.add(uri);
            xml.append("<module moduleId=\"").append(i).append("\" uri=\"").append(escape(uri)).append("\"/>");
        }
        xml.append("</trace>");
        XdmNode trace;
        try {
            trace = env.processor().newDocumentBuilder()
                    .build(new StreamSource(new StringReader(xml.toString()), "urn:x-xspec-runner:empty-trace"));
        } catch (SaxonApiException e) {
            warnings.accept("Could not compute coverage of stylesheets that no test reached: " + e.getMessage());
            return;
        }
        // File by file, so that one that cannot be read does not stop the others being reported.
        List<CompletableFuture<XdmNode>> results = new ArrayList<>();
        for (String uri : uris) {
            results.add(CompletableFuture.supplyAsync(() -> {
                try {
                    return lineStatuses(trace, List.of(uri));
                } catch (SaxonApiException e) {
                    throw new CompletionException(e);
                }
            }, executor));
        }
        for (int i = 0; i < missing.size(); i++) {
            try {
                merge(results.get(i).join());
            } catch (RuntimeException e) {
                Throwable cause = e instanceof CompletionException && e.getCause() != null ? e.getCause() : e;
                warnings.accept("Could not compute coverage of " + missing.get(i) + ": " + cause.getMessage());
                synchronized (lines) {
                    lines.putIfAbsent(missing.get(i), new TreeMap<>());
                }
            }
        }
    }

    /** Stylesheet → line number → hits. Call after the traces and uncovered stylesheets have been added. */
    public Map<Path, SortedMap<Integer, Integer>> lines() {
        synchronized (lines) {
            return lines;
        }
    }

    private XdmNode lineStatuses(XdmNode trace, List<String> stylesheetUris) throws SaxonApiException {
        Xslt30Transformer t = env.load(Tool.COVERAGE_LINES, w -> { });
        t.setMessageHandler(m -> { });
        if (!stylesheetUris.isEmpty()) {
            List<XdmAtomicValue> values = stylesheetUris.stream().map(XdmAtomicValue::new).toList();
            t.setStylesheetParameters(Map.of(new QName("stylesheet-uris"), new XdmValue(values)));
        }
        t.setGlobalContextItem(trace);
        XdmDestination destination = new XdmDestination();
        t.applyTemplates(trace, destination);
        return destination.getXdmNode();
    }

    private void merge(XdmNode result) {
        result.select(Steps.descendant("module")).forEach(module -> {
            Path file;
            try {
                file = Path.of(URI.create(module.attribute("uri"))).toAbsolutePath().normalize();
            } catch (RuntimeException e) {
                return; // not a file
            }
            if (!inScope.test(file)) {
                return;
            }
            synchronized (lines) {
                SortedMap<Integer, Integer> fileLines = lines.computeIfAbsent(file, f -> new TreeMap<>());
                module.select(Steps.child("line")).forEach(line -> {
                    int number = Integer.parseInt(line.attribute("number"));
                    if (number <= 0) {
                        return;
                    }
                    int hit = "hit".equals(line.attribute("status")) ? 1 : 0;
                    fileLines.merge(number, hit, Integer::sum);
                });
            }
        });
    }

    private static String escape(String s) {
        return s.replace("&", "&amp;").replace("\"", "&quot;").replace("<", "&lt;");
    }

    /** Stylesheet files below {@code dirs} that {@code inScope} accepts. */
    public static List<Path> listStylesheets(Collection<Path> dirs, Predicate<Path> inScope) throws IOException {
        List<Path> result = new ArrayList<>();
        for (Path dir : dirs) {
            if (!Files.isDirectory(dir)) {
                continue;
            }
            try (var files = Files.walk(dir)) {
                files.filter(Files::isRegularFile)
                        .map(p -> p.toAbsolutePath().normalize())
                        .filter(inScope)
                        .sorted()
                        .forEach(result::add);
            }
        }
        return result;
    }
}
