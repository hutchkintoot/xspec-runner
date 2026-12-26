package io.github.hutchkintoot.xspec.runner.cli;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.net.URL;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.concurrent.Callable;

import io.github.hutchkintoot.xspec.runner.RunException;
import io.github.hutchkintoot.xspec.runner.RunLog;
import io.github.hutchkintoot.xspec.runner.RunRequest;
import io.github.hutchkintoot.xspec.runner.RunSummary;
import io.github.hutchkintoot.xspec.runner.XSpecRunner;
import io.github.hutchkintoot.xspec.runner.XSpecSession;
import io.github.hutchkintoot.xspec.runner.XSpecSource;
import net.sf.saxon.s9api.Processor;
import picocli.CommandLine;
import picocli.CommandLine.Command;
import picocli.CommandLine.Model.CommandSpec;
import picocli.CommandLine.Option;
import picocli.CommandLine.ParameterException;
import picocli.CommandLine.Parameters;
import picocli.CommandLine.Spec;

/** The {@code xspec-runner} command: the Maven plugin's {@code test} goal without Maven. */
@Command(name = "xspec-runner", mixinStandardHelpOptions = true, versionProvider = Main.Version.class,
        sortOptions = false, usageHelpAutoWidth = true, abbreviateSynopsis = true,
        exitCodeOnInvalidInput = Main.ERROR, exitCodeOnExecutionException = Main.ERROR,
        description = {
            "Runs XSpec tests for XSLT, Schematron and XQuery, several files at a time, and writes JUnit XML "
                    + "results, HTML reports and, with --coverage, Cobertura XML coverage.",
            "",
            "Relative paths, in options too, are resolved against the base folder (-C, default: the current "
                    + "folder). Options that take a list accept it comma-separated or repeated.",
            "",
            "The project's .xslt/scenarios.json or .zed/xslt.json, in the base folder or above it, can name its "
                    + "test folder, catalogs and Saxon initializers; options win over it."},
        exitCodeListHeading = "%nExit codes:%n",
        exitCodeList = {
            "0:All tests passed (or --ignore-failures was given), or there were no tests.",
            "1:Tests failed or could not run, or no tests were found with --fail-if-no-tests.",
            "2:Wrong options, or the run could not be set up."})
public final class Main implements Callable<Integer> {

    static final int OK = 0;
    static final int FAILED = 1;
    static final int ERROR = 2;

    @Spec
    CommandSpec spec;

    @Parameters(paramLabel = "PATH", arity = "0..*", description = {
        "XSpec files to run, or one folder to search. Default: the project file's test folder, else "
                + "src/test/xspec, else the whole base folder. Named files are run even if "
                + "the includes or excludes leave them out; files outside the test folder are named relative "
                + "to the base folder."})
    List<Path> paths = new ArrayList<>();

    @Option(names = {"-C", "--basedir"}, paramLabel = "DIR",
            description = "Project folder that relative paths are resolved against. Default: the current folder.")
    Path basedir = Path.of("");

    @Option(names = "--include", paramLabel = "GLOB", split = ",",
            description = "Globs, relative to the test folder, of the files to run. Default: **/*.xspec.")
    List<String> includes;

    @Option(names = "--exclude", paramLabel = "GLOB", split = ",",
            description = "Globs, relative to the test folder, of files not to run.")
    List<String> excludes;

    @Option(names = {"-t", "--test"}, paramLabel = "NAME", split = ",",
            description = "Run only matching files: names (transform, transform.xspec) or globs on the relative "
                    + "path (orders/**).")
    List<String> test;

    @Option(names = "--scenario-at", paramLabel = "FILE:LINE",
            description = "Run only the scenario written at this line of FILE (or the nearest one starting before "
                    + "it); the file's other scenarios are reported as pending. FILE is an XSpec file or one it "
                    + "imports. Without PATH, runs FILE.")
    String scenarioAt;

