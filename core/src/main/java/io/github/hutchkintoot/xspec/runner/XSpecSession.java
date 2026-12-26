package io.github.hutchkintoot.xspec.runner;

import java.io.IOException;
import java.net.InetAddress;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

import io.github.hutchkintoot.xspec.runner.coverage.CoberturaWriter;
import io.github.hutchkintoot.xspec.runner.coverage.CoverageAggregator;
import net.sf.saxon.s9api.SaxonApiException;

/**
 * One run of a set of XSpec files: finds them, runs them several at a time, logs each file's result and writes
 * the JUnit, HTML and Cobertura reports. Used by the Maven plugin and the command-line runner alike.
 */
public final class XSpecSession {

    /** In the work folder: how long each file took, so that the next run starts the slowest first. */
    public static final String TIMINGS_FILE = "timings.properties";

    /** How many stack frames of an unexpected exception are shown at error level. */
    private static final int STACK_FRAMES = 5;

    private final RunRequest request;
    private final RunLog log;

    private XSpecSession(RunRequest request, RunLog log) {
        this.request = request;
        this.log = log;
    }

    /**
     * Runs the XSpec files {@code request} selects.
     *
     * @throws RunException when the run cannot be set up or carried out; failing tests are reported in the
     *                      summary instead
     */
    public static RunSummary run(RunRequest request, RunLog log) throws RunException {
        return new XSpecSession(request, log).run();
    }

    private RunSummary run() throws RunException {
        int maxThreads;
        try {
            maxThreads = parseThreads(request.threads());
        } catch (IllegalArgumentException e) {
            throw new RunException(e.getMessage(), e);
        }

        Path testDir = request.testSourceDirectory();
        List<XSpecTest> tests;
        try {
            tests = TestDiscovery.discover(testDir, request.includes(), request.excludes(), request.test(),
                    request.files(), this::notSearched, request.wholeProject(), log::warn);
        } catch (IllegalArgumentException e) {
            throw new RunException(e.getMessage(), e);
        } catch (IOException e) {
            throw new RunException("Cannot search " + testDir + " for XSpec files", e);
        }
        if (tests.isEmpty()) {
            return RunSummary.noTests("No XSpec files found in " + testDir);
        }

        Path work = request.workDirectory();
        XSpecDistribution xspec = xspec(work.resolve("home"));
        SaxonEnvironment env;
        try {
            env = new SaxonEnvironment(xspec, new SaxonEnvironment.Settings(true, request.catalogs(),
                    request.initializers(), request.configurationFile(),
                    SaxonEnvironment.Edition.parse(request.saxonEdition()), request.licenseFile(),
                    request.classpath()));
        } catch (IllegalArgumentException e) {
            throw new RunException(e.getMessage(), e);
        } catch (SaxonApiException e) {
            throw new RunException("Cannot set up Saxon: " + e.getMessage(), e);
        }

        List<Path> coverageDirs = request.coverageSourceDirectories();
        Predicate<Path> coverageScope = coverageScope(coverageDirs, xspec.home(), work);
        List<Path> coverageStylesheets = List.of();
        if (request.coverage()) {
            try {
                coverageStylesheets = CoverageAggregator.listStylesheets(coverageDirs, coverageScope);
            } catch (IOException e) {
                throw new RunException("Cannot list the stylesheets in " + coverageDirs, e);
            }
        }

        boolean timing = request.measureTime() && timestampAvailable(env);
        XSpecRunner runner = new XSpecRunner(env, new XSpecRunner.Options(work.resolve("work"),
                request.reportsDirectory(), request.htmlReports(), request.coverage(), timing, hostname(),
                coverageStylesheets.stream().map(p -> p.toUri().toString()).toList(), request.scenarioAt()));
        CoverageAggregator aggregator = request.coverage()
                ? new CoverageAggregator(env, coverageScope, log::warn)
                : null;

        Path timingsFile = work.resolve(TIMINGS_FILE);
        Map<String, Double> timings = RunOrder.load(timingsFile);
        int threadCount = Math.min(maxThreads, tests.size());
        printHeader(tests.size(), threadCount, env.describe());
        ExecutorService pool = newPool(threadCount);
        try {
            long start = System.nanoTime();
            List<TestResult> results = runAll(runner, aggregator, RunOrder.order(tests, timings), pool);
            double wallSeconds = (System.nanoTime() - start) / 1e9;
            try {
                RunOrder.save(timingsFile, timings, results);
            } catch (IOException e) {
                log.debug("Cannot write " + timingsFile + ": " + e.getMessage());
            }

            CoberturaWriter.Summary coverageSummary = aggregator != null
                    ? writeCoverage(aggregator, coverageStylesheets, pool)
                    : null;
            Path index = request.htmlReports() ? writeIndex(results, coverageSummary, wallSeconds) : null;
            return summarise(runner, results, coverageSummary, wallSeconds, index);
        } finally {
            pool.shutdownNow();
        }
    }

