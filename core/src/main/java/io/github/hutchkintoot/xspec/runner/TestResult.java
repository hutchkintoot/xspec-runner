package io.github.hutchkintoot.xspec.runner;

import java.nio.file.Path;
import java.util.List;

/**
 * The outcome of running one XSpec file.
 *
 * @param test          the test file
 * @param tests         number of {@code x:test} results
 * @param failures      failed tests
 * @param errors        1 if the file could not be compiled or run, else 0
 * @param skipped       pending tests
 * @param seconds       wall-clock time for this file
 * @param error         what went wrong, when {@code errors > 0}
 * @param messages      {@code xsl:message} and compiler output collected while running
 * @param coverageTrace the coverage trace written for this run, or {@code null}
 * @param unsupported   why the file was not run (e.g. an XQuery test), or {@code null}
 * @param skippedAfterFailure the file was not run because another file failed first and fail-fast is on
 * @param cause         the exception that stopped the run, when {@code errors > 0}, or {@code null}
 * @param problems      the failed expectations, and the compiler's errors and warnings, each at its place in the
 *                      source where known
 */
public record TestResult(XSpecTest test, int tests, int failures, int errors, int skipped, double seconds,
        String error, String messages, Path coverageTrace, String unsupported, boolean skippedAfterFailure,
        Throwable cause, List<Problem> problems) {

    public TestResult {
        problems = problems == null ? List.of() : List.copyOf(problems);
    }

    /** A result with no located problems. */
    public TestResult(XSpecTest test, int tests, int failures, int errors, int skipped, double seconds,
            String error, String messages, Path coverageTrace, String unsupported, boolean skippedAfterFailure,
            Throwable cause) {
        this(test, tests, failures, errors, skipped, seconds, error, messages, coverageTrace, unsupported,
                skippedAfterFailure, cause, List.of());
    }

    /** A result with no exception attached. */
    public TestResult(XSpecTest test, int tests, int failures, int errors, int skipped, double seconds,
            String error, String messages, Path coverageTrace, String unsupported, boolean skippedAfterFailure) {
        this(test, tests, failures, errors, skipped, seconds, error, messages, coverageTrace, unsupported,
                skippedAfterFailure, null);
    }

    public boolean successful() {
        return failures == 0 && errors == 0;
    }

    public static TestResult unsupported(XSpecTest test, String reason) {
        return new TestResult(test, 0, 0, 0, 0, 0, null, "", null, reason, false);
    }

    public static TestResult skippedAfterFailure(XSpecTest test, String reason) {
        return new TestResult(test, 0, 0, 0, 0, 0, null, "", null, reason, true);
    }
}
