package io.github.hutchkintoot.xspec.runner.cli;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

/**
 * {@code xspec-runner --init}: works out a project's settings from its files, shows them, and writes them to the
 * project file ({@link ProjectConfig}) once the user agrees. Settings that are there already are never changed.
 */
final class ProjectSetup {

    private static final String CATALOG_NS = "urn:oasis:names:tc:entity:xmlns:xml:catalog";
    /** Folders that usually hold all of a project's tests: one found above the tests is taken instead of theirs. */
    private static final Set<String> TEST_FOLDERS = Set.of("xspec", "test", "tests", "spec", "specs");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    private final Path base;
    private final Path home;
    private final Path repository;
    private final BufferedReader in;
    private final PrintWriter out;
    private final boolean yes;

    private final List<Path> specs = new ArrayList<>();
    private final List<Path> poms = new ArrayList<>();
    private final List<Path> catalogFiles = new ArrayList<>();
    private final List<String> notes = new ArrayList<>();

    /**
     * @param base the project folder
     * @param home the user's home folder: paths in it are written with {@code ~/}
     * @param in   where answers are read from; at its end, nothing is written
     * @param yes  do not ask: take the default answers
     */
    ProjectSetup(Path base, Path home, BufferedReader in, PrintWriter out, boolean yes) {
        this.base = base;
        this.home = home;
        this.repository = home.resolve(".m2/repository");
        this.in = in;
        this.out = out;
        this.yes = yes;
    }

    /** @throws IOException when the project cannot be read, or its file cannot be read or written */
    int run() throws IOException {
        ProjectConfig current = ProjectConfig.find(base);
        if (current.file() != null && !current.file().getParent().getParent().equals(base)) {
            throw new IOException("The project settings are in " + current.file() + ", above this folder. Run --init in "
                    + current.file().getParent().getParent() + " instead");
        }
        out.println("Looking at " + base);
        scan();
        out.println("Found " + specs.size() + " XSpec file" + (specs.size() == 1 ? "" : "s") + ".");

        PomSettings pom = pom();
        JsonObject found = new JsonObject();
        Path tests = tests(pom);
        if (tests != null) {
            JsonObject xspec = new JsonObject();
            xspec.addProperty("tests", written(tests));
            found.add("xspec", xspec);
        }
        // The pom that runs the tests knows which catalogs they need, none included.
        addPaths(found, "catalogs", pom != null ? pom.catalogs() : catalogs());
        if (pom != null && !pom.initializers().isEmpty()) {
            addPaths(found, "classpath", pom.classpath());
            JsonArray names = new JsonArray();
            pom.initializers().forEach(names::add);
            found.add("initializer", names);
            notes.add("the initializer is code that every run of the tests runs. The editor runs it only when "
                    + "loadExtensions is on");
        }
        if (pom != null) {
            notes.addAll(pom.notes());
        }

        Path file = current.file() != null ? current.file() : base.resolve(".zed/xslt.json");
        String before = current.file() != null ? Files.readString(file) : null;
        if (before != null) {
            JsonObject there = JsonParser.parseString(before).getAsJsonObject();
            for (String key : List.copyOf(found.keySet())) {
                if (there.has(key)) {
                    if (!there.get(key).equals(found.get(key))) {
                        notes.add("kept as it is in the file: " + key + " (found: " + new GsonBuilder()
                                .disableHtmlEscaping().create().toJson(found.get(key)) + ")");
                    }
                    found.remove(key);
                }
            }
        }
        if (!notes.isEmpty()) {
            out.println();
            out.println("Notes:");
            notes.forEach(n -> out.println("- " + n));
        }
        out.println();
        if (found.size() == 0) {
            out.println(before != null ? file + " needs no additions." : "The defaults fit this project: no project file "
                    + "is needed.");
            return Main.OK;
        }
        String after = before == null ? GSON.toJson(found) + "\n" : merge(before, found);
        out.println((before == null ? "New file " : "To add to ") + file + ":");
        out.println(GSON.toJson(found));
        out.println();
        String answer = ask("Write it? [Y/n] ", "y");
        if (answer == null || !(answer.isEmpty() || answer.toLowerCase(Locale.ROOT).startsWith("y"))) {
            out.println("Nothing was written.");
            return Main.OK;
        }
        Files.createDirectories(file.getParent());
        Files.writeString(file, after);
        out.println("Wrote " + file);
        return Main.OK;
    }