    /**
     * Folders below the test folder that hold no tests of the project: work folders, with XSpec's own templates and
     * generated files, of this run and of others (Maven's, when the command runs in the folder above). When the
     * whole project is searched, also build output, dependencies and hidden folders.
     */
    private boolean notSearched(Path dir) {
        if (dir.toAbsolutePath().normalize().equals(request.workDirectory()) || XSpecDistribution.isWorkFolder(dir)) {
            return true;
        }
        if (!request.wholeProject()) {
            return false;
        }
        String name = dir.getFileName().toString();
        return name.startsWith(".") || name.equals("target") || name.equals("node_modules")
                || dir.equals(request.reportsDirectory());
    }

    private XSpecDistribution xspec(Path home) throws RunException {
        XSpecSource source = request.xspec();
        try {
            if (source instanceof XSpecSource.Zip zip) {
                log.debug("Using XSpec " + zip.version() + " from " + zip.file());
                return XSpecDistribution.unpack(zip.file(), home);
            } else if (source instanceof XSpecSource.Resource resource) {
                log.debug("Using the bundled XSpec " + resource.version());
                return XSpecDistribution.unpack(resource.url(), resource.stamp(), home);
            } else {
                Path dir = request.basedir().resolve(((XSpecSource.Home) source).dir()).normalize();
                log.debug("Using XSpec in " + dir);
                return XSpecDistribution.existing(dir);
            }
        } catch (IOException e) {
            String what = source instanceof XSpecSource.Zip zip ? zip.file().toString()
                    : source instanceof XSpecSource.Resource resource ? resource.url().toString()
                    : ((XSpecSource.Home) source).dir().toString();
            throw new RunException("Cannot unpack XSpec " + what + ": " + e.getMessage(), e);
        }
    }

    /** Writes {@code html/index.html}; a failure here is logged and does not change the result. */
    private Path writeIndex(List<TestResult> results, CoberturaWriter.Summary coverageSummary, double wallSeconds) {
        try {
            return HtmlIndexWriter.write(request.reportsDirectory().resolve("html"), request.basedir(), results,
                    coverageSummary, wallSeconds);
        } catch (IOException e) {
            log.warn("Cannot write the HTML index: " + e.getMessage());
            return null;
        }
    }

    /** Compiles a one-line stylesheet to find out whether {@code saxon:timestamp()} exists in this edition. */
    private boolean timestampAvailable(SaxonEnvironment env) {
        String xsl = "<xsl:stylesheet version='3.0' xmlns:xsl='http://www.w3.org/1999/XSL/Transform' "
                + "xmlns:saxon='http://saxon.sf.net/'><xsl:template name='xsl:initial-template'>"
                + "<xsl:sequence select=\"function-available('saxon:timestamp', 0)\"/></xsl:template></xsl:stylesheet>";
        try {
            var exec = env.newCompiler().compile(new javax.xml.transform.stream.StreamSource(new java.io.StringReader(xsl)));
            boolean available = exec.load30().callTemplate(null).itemAt(0).getStringValue().equals("true");
            if (!available) {
                log.debug("saxon:timestamp() is not available; JUnit test cases get no times");
            }
            return available;
        } catch (Exception e) {
            log.debug("Cannot check for saxon:timestamp(); JUnit test cases get no times", e);
            return false;
        }
    }

