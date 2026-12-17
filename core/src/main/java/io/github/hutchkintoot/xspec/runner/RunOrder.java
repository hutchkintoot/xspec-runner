package io.github.hutchkintoot.xspec.runner;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;

/**
 * The order XSpec files start in: slowest first, so that a long file does not start last and keep the build
 * waiting while the other threads are idle.
 * <p>
 * A file's time is how long it took in an earlier run, kept in a timings file in the work folder. Files without
 * a time (a new file, or every file when there was no earlier run, as after {@code mvn clean}) come first, in
 * the order they were found. File size is no use as a guess: on a real suite, starting the largest files first
 * made the build slower than the order found.
 */
final class RunOrder {

    private RunOrder() {
    }

    /** {@code tests} slowest first, files without a time before them; the order of {@code tests} breaks ties. */
    static List<XSpecTest> order(List<XSpecTest> tests, Map<String, Double> timings) {
        Comparator<XSpecTest> unknownFirst = Comparator.comparing(t -> timings.containsKey(t.relativePath()));
        Comparator<XSpecTest> byTime = Comparator.comparing(t -> timings.getOrDefault(t.relativePath(), 0.0),
                Comparator.reverseOrder());
        return tests.stream().sorted(unknownFirst.thenComparing(byTime)).toList();
    }

    /** The times in {@code file}: relative path → seconds. Empty if there is no such file or it cannot be read. */
    static Map<String, Double> load(Path file) {
        Map<String, Double> timings = new HashMap<>();
        if (!Files.isRegularFile(file)) {
            return timings;
        }
        Properties p = new Properties();
        try (Reader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
            p.load(in);
        } catch (IOException | IllegalArgumentException e) {
            return timings;
        }
        for (String path : p.stringPropertyNames()) {
            try {
                double seconds = Double.parseDouble(p.getProperty(path));
                if (Double.isFinite(seconds) && seconds >= 0) {
                    timings.put(path, seconds);
                }
            } catch (NumberFormatException e) {
                // ignore the entry
            }
        }
        return timings;
    }

    /**
     * Writes {@code previous} updated with the times of {@code results} that ran. Files that did not run this
     * time (left out by a filter, or not run after a fail-fast failure) keep their earlier time.
     */
    static void save(Path file, Map<String, Double> previous, List<TestResult> results) throws IOException {
        Map<String, Double> timings = new TreeMap<>(previous);
        for (TestResult r : results) {
            if (!r.skippedAfterFailure()) {
                timings.put(r.test().relativePath(), r.seconds());
            }
        }
        Properties p = new Properties();
        timings.forEach((path, seconds) -> p.setProperty(path, String.format(Locale.ROOT, "%.3f", seconds)));
        Files.createDirectories(file.getParent());
        try (Writer out = Files.newBufferedWriter(file, StandardCharsets.UTF_8)) {
            p.store(out, "How long each XSpec file took, to start the slowest first next time");
        }
    }
}
