package io.github.hutchkintoot.xspec.runner;

/** Where a run's progress and results are reported: Maven's log for the plugin, the console for the CLI. */
public interface RunLog {

    void debug(String message);

    void debug(String message, Throwable cause);

    void info(String message);

    void warn(String message);

    void error(String message);

    boolean isDebugEnabled();
}
