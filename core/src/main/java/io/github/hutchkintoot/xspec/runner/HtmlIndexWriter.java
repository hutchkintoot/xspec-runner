package io.github.hutchkintoot.xspec.runner;

import java.io.IOException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;

import io.github.hutchkintoot.xspec.runner.coverage.CoberturaWriter;

/**
 * Writes {@code html/index.html}: one row per XSpec file with its counts and time, linking to the file's XSpec
 * HTML report and, when there is one, its HTML coverage report.
 */
public final class HtmlIndexWriter {

    private HtmlIndexWriter() {
    }

    /**
     * @param htmlDir     the {@code html/} folder holding the per-file reports; the index is written there
     * @param projectDir  the project folder: paths below it in error messages are shown relative to it
     * @param results     one result per XSpec file, in the order to list them
     * @param coverage    line coverage totals, or {@code null} when coverage is off
     * @param wallSeconds wall-clock time of the whole run
     * @return the written file
     */
    public static Path write(Path htmlDir, Path projectDir, List<TestResult> results,
            CoberturaWriter.Summary coverage, double wallSeconds) throws IOException {
        int tests = 0;
        int failures = 0;
        int errors = 0;
        int skipped = 0;
        int failedFiles = 0;
        for (TestResult r : results) {
            tests += r.tests();
            failures += r.failures();
            errors += r.errors();
            skipped += r.skipped();
            if (!r.successful()) {
                failedFiles++;
            }
        }
        boolean anyCoverage = results.stream().anyMatch(r -> coverageLink(htmlDir, r) != null);

        StringBuilder h = new StringBuilder();
        h.append("<!DOCTYPE html>\n<html lang=\"en\">\n<head>\n<meta charset=\"UTF-8\">\n")
                .append("<meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">\n")
                .append("<title>XSpec test results</title>\n<style>\n").append(CSS).append("</style>\n</head>\n<body>\n");
        h.append("<h1>XSpec test results</h1>\n");
        h.append("<p class=\"summary ").append(failedFiles == 0 ? "passed" : "failed").append("\">")
                .append(failedFiles == 0 ? "All XSpec files passed" : failedFiles + " of " + results.size()
                        + " XSpec file" + (results.size() == 1 ? "" : "s") + " failed")
                .append("</p>\n");
        h.append("<dl class=\"totals\">");
        total(h, "Files", String.valueOf(results.size()));
        total(h, "Tests", String.valueOf(tests));
        total(h, "Passed", String.valueOf(tests - failures - errors - skipped));
        total(h, "Failed", String.valueOf(failures));
        total(h, "Errors", String.valueOf(errors));
        total(h, "Pending", String.valueOf(skipped));
        total(h, "Time", String.format(Locale.ROOT, "%.3f s", wallSeconds));
        if (coverage != null) {
            total(h, "Line coverage", String.format(Locale.ROOT, "%.1f %% (%d of %d)", coverage.lineRate() * 100,
                    coverage.linesCovered(), coverage.linesValid()));
        }
        h.append("</dl>\n");

        h.append("<table>\n<thead><tr><th>Status</th><th class=\"file\">XSpec file</th><th class=\"num\">Tests</th>")
                .append("<th class=\"num\">Passed</th><th class=\"num\">Failed</th><th class=\"num\">Errors</th>")
                .append("<th class=\"num\">Pending</th><th class=\"num\">Time (s)</th>");
        if (anyCoverage) {
            h.append("<th>Coverage</th>");
        }
        h.append("</tr></thead>\n<tbody>\n");
        for (TestResult r : results) {
            String status = status(r);
            h.append("<tr class=\"").append(status).append("\"><td class=\"status\">").append(label(status))
                    .append("</td><td class=\"file\">");
            String report = reportLink(htmlDir, r);
            if (report != null) {
                h.append("<a href=\"").append(escape(report)).append("\">").append(escape(r.test().relativePath()))
                        .append("</a>");
            } else {
                h.append(escape(r.test().relativePath()));
            }
            String note = r.error() != null ? r.error() : r.unsupported();
            if (note != null && !note.isBlank()) {
                note = relativizePaths(note, projectDir).strip();
                String first = firstLine(note);
                if (first.length() == note.length()) {
                    h.append("<div class=\"note\">").append(escape(first)).append("</div>");
                } else {
                    h.append("<details class=\"note\"><summary>").append(escape(first)).append("</summary><pre>")
                            .append(escape(note)).append("</pre></details>");
                }
            }
            h.append("</td>");
            number(h, r.tests());
            number(h, r.tests() - r.failures() - r.errors() - r.skipped());
            number(h, r.failures());
            number(h, r.errors());
            number(h, r.skipped());
            h.append("<td class=\"num\">")
                    .append(r.unsupported() != null ? "" : String.format(Locale.ROOT, "%.3f", r.seconds()))
                    .append("</td>");
            if (anyCoverage) {
                String cov = coverageLink(htmlDir, r);
                h.append("<td>");
                if (cov != null) {
                    h.append("<a href=\"").append(escape(cov)).append("\">coverage</a>");
                }
                h.append("</td>");
            }
            h.append("</tr>\n");
        }
        h.append("</tbody>\n</table>\n");
        h.append("<p class=\"generated\">Generated ")
                .append(escape(LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS).toString())).append("</p>\n");
        h.append("</body>\n</html>\n");

        Files.createDirectories(htmlDir);
        Path index = htmlDir.resolve("index.html");
        Files.writeString(index, h, StandardCharsets.UTF_8);
        return index;
    }

