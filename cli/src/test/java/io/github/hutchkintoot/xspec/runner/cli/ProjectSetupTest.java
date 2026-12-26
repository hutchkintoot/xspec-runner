package io.github.hutchkintoot.xspec.runner.cli;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.PrintWriter;
import java.io.StringReader;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;

import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** What {@code --init} works out for projects of different shapes, and what it writes. */
class ProjectSetupTest {

    private static final String CATALOG = "<catalog xmlns='urn:oasis:names:tc:entity:xmlns:xml:catalog'>%s</catalog>";

    @TempDir
    Path tmp;
    private Path project;
    private Path home;

    @BeforeEach
    void folders() throws IOException {
        project = Files.createDirectories(tmp.resolve("project"));
        home = Files.createDirectories(tmp.resolve("home"));
    }

    @Test
    void theMavenLayoutNeedsNoFile() throws IOException {
        write("src/test/xspec/a.xspec", "<x/>");
        assertTrue(init("").contains("The defaults fit this project"));
        assertFalse(Files.exists(project.resolve(".zed")));
    }

    @Test
    void aTestFolderAndACatalog() throws IOException {
        write("xspec/core/deep/a.xspec", "<x/>");
        write("target/copy/b.xspec", "<x/>");
        write("node_modules/lib/catalog.xml", CATALOG.formatted(""));
        write("catalog.xml", "<!DOCTYPE catalog PUBLIC '-//OASIS//DTD Entity Resolution XML Catalog V1.0//EN' "
                + "'http://dtd.invalid/catalog.dtd'>" + CATALOG.formatted("<nextCatalog catalog='lib/catalog.xml'/>"));
        write("lib/catalog.xml", CATALOG.formatted(""));
        write("product-catalog.xml", "<products/>");
        init("\n");
        assertWritten("{'xspec': {'tests': 'xspec'}, 'catalogs': ['catalog.xml']}");
        assertEquals(project.resolve("xspec"), ProjectConfig.find(project).tests());
    }

    @Test
    void severalCatalogsAreAskedAbout() throws IOException {
        write("src/test/xspec/a.xspec", "<x/>");
        write("a/catalog.xml", CATALOG.formatted(""));
        write("b/catalog.xml", CATALOG.formatted(""));
        write("c/catalog.xml", CATALOG.formatted(""));
        String out = init("9\n3 1\ny\n");
        assertTrue(out.contains("Give numbers from 1 to 3"), out);
        assertWritten("{'catalogs': ['c/catalog.xml', 'a/catalog.xml']}");
    }

    @Test
    void nothingIsWrittenWithoutAYes() throws IOException {
        write("tests/a.xspec", "<x/>");
        assertTrue(init("n\n").contains("Nothing was written"));
        assertTrue(init("").contains("Nothing was written"), "the input ended");
        assertFalse(Files.exists(project.resolve(".zed")));
    }

    @Test
    void yesLeavesOutWhatItWouldAsk() throws IOException {
        write("tests/a.xspec", "<x/>");
        write("a/catalog.xml", CATALOG.formatted(""));
        write("b/catalog.xml", CATALOG.formatted(""));
        String out = run("", true);
        assertTrue(out.contains("none of these was chosen: a/catalog.xml, b/catalog.xml"), out);
        assertWritten("{'xspec': {'tests': 'tests'}}");
    }