    @Option(names = {"-j", "--threads"}, paramLabel = "N",
            description = "How many files run at the same time: a number, or a multiple of the CPU cores such as "
                    + "1C or 0.5C. Default: ${DEFAULT-VALUE}.")
    String threads = "1C";

    @Option(names = "--fail-fast",
            description = "Stop at the first file that fails or cannot run; files not yet started are skipped.")
    boolean failFast;

    @Option(names = "--fail-if-no-tests", description = "Exit with 1 when no XSpec file is found.")
    boolean failIfNoTests;

    @Option(names = "--ignore-failures", description = "Exit with 0 even when tests fail or cannot run.")
    boolean ignoreFailures;

    @Option(names = {"-o", "--reports-dir"}, paramLabel = "DIR",
            description = "Where junit/, html/ and coverage/ are written. Default: target/xspec-reports.")
    Path reportsDirectory;

    @Option(names = "--work-dir", paramLabel = "DIR",
            description = "Unpacked XSpec and intermediate files. Default: target/xspec.")
    Path workDirectory;

    @Option(names = "--no-html", description = "Do not write HTML reports.")
    boolean noHtml;

    @Option(names = "--no-measure-time", description = "Do not time scenarios (JUnit test cases get no times).")
    boolean noMeasureTime;

    @Option(names = "--coverage", description = "Collect coverage of XSLT tests and write coverage/cobertura.xml.")
    boolean coverage;

    @Option(names = "--coverage-source", paramLabel = "DIR", split = ",",
            description = "Folders of the stylesheets whose coverage is reported. Default: src/main.")
    List<Path> coverageSourceDirectories;

    @Option(names = "--coverage-include", paramLabel = "GLOB", split = ",",
            description = "Globs, relative to a coverage folder, of stylesheets to report. "
                    + "Default: **/*.xsl, **/*.xslt.")
    List<String> coverageIncludes;

    @Option(names = "--coverage-exclude", paramLabel = "GLOB", split = ",",
            description = "Globs, relative to a coverage folder, of stylesheets not to report.")
    List<String> coverageExcludes;

    @Option(names = "--catalog", paramLabel = "FILE", split = ",",
            description = "XML catalog files used to resolve URIs in tests and stylesheets. Default: the project "
                    + "file's catalogs, else those in XML_CATALOG_FILES.")
    List<Path> catalogs;

    @Option(names = "--initializer", paramLabel = "CLASS", split = ",",
            description = "Saxon initializer classes (net.sf.saxon.lib.Initializer) to run before anything is "
                    + "compiled. Put the jars that hold them in the lib folder, or name them in the project "
                    + "file's classpath. Default: the project file's initializer.")
    List<String> initializers;

    @Option(names = "--saxon-config", paramLabel = "FILE",
            description = "A Saxon configuration file to build the processor from.")
    Path configurationFile;

    @Option(names = "--saxon-edition", paramLabel = "EDITION",
            description = "auto uses Saxon-PE or EE when its jar is in the lib folder; HE always uses Saxon-HE. "
                    + "Default: ${DEFAULT-VALUE}.")
    String saxonEdition = "auto";

    @Option(names = "--license", paramLabel = "FILE", description = "The Saxon-PE/EE licence file.")
    Path licenseFile;

    @Option(names = "--xspec-home", paramLabel = "DIR",
            description = "Use this unpacked XSpec distribution instead of the bundled XSpec ${xspec.version}.")
    Path xspecHome;

    @Option(names = "--init",
            description = "Instead of running tests, work out the project's settings (test folder, catalogs, "
                    + "initializers) from its files, and write them to .zed/xslt.json after asking.")
    boolean init;

    @Option(names = {"-y", "--yes"}, description = "With --init: do not ask, and write what was found.")
    boolean yes;

    @Option(names = {"-q", "--quiet"}, description = "Print only warnings and errors.")
    boolean quiet;