    private static ExecutorService newPool(int threadCount) {
        return Executors.newFixedThreadPool(threadCount, new java.util.concurrent.ThreadFactory() {
            private final AtomicInteger n = new AtomicInteger();

            @Override
            public Thread newThread(Runnable r) {
                Thread t = new Thread(r, "xspec-" + n.incrementAndGet());
                t.setDaemon(true);
                return t;
            }
        });
    }

    /**
     * Runs {@code tests} on {@code pool}, starting them in the given order. A run's coverage trace is added to
     * {@code aggregator} (if not {@code null}) on the run's own thread as soon as the run ends.
     */
    private List<TestResult> runAll(XSpecRunner runner, CoverageAggregator aggregator, List<XSpecTest> tests,
            ExecutorService pool) throws RunException {
        boolean failFast = request.failFast();
        CompletionService<TestResult> completion = new ExecutorCompletionService<>(pool);
        AtomicReference<XSpecTest> firstFailure = new AtomicReference<>();
        try {
            for (XSpecTest t : tests) {
                completion.submit(() -> {
                    XSpecTest failed = firstFailure.get();
                    if (failFast && failed != null) {
                        return runner.skipAfterFailure(t, "Not run: fail-fast after a failure in " + failed);
                    }
                    TestResult result = runner.run(t);
                    if (aggregator != null && result.coverageTrace() != null) {
                        aggregator.addTrace(result.coverageTrace());
                    }
                    if (failFast && !result.successful()) {
                        firstFailure.compareAndSet(null, t);
                    }
                    return result;
                });
            }
            List<TestResult> results = new ArrayList<>(tests.size());
            for (int i = 0; i < tests.size(); i++) {
                TestResult result = completion.take().get();
                report(runner, result);
                results.add(result);
            }
            results.sort(Comparator.comparing(r -> r.test().relativePath()));
            long notRun = results.stream().filter(TestResult::skippedAfterFailure).count();
            if (notRun > 0) {
                log.warn(String.format(Locale.ROOT,
                        "Fail-fast: %d XSpec file%s not run after a failure in %s", notRun,
                        notRun == 1 ? "" : "s", firstFailure.get()));
            }
            return results;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RunException("Interrupted while running XSpec tests", e);
        } catch (ExecutionException e) {
            throw new RunException("XSpec run failed", e.getCause());
        }
    }

    /** Logs one finished file in one go, so output from parallel runs does not interleave. */
    private void report(XSpecRunner runner, TestResult r) {
        if (r.skippedAfterFailure()) {
            log.debug(r.unsupported() + ": " + r.test());
            return;
        }
        if (r.unsupported() != null) {
            log.warn("Skipped " + r.test() + ": " + r.unsupported());
            return;
        }
        String line = String.format(Locale.ROOT, "Tests run: %d, Failures: %d, Errors: %d, Skipped: %d, "
                + "Time elapsed: %.3f s%s - in %s", r.tests(), r.failures(), r.errors(), r.skipped(), r.seconds(),
                r.successful() ? "" : " <<< FAILURE!", r.test());
        StringBuilder block = new StringBuilder(line);
        Path work = request.workDirectory();
        List<Problem> located = r.problems().stream()
                .filter(p -> p.kind() != Problem.Kind.WARNING && p.file() != null && p.line() > 0
                        && !p.file().startsWith(work))
                .toList();
        for (Problem p : located) {
            block.append(System.lineSeparator()).append("  ").append(located(p));
        }
        if (r.error() != null && located.stream().noneMatch(p -> p.kind() == Problem.Kind.ERROR)) {
            block.append(System.lineSeparator()).append("  ").append(r.error().replace("\n", "\n  "));
        }
        if (r.cause() != null && Errors.unexpected(r.cause())) {
            block.append(System.lineSeparator()).append("  ")
                    .append(topFrames(r.cause(), STACK_FRAMES).replace("\n", "\n  "))
                    .append(System.lineSeparator()).append("  (full stack trace in ")
                    .append(runner.junitFile(r.test())).append(')');
        }
        boolean showMessages = !r.successful() && r.messages() != null && !r.messages().isBlank();
        if (showMessages) {
            block.append(System.lineSeparator()).append("  Output:").append(System.lineSeparator()).append("  ")
                    .append(r.messages().strip().replace("\n", "\n  "));
        }
        if (r.successful()) {
            log.info(block.toString());
            if (r.messages() != null && !r.messages().isBlank() && log.isDebugEnabled()) {
                log.debug("Output of " + r.test() + ":" + System.lineSeparator() + r.messages().strip());
            }
        } else {
            log.error(block.toString());
            if (r.cause() != null && log.isDebugEnabled()) {
                log.debug("Stack trace for " + r.test() + ":", r.cause());
            }
        }
    }

