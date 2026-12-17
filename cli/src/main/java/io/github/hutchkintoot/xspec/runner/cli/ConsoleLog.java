package io.github.hutchkintoot.xspec.runner.cli;

import java.io.PrintWriter;

import io.github.hutchkintoot.xspec.runner.RunLog;

/**
 * Prints a run's output to the console, without Maven's {@code [INFO]} prefixes. Everything goes to one stream so
 * that the results stay in order when the output is piped or redirected.
 */
final class ConsoleLog implements RunLog {

    private final PrintWriter out;
    private final boolean quiet;
    private final boolean debug;

    ConsoleLog(PrintWriter out, boolean quiet, boolean debug) {
        this.out = out;
        this.quiet = quiet;
        this.debug = debug;
    }

    @Override
    public synchronized void debug(String message) {
        if (debug) {
            print("DEBUG: ", message);
        }
    }

    @Override
    public synchronized void debug(String message, Throwable cause) {
        if (debug) {
            print("DEBUG: ", message);
            cause.printStackTrace(out);
            out.flush();
        }
    }

    @Override
    public synchronized void info(String message) {
        if (!quiet) {
            print("", message);
        }
    }

    @Override
    public synchronized void warn(String message) {
        print("WARNING: ", message);
    }

    @Override
    public synchronized void error(String message) {
        print("", message);
    }

    @Override
    public boolean isDebugEnabled() {
        return debug;
    }

    synchronized void flush() {
        out.flush();
    }

    private void print(String prefix, String message) {
        out.println(prefix + message);
        out.flush();
    }
}