    @Option(names = {"-X", "--debug"}, description = "Also print debug output.")
    boolean debug;

    /** Where {@code XML_CATALOG_FILES} is read from. */
    Map<String, String> env = System.getenv();

    public static void main(String[] args) {
        System.exit(run(new PrintWriter(System.out, true), new PrintWriter(System.err, true), args));
    }

    /** Runs the command with {@code args}, printing to {@code out} and {@code err}, and returns its exit code. */
    static int run(PrintWriter out, PrintWriter err, String... args) {
        System.setProperty("xspec.version", Version.properties().getProperty("xspec.version", "?"));
        CommandLine cli = new CommandLine(new Main());
        cli.setOut(out);
        cli.setErr(err);
        cli.setExecutionExceptionHandler((e, commandLine, parseResult) -> {
            commandLine.getErr().println("xspec-runner: " + e);
            e.printStackTrace(commandLine.getErr());
            return ERROR;
        });
        return cli.execute(args);
    }

    @Override
    public Integer call() {
        PrintWriter err = spec.commandLine().getErr();
        if (init) {
            return setUpProject(err);
        }
        ConsoleLog log = new ConsoleLog(spec.commandLine().getOut(), quiet, debug);
        RunRequest request = request(log);
        RunSummary summary;
        try {
            summary = XSpecSession.run(request, log);
        } catch (RunException e) {
            String message = e.getMessage();
            Throwable cause = e.getCause();
            if (cause != null && cause.getMessage() != null && !message.contains(cause.getMessage())) {
                message += ": " + cause.getMessage();
            }
            err.println("xspec-runner: " + message);
            if (debug) {
                e.printStackTrace(err);
            }
            return ERROR;
        } finally {
            log.flush();
        }
        if (summary.noTests()) {
            if (failIfNoTests) {
                log.error(summary.noTestsMessage());
                return FAILED;
            }
            log.info(summary.noTestsMessage());
            return OK;
        }
        if (summary.failed()) {
            log.error(summary.failureMessage());
            return ignoreFailures ? OK : FAILED;
        }
        return OK;
    }

    private int setUpProject(PrintWriter err) {
        if (!paths.isEmpty()) {
            throw new ParameterException(spec.commandLine(),
                    "--init takes no files or folders; name the project folder with -C");
        }
        Path base = baseFolder();
        try {
            // Not closed: it is the process's standard input.
            BufferedReader in = new BufferedReader(new InputStreamReader(System.in));
            return new ProjectSetup(base, Path.of(System.getProperty("user.home")), in, spec.commandLine().getOut(),
                    yes).run();
        } catch (IOException e) {
            err.println("xspec-runner: " + e.getMessage());
            return ERROR;
        }
    }

    private Path baseFolder() {
        Path base = basedir.toAbsolutePath().normalize();
        if (!Files.isDirectory(base)) {
            throw new ParameterException(spec.commandLine(), "The base folder " + base + " does not exist");
        }
        return base;
    }