    static String status(TestResult r) {
        if (r.skippedAfterFailure()) {
            return "notrun";
        }
        if (r.unsupported() != null) {
            return "skipped";
        }
        if (r.errors() > 0) {
            return "error";
        }
        return r.failures() > 0 ? "failed" : "passed";
    }

    private static String label(String status) {
        return switch (status) {
            case "notrun" -> "Not run";
            case "skipped" -> "Skipped";
            case "error" -> "Error";
            case "failed" -> "Failed";
            default -> "Passed";
        };
    }

    /**
     * The link to the file's XSpec HTML report, only when this run wrote it: a file that could not run may still
     * have a report left over from an earlier run.
     */
    private static String reportLink(Path htmlDir, TestResult r) {
        if (r.errors() > 0 || r.unsupported() != null) {
            return null;
        }
        return link(htmlDir, r.test().relativePathWithoutExtension() + ".html");
    }

    private static String coverageLink(Path htmlDir, TestResult r) {
        if (r.coverageTrace() == null) {
            return null;
        }
        return link(htmlDir, r.test().relativePathWithoutExtension() + "-coverage.html");
    }

    private static String link(Path htmlDir, String relative) {
        if (!Files.isRegularFile(htmlDir.resolve(relative))) {
            return null;
        }
        try {
            // Percent-encodes spaces and other characters not allowed in a URI path; keeps the slashes.
            return new URI(null, null, relative, null).getRawPath();
        } catch (URISyntaxException e) {
            return relative;
        }
    }

    private static void total(StringBuilder h, String name, String value) {
        h.append("<div><dt>").append(escape(name)).append("</dt><dd>").append(escape(value)).append("</dd></div>");
    }

    private static void number(StringBuilder h, int n) {
        h.append("<td class=\"num\">").append(n).append("</td>");
    }

    /**
     * Shortens paths below the project folder, written as {@code file:} URIs (Saxon writes {@code file:/…},
     * Java {@code file:///…}) or as plain paths, to paths relative to it.
     */
    static String relativizePaths(String text, Path projectDir) {
        if (projectDir == null) {
            return text;
        }
        Path dir = projectDir.toAbsolutePath().normalize();
        String uri = dir.toUri().toString(); // file:///home/me/project/
        if (!uri.endsWith("/")) {
            uri += "/";
        }
        String plain = dir.toString().replace(dir.getFileSystem().getSeparator(), "/") + "/";
        return text.replace(uri, "").replace(uri.replaceFirst("^file:///", "file:/"), "").replace(plain, "");
    }

    private static String firstLine(String s) {
        int nl = s.indexOf('\n');
        return nl < 0 ? s : s.substring(0, nl);
    }

    static String escape(String s) {
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                case '\'' -> out.append("&#39;");
                default -> out.append(c);
            }
        }
        return out.toString();
    }

    private static final String CSS = """
            body { font-family: system-ui, sans-serif; margin: 2rem; color: #222; }
            h1 { font-size: 1.5rem; margin: 0 0 .5rem; }
            .summary { font-weight: 600; padding: .5rem .75rem; border-radius: 4px; display: inline-block; }
            .summary.passed { background: #e6f4ea; color: #1e6b34; }
            .summary.failed { background: #fdecea; color: #a1231b; }
            .totals { display: flex; flex-wrap: wrap; gap: 1.5rem; margin: 1rem 0 1.5rem; }
            .totals dt { font-size: .8rem; color: #666; }
            .totals dd { margin: 0; font-size: 1.1rem; font-variant-numeric: tabular-nums; }
            table { border-collapse: collapse; width: 100%; }
            th, td { padding: .4rem .6rem; border-bottom: 1px solid #ddd; text-align: left; vertical-align: top; }
            th { background: #f5f5f5; font-weight: 600; white-space: nowrap; }
            th.file, td.file { width: 100%; }
            th.num { text-align: right; }
            .num { text-align: right; font-variant-numeric: tabular-nums; white-space: nowrap; }
            td.file a, .note { overflow-wrap: anywhere; }
            .status { font-weight: 600; white-space: nowrap; }
            tr.passed .status { color: #1e6b34; }
            tr.failed .status, tr.error .status { color: #a1231b; }
            tr.failed, tr.error { background: #fff6f5; }
            tr.skipped .status, tr.notrun .status { color: #8a6d00; }
            .note { color: #555; font-size: .85rem; margin-top: .25rem; }
            .note pre { white-space: pre-wrap; font-size: .8rem; }
            .generated { color: #888; font-size: .8rem; margin-top: 1.5rem; }
            """;
}
