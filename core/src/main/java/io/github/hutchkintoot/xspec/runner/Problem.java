package io.github.hutchkintoot.xspec.runner;

import java.nio.file.Path;

/**
 * Something wrong in one XSpec run, at a place in a source file: a failed expectation, or an error or warning
 * from compiling or running the test.
 *
 * @param kind    what went wrong
 * @param name    for a failure, the labels of the enclosing scenarios and of the expectation; otherwise empty
 * @param file    the file it is in (the XSpec file, a file it imports, or the stylesheet or query under test),
 *                or {@code null} when unknown
 * @param line    1-based line, or 0 when unknown
 * @param column  1-based column, or 0 when unknown
 * @param message what happened
 */
public record Problem(Kind kind, String name, Path file, int line, int column, String message) {

    public enum Kind { FAILURE, ERROR, WARNING }

    public Problem {
        name = name == null ? "" : name;
        message = message == null ? "" : message;
    }
}
