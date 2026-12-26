package io.github.hutchkintoot.xspec.runner.cli;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;

/**
 * How a pom configures xspec-runner-maven-plugin, as far as the file itself says: parent poms and profiles are not
 * read, and Maven is not run. What cannot be worked out is told in {@code notes} rather than guessed.
 *
 * @param file         the pom
 * @param tests        the test folder
 * @param catalogs     XML catalogs
 * @param initializers Saxon initializers
 * @param classpath    with initializers, the jars of the plugin's dependencies found in the local Maven repository
 * @param notes        what the pom has that is not in the other fields
 */
record PomSettings(Path file, Path tests, List<Path> catalogs, List<String> initializers, List<Path> classpath,
        List<String> notes) {

    private static final String PLUGIN = "xspec-runner-maven-plugin";
    private static final Pattern PROPERTY = Pattern.compile("\\$\\{([^}]+)}");
    /** Parameters that say what a project is like and have no place in the project file. */
    private static final Set<String> NOT_CARRIED = Set.of("includes", "excludes", "coverage",
            "coverageSourceDirectories", "coverageIncludes", "coverageExcludes", "configurationFile",
            "licenseFileLocation", "reportsDirectory", "workDirectory");
    /** What the runner brings itself. */
    private static final Set<String> OWN_GROUPS = Set.of("net.sf.saxon", "com.saxonica", "io.xspec",
            "org.xmlresolver", "io.github.hutchkintoot");

    /** @return the settings, or {@code null} when the pom does not use the plugin or cannot be read */
    static PomSettings read(Path pom, Path repository) {
        try {
            String text = Files.readString(pom);
            if (!text.contains(PLUGIN)) {
                return null;
            }
            Element project = parse(text).getDocumentElement();
            Element build = child(project, "build");
            Element plugin = plugin(build);
            if (plugin == null) {
                plugin = plugin(child(build, "pluginManagement"));
            }
            return plugin == null ? null : new Reader(pom, project, repository).read(plugin);
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    private static Element plugin(Element parent) {
        for (Element plugin : children(child(parent, "plugins"))) {
            if (PLUGIN.equals(text(plugin, "artifactId"))) {
                return plugin;
            }
        }
        return null;
    }

    private static final class Reader {
        private final Path pom;
        private final Path repository;
        private final Map<String, String> properties;
        private final List<String> notes = new ArrayList<>();

        Reader(Path pom, Element project, Path repository) {
            this.pom = pom;
            this.repository = repository;
            this.properties = properties(project);
            String dir = pom.getParent().toString();
            properties.put("project.basedir", dir);
            properties.put("basedir", dir);
            properties.putIfAbsent("project.build.directory", pom.resolveSibling("target").toString());
            properties.put("user.home", System.getProperty("user.home"));
        }

        PomSettings read(Element plugin) {
            // The plugin's own configuration, which the executions' override.
            Map<String, List<String>> values = new LinkedHashMap<>();
            Set<String> left = new TreeSet<>();
            for (String name : List.of("testSourceDirectory", "catalogs", "initializers")) {
                String property = properties.get("xspec." + name);
                if (property != null) {
                    values.put(name, List.of(property.split(",")));
                }
            }
            for (String name : NOT_CARRIED) {
                if (properties.containsKey("xspec." + name)) {
                    left.add(name);
                }
            }
            List<Element> configurations = new ArrayList<>();
            configurations.add(child(plugin, "configuration"));
            for (Element execution : children(child(plugin, "executions"))) {
                configurations.add(child(execution, "configuration"));
            }
            for (Element configuration : configurations) {
                for (Element e : children(configuration)) {
                    List<Element> items = children(e);
                    values.put(e.getLocalName(), items.isEmpty() ? List.of(e.getTextContent().split(","))
                            : items.stream().map(Element::getTextContent).toList());
                    if (NOT_CARRIED.contains(e.getLocalName())) {
                        left.add(e.getLocalName());
                    }
                }
            }

            List<Path> tests = paths(values.getOrDefault("testSourceDirectory", List.of()));
            Path testDir = tests.isEmpty() ? pom.resolveSibling("src/test/xspec") : tests.get(0);
            List<Path> catalogs = paths(values.getOrDefault("catalogs", List.of()));
            List<String> initializers = resolved(values.getOrDefault("initializers", List.of()));
            List<Element> dependencies = children(child(plugin, "dependencies"));
            List<Path> classpath = initializers.isEmpty() ? List.of() : jars(dependencies);
            for (Element d : dependencies) {
                String artifact = String.valueOf(text(d, "artifactId"));
                if (artifact.equals("Saxon-PE") || artifact.equals("Saxon-EE")) {
                    notes.add("the pom runs the tests with " + artifact + ", xspec-runner with Saxon-HE unless its lib "
                            + "folder has the " + artifact + " jar: tests that need " + artifact + " will fail");
                }
            }
            if (!left.isEmpty()) {
                notes.add("not carried over, as the project file has no place for them: " + String.join(", ", left)
                        + " (most have an option, see xspec-runner --help)");
            }
            return new PomSettings(pom, Files.isDirectory(testDir) ? testDir : null, catalogs, initializers, classpath,
                    List.copyOf(notes));
        }

        private List<Path> paths(List<String> values) {
            return resolved(values).stream().map(v -> pom.getParent().resolve(v).normalize()).toList();
        }

        private List<String> resolved(List<String> values) {
            List<String> out = new ArrayList<>();
            for (String value : values) {
                String v = value.trim();
                if (v.isEmpty()) {
                    continue;
                }
                String r = interpolate(v, properties);
                if (r == null) {
                    notes.add("left out, as a parent pom, a profile or the command line sets it: " + v);
                } else {
                    out.add(r);
                }
            }
            return out;
        }

        /** The dependencies' jars and those they need, nearest first; as Maven, the first version met is taken. */
        private List<Path> jars(List<Element> direct) {
            record Artifact(String group, String name, String version) {}
            List<Path> jars = new ArrayList<>();
            List<String> missing = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            Deque<Map.Entry<Element, Map<String, String>>> queue = new ArrayDeque<>();
            direct.forEach(d -> queue.add(Map.entry(d, properties)));
            while (!queue.isEmpty()) {
                var next = queue.remove();
                Element d = next.getKey();
                String type = text(d, "type");
                String scope = text(d, "scope");
                if ((type != null && !type.equals("jar")) || text(d, "classifier") != null
                        || "true".equals(text(d, "optional"))
                        || (scope != null && !scope.equals("compile") && !scope.equals("runtime"))) {
                    continue;
                }
                Artifact a = new Artifact(interpolate(text(d, "groupId"), next.getValue()),
                        interpolate(text(d, "artifactId"), next.getValue()),
                        interpolate(text(d, "version"), next.getValue()));
                if (a.group() == null || a.name() == null || OWN_GROUPS.contains(a.group())
                        || !seen.add(a.group() + ":" + a.name())) {
                    continue;
                }
                Path folder = a.version() == null ? null
                        : repository.resolve(a.group().replace('.', '/')).resolve(a.name()).resolve(a.version());
                Path jar = folder == null ? null : folder.resolve(a.name() + "-" + a.version() + ".jar");
                if (jar == null || !Files.isRegularFile(jar)) {
                    missing.add(a.group() + ":" + a.name() + (a.version() == null ? "" : ":" + a.version()));
                    continue;
                }
                jars.add(jar);
                try {
                    Element project = parse(Files.readString(folder.resolve(a.name() + "-" + a.version() + ".pom")))
                            .getDocumentElement();
                    Map<String, String> theirs = properties(project);
                    children(child(project, "dependencies")).forEach(t -> queue.add(Map.entry(t, theirs)));
                } catch (IOException | RuntimeException e) {
                    // Without its pom, only the jar itself.
                }
            }
            if (!missing.isEmpty()) {
                notes.add("not found in " + repository + ", so not in the class path: " + String.join(", ", missing));
            }
            return jars;
        }
    }

    private static Map<String, String> properties(Element project) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Element p : children(child(project, "properties"))) {
            out.put(p.getLocalName(), p.getTextContent().trim());
        }
        for (String name : List.of("groupId", "version")) {
            String value = text(project, name) != null ? text(project, name) : text(child(project, "parent"), name);
            if (value != null) {
                out.put("project." + name, value);
            }
        }
        return out;
    }

    /** {@code value} with its properties filled in, or {@code null} when one is unknown. */
    private static String interpolate(String value, Map<String, String> properties) {
        String v = value;
        for (int i = 0; v != null && i < 20; i++) {
            Matcher m = PROPERTY.matcher(v);
            if (!m.find()) {
                return v;
            }
            String p = properties.get(m.group(1));
            v = p == null ? null : v.substring(0, m.start()) + p + v.substring(m.end());
        }
        return null;
    }

    /** Parses without reading anything else: no DTDs, no external entities. */
    static Document parse(String xml) throws IOException {
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setNamespaceAware(true);
            factory.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
            factory.setFeature("http://xml.org/sax/features/external-general-entities", false);
            factory.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            DocumentBuilder builder = factory.newDocumentBuilder();
            builder.setErrorHandler(null);
            return builder.parse(new InputSource(new StringReader(xml.startsWith("\uFEFF") ? xml.substring(1) : xml)));
        } catch (javax.xml.parsers.ParserConfigurationException | org.xml.sax.SAXException e) {
            throw new IOException(e.getMessage(), e);
        }
    }

    private static Element child(Element parent, String name) {
        for (Element e : children(parent)) {
            if (name.equals(e.getLocalName())) {
                return e;
            }
        }
        return null;
    }

    private static List<Element> children(Element parent) {
        List<Element> out = new ArrayList<>();
        for (Node n = parent == null ? null : parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e) {
                out.add(e);
            }
        }
        return out;
    }

    private static String text(Element parent, String name) {
        Element e = child(parent, name);
        return e == null ? null : e.getTextContent().trim();
    }
}