    @Test
    void thePomsSettings() throws IOException {
        write("xspec/a.xspec", "<x/>");
        write("other/catalog.xml", CATALOG.formatted(""));
        write("xspec/pom.xml", """
                <project xmlns="http://maven.apache.org/POM/4.0.0">
                  <properties>
                    <v>1.0</v>
                    <dir>${project.basedir}</dir>
                    <catalogFile>${dir}/../catalog.xml</catalogFile>
                  </properties>
                  <build><plugins><plugin>
                    <artifactId>xspec-runner-maven-plugin</artifactId>
                    <dependencies>
                      <dependency><groupId>com.saxonica</groupId><artifactId>Saxon-PE</artifactId>
                        <version>${v}</version></dependency>
                      <dependency><groupId>org.ext</groupId><artifactId>ext</artifactId>
                        <version>${v}</version></dependency>
                      <dependency><groupId>org.ext</groupId><artifactId>gone</artifactId>
                        <version>2</version></dependency>
                    </dependencies>
                    <configuration>
                      <testSourceDirectory>${dir}</testSourceDirectory>
                      <catalogs><catalog>${catalogFile}</catalog><catalog>${fromParent}/c.xml</catalog></catalogs>
                      <initializers><!-- needed --><initializer>org.ext.Init</initializer></initializers>
                      <coverage>true</coverage>
                    </configuration>
                  </plugin></plugins></build>
                </project>
                """);
        Path repository = home.resolve(".m2/repository/org/ext");
        write(repository.resolve("ext/1.0/ext-1.0.jar"), "");
        write(repository.resolve("ext/1.0/ext-1.0.pom"), """
                <project><groupId>org.ext</groupId><version>1.0</version><dependencies>
                  <dependency><groupId>${project.groupId}</groupId><artifactId>needed</artifactId>
                    <version>${project.version}</version><scope>runtime</scope></dependency>
                  <dependency><groupId>junit</groupId><artifactId>junit</artifactId>
                    <version>4</version><scope>test</scope></dependency>
                </dependencies></project>
                """);
        write(repository.resolve("needed/1.0/needed-1.0.jar"), "");
        String out = init("y\n");
        assertWritten("{'xspec': {'tests': 'xspec'}, 'catalogs': ['catalog.xml'], 'classpath': ["
                + "'~/.m2/repository/org/ext/ext/1.0/ext-1.0.jar', "
                + "'~/.m2/repository/org/ext/needed/1.0/needed-1.0.jar'], 'initializer': ['org.ext.Init']}");
        for (String note : new String[] {"${fromParent}/c.xml", "with Saxon-PE", "org.ext:gone:2",
            "no place for them: coverage ", "loadExtensions"}) {
            assertTrue(out.contains(note), note + " in " + out);
        }
        assertFalse(out.contains("junit:junit"), out);
    }

    @Test
    void anExistingFileKeepsItsSettingsAndComments() throws IOException {
        write("tests/a.xspec", "<x/>");
        write("catalog.xml", CATALOG.formatted(""));
        String before = "// ours { really }\n{\n  // mine\n  \"catalogs\": [\"my.xml\"],\n  \"scenarios\": []\n}\n";
        write(".zed/xslt.json", before);
        String out = init("y\n");
        assertTrue(out.contains("kept as it is in the file: catalogs"), out);
        String after = Files.readString(project.resolve(".zed/xslt.json"));
        assertTrue(after.startsWith("// ours { really }\n{\n") && after.endsWith(
                "\n  // mine\n  \"catalogs\": [\"my.xml\"],\n  \"scenarios\": []\n}\n"), after);
        assertWritten("{'xspec': {'tests': 'tests'}, 'catalogs': ['my.xml'], 'scenarios': []}");
        assertTrue(init("").contains("needs no additions"));
        assertEquals(after, Files.readString(project.resolve(".zed/xslt.json")));

        write(".zed/xslt.json", "{}");
        init("y\n");
        assertWritten("{'xspec': {'tests': 'tests'}, 'catalogs': ['catalog.xml']}");
    }

    @Test
    void aFileAboveTheFolderIsNotShadowed() throws IOException {
        write(".zed/xslt.json", "{}");
        write("sub/a.xspec", "<x/>");
        Path sub = project.resolve("sub");
        IOException e = assertThrows(IOException.class, () -> new ProjectSetup(sub, home,
                new BufferedReader(new StringReader("")), new PrintWriter(new StringWriter()), true).run());
        assertTrue(e.getMessage().contains("Run --init in " + project), e.getMessage());
    }

    @Test
    void theOption() throws IOException {
        write("tests/a.xspec", "<x/>");
        assertEquals(2, MainTest.Run.of("-C", project.toString(), "--init", "tests").code());
        MainTest.Run run = MainTest.Run.of("-C", project.toString(), "--init", "--yes");
        assertEquals(0, run.code(), run.err());
        assertWritten("{'xspec': {'tests': 'tests'}}");
    }

    private String init(String input) throws IOException {
        return run(input, false);
    }

    private String run(String input, boolean yes) throws IOException {
        StringWriter out = new StringWriter();
        assertEquals(0, new ProjectSetup(project, home, new BufferedReader(new StringReader(input)),
                new PrintWriter(out), yes).run());
        return out.toString();
    }

    private void assertWritten(String expected) throws IOException {
        JsonElement json = JsonParser.parseString(Files.readString(project.resolve(".zed/xslt.json")));
        assertEquals(JsonParser.parseString(expected), json);
    }

    private void write(String relative, String content) throws IOException {
        write(project.resolve(relative), content);
    }

    private static void write(Path file, String content) throws IOException {
        Files.createDirectories(file.getParent());
        Files.writeString(file, content);
    }
}
