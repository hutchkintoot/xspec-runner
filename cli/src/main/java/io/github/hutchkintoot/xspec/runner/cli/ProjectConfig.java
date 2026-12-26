package io.github.hutchkintoot.xspec.runner.cli;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * What a project says about itself in {@code .xslt/scenarios.json} or {@code .zed/xslt.json}, the file that
 * xslt-tools and the XSpec language server read too, so that a run and the editor agree. It is searched for as
 * xslt-tools does: from the base folder upwards, the nearest folder that has either wins, and
 * {@code .xslt/scenarios.json} wins within a folder. Relative paths are resolved against that folder.
 *
 * @param file         the file, or {@code null} when the project has none
 * @param tests        the folder searched for XSpec files ({@code tests} in the {@code xspec} object), or {@code null}
 * @param catalogs     XML catalogs ({@code catalogs})
 * @param classpath    jars and class folders of the project's Java extensions ({@code classpath})
 * @param initializers Saxon initializers ({@code initializer})
 */
record ProjectConfig(Path file, Path tests, List<Path> catalogs, List<Path> classpath, List<String> initializers) {

    private static final List<String> NAMES = List.of(".xslt/scenarios.json", ".zed/xslt.json");

    /** @throws IOException when the file cannot be read; the message names it */
    static ProjectConfig find(Path base) throws IOException {
        for (Path dir = base; dir != null; dir = dir.getParent()) {
            for (String name : NAMES) {
                Path file = dir.resolve(name);
                if (Files.isRegularFile(file)) {
                    return load(file, dir);
                }
            }
        }
        return new ProjectConfig(null, null, List.of(), List.of(), List.of());
    }

    private static ProjectConfig load(Path file, Path root) throws IOException {
        try {
            // Gson's parser accepts comments, which these files may have.
            JsonElement json = JsonParser.parseString(Files.readString(file));
            if (!json.isJsonObject()) {
                throw new IllegalArgumentException("not a JSON object");
            }
            JsonObject top = json.getAsJsonObject();
            Path tests = null;
            JsonElement xspec = top.get("xspec");
            if (xspec != null && !xspec.isJsonNull()) {
                if (!xspec.isJsonObject()) {
                    throw new IllegalArgumentException("xspec must be an object");
                }
                List<String> folders = strings(xspec.getAsJsonObject(), "tests");
                if (folders.size() > 1) {
                    throw new IllegalArgumentException("xspec.tests must be one folder");
                }
                tests = folders.isEmpty() ? null : path(root, folders.get(0));
            }
            return new ProjectConfig(file, tests, paths(root, strings(top, "catalogs")),
                    paths(root, strings(top, "classpath")), strings(top, "initializer"));
        } catch (IOException | RuntimeException e) {
            throw new IOException("Cannot read the project settings in " + file + ": " + e.getMessage(), e);
        }
    }

    /** The project's catalogs, or else those in {@code XML_CATALOG_FILES}, separated by {@code ;} or white space. */
    List<Path> catalogs(Map<String, String> env, Path base) {
        String value = env.get("XML_CATALOG_FILES");
        if (!catalogs.isEmpty() || value == null) {
            return catalogs;
        }
        List<Path> out = new ArrayList<>();
        for (String s : value.trim().split("[;\\s]+")) {
            if (s.isEmpty()) {
                continue;
            }
            try {
                out.add(s.startsWith("file:") ? Path.of(URI.create(s)) : base.resolve(s).normalize());
            } catch (RuntimeException e) {
                // Not a file, such as an http: catalog on Windows: other tools may use it, the runner does not.
            }
        }
        return out;
    }

    /** A string, or the strings of a list; blanks are left out. */
    private static List<String> strings(JsonObject object, String key) {
        JsonElement value = object.get(key);
        List<String> out = new ArrayList<>();
        if (value == null || value.isJsonNull()) {
            return out;
        }
        for (JsonElement e : value.isJsonArray() ? value.getAsJsonArray() : List.of(value)) {
            if (!e.isJsonPrimitive() || !e.getAsJsonPrimitive().isString()) {
                throw new IllegalArgumentException(key + " must be a string or a list of strings");
            }
            if (!e.getAsString().isBlank()) {
                out.add(e.getAsString().trim());
            }
        }
        return out;
    }

    private static List<Path> paths(Path root, List<String> values) {
        return values.stream().map(v -> path(root, v)).toList();
    }

    private static Path path(Path root, String value) {
        String v = value.startsWith("~/") ? System.getProperty("user.home") + value.substring(1) : value;
        return root.resolve(v).normalize();
    }
}
