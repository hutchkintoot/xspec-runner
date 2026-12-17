package io.github.hutchkintoot.xspec.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class RunOrderTest {

    @TempDir
    Path dir;

    @Test
    void slowestFirstWithFilesWithoutATimeBeforeThem() throws Exception {
        XSpecTest fast = test("fast.xspec", 10);
        XSpecTest slow = test("slow.xspec", 10);
        XSpecTest newSmall = test("new-small.xspec", 10);
        XSpecTest newLarge = test("new-large.xspec", 1000);
        Map<String, Double> timings = Map.of("fast.xspec", 0.5, "slow.xspec", 7.0);

        assertEquals(List.of(newSmall, newLarge, slow, fast),
                RunOrder.order(List.of(fast, slow, newSmall, newLarge), timings));
    }

    @Test
    void withoutTimingsTheOrderFoundIsKept() throws Exception {
        XSpecTest a = test("a.xspec", 10);
        XSpecTest b = test("b.xspec", 500);
        XSpecTest c = test("c.xspec", 10);

        assertEquals(List.of(a, b, c), RunOrder.order(List.of(a, b, c), Map.of()));
    }

    @Test
    void savesTimesAndKeepsThoseOfFilesNotRun() throws Exception {
        XSpecTest ran = test("dir/ran.xspec", 10);
        XSpecTest notRun = test("not-run.xspec", 10);
        Path file = dir.resolve("work/" + XSpecSession.TIMINGS_FILE);

        RunOrder.save(file, Map.of("dir/ran.xspec", 9.0, "other.xspec", 2.5), List.of(
                new TestResult(ran, 1, 0, 0, 0, 1.25, null, "", null, null, false),
                TestResult.skippedAfterFailure(notRun, "fail-fast")));

        assertEquals(Map.of("dir/ran.xspec", 1.25, "other.xspec", 2.5), RunOrder.load(file));
    }

    @Test
    void missingOrBrokenFileGivesNoTimings() throws Exception {
        assertTrue(RunOrder.load(dir.resolve("none.properties")).isEmpty());
        Path broken = Files.writeString(dir.resolve("broken.properties"), "a.xspec=fast\nb.xspec=-1\nc.xspec=2\n");
        assertEquals(Map.of("c.xspec", 2.0), RunOrder.load(broken));
    }

    private XSpecTest test(String relativePath, int size) throws Exception {
        Path file = dir.resolve("tests").resolve(relativePath);
        Files.createDirectories(file.getParent());
        Files.writeString(file, "x".repeat(size));
        return new XSpecTest(file, relativePath, relativePath.replace('/', '.'));
    }
}
