package io.github.hutchkintoot.xspec.runner;

import java.net.URL;
import java.nio.file.Path;

/** Where the XSpec end-user distribution comes from. */
public sealed interface XSpecSource {

    /** An {@code enduser-files} zip on disk, as resolved by Maven. */
    record Zip(Path file, String version) implements XSpecSource {
    }

    /**
     * An {@code enduser-files} zip bundled as a resource.
     *
     * @param stamp identifies the zip's content (such as its version): it is unpacked again when the stamp changes
     */
    record Resource(URL url, String version, String stamp) implements XSpecSource {
    }

    /** An XSpec distribution already unpacked, used where it is. */
    record Home(Path dir) implements XSpecSource {
    }
}
