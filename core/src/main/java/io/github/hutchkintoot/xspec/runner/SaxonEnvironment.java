package io.github.hutchkintoot.xspec.runner;

import java.io.IOException;
import java.io.InputStream;
import java.lang.reflect.InvocationTargetException;
import java.net.MalformedURLException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

import javax.xml.transform.TransformerException;
import javax.xml.transform.stream.StreamSource;

import io.github.hutchkintoot.xspec.runner.coverage.NodePositionFunctions;
import net.sf.saxon.lib.CatalogResourceResolver;
import net.sf.saxon.lib.Feature;
import net.sf.saxon.lib.Initializer;
import net.sf.saxon.lib.Logger;
import net.sf.saxon.lib.StandardErrorReporter;
import net.sf.saxon.s9api.Processor;
import net.sf.saxon.s9api.SaxonApiException;
import net.sf.saxon.s9api.XmlProcessingError;
import net.sf.saxon.s9api.Xslt30Transformer;
import net.sf.saxon.s9api.XsltCompiler;
import net.sf.saxon.s9api.XsltExecutable;
import org.xmlresolver.ResolverFeature;

/**
 * The Saxon processor shared by all test runs, and XSpec's own stylesheets compiled once.
 * <p>
 * A {@link Processor} and an {@link XsltExecutable} are safe to share between threads; compilers and
 * transformers are not, and are created per use.
 */
public final class SaxonEnvironment {

    /** XSpec's tool stylesheets, relative to the distribution's home. */
    public enum Tool {
        COMPILE_XSLT_TESTS("src/compiler/compile-xslt-tests.xsl"),
        COMPILE_XQUERY_TESTS("src/compiler/compile-xquery-tests.xsl"),
        FORMAT_REPORT("src/reporter/format-xspec-report.xsl"),
        COVERAGE_REPORT("src/reporter/coverage-report.xsl"),
        SCHEMATRON_QUERY_BINDING("src/schematron/get-query-binding.xsl"),
        SCHEMATRON_TO_XSLT("src/schematron/schut-to-xslt.xsl"),
        SCHEMATRON_TO_XSPEC("src/schematron/schut-to-xspec.xsl"),
        /** The plugin's own stylesheets: given a system id in the distribution so their includes resolve. */
        JUNIT_REPORT("runner/junit-report.xsl"),
        COVERAGE_LINES("runner/coverage-lines.xsl"),
        COVERAGE_REPORT_IN_SCOPE("runner/coverage-report-in-scope.xsl"),
        SOURCE_MAP("runner/source-map.xsl");

        final String path;

        Tool(String path) {
            this.path = path;
        }

        boolean bundled() {
            return path.startsWith("runner/");
        }
    }

    /**
     * How the processor is set up.
     *
     * @param lineNumbering     keep line numbers of source documents (needed for coverage and for the places of test cases)
     * @param catalogs          XML catalog files used to resolve URIs
     * @param initializers      class names of {@link Initializer}s run on the configuration before anything is
     *                          compiled, loaded from {@code classpath} and the runner's own class loader
     * @param configurationFile a Saxon configuration file the processor is built from, or {@code null}
     * @param edition           which Saxon edition to use when there is no configuration file
     * @param licenseFile       the Saxon-PE/EE licence file, or {@code null} for Saxon's own search
     * @param classpath         jars and class folders holding the project's Java extensions; what the runner itself
     *                          has, Saxon above all, is always taken from the runner
     */
    public record Settings(boolean lineNumbering, List<Path> catalogs, List<String> initializers,
            Path configurationFile, Edition edition, Path licenseFile, List<Path> classpath) {

        public Settings(boolean lineNumbering, List<Path> catalogs, List<String> initializers,
                Path configurationFile, Edition edition, Path licenseFile) {
            this(lineNumbering, catalogs, initializers, configurationFile, edition, licenseFile, List.of());
        }

        public Settings(boolean lineNumbering, List<Path> catalogs, List<String> initializers,
                Path configurationFile) {
            this(lineNumbering, catalogs, initializers, configurationFile, Edition.AUTO, null);
        }

        public Settings {
            catalogs = catalogs == null ? List.of() : List.copyOf(catalogs);
            initializers = initializers == null ? List.of() : List.copyOf(initializers);
            edition = edition == null ? Edition.AUTO : edition;
            classpath = classpath == null ? List.of() : List.copyOf(classpath);
        }
    }

    /** Which Saxon edition to create. */
    public enum Edition {
        /** Saxon-PE or Saxon-EE when on the classpath (a licensed configuration), otherwise Saxon-HE. */
        AUTO,
        /** Always Saxon-HE, even when PE or EE is on the classpath. */
        HE;

