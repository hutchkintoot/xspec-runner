package io.github.hutchkintoot.xspec.runner;

import java.nio.file.Path;

/**
 * One discovered XSpec file.
 *
 * @param file         absolute path of the {@code .xspec} file
 * @param relativePath path relative to the test source directory, always with {@code /} separators
 * @param id           identifier unique within the run, derived from {@code relativePath}; used in report
 *                     file names and as the JUnit suite name and class name, so that files with the same
 *                     name in different folders never collide
 */
public record XSpecTest(Path file, String relativePath, String id) {

    /** The relative path without the file extension, e.g. {@code orders/v2/transform}. */
    public String relativePathWithoutExtension() {
        int slash = relativePath.lastIndexOf('/');
        int dot = relativePath.lastIndexOf('.');
        return dot > slash ? relativePath.substring(0, dot) : relativePath;
    }

    /** The file name without its extension, e.g. {@code transform}. */
    public String baseName() {
        String withoutExtension = relativePathWithoutExtension();
        return withoutExtension.substring(withoutExtension.lastIndexOf('/') + 1);
    }

    @Override
    public String toString() {
        return relativePath;
    }
}
