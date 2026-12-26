package io.github.hutchkintoot.xspec.runner;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileSystems;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Predicate;

/**
 * Finds XSpec files below a directory and gives each one an id that is unique within the run.
 */
public final class TestDiscovery {

    private TestDiscovery() {
    }

    /**
     * @param baseDir   the test source directory
     * @param includes  glob patterns relative to {@code baseDir}, e.g. {@code **}{@code /*.xspec}
     * @param excludes  glob patterns relative to {@code baseDir}
     * @param filters   optional {@code -Dxspec.test} patterns; a file is kept if it matches any of them
     * @param warnings  receives a message for every id that had to be disambiguated
     * @return the tests, sorted by relative path
     */
    public static List<XSpecTest> discover(Path baseDir, Collection<String> includes, Collection<String> excludes,
            Collection<String> filters, Consumer<String> warnings) throws IOException {
        return discover(baseDir, includes, excludes, filters, List.of(), warnings);
    }

    /**
     * Like {@link #discover(Path, Collection, Collection, Collection, Consumer)}, but when {@code files} is not
     * empty only those files are taken, whatever {@code includes} and {@code excludes} say, and the folder is not
     * searched. They must lie below {@code baseDir}; {@code filters} still apply.
     *
     * @throws IllegalArgumentException when one of {@code files} is not below {@code baseDir}
     */
    public static List<XSpecTest> discover(Path baseDir, Collection<String> includes, Collection<String> excludes,
            Collection<String> filters, Collection<Path> files, Consumer<String> warnings) throws IOException {
        return discover(baseDir, includes, excludes, filters, files, dir -> false, false, warnings);
    }

    /**
     * Like {@link #discover(Path, Collection, Collection, Collection, Collection, Consumer)}, without entering the
     * folders below {@code baseDir} that {@code skip} accepts. {@code baseDir} itself is always searched.
     *
     * @param skipUnreadable pass over what cannot be read, instead of failing
     */
    static List<XSpecTest> discover(Path baseDir, Collection<String> includes, Collection<String> excludes,
            Collection<String> filters, Collection<Path> files, Predicate<Path> skip,
            boolean skipUnreadable, Consumer<String> warnings) throws IOException {
        List<PathMatcher> filter = filterGlobs(filters);
        List<String> relativePaths;
        if (files != null && !files.isEmpty()) {
            Path base = baseDir.toAbsolutePath().normalize();
            List<String> named = new ArrayList<>();
            for (Path file : files) {
                Path f = file.toAbsolutePath().normalize();
                if (!f.startsWith(base) || f.equals(base)) {
                    throw new IllegalArgumentException(file + " is not in the test folder " + base);
                }
                named.add(toSlashPath(base.relativize(f)));
            }
            relativePaths = named.stream()
                    .filter(rel -> filter.isEmpty() || matchesAny(filter, rel))
                    .distinct()
                    .sorted()
                    .toList();
        } else {
            if (!Files.isDirectory(baseDir)) {
                return List.of();
            }
            List<PathMatcher> include = globs(includes);
            List<PathMatcher> exclude = globs(excludes);
            relativePaths = walk(baseDir, skip, skipUnreadable).stream()
                    .filter(Files::isRegularFile)
                    .map(p -> toSlashPath(baseDir.relativize(p)))
                    .filter(rel -> matchesAny(include, rel) && !matchesAny(exclude, rel))
                    .filter(rel -> filter.isEmpty() || matchesAny(filter, rel))
                    .sorted()
                    .toList();
        }

        Map<String, List<String>> byId = new HashMap<>();
        for (String rel : relativePaths) {
            byId.computeIfAbsent(idFor(rel), k -> new ArrayList<>()).add(rel);
        }
        List<XSpecTest> tests = new ArrayList<>(relativePaths.size());
        for (String rel : relativePaths) {
            String id = idFor(rel);
            if (byId.get(id).size() > 1) {
                String unique = id + "-" + shortHash(rel);
                warnings.accept("Test id '" + id + "' is shared by " + byId.get(id)
                        + "; using '" + unique + "' for " + rel);
                id = unique;
            }
            tests.add(new XSpecTest(baseDir.resolve(rel).toAbsolutePath().normalize(), rel, id));
        }
        return tests;
    }

    private static List<Path> walk(Path baseDir, Predicate<Path> skip, boolean skipUnreadable) throws IOException {
        List<Path> found = new ArrayList<>();
        Files.walkFileTree(baseDir, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
                return !dir.equals(baseDir) && skip.test(dir) ? FileVisitResult.SKIP_SUBTREE
                        : FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
                found.add(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult visitFileFailed(Path file, IOException e) throws IOException {
                if (!skipUnreadable) {
                    throw e;
                }
                return FileVisitResult.CONTINUE;
            }
        });
        return found;
    }

    /**
     * Derives a dotted id from a relative path: directories become dot-separated segments, the extension is
     * dropped, and characters that would make the id ambiguous or awkward in a file name become {@code _}.
     * <p>
     * {@code orders/v2/transform.xspec} gives {@code orders.v2.transform}.
     */
    public static String idFor(String relativePath) {
        String withoutExtension = relativePath;
        int slash = relativePath.lastIndexOf('/');
        int dot = relativePath.lastIndexOf('.');
        if (dot > slash) {
            withoutExtension = relativePath.substring(0, dot);
        }
        StringBuilder id = new StringBuilder();
        for (String segment : withoutExtension.split("/")) {
            if (segment.isEmpty()) {
                continue;
            }
            if (!id.isEmpty()) {
                id.append('.');
            }
            id.append(segment.replaceAll("[^A-Za-z0-9_\\-]", "_"));
        }
        return id.toString();
    }

    static String shortHash(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest, 0, 4);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static String toSlashPath(Path path) {
        return path.toString().replace(path.getFileSystem().getSeparator(), "/");
    }

    /** Compiles glob patterns; a pattern starting with {@code **}{@code /} also matches at the top level. */
    static List<PathMatcher> globs(Collection<String> patterns) {
        List<PathMatcher> matchers = new ArrayList<>();
        if (patterns == null) {
            return matchers;
        }
        for (String pattern : patterns) {
            if (pattern == null || pattern.isBlank()) {
                continue;
            }
            String p = pattern.trim().replace('\\', '/');
            matchers.add(glob(p));
            if (p.startsWith("**/")) {
                matchers.add(glob(p.substring(3)));
            }
        }
        return matchers;
    }

    /**
     * Patterns given with {@code -Dxspec.test}: a plain name such as {@code transform} or {@code transform.xspec}
     * matches that file in any folder; anything containing {@code /} or a wildcard is a glob on the relative path.
     */
    static List<PathMatcher> filterGlobs(Collection<String> filters) {
        List<String> patterns = new ArrayList<>();
        if (filters != null) {
            for (String f : filters) {
                if (f == null || f.isBlank()) {
                    continue;
                }
                String p = f.trim().replace('\\', '/');
                patterns.add(p);
                if (!p.startsWith("**/")) {
                    patterns.add("**/" + p);
                }
                if (!p.endsWith(".xspec") && !p.endsWith("*")) {
                    patterns.add(p + ".xspec");
                    patterns.add("**/" + p + ".xspec");
                }
            }
        }
        return globs(patterns);
    }

    private static PathMatcher glob(String pattern) {
        return FileSystems.getDefault().getPathMatcher("glob:" + pattern);
    }

    private static boolean matchesAny(List<PathMatcher> matchers, String relativePath) {
        Path p = Path.of(relativePath);
        for (PathMatcher m : matchers) {
            if (m.matches(p)) {
                return true;
            }
        }
        return false;
    }
}
