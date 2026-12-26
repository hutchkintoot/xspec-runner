package io.github.hutchkintoot.xspec.runner;

import java.nio.file.Path;
import java.util.List;
import java.util.Objects;

/**
 * Everything one run needs, independent of how it was configured (Maven parameters or command-line options).
 * Relative paths are resolved against {@link #basedir()}. Build one with {@link #builder(Path, XSpecSource)}.
 *
 * @param basedir                  the project folder: relative paths, the Cobertura source root and the paths
 *                                 shown in the HTML index are relative to it
 * @param testSourceDirectory      folder searched for XSpec files
 * @param wholeProject             the test folder is a whole project: hidden folders, {@code target},
 *                                 {@code node_modules} and the reports and work folders are not searched
 * @param includes                 globs of the files to run
 * @param excludes                 globs of files not to run
 * @param test                     names or globs that limit the run, empty for all
 * @param files                    when not empty, run only these files (below the test folder), whatever the
 *                                 includes and excludes say
 * @param threads                  a number or a multiple of the CPU cores such as {@code 1C}
 * @param failFast                 stop at the first file that fails or cannot run
 * @param reportsDirectory         where {@code junit/}, {@code html/} and {@code coverage/} are written
 * @param workDirectory            unpacked XSpec and intermediate files
 * @param htmlReports              also write XSpec's HTML reports and the HTML index
 * @param measureTime              time scenarios when {@code saxon:timestamp()} is available
 * @param coverage                 collect XSLT coverage and write Cobertura XML
 * @param coverageSourceDirectories folders whose stylesheets coverage is reported for
 * @param coverageIncludes         globs of stylesheets to report
 * @param coverageExcludes         globs of stylesheets not to report
 * @param catalogs                 XML catalog files
 * @param initializers             class names of Saxon initializers
 * @param classpath                jars and class folders the initializers are loaded from, besides the runner's own
 * @param configurationFile        a Saxon configuration file, or {@code null}
 * @param saxonEdition             {@code auto} or {@code HE}
 * @param licenseFile              the Saxon-PE/EE licence file, or {@code null}
 * @param xspec                    where XSpec comes from
 * @param toolVersion              the runner's version, written into the Cobertura report
 */