    /** @return the answer, {@code fallback} with {@code --yes}, or {@code null} at the end of the input */
    private String ask(String question, String fallback) throws IOException {
        if (yes) {
            return fallback;
        }
        out.print(question);
        out.flush();
        String line = in.readLine();
        if (line == null) {
            out.println();
        }
        return line == null ? null : line.trim();
    }

    private void scan() throws IOException {
        Files.walkFileTree(base, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                String name = dir.equals(base) ? "" : dir.getFileName().toString();
                return name.startsWith(".") || name.equals("target") || name.equals("node_modules")
                        ? FileVisitResult.SKIP_SUBTREE : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                String name = file.getFileName().toString().toLowerCase(Locale.ROOT);
                if (name.endsWith(".xspec")) {
                    specs.add(file);
                } else if (name.equals("pom.xml")) {
                    poms.add(file);
                } else if (name.endsWith(".xml") && name.contains("catalog")) {
                    catalogFiles.add(file);
                }
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException e) {
                return FileVisitResult.CONTINUE;
            }
        });
        poms.sort(null);
        catalogFiles.sort(null);
    }

    /** The pom that runs the XSpec tests, or {@code null}. */
    private PomSettings pom() throws IOException {
        List<PomSettings> found = new ArrayList<>();
        for (Path pom : poms) {
            PomSettings settings = PomSettings.read(pom, repository);
            if (settings != null) {
                found.add(settings);
            }
        }
        if (found.isEmpty()) {
            return null;
        }
        int chosen = 0;
        if (found.size() > 1) {
            List<Integer> picked = choose("Several poms run XSpec tests. Whose settings should be used?",
                    found.stream().map(PomSettings::file).toList(), false);
            if (picked.isEmpty()) {
                return null;
            }
            chosen = picked.get(0);
        }
        out.println("Using the XSpec plugin's settings in " + written(found.get(chosen).file()) + ".");
        return found.get(chosen);
    }

    /** The test folder to write, or {@code null} when the default finds the tests. */
    private Path tests(PomSettings pom) {
        Path standard = base.resolve("src/test/xspec");
        if (pom != null && pom.tests() != null) {
            return pom.tests().equals(standard) || pom.tests().equals(base) ? null : pom.tests();
        }
        if (specs.isEmpty() || Files.isDirectory(standard)) {
            return null;
        }
        Path common = specs.get(0).getParent();
        for (Path spec : specs) {
            while (!spec.startsWith(common)) {
                common = common.getParent();
            }
        }
        // Tests added beside these later should be found too.
        for (Path dir = common; dir.startsWith(base) && !dir.equals(base); dir = dir.getParent()) {
            if (TEST_FOLDERS.contains(dir.getFileName().toString().toLowerCase(Locale.ROOT))) {
                common = dir;
            }
        }
        if (common.equals(base)) {
            notes.add("the XSpec files are in several folders, so the whole project is searched for them");
            return null;
        }
        return common;
    }

    /** The project's catalogs, without those another one brings in. */
    private List<Path> catalogs() throws IOException {
        List<Path> found = new ArrayList<>();
        Set<Path> included = new HashSet<>();
        for (Path file : catalogFiles) {
            Element root;
            try {
                root = PomSettings.parse(Files.readString(file)).getDocumentElement();
            } catch (IOException e) {
                continue;
            }
            if (!CATALOG_NS.equals(root.getNamespaceURI()) || !"catalog".equals(root.getLocalName())) {
                continue;
            }
            found.add(file);
            for (String name : List.of("nextCatalog", "delegateURI", "delegateSystem", "delegatePublic")) {
                NodeList next = root.getElementsByTagNameNS(CATALOG_NS, name);
                for (int i = 0; i < next.getLength(); i++) {
                    try {
                        Path target = Path.of(file.toUri().resolve(((Element) next.item(i)).getAttribute("catalog")));
                        if (!target.equals(file)) {
                            included.add(target);
                        }
                    } catch (RuntimeException e) {
                        // not a file
                    }
                }
            }
        }
        // Two that name each other would both go: then keep them all, to choose from.
        List<Path> top = found.stream().filter(f -> !included.contains(f)).toList();
        List<Path> candidates = top.isEmpty() ? found : top;
        if (candidates.size() < 2) {
            return candidates;
        }
        return choose("Several XML catalogs were found. Which ones do the tests need?", candidates, true).stream()
                .map(candidates::get).toList();
    }

    /** Asks for some of {@code files} by number; none by default. */
    private List<Integer> choose(String question, List<Path> files, boolean several) throws IOException {
        out.println();
        out.println(question);
        for (int i = 0; i < files.size(); i++) {
            out.println("  " + (i + 1) + "  " + written(files.get(i)));
        }
        while (true) {
            String answer = ask(several ? "Numbers, separated by spaces, or Enter for none: "
                    : "Number, or Enter for none: ", "");
            if (yes) {
                notes.add("none of these was chosen: " + String.join(", ", files.stream().map(this::written).toList()));
            }
            if (answer == null || answer.isEmpty()) {
                return List.of();
            }
            Set<Integer> picked = new LinkedHashSet<>();
            try {
                for (String n : answer.split("[\\s,]+")) {
                    picked.add(Integer.parseInt(n) - 1);
                }
            } catch (NumberFormatException e) {
                picked.add(-1);
            }
            if (picked.stream().allMatch(i -> i >= 0 && i < files.size()) && (several || picked.size() == 1)) {
                return List.copyOf(picked);
            }
            out.println("Give " + (several ? "numbers" : "one number") + " from 1 to " + files.size() + ".");
        }
    }

    private void addPaths(JsonObject target, String key, List<Path> paths) {
        if (!paths.isEmpty()) {
            JsonArray array = new JsonArray();
            paths.forEach(p -> array.add(written(p)));
            target.add(key, array);
        }
    }

    /** The path as it goes in the file: relative to the project, or to the home folder for what is elsewhere. */
    private String written(Path path) {
        String p;
        if (path.startsWith(base)) {
            p = base.relativize(path).toString();
        } else if (path.startsWith(home)) {
            p = "~/" + home.relativize(path);
        } else {
            p = path.toString();
        }
        return p.replace(path.getFileSystem().getSeparator(), "/");
    }

    /**
     * Adds {@code added} at the start of the object in {@code text}, leaving the rest, comments included, as it is.
     *
     * @throws IOException when the result would not be the old settings and the new ones
     */
    static String merge(String text, JsonObject added) throws IOException {
        JsonObject expected = JsonParser.parseString(text).getAsJsonObject().deepCopy();
        String rest = text.substring(objectStart(text) + 1);
        String members = GSON.toJson(added);
        members = members.substring(1, members.lastIndexOf('}')).stripTrailing();
        String merged = text.substring(0, objectStart(text) + 1) + members + (expected.size() == 0 ? "\n" : ",")
                + rest;
        added.entrySet().forEach(e -> expected.add(e.getKey(), e.getValue()));
        JsonElement result;
        try {
            result = JsonParser.parseString(merged);
        } catch (RuntimeException e) {
            result = null;
        }
        if (!expected.equals(result)) {
            throw new IOException("Cannot add to the project file safely. Add this to it by hand:\n"
                    + GSON.toJson(added));
        }
        return merged;
    }

    /** Where the top-level object starts: the first brace outside a comment. */
    private static int objectStart(String text) {
        int i = 0;
        while (text.charAt(i) != '{') {
            if (text.startsWith("//", i) || text.charAt(i) == '#') {
                i = text.indexOf('\n', i);
            } else if (text.startsWith("/*", i)) {
                i = text.indexOf("*/", i) + 1;
            }
            i++;
        }
        return i;
    }
}
