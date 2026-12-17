package io.github.hutchkintoot.xspec.runner;

import java.io.File;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

import org.apache.maven.artifact.Artifact;
import org.apache.maven.plugin.AbstractMojo;
import org.apache.maven.plugin.MojoExecutionException;
import org.apache.maven.plugin.MojoFailureException;
import org.apache.maven.plugin.descriptor.PluginDescriptor;
import org.apache.maven.plugin.logging.Log;
import org.apache.maven.plugins.annotations.LifecyclePhase;
import org.apache.maven.plugins.annotations.Mojo;
import org.apache.maven.plugins.annotations.Parameter;
import org.apache.maven.project.MavenProject;

/**
 * Runs XSpec tests for XSLT and Schematron, several files at a time, and writes JUnit XML results, optional
 * HTML reports and optional Cobertura XML coverage.
 */
@Mojo(name = "test", defaultPhase = LifecyclePhase.TEST, threadSafe = true)
public class XSpecTestMojo extends AbstractMojo {

    /** Folder searched for XSpec files. */
    @Parameter(property = "xspec.testSourceDirectory", defaultValue = "${project.basedir}/src/test/xspec")
    private File testSourceDirectory;

    /**
     * Glob patterns, relative to {@code testSourceDirectory}, of the files to run. Default: {@code **}{@code /*.xspec}.
     * Comma-separated with the property.
     */
    @Parameter(property = "xspec.includes")
    private List<String> includes;

    /** Glob patterns, relative to {@code testSourceDirectory}, of files not to run. Comma-separated with the property. */
    @Parameter(property = "xspec.excludes")
    private List<String> excludes;

    /**
     * Runs only matching files: comma-separated names ({@code transform}, {@code transform.xspec}) or globs on
     * the relative path ({@code orders/**}).
     */
    @Parameter(property = "xspec.test")
    private String test;

    /**
     * How many XSpec files run at the same time: a number, or a multiple of the CPU cores such as {@code 1C} or
     * {@code 0.5C}.
     */
    @Parameter(property = "xspec.threads", defaultValue = "1C")
    private String threads;

    @Parameter(property = "xspec.skip", defaultValue = "false")
    private boolean skip;

    @Parameter(property = "skipTests", defaultValue = "false")
    private boolean skipTests;

    @Parameter(property = "maven.test.skip", defaultValue = "false")
    private boolean mavenTestSkip;

    /** Do not fail the build when tests fail or cannot run. */
    @Parameter(property = "xspec.testFailureIgnore", defaultValue = "${maven.test.failure.ignore}")
    private boolean testFailureIgnore;

    /**
     * Stop at the first XSpec file that fails or cannot run: files not yet started are not run and are reported
     * as skipped. Files already running on other threads finish.
     */
    @Parameter(property = "xspec.failFast", defaultValue = "false")
    private boolean failFast;

    /** Fail the build when no XSpec file is found. */
    @Parameter(property = "xspec.failIfNoTests", defaultValue = "false")
    private boolean failIfNoTests;

    /** Where {@code junit/}, {@code html/} and {@code coverage/} are written. */
    @Parameter(property = "xspec.reportsDirectory", defaultValue = "${project.build.directory}/xspec-reports")
    private File reportsDirectory;

    /** Unpacked XSpec and intermediate files. */
    @Parameter(property = "xspec.workDirectory", defaultValue = "${project.build.directory}/xspec")
    private File workDirectory;

    /** Also write XSpec's HTML reports (and HTML coverage reports when coverage is on). */
    @Parameter(property = "xspec.htmlReports", defaultValue = "true")
    private boolean htmlReports;

    /**
     * Ask XSpec to time each scenario, which gives JUnit test cases a time. Needs {@code saxon:timestamp()};
     * turned off automatically when the Saxon edition in use does not provide it.
     */
    @Parameter(property = "xspec.measureTime", defaultValue = "true")
    private boolean measureTime;

    /** Collect coverage of XSLT tests and write {@code coverage/cobertura.xml}. */
    @Parameter(property = "xspec.coverage", defaultValue = "false")
    private boolean coverage;

    /**
     * Folders holding the stylesheets whose coverage is reported. Stylesheets here that no test reaches are
     * reported as not covered. Default: {@code src/main}. Comma-separated with the property.
     */
    @Parameter(property = "xspec.coverageSourceDirectories")
    private List<File> coverageSourceDirectories;

    /** Glob patterns, relative to a coverage source folder, of stylesheets to report. Default: {@code **}{@code /*.xsl}, {@code **}{@code /*.xslt}. */
    @Parameter(property = "xspec.coverageIncludes")
    private List<String> coverageIncludes;

    @Parameter(property = "xspec.coverageExcludes")
    private List<String> coverageExcludes;

