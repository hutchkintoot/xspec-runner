package io.github.hutchkintoot.xspec.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class XSpecDistributionTest {

    @TempDir
    Path dir;

    @Test
    void unpacksAResourceAndStripsTheTopFolder() throws Exception {
        Path zip = zip("compiler v1");
        XSpecDistribution xspec = XSpecDistribution.unpack(zip.toUri().toURL(), "v1", dir.resolve("home"));
        assertEquals("compiler v1", Files.readString(xspec.resolve("src/compiler/compile-xslt-tests.xsl")));
    }

    @Test
    void unpacksAgainOnlyWhenTheStampChanges() throws Exception {
        Path home = dir.resolve("home");
        XSpecDistribution.unpack(zip("one").toUri().toURL(), "same", home);
        Path second = zip("two");
        XSpecDistribution.unpack(second.toUri().toURL(), "same", home);
        assertEquals("one", Files.readString(home.resolve("src/compiler/compile-xslt-tests.xsl")));
        XSpecDistribution.unpack(second.toUri().toURL(), "other", home);
        assertEquals("two", Files.readString(home.resolve("src/compiler/compile-xslt-tests.xsl")));
    }

    @Test
    void existingHomeMustHoldTheCompiler() throws Exception {
        assertThrows(IOException.class, () -> XSpecDistribution.existing(dir));
        Files.createDirectories(dir.resolve("src/compiler"));
        Files.writeString(dir.resolve("src/compiler/compile-xslt-tests.xsl"), "x");
        assertTrue(XSpecDistribution.existing(dir).home().equals(dir));
    }

    private int zips;

    private Path zip(String compiler) throws IOException {
        Path zip = dir.resolve("xspec-" + (zips++) + ".zip");
        try (OutputStream out = Files.newOutputStream(zip); ZipOutputStream z = new ZipOutputStream(out)) {
            z.putNextEntry(new ZipEntry("xspec-9.9/"));
            z.putNextEntry(new ZipEntry("xspec-9.9/src/compiler/compile-xslt-tests.xsl"));
            z.write(compiler.getBytes(StandardCharsets.UTF_8));
            z.closeEntry();
        }
        return zip;
    }
}