        /** {@code auto} or {@code HE}, case ignored. */
        public static Edition parse(String value) {
            if (value == null || value.isBlank() || value.trim().equalsIgnoreCase("auto")) {
                return AUTO;
            }
            if (value.trim().equalsIgnoreCase("HE")) {
                return HE;
            }
            throw new IllegalArgumentException("xspec.saxonEdition must be auto or HE, not '" + value + "'");
        }
    }

    private static final String RESOURCE_BASE = "/io/github/hutchkintoot/xspec/runner/";

    private final Processor processor;
    private final XSpecDistribution xspec;
    private final Map<Tool, XsltExecutable> tools = new ConcurrentHashMap<>();

    /**
     * @throws SaxonApiException when the configuration file cannot be read, or an initializer cannot be loaded or
     *                           fails
     */
    public SaxonEnvironment(XSpecDistribution xspec, Settings settings) throws SaxonApiException {
        this.xspec = xspec;
        this.processor = settings.configurationFile() != null
                ? fromConfigurationFile(settings.configurationFile())
                : new Processor(settings.edition() == Edition.AUTO);
        if (settings.licenseFile() != null) {
            processor.setConfigurationProperty(Feature.LICENSE_FILE_LOCATION,
                    settings.licenseFile().toAbsolutePath().toString());
        }
        // x:line-number / x:column-number are needed by XSpec's coverage reporter with Saxon-HE.
        processor.registerExtensionFunction(NodePositionFunctions.lineNumber());
        processor.registerExtensionFunction(NodePositionFunctions.columnNumber());
        if ("HE".equals(processor.getSaxonEdition())) {
            // PE and EE have saxon:timestamp() built in; XSpec needs it to time scenarios.
            processor.registerExtensionFunction(new TimestampFunction());
        }
        if (settings.lineNumbering()) {
            processor.setConfigurationProperty(Feature.LINE_NUMBERING, true);
        }
        if (!settings.catalogs().isEmpty()) {
            List<String> files = new ArrayList<>();
            for (Path c : settings.catalogs()) {
                files.add(c.toAbsolutePath().toUri().toString());
            }
            CatalogResourceResolver resolver = new CatalogResourceResolver();
            resolver.setFeature(ResolverFeature.CATALOG_FILES, files);
            processor.setConfigurationProperty(Feature.RESOURCE_RESOLVER, resolver);
        }
        // Saxon's default error reporter writes to System.err, out of reach of the runner's log: a malformed document
        // that a test or coverage reads (doc(), a document builder) would be reported there and again by the runner.
        // Every reporter Saxon makes by default is silent instead; the error still reaches the runner as the
        // exception that ends the work. Set before the initializers, so that one can still choose otherwise.
        processor.getUnderlyingConfiguration().setErrorReporterFactory(config -> new SilentErrorReporter(w -> { }));
        ClassLoader loader = SaxonEnvironment.class.getClassLoader();
        if (!settings.classpath().isEmpty()) {
            loader = extensionLoader(settings.classpath(), loader);
            // Classes that Saxon itself loads by name, now or during a run, are found there too.
            processor.getUnderlyingConfiguration().getDynamicLoader().setClassLoader(loader);
        }
        for (String initializer : settings.initializers()) {
            initialize(initializer.trim(), loader, settings.classpath());
        }
    }

    /** Stays open as long as the processor is used: extension functions load classes while tests run. */
    private static ClassLoader extensionLoader(List<Path> classpath, ClassLoader parent) throws SaxonApiException {
        List<URL> urls = new ArrayList<>();
        for (Path entry : classpath) {
            if (!Files.exists(entry)) {
                throw new SaxonApiException("Class path entry not found: " + entry);
            }
            try {
                urls.add(entry.toUri().toURL());
            } catch (MalformedURLException e) {
                throw new SaxonApiException("Bad class path entry: " + entry, e);
            }
        }
        return new URLClassLoader("xspec-extensions", urls.toArray(URL[]::new), parent);
    }

    private static Processor fromConfigurationFile(Path file) throws SaxonApiException {
        try {
            return new Processor(new StreamSource(file.toFile()));
        } catch (RuntimeException e) {
            // e.g. a feature that needs a licensed edition
            throw new SaxonApiException("Cannot use the Saxon configuration file " + file + ": " + e.getMessage(), e);
        }
    }

