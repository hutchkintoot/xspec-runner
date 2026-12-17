package io.github.hutchkintoot.xspec.runner.coverage;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import io.github.hutchkintoot.xspec.runner.SaxonEnvironment;
import io.github.hutchkintoot.xspec.runner.XSpecDistribution;

class CoverageAggregatorTest {

    @TempDir
    Path dir;

    /** The XSpec end-user zip, whose path the build passes in {@code xspec.zip}. */
    static Path xspecZip() {
        String zip = System.getProperty("xspec.zip");
        if (zip == null || zip.isEmpty() || zip.startsWith("${")) {
            throw new IllegalStateException("The system property xspec.zip does not name the XSpec end-user zip");
        }
        return Path.of(zip);
    }

    @Test
    void malformedUncoveredStylesheetIsReportedOnlyAsAWarning() throws Exception {
        // From before the Saxon configuration is made: its logger keeps the System.err of that moment.
        PrintStream originalErr = System.err;
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        System.setErr(new PrintStream(stderr, true, StandardCharsets.UTF_8));
        List<String> warnings = new ArrayList<>();
        Path broken = dir.resolve("main/broken.xsl");
        CoverageAggregator aggregator;
        try {
            aggregator = aggregateMalformed(broken, warnings);
        } finally {
            System.setErr(originalErr);
        }

        assertEquals("", stderr.toString(StandardCharsets.UTF_8));
        assertEquals(1, warnings.size(), warnings.toString());
        assertTrue(warnings.get(0).startsWith("Could not compute coverage of " + broken), warnings.get(0));
        assertTrue(warnings.get(0).contains("SXXP0003   Error reported by XML parser"), warnings.get(0));
        assertTrue(aggregator.lines().containsKey(broken.toAbsolutePath().normalize()));
    }

    private CoverageAggregator aggregateMalformed(Path broken, List<String> warnings) throws Exception {
        SaxonEnvironment env = new SaxonEnvironment(XSpecDistribution.unpack(xspecZip(), dir.resolve("xspec")),
                new SaxonEnvironment.Settings(false, null, null, null));
        Files.createDirectories(broken.getParent());
        Files.writeString(broken, """
                <xsl:stylesheet version="3.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
                  <xsl:template match="x">
                </xsl:stylesheet>
                """);
        CoverageAggregator aggregator = new CoverageAggregator(env, p -> true, warnings::add);

        aggregator.addUncovered(List.of(broken), Runnable::run);
        return aggregator;
    }
}
