package io.github.hutchkintoot.xspec.runner;

import java.io.PrintWriter;
import java.io.StringWriter;

import net.sf.saxon.s9api.SaxonApiException;
import net.sf.saxon.trans.XPathException;

/** How errors that stop a run are described in the log and the reports. */
final class Errors {

    private Errors() {
    }

    /**
     * Whether an exception is something other than an ordinary Saxon static or dynamic error: its innermost
     * cause is not a {@link SaxonApiException} or {@link XPathException}. Such exceptions are almost always a
     * bug in Saxon, an extension function or the plugin rather than in the test, so their stack trace matters.
     */
    static boolean unexpected(Throwable e) {
        Throwable root = rootCause(e);
        return !(root instanceof SaxonApiException || root instanceof XPathException);
    }

    /** The innermost cause of an exception. */
    static Throwable rootCause(Throwable e) {
        Throwable root = e;
        while (root.getCause() != null && root.getCause() != root) {
            root = root.getCause();
        }
        return root;
    }

    /** The exception's message, or its class name when it has none. */
    static String describe(Throwable e) {
        String message = e.getMessage();
        return message == null || message.isBlank() ? e.getClass().getName() : message;
    }

    static String firstLine(String text) {
        int newline = text.indexOf('\n');
        return newline < 0 ? text : text.substring(0, newline);
    }

    static String stackTrace(Throwable e) {
        StringWriter out = new StringWriter();
        e.printStackTrace(new PrintWriter(out));
        return out.toString();
    }
}