public record RunRequest(Path basedir, Path testSourceDirectory, boolean wholeProject, List<String> includes,
        List<String> excludes,
        List<String> test, List<Path> files, String threads, boolean failFast, Path reportsDirectory, Path workDirectory,
        boolean htmlReports, boolean measureTime, boolean coverage, List<Path> coverageSourceDirectories,
        List<String> coverageIncludes, List<String> coverageExcludes, List<Path> catalogs, List<String> initializers,
        List<Path> classpath, Path configurationFile, String saxonEdition, Path licenseFile, XSpecSource xspec, String toolVersion,
        XSpecRunner.ScenarioAt scenarioAt) {

    public static final List<String> DEFAULT_INCLUDES = List.of("**/*.xspec");
    public static final List<String> DEFAULT_COVERAGE_INCLUDES = List.of("**/*.xsl", "**/*.xslt");

    public RunRequest {
        basedir = Objects.requireNonNull(basedir, "basedir").toAbsolutePath().normalize();
        Path base = basedir;
        Objects.requireNonNull(xspec, "xspec");
        testSourceDirectory = resolve(basedir, testSourceDirectory, "src/test/xspec");
        includes = includes == null || includes.isEmpty() ? DEFAULT_INCLUDES : List.copyOf(includes);
        excludes = excludes == null ? List.of() : List.copyOf(excludes);
        test = test == null ? List.of() : List.copyOf(test);
        files = files == null ? List.of() : files.stream().map(p -> resolve(base, p, null)).toList();
        threads = threads == null ? "1C" : threads;
        reportsDirectory = resolve(basedir, reportsDirectory, "target/xspec-reports");
        workDirectory = resolve(basedir, workDirectory, "target/xspec");
        coverageSourceDirectories = coverageSourceDirectories == null || coverageSourceDirectories.isEmpty()
                ? List.of(basedir.resolve("src/main"))
                : coverageSourceDirectories.stream().map(p -> resolve(base, p, null)).toList();
        coverageIncludes = coverageIncludes == null || coverageIncludes.isEmpty()
                ? DEFAULT_COVERAGE_INCLUDES : List.copyOf(coverageIncludes);
        coverageExcludes = coverageExcludes == null ? List.of() : List.copyOf(coverageExcludes);
        catalogs = catalogs == null ? List.of() : catalogs.stream().map(p -> resolve(base, p, null)).toList();
        initializers = initializers == null ? List.of() : List.copyOf(initializers);
        classpath = classpath == null ? List.of() : classpath.stream().map(p -> resolve(base, p, null)).toList();
        configurationFile = configurationFile == null ? null : resolve(basedir, configurationFile, null);
        licenseFile = licenseFile == null ? null : resolve(basedir, licenseFile, null);
    }

    private static Path resolve(Path basedir, Path path, String fallback) {
        Path p = path != null ? path : Path.of(fallback);
        return basedir.resolve(p).toAbsolutePath().normalize();
    }

    public static Builder builder(Path basedir, XSpecSource xspec) {
        return new Builder(basedir, xspec);
    }

    /** Defaults are those of the Maven plugin, relative to the base folder. */
    public static final class Builder {
        private final Path basedir;
        private final XSpecSource xspec;
        private Path testSourceDirectory;
        private boolean wholeProject;
        private List<String> includes;
        private List<String> excludes;
        private List<String> test;
        private List<Path> files;
        private String threads;
        private boolean failFast;
        private Path reportsDirectory;
        private Path workDirectory;
        private boolean htmlReports = true;
        private boolean measureTime = true;
        private boolean coverage;
        private List<Path> coverageSourceDirectories;
        private List<String> coverageIncludes;
        private List<String> coverageExcludes;
        private List<Path> catalogs;
        private List<String> initializers;
        private List<Path> classpath;
        private Path configurationFile;
        private String saxonEdition;
        private Path licenseFile;
        private String toolVersion;
        private XSpecRunner.ScenarioAt scenarioAt;

        private Builder(Path basedir, XSpecSource xspec) {
            this.basedir = basedir;
            this.xspec = xspec;
        }

        public Builder testSourceDirectory(Path v) { testSourceDirectory = v; return this; }
        public Builder wholeProject(boolean v) { wholeProject = v; return this; }
        public Builder includes(List<String> v) { includes = v; return this; }
        public Builder excludes(List<String> v) { excludes = v; return this; }
        public Builder test(List<String> v) { test = v; return this; }
        public Builder files(List<Path> v) { files = v; return this; }
        public Builder threads(String v) { threads = v; return this; }
        public Builder failFast(boolean v) { failFast = v; return this; }
        public Builder reportsDirectory(Path v) { reportsDirectory = v; return this; }
        public Builder workDirectory(Path v) { workDirectory = v; return this; }
        public Builder htmlReports(boolean v) { htmlReports = v; return this; }
        public Builder measureTime(boolean v) { measureTime = v; return this; }
        public Builder coverage(boolean v) { coverage = v; return this; }
        public Builder coverageSourceDirectories(List<Path> v) { coverageSourceDirectories = v; return this; }
        public Builder coverageIncludes(List<String> v) { coverageIncludes = v; return this; }
        public Builder coverageExcludes(List<String> v) { coverageExcludes = v; return this; }
        public Builder catalogs(List<Path> v) { catalogs = v; return this; }
        public Builder initializers(List<String> v) { initializers = v; return this; }
        public Builder classpath(List<Path> v) { classpath = v; return this; }
        public Builder configurationFile(Path v) { configurationFile = v; return this; }
        public Builder saxonEdition(String v) { saxonEdition = v; return this; }
        public Builder licenseFile(Path v) { licenseFile = v; return this; }
        public Builder toolVersion(String v) { toolVersion = v; return this; }
        public Builder scenarioAt(XSpecRunner.ScenarioAt v) { scenarioAt = v; return this; }

        public RunRequest build() {
            return new RunRequest(basedir, testSourceDirectory, wholeProject, includes, excludes, test, files, threads, failFast,
                    reportsDirectory, workDirectory, htmlReports, measureTime, coverage, coverageSourceDirectories,
                    coverageIncludes, coverageExcludes, catalogs, initializers, classpath,
                    configurationFile, saxonEdition,
                    licenseFile, xspec, toolVersion, scenarioAt);
        }
    }
}
