package io.github.hutchkintoot.xspec.runner;

import java.nio.file.Path;
import java.util.List;

import io.github.hutchkintoot.xspec.runner.coverage.CoberturaWriter;

/**
 * What a run found. Whether failing tests fail the build, or give an exit code, is for the caller to decide.
 *
 * @param noTestsMessage set when no XSpec file was found; nothing ran and nothing was logged about it
 * @param results        one result per XSpec file, sorted by path
 * @param coverage       line coverage totals, or {@code null} when coverage is off
 * @param htmlIndex      the HTML overview, or {@code null}
 * @param failureMessage set when a file failed or could not run: the message pointing at the reports
 */
public record RunSummary(String noTestsMessage, List<TestResult> results, CoberturaWriter.Summary coverage,
        Path htmlIndex, String failureMessage) {

    static RunSummary noTests(String message) {
        return new RunSummary(message, List.of(), null, null, null);
    }

    public boolean noTests() {
        return noTestsMessage != null;
    }

    public boolean failed() {
        return failureMessage != null;
    }
}
