package dev.scaleit.web;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Libraries are copied into static/vendor by hand, so no tool warns when one has a known hole. */
class VendoredLibrariesTest {

    private static final Path VENDOR = Path.of("src/main/resources/static/vendor");

    @Test
    void mermaidIsTheReleaseWithoutTheKnownScriptInjection() throws IOException {
        // Before 11.10.0 a diagram in an answer could run script in the reader's browser (CVE-2025-54881, CVE-2025-54880);
        // 11.16.1 also fixes the later style injection and endless loops.
        String mermaid = Files.readString(VENDOR.resolve("mermaid.min.js"));
        assertTrue(mermaid.contains("\"11.16.1\""), "unexpected Mermaid version: update this test with the file");
        assertFalse(mermaid.contains("\"11.4.1\""), "the old build is still there");
        assertTrue(Files.readString(VENDOR.resolve("mermaid.LICENSE.txt")).contains("MIT License"));
    }
}