    /**
     * {@code path:line:col: failed: name: message}, with the path relative to the project folder when inside it,
     * which editors and terminals turn into a link to the place.
     */
    String located(Problem p) {
        Path base = request.basedir();
        Path file = p.file().startsWith(base) ? base.relativize(p.file()) : p.file();
        StringBuilder out = new StringBuilder(file.toString().replace('\\', '/'))
                .append(':').append(p.line()).append(':').append(Math.max(1, p.column())).append(": ");
        String message = p.message().strip();
        if (p.kind() == Problem.Kind.FAILURE) {
            out.append("failed: ").append(p.name());
            if (!message.isEmpty() && !message.equals(p.name())) {
                out.append(": ").append(message.replace("\n", "\n    "));
            }
        } else {
            out.append("error: ").append(message.replace("\n", "\n    "));
        }
        return out.toString();
    }

    /** The innermost cause's class, message and first {@code frames} stack frames. */
    static String topFrames(Throwable e, int frames) {
        Throwable root = Errors.rootCause(e);
        StringBuilder out = new StringBuilder(root.toString());
        StackTraceElement[] trace = root.getStackTrace();
        for (int i = 0; i < Math.min(frames, trace.length); i++) {
            out.append("\n    at ").append(trace[i]);
        }
        if (trace.length > frames) {
            out.append("\n    ... ").append(trace.length - frames).append(" more");
        }
        return out.toString();
    }

    private void printHeader(int files, int threadCount, String saxon) {
        log.info("");
        log.info("-------------------------------------------------------");
        log.info(" X S P E C   T E S T S");
        log.info("-------------------------------------------------------");
        log.info(String.format(Locale.ROOT, "Running %d XSpec file%s on %d thread%s with %s", files,
                files == 1 ? "" : "s", threadCount, threadCount == 1 ? "" : "s", saxon));
    }

    /**
     * Adds the stylesheets in the coverage scope that no test reached to {@code aggregator}'s traces and writes the
     * Cobertura report.
     */
    private CoberturaWriter.Summary writeCoverage(CoverageAggregator aggregator, List<Path> stylesheets,
            ExecutorService pool) throws RunException {
        try {
            aggregator.addUncovered(stylesheets, pool);
            Path out = request.reportsDirectory().resolve("coverage").resolve("cobertura.xml");
            CoberturaWriter.Summary summary = CoberturaWriter.write(aggregator.lines(), request.basedir(), out,
                    request.toolVersion(), System.currentTimeMillis());
            log.info("Coverage report: " + out);
            return summary;
        } catch (IOException e) {
            throw new RunException("Cannot write the coverage report", e);
        }
    }

