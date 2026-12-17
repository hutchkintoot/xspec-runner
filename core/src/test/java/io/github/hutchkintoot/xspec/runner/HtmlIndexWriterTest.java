package io.github.hutchkintoot.xspec.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import io.github.hutchkintoot.xspec.runner.coverage.CoberturaWriter;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HtmlIndexWriterTest {

    @TempDir
    Path dir;

    private XSpecTest test(String relativePath) {
        String id = relativePath.substring(0, relativePath.lastIndexOf('.')).replace('/', '.');
        return new XSpecTest(dir.resolve("src/test/xspec").resolve(relativePath), relativePath, id);
    }

    @Test
    void listsEveryFileAndLinksToReportsThatExist() throws Exception {
        Path html = dir.resolve("html");
        Files.createDirectories(html.resolve("orders/v2"));
        Files.writeString(html.resolve("orders/v2/transform.html"), "");
        Files.writeString(html.resolve("orders/v2/transform-coverage.html"), "");
        Files.createDirectories(html.resolve("my dir"));
        Files.writeString(html.resolve("my dir/a&b.html"), "");
        Files.writeString(html.resolve("broken.html"), ""); // left over from an earlier run

        List<TestResult> results = List.of(
                new TestResult(test("broken.xspec"), 1, 0, 1, 0, 0.1, "Static error <here>\nline 2", "", null,
                        null, false),
                new TestResult(test("my dir/a&b.xspec"), 2, 0, 0, 1, 0.2, null, "", null, null, false),
                new TestResult(test("orders/v2/transform.xspec"), 3, 1, 0, 0, 0.3, null, "",
                        dir.resolve("trace.xml"), null, false),
                TestResult.unsupported(test("pipeline.xspec"), "XProc XSpec tests are not supported"),
                TestResult.skippedAfterFailure(test("z.xspec"), "Not run: fail-fast"));

        Path index = HtmlIndexWriter.write(html, dir, results, new CoberturaWriter.Summary(10, 7), 1.5);
        assertEquals(html.resolve("index.html"), index);
        String s = Files.readString(index);

        assertTrue(s.contains("<a href=\"orders/v2/transform.html\">orders/v2/transform.xspec</a>"), s);
        assertTrue(s.contains("<a href=\"orders/v2/transform-coverage.html\">coverage</a>"), s);
        assertTrue(s.contains("<a href=\"my%20dir/a&amp;b.html\">my dir/a&amp;b.xspec</a>"), s);
        assertFalse(s.contains("href=\"broken.html\""), "no link to a stale report: " + s);
        assertTrue(s.contains("Static error &lt;here&gt;"), s);
        assertTrue(s.contains("XProc XSpec tests are not supported"), s);
        assertTrue(s.contains("2 of 5 XSpec files failed"), s);
        assertTrue(s.contains("70.0 % (7 of 10)"), s);
        assertTrue(s.contains("<tr class=\"notrun\">"), s);
        assertTrue(s.contains("<tr class=\"skipped\">"), s);
    }

    @Test
    void showsPathsBelowTheProjectRelativeToIt() {
        Path project = Path.of("/home/me/project");
        assertEquals("Error in src/main/xsl/a.xsl line 4; see src/main/xsl/b.xsl and /elsewhere/c.xsl",
                HtmlIndexWriter.relativizePaths("Error in file:/home/me/project/src/main/xsl/a.xsl line 4; see "
                        + "file:///home/me/project/src/main/xsl/b.xsl and /elsewhere/c.xsl", project));
        assertEquals("/home/me/project-two/x.xsl",
                HtmlIndexWriter.relativizePaths("/home/me/project-two/x.xsl", project));
    }

    @Test
    void allPassedWithoutCoverageColumn() throws Exception {
        Path html = dir.resolve("html");
        String s = Files.readString(HtmlIndexWriter.write(html, dir,
                List.of(new TestResult(test("a.xspec"), 1, 0, 0, 0, 0.1, null, "", null, null, false)), null, 0.1));
        assertTrue(s.contains("All XSpec files passed"), s);
        assertFalse(s.contains("<th>Coverage</th>"), s);
        assertFalse(s.contains("Line coverage"), s);
    }
}
