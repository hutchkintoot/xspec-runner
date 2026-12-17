package io.github.hutchkintoot.xspec.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import javax.xml.transform.stream.StreamSource;

import net.sf.saxon.lib.Feature;
import net.sf.saxon.s9api.SaxonApiException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SaxonEnvironmentTest {

    private static final String CALLS_GREETING = "<xsl:stylesheet version='3.0' "
            + "xmlns:xsl='http://www.w3.org/1999/XSL/Transform' xmlns:t='urn:test'>"
            + "<xsl:template name='xsl:initial-template'><xsl:sequence select='t:greeting()'/></xsl:template>"
            + "</xsl:stylesheet>";

    private static SaxonEnvironment withInitializers(String... classNames) throws SaxonApiException {
        return new SaxonEnvironment(null, new SaxonEnvironment.Settings(false, null, List.of(classNames), null));
    }

    @Test
    void initializerRegistersExtensionFunctions() throws SaxonApiException {
        SaxonEnvironment env = withInitializers(" " + GreetingInitializer.class.getName() + " ");
        var result = env.newCompiler().compile(new StreamSource(new StringReader(CALLS_GREETING)))
                .load30().callTemplate(null);
        assertEquals("hello from an initializer", result.itemAt(0).getStringValue());
    }

    @Test
    void malformedDocumentIsReportedOnlyByTheException() throws Exception {
        PrintStream originalErr = System.err;
        ByteArrayOutputStream stderr = new ByteArrayOutputStream();
        System.setErr(new PrintStream(stderr, true, StandardCharsets.UTF_8));
        SaxonApiException e;
        try {
            SaxonEnvironment env = withInitializers();
            e = assertThrows(SaxonApiException.class, () -> env.processor().newDocumentBuilder()
                    .build(new StreamSource(new StringReader("<a><b></a>"), "urn:malformed")));
        } finally {
            System.setErr(originalErr);
        }
        assertEquals("", stderr.toString(StandardCharsets.UTF_8));
        assertTrue(e.getMessage().contains("Error reported by XML parser"), e.getMessage());
    }

    @Test
    void missingInitializer() {
        var e = assertThrows(SaxonApiException.class, () -> withInitializers("org.example.Missing"));
        assertTrue(e.getMessage().contains("Cannot load the Saxon initializer org.example.Missing"), e.getMessage());
    }

    @Test
    void classThatIsNotAnInitializer() {
        var e = assertThrows(SaxonApiException.class, () -> withInitializers("java.lang.String"));
        assertTrue(e.getMessage().contains("does not implement net.sf.saxon.lib.Initializer"), e.getMessage());
    }

    @Test
    void configurationFile(@TempDir Path dir) throws Exception {
        Path config = dir.resolve("saxon-config.xml");
        Files.writeString(config, "<configuration xmlns='http://saxon.sf.net/ns/configuration' edition='HE'>"
                + "<global lineNumbering='true'/></configuration>");
        SaxonEnvironment env = new SaxonEnvironment(null, new SaxonEnvironment.Settings(false, null,
                List.of(GreetingInitializer.class.getName()), config));
        assertTrue(env.processor().getConfigurationProperty(Feature.LINE_NUMBERING));
        // the plugin's own settings still apply on top of the file
        var result = env.newCompiler().compile(new StreamSource(new StringReader(CALLS_GREETING)))
                .load30().callTemplate(null);
        assertEquals("hello from an initializer", result.itemAt(0).getStringValue());
    }

    @Test
    void edition() throws SaxonApiException {
        for (var edition : SaxonEnvironment.Edition.values()) {
            // only Saxon-HE is on the test classpath: auto falls back to it
            var env = new SaxonEnvironment(null, new SaxonEnvironment.Settings(false, null, null, null, edition, null));
            assertEquals("HE", env.processor().getSaxonEdition());
            // the plugin supports Saxon 12 and 13; CI runs the tests on both
            assertTrue(env.describe().matches("Saxon-HE 1[23]\\..*"), env.describe());
        }
        assertEquals(SaxonEnvironment.Edition.AUTO, SaxonEnvironment.Edition.parse(null));
        assertEquals(SaxonEnvironment.Edition.AUTO, SaxonEnvironment.Edition.parse("Auto"));
        assertEquals(SaxonEnvironment.Edition.HE, SaxonEnvironment.Edition.parse("he"));
        assertThrows(IllegalArgumentException.class, () -> SaxonEnvironment.Edition.parse("EE"));
    }
}