    /** XML catalog files used to resolve URIs in tests and stylesheets. Comma-separated with the property. */
    @Parameter(property = "xspec.catalogs")
    private List<File> catalogs;

    /**
     * Class names of Saxon initializers ({@code net.sf.saxon.lib.Initializer}) to run on the processor before any
     * stylesheet is compiled, like Saxon's {@code -init:} option. Libraries use them to register extension
     * functions. The classes are loaded from the plugin's dependencies. Comma-separated with the property.
     */
    @Parameter(property = "xspec.initializers")
    private List<String> initializers;

    /**
     * A Saxon configuration file the processor is built from, to set Saxon features and resources. The
     * plugin's own settings (catalogs, initializers, line numbering for coverage) are applied on top of it.
     */
    @Parameter(property = "xspec.configurationFile")
    private File configurationFile;

    /**
     * Which Saxon edition to use: {@code auto} uses Saxon-PE or Saxon-EE when it is added to the plugin's
     * dependencies (with a licence), and Saxon-HE otherwise; {@code HE} always uses Saxon-HE. Ignored when
     * {@code configurationFile} is set: the file decides.
     */
    @Parameter(property = "xspec.saxonEdition", defaultValue = "auto")
    private String saxonEdition;

    /** The Saxon-PE/EE licence file. Default: Saxon's own search for {@code saxon-license.lic}. */
    @Parameter(property = "xspec.licenseFileLocation")
    private File licenseFileLocation;

    @Parameter(defaultValue = "${project}", readonly = true, required = true)
    private MavenProject project;

    @Parameter(defaultValue = "${plugin}", readonly = true, required = true)
    private PluginDescriptor plugin;

    @Override
    public void execute() throws MojoExecutionException, MojoFailureException {
        if (skip || skipTests || mavenTestSkip) {
            getLog().info("Tests are skipped.");
            return;
        }

        Path basedir = project.getBasedir().toPath();
        RunRequest request = RunRequest.builder(basedir, xspecZip())
                .testSourceDirectory(path(testSourceDirectory))
                .includes(includes)
                .excludes(excludes)
                .test(test == null ? List.of() : Arrays.asList(test.split(",")))
                .threads(threads)
                .failFast(failFast)
                .reportsDirectory(path(reportsDirectory))
                .workDirectory(path(workDirectory))
                .htmlReports(htmlReports)
                .measureTime(measureTime)
                .coverage(coverage)
                .coverageSourceDirectories(paths(coverageSourceDirectories))
                .coverageIncludes(coverageIncludes)
                .coverageExcludes(coverageExcludes)
                .catalogs(paths(catalogs))
                .initializers(initializers)
                .configurationFile(path(configurationFile))
                .saxonEdition(saxonEdition)
                .licenseFile(path(licenseFileLocation))
                .toolVersion(plugin.getVersion())
                .build();

        RunSummary summary;
        try {
            summary = XSpecSession.run(request, new MavenRunLog(getLog()));
        } catch (RunException e) {
            throw new MojoExecutionException(e.getMessage(), e.getCause() != null ? e.getCause() : e);
        }
        if (summary.noTests()) {
            if (failIfNoTests) {
                throw new MojoFailureException(summary.noTestsMessage());
            }
            getLog().info(summary.noTestsMessage());
        } else if (summary.failed()) {
            if (testFailureIgnore) {
                getLog().error(summary.failureMessage());
            } else {
                throw new MojoFailureException(summary.failureMessage());
            }
        }
    }

    private XSpecSource xspecZip() throws MojoExecutionException {
        Artifact zip = plugin.getArtifacts().stream()
                .filter(a -> "io.xspec".equals(a.getGroupId()) && "xspec".equals(a.getArtifactId())
                        && "zip".equals(a.getType()))
                .findFirst()
                .orElseThrow(() -> new MojoExecutionException(
                        "The XSpec distribution (io.xspec:xspec:zip:enduser-files) is missing from the plugin's dependencies"));
        return new XSpecSource.Zip(zip.getFile().toPath(), zip.getVersion());
    }

    private static Path path(File file) {
        return file == null ? null : file.toPath();
    }

    private static List<Path> paths(List<File> files) {
        return files == null ? null : files.stream().map(File::toPath).toList();
    }

    /** Passes the session's log lines to Maven's log. */
    private record MavenRunLog(Log log) implements RunLog {
        @Override
        public void debug(String message) {
            log.debug(message);
        }

        @Override
        public void debug(String message, Throwable cause) {
            log.debug(message, cause);
        }

        @Override
        public void info(String message) {
            log.info(message);
        }

        @Override
        public void warn(String message) {
            log.warn(message);
        }

        @Override
        public void error(String message) {
            log.error(message);
        }

        @Override
        public boolean isDebugEnabled() {
            return log.isDebugEnabled();
        }
    }
}
