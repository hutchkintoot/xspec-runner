package io.github.hutchkintoot.xspec.runner;

import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import javax.xml.transform.SourceLocator;
import javax.xml.transform.TransformerException;

import net.sf.saxon.s9api.Location;
import net.sf.saxon.s9api.Message;
import net.sf.saxon.s9api.XmlProcessingError;
import net.sf.saxon.trans.XPathException;

/**
 * What one run or check of an XSpec file produces besides XSpec's report: the messages for the log
 * ({@code xsl:message}, {@code fn:trace}, Saxon's warnings and errors, notes of the runner), the compile errors,
 * and the {@link Problem}s at their places. One per call, so it is never shared between threads.
 */
final class RunOutput {

    private final StringBuilder messages = new StringBuilder();
    private final StringBuilder compileErrors = new StringBuilder();
    private final List<Problem> problems = new ArrayList<>();

    /** A line of the runner's own. */
    void note(String line) {
        messages.append(line).append('\n');
    }

    /** An {@code xsl:message} or XSpec message. */
    void message(Message message) {
        note(message.getStringValue());
    }

    /** A warning or error Saxon reports while running, kept for the log only. */
    void error(XmlProcessingError error) {
        note(format(error));
    }

    /** A warning or error from compiling the tests or the code under test: logged, and kept as a problem. */
    void compileError(XmlProcessingError error) {
        error(error);
        if (!error.isWarning()) {
            compileErrors.append(format(error)).append('\n');
        }
        problems.add(problem(error));
    }

    void addProblems(List<Problem> more) {
        problems.addAll(more);
    }

    /**
     * Records the error that stopped the run or check, unless a compile error is already recorded: at its place
     * if Saxon knows it, else at the top of the XSpec file.
     */
    void stopped(XSpecTest test, Throwable e, String message) {
        if (problems.stream().noneMatch(p -> p.kind() == Problem.Kind.ERROR)) {
            problems.add(errorProblem(test, e, message));
        }
    }

    String messages() {
        return messages.toString();
    }

    /** The compile errors, one per line, or {@code otherwise} when there were none. */
    String compileErrorsOr(String otherwise) {
        return compileErrors.isEmpty() ? otherwise : compileErrors.toString().strip();
    }

    List<Problem> problems() {
        return problems;
    }

    private static String format(XmlProcessingError error) {
        StringBuilder line = new StringBuilder(error.isWarning() ? "Warning" : "Error");
        if (error.getLocation() != null && error.getLocation().getSystemId() != null) {
            line.append(" in ").append(error.getLocation().getSystemId())
                    .append(" line ").append(error.getLocation().getLineNumber());
        }
        return line.append(": ").append(error.getMessage()).toString();
    }

    /** A compiler error or warning as a {@link Problem}, at the place Saxon gives. */
    static Problem problem(XmlProcessingError e) {
        Location location = e.getLocation();
        Path file = location == null ? null : toPath(location.getSystemId());
        return new Problem(e.isWarning() ? Problem.Kind.WARNING : Problem.Kind.ERROR, "", file,
                location == null ? 0 : Math.max(0, location.getLineNumber()),
                location == null ? 0 : Math.max(0, location.getColumnNumber()), e.getMessage());
    }

    private static Problem errorProblem(XSpecTest test, Throwable e, String message) {
        for (Throwable t = e; t != null && t.getCause() != t; t = t.getCause()) {
            SourceLocator locator = t instanceof XPathException x ? x.getLocator()
                    : t instanceof TransformerException x ? x.getLocator() : null;
            if (locator != null && locator.getSystemId() != null && toPath(locator.getSystemId()) != null) {
                return new Problem(Problem.Kind.ERROR, "", toPath(locator.getSystemId()),
                        Math.max(0, locator.getLineNumber()), Math.max(0, locator.getColumnNumber()), message);
            }
        }
        return new Problem(Problem.Kind.ERROR, "", test.file(), 1, 1, message);
    }

    private static Path toPath(String uri) {
        if (uri == null || !uri.startsWith("file:")) {
            return null;
        }
        try {
            return Path.of(URI.create(uri)).toAbsolutePath().normalize();
        } catch (RuntimeException e) {
            return null;
        }
    }
}