    /** Runs one initializer, like Saxon's {@code -init:} option. */
    private void initialize(String className, ClassLoader loader, List<Path> classpath) throws SaxonApiException {
        Class<?> type;
        try {
            type = Class.forName(className, true, loader);
        } catch (ClassNotFoundException | LinkageError e) {
            throw new SaxonApiException("Cannot load the Saxon initializer " + className + (classpath.isEmpty()
                    ? "; add the library that holds it to the plugin's dependencies"
                    : " from the class path " + classpath), e);
        }
        if (!Initializer.class.isAssignableFrom(type)) {
            throw new SaxonApiException("The Saxon initializer " + className + " does not implement "
                    + Initializer.class.getName());
        }
        try {
            Initializer instance = (Initializer) type.getDeclaredConstructor().newInstance();
            instance.initialize(processor.getUnderlyingConfiguration());
        } catch (ReflectiveOperationException | TransformerException | RuntimeException e) {
            Throwable cause = e instanceof InvocationTargetException ite && ite.getCause() != null
                    ? ite.getCause() : e;
            throw new SaxonApiException("The Saxon initializer " + className + " failed: " + cause, cause);
        }
    }

    /** For example {@code Saxon-PE 13.1}. */
    public String describe() {
        return "Saxon-" + processor.getSaxonEdition() + " " + processor.getSaxonProductVersion();
    }

    public Processor processor() {
        return processor;
    }

    public XSpecDistribution xspec() {
        return xspec;
    }

    /** A fresh compiler; compilers are not thread-safe. */
    public XsltCompiler newCompiler() {
        return processor.newXsltCompiler();
    }

    /**
     * A fresh transformer for {@code tool}, whose warnings go to {@code warnings} instead of {@code System.err}.
     */
    public Xslt30Transformer load(Tool tool, Consumer<XmlProcessingError> warnings) throws SaxonApiException {
        Xslt30Transformer transformer = tool(tool).load30();
        transformer.setErrorReporter(new SilentErrorReporter(warnings));
        return transformer;
    }

    /**
     * Saxon's standard error reporter, which writes nothing: warnings go to {@code warnings}, and errors are
     * dropped, as they also reach the caller as an exception. It stays a {@link StandardErrorReporter} because
     * Saxon then words a parse error as {@code SXXP0003 Error reported by XML parser: ...} instead of the raw SAX
     * exception. A reporter records the latest error, so make one per transformer, query or parse.
     */
    public static final class SilentErrorReporter extends StandardErrorReporter {

        private final Consumer<XmlProcessingError> warnings;

        public SilentErrorReporter(Consumer<XmlProcessingError> warnings) {
            this.warnings = warnings;
            setLogger(new Logger() {
                @Override
                public void println(String message, int severity) {
                }
            });
        }

        @Override
        public void report(XmlProcessingError error) {
            if (error.isWarning()) {
                warnings.accept(error);
            }
            super.report(error);
        }
    }

    /** The compiled tool stylesheet, compiled on first use and then shared. */
    public XsltExecutable tool(Tool tool) throws SaxonApiException {
        XsltExecutable executable = tools.get(tool);
        if (executable != null) {
            return executable;
        }
        synchronized (tools) {
            executable = tools.get(tool);
            if (executable == null) {
                executable = compileTool(tool);
                tools.put(tool, executable);
            }
            return executable;
        }
    }

    private XsltExecutable compileTool(Tool tool) throws SaxonApiException {
        XsltCompiler compiler = newCompiler();
        StringBuilder errors = new StringBuilder();
        compiler.setErrorReporter(e -> {
            if (!e.isWarning()) {
                errors.append(System.lineSeparator()).append(e.getMessage());
            }
        });
        try {
            return compileTool(tool, compiler);
        } catch (SaxonApiException e) {
            throw errors.isEmpty() ? e : new SaxonApiException("Cannot compile " + tool.path + ":" + errors, e);
        }
    }

    private XsltExecutable compileTool(Tool tool, XsltCompiler compiler) throws SaxonApiException {
        Path location = xspec.resolve(tool.path);
        if (!tool.bundled()) {
            return compiler.compile(new StreamSource(location.toFile()));
        }
        String resource = RESOURCE_BASE + tool.path.substring("runner/".length());
        URL url = SaxonEnvironment.class.getResource(resource);
        if (url == null) {
            throw new IllegalStateException("Missing resource " + resource);
        }
        try (InputStream in = url.openStream()) {
            // The system id places the stylesheet beside XSpec's src folder, so that
            // <xsl:include href="../src/..."/> resolves to the unpacked distribution.
            return compiler.compile(new StreamSource(in, location.toUri().toString()));
        } catch (IOException e) {
            throw new SaxonApiException(e);
        }
    }
}