    private Predicate<Path> coverageScope(List<Path> sourceDirs, Path xspecHome, Path work) {
        List<PathMatcher> include = TestDiscovery.globs(request.coverageIncludes());
        List<PathMatcher> exclude = TestDiscovery.globs(request.coverageExcludes());
        Path workDir = work.toAbsolutePath().normalize();
        Path home = xspecHome.toAbsolutePath().normalize();
        return file -> {
            Path f = file.toAbsolutePath().normalize();
            if (f.startsWith(home) || f.startsWith(workDir)) {
                return false;
            }
            for (Path dir : sourceDirs) {
                if (f.startsWith(dir)) {
                    Path rel = dir.relativize(f);
                    return include.stream().anyMatch(m -> m.matches(rel))
                            && exclude.stream().noneMatch(m -> m.matches(rel));
                }
            }
            return false;
        };
    }

    private RunSummary summarise(XSpecRunner runner, List<TestResult> results,
            CoberturaWriter.Summary coverageSummary, double wallSeconds, Path index) {
        int tests = 0;
        int failures = 0;
        int errors = 0;
        int skipped = 0;
        List<TestResult> bad = new ArrayList<>();
        for (TestResult r : results) {
            tests += r.tests();
            failures += r.failures();
            errors += r.errors();
            skipped += r.skipped();
            if (!r.successful()) {
                bad.add(r);
            }
        }
        log.info("");
        log.info("Results:");
        log.info("");
        for (TestResult r : bad) {
            log.error(String.format(Locale.ROOT, "  %s: %s", r.test(), r.errors() > 0
                    ? "error: " + firstLine(r.error()) + " (see " + runner.junitFile(r.test()) + ")"
                    : r.failures() + " failed"));
        }
        if (!bad.isEmpty()) {
            log.info("");
        }
        long notRun = results.stream().filter(TestResult::skippedAfterFailure).count();
        String totals = String.format(Locale.ROOT, "Tests run: %d, Failures: %d, Errors: %d, Skipped: %d%s",
                tests, failures, errors, skipped,
                notRun > 0 ? ", XSpec files not run (fail-fast): " + notRun : "");
        if (bad.isEmpty()) {
            log.info(totals);
        } else {
            log.error(totals);
        }
        double fileSeconds = results.stream().mapToDouble(TestResult::seconds).sum();
        log.info(String.format(Locale.ROOT, "Time elapsed: %.3f s (%.3f s summed over all files)",
                wallSeconds, fileSeconds));
        if (coverageSummary != null) {
            log.info(String.format(Locale.ROOT, "Line coverage: %.1f%% (%d of %d lines)",
                    coverageSummary.lineRate() * 100, coverageSummary.linesCovered(), coverageSummary.linesValid()));
        }
        log.info("JUnit reports: " + request.reportsDirectory().resolve("junit"));
        if (index != null) {
            log.info("HTML report: " + index);
        }
        log.info("");

        String failureMessage = bad.isEmpty() ? null
                : "There are XSpec test failures. See the reports in "
                        + (index != null ? index : request.reportsDirectory().resolve("junit"));
        return new RunSummary(null, results, coverageSummary, index, failureMessage);
    }

    private static String firstLine(String s) {
        if (s == null) {
            return "";
        }
        int nl = s.indexOf('\n');
        return nl < 0 ? s : s.substring(0, nl);
    }

    /**
     * {@code 4} → 4; {@code 1C} → number of cores; {@code 0.5C} → half of them; never less than 1.
     *
     * @throws IllegalArgumentException if the value is not a number, or the multiple of cores is not a finite
     *                                  positive number
     */
    public static int parseThreads(String value) {
        String v = value == null ? "1" : value.trim().toUpperCase(Locale.ROOT);
        try {
            if (v.endsWith("C")) {
                double factor = Double.parseDouble(v.substring(0, v.length() - 1));
                if (!Double.isFinite(factor) || factor <= 0) {
                    throw new NumberFormatException("not a finite positive number");
                }
                return (int) Math.max(1, Math.min(Integer.MAX_VALUE,
                        factor * Runtime.getRuntime().availableProcessors()));
            }
            return Math.max(1, Integer.parseInt(v));
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("threads must be a number or a multiple of cores such as 1C, not '"
                    + value + "'", e);
        }
    }

    private static String hostname() {
        try {
            return InetAddress.getLocalHost().getHostName();
        } catch (IOException e) {
            return null;
        }
    }
}