    /** The run the options and the project file ask for. */
    RunRequest request(RunLog log) {
        Path base = baseFolder();
        ProjectConfig project;
        try {
            project = ProjectConfig.find(base);
        } catch (IOException e) {
            throw new ParameterException(spec.commandLine(), e.getMessage());
        }
        if (project.file() != null) {
            log.info("Project settings: " + project.file());
        }
        Path folder = null;
        List<Path> files = new ArrayList<>();
        for (Path p : paths) {
            Path abs = base.resolve(p).normalize();
            if (Files.isDirectory(abs)) {
                if (folder != null) {
                    throw new ParameterException(spec.commandLine(),
                            "Give at most one folder to search, not " + folder + " and " + abs);
                }
                folder = abs;
            } else if (Files.isRegularFile(abs)) {
                files.add(abs);
            } else {
                throw new ParameterException(spec.commandLine(), "No such file or folder: " + p);
            }
        }
        XSpecRunner.ScenarioAt at = null;
        if (scenarioAt != null) {
            try {
                at = XSpecRunner.ScenarioAt.parse(scenarioAt, base);
            } catch (IllegalArgumentException e) {
                throw new ParameterException(spec.commandLine(), "--scenario-at: " + e.getMessage());
            }
            if (!Files.isRegularFile(at.file())) {
                throw new ParameterException(spec.commandLine(), "--scenario-at: no such file: " + at.file());
            }
            if (folder == null && files.isEmpty()) {
                files.add(at.file());
            }
        }
        Path projectTestDir = project.tests() != null ? project.tests() : base.resolve("src/test/xspec");
        boolean wholeProject = false;
        Path testDir;
        if (folder != null) {
            testDir = folder;
        } else if (!files.isEmpty()) {
            testDir = files.stream().allMatch(f -> f.startsWith(projectTestDir)) ? projectTestDir : base;
        } else if (Files.isDirectory(projectTestDir)) {
            testDir = projectTestDir;
        } else if (project.tests() != null) {
            throw new ParameterException(spec.commandLine(),
                    "The test folder " + projectTestDir + " in " + project.file() + " does not exist");
        } else {
            // Files get the same ids as when they are named one by one, so both write the same reports.
            testDir = base;
            wholeProject = true;
        }
        for (Path f : files) {
            if (!f.startsWith(testDir)) {
                throw new ParameterException(spec.commandLine(), f + " is not in " + testDir
                        + (folder != null ? "" : "; use -C to run from a folder that holds it"));
            }
        }

        URL bundled = Main.class.getResource("xspec.zip");
        String xspecVersion = Version.properties().getProperty("xspec.version", "?");
        XSpecSource xspec = xspecHome != null ? new XSpecSource.Home(xspecHome)
                : new XSpecSource.Resource(bundled, xspecVersion, "bundled XSpec " + xspecVersion);
        return RunRequest.builder(base, xspec)
                .testSourceDirectory(testDir)
                .wholeProject(wholeProject)
                .includes(includes)
                .excludes(excludes)
                .test(test)
                .files(files)
                .threads(threads)
                .failFast(failFast)
                .reportsDirectory(reportsDirectory)
                .workDirectory(workDirectory)
                .htmlReports(!noHtml)
                .measureTime(!noMeasureTime)
                .coverage(coverage)
                .coverageSourceDirectories(coverageSourceDirectories)
                .coverageIncludes(coverageIncludes)
                .coverageExcludes(coverageExcludes)
                .catalogs(catalogs != null ? catalogs : project.catalogs(env, base))
                .initializers(initializers != null ? initializers : project.initializers())
                .classpath(project.classpath())
                .configurationFile(configurationFile)
                .saxonEdition(saxonEdition)
                .licenseFile(licenseFile)
                .toolVersion(Version.properties().getProperty("version"))
                .scenarioAt(at)
                .build();
    }

    /** {@code --version}: this runner's, the bundled XSpec's and Saxon's versions. */
    static final class Version implements CommandLine.IVersionProvider {

        private static Properties properties;

        static synchronized Properties properties() {
            if (properties == null) {
                properties = new Properties();
                try (InputStream in = Main.class.getResourceAsStream("cli.properties")) {
                    if (in != null) {
                        properties.load(in);
                    }
                } catch (IOException e) {
                    // versions are shown as unknown
                }
            }
            return properties;
        }

        @Override
        public String[] getVersion() {
            Properties p = properties();
            Processor saxon = new Processor(true);
            return new String[] {
                "xspec-runner " + p.getProperty("version", "?"),
                "XSpec " + p.getProperty("xspec.version", "?") + " (bundled)",
                "Saxon-" + saxon.getSaxonEdition() + " " + saxon.getSaxonProductVersion(),
                "Java " + System.getProperty("java.version") + " (" + System.getProperty("java.vendor") + ")"};
        }
    }
}
