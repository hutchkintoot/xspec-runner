package io.github.hutchkintoot.xspec.runner;

import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * The unpacked XSpec end-user distribution ({@code io.xspec:xspec:<version>:zip:enduser-files}).
 * <p>
 * The zip has a single top-level folder ({@code xspec-<version>/}); it is stripped while unpacking, so that
 * {@link #home()} always contains {@code src/}, {@code lib/} and so on, whatever the version.
 */
public final class XSpecDistribution {

    private static final String MARKER = ".unpacked-from";

    private final Path home;

    private XSpecDistribution(Path home) {
        this.home = home;
    }

    public Path home() {
        return home;
    }

    /** XSpec's own stylesheets: compiled tests whose modules lie below this folder are not counted for coverage. */
    public Path srcDir() {
        return home.resolve("src");
    }

    public Path resolve(String relative) {
        return home.resolve(relative);
    }

    /**
     * Unpacks {@code zip} into {@code targetDir}, unless it has already been unpacked from the same file.
     */
    public static XSpecDistribution unpack(Path zip, Path targetDir) throws IOException {
        String stamp = zip.toAbsolutePath() + "|" + Files.size(zip) + "|" + Files.getLastModifiedTime(zip).toMillis();
        return unpack(() -> Files.newInputStream(zip), zip.toString(), stamp, targetDir);
    }

    /**
     * Unpacks the zip at {@code resource} (such as one bundled in a jar) into {@code targetDir}, unless it has
     * already been unpacked with the same {@code stamp}.
     */
    public static XSpecDistribution unpack(URL resource, String stamp, Path targetDir) throws IOException {
        return unpack(resource::openStream, resource.toString(), stamp, targetDir);
    }

    /** An XSpec distribution already unpacked in {@code home}, used where it is. */
    public static XSpecDistribution existing(Path home) throws IOException {
        if (!Files.isRegularFile(home.resolve(COMPILER))) {
            throw new IOException(home + " is not an XSpec distribution (no " + COMPILER + ")");
        }
        return new XSpecDistribution(home);
    }

    /** Whether {@code dir} is the work folder of a run, this one or another: XSpec is unpacked in its {@code home}. */
    static boolean isWorkFolder(Path dir) {
        return Files.isRegularFile(dir.resolve("home").resolve(MARKER));
    }

    private static final String COMPILER = "src/compiler/compile-xslt-tests.xsl";

    private interface Opener {
        InputStream open() throws IOException;
    }

    private static synchronized XSpecDistribution unpack(Opener zip, String name, String stamp, Path targetDir)
            throws IOException {
        Path marker = targetDir.resolve(MARKER);
        if (Files.isRegularFile(marker)
                && Files.readString(marker, StandardCharsets.UTF_8).equals(stamp)
                && Files.isDirectory(targetDir.resolve("src"))) {
            return new XSpecDistribution(targetDir);
        }
        deleteRecursively(targetDir);
        Files.createDirectories(targetDir);
        Path root = targetDir.toAbsolutePath().normalize();
        try (ZipInputStream in = new ZipInputStream(zip.open())) {
            for (ZipEntry entry = in.getNextEntry(); entry != null; entry = in.getNextEntry()) {
                String entryName = entry.getName();
                int firstSlash = entryName.indexOf('/');
                if (firstSlash < 0 || firstSlash == entryName.length() - 1) {
                    continue; // the top-level folder itself
                }
                Path out = root.resolve(entryName.substring(firstSlash + 1)).normalize();
                if (!out.startsWith(root)) {
                    throw new IOException("Zip entry outside the target folder: " + entryName);
                }
                if (entry.isDirectory()) {
                    Files.createDirectories(out);
                } else {
                    Files.createDirectories(out.getParent());
                    Files.copy(in, out, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
        if (!Files.isRegularFile(targetDir.resolve(COMPILER))) {
            throw new IOException(name + " does not look like an XSpec end-user distribution");
        }
        Files.writeString(marker, stamp, StandardCharsets.UTF_8);
        return new XSpecDistribution(targetDir);
    }

    private static void deleteRecursively(Path dir) throws IOException {
        if (!Files.exists(dir)) {
            return;
        }
        try (var paths = Files.walk(dir)) {
            for (Path p : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.delete(p);
            }
        }
    }
}
