package io.lolance.exchange.infrastructure;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Phase 7 source-hygiene gates:
 * <ul>
 *   <li>No {@code .java} file in {@code src/main/java} starts with a UTF-8 BOM
 *       (EF BB BF) — the Phase 0 build-breaker must not regress.</li>
 *   <li>No {@code .java} file under {@code src/main/java} imports Jackson 2
 *       ({@code com.fasterxml...}) — Jackson 3 ({@code tools.jackson}) is the
 *       only JSON stack in application code. NOTE: a classpath-absence
 *       assertion is intentionally NOT made: flyway-core 11.14.1 hard-depends
 *       on Jackson 2 databind at runtime (excluding it breaks Flyway/Spring
 *       startup, verified in Phase 7), and jackson-annotations 2.x remains
 *       as a Jackson 3 transitive dep.</li>
 * </ul>
 */
class SourceHygieneTest {

    @Test
    void noJavaFileStartsWithUtf8Bom() throws IOException {
        Path mainJava = resolveMainJava();
        List<String> offenders = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(mainJava)) {
            for (Path p : walk.filter(p -> p.getFileName().toString().endsWith(".java")).toList()) {
                byte[] bytes = Files.readAllBytes(p);
                if (bytes.length >= 3
                        && (bytes[0] & 0xFF) == 0xEF
                        && (bytes[1] & 0xFF) == 0xBB
                        && (bytes[2] & 0xFF) == 0xBF) {
                    offenders.add(p.toString());
                }
            }
        }
        assertTrue(offenders.isEmpty(), "UTF-8 BOM found at start of: " + offenders);
    }

    @Test
    void noJackson2ImportsInMainSources() throws IOException {
        Path mainJava = resolveMainJava();
        List<String> offenders = new ArrayList<>();
        try (Stream<Path> walk = Files.walk(mainJava)) {
            for (Path p : walk.filter(p -> p.getFileName().toString().endsWith(".java")).toList()) {
                if (Files.readString(p).contains("com.fasterxml.jackson")) {
                    offenders.add(p.toString());
                }
            }
        }
        assertTrue(offenders.isEmpty(), "Jackson 2 (com.fasterxml) import in main sources: " + offenders);
    }

    private static Path resolveMainJava() {
        // Robust in Gradle (user.dir = module dir) and IDEs launched from repo root.
        List<Path> candidates = new ArrayList<>();
        Path dir = Path.of(System.getProperty("user.dir")).toAbsolutePath();
        for (Path cur = dir; cur != null; cur = cur.getParent()) {
            candidates.add(cur.resolve("src/main/java"));
            candidates.add(cur.resolve("services/exchange-service/src/main/java"));
        }
        for (Path c : candidates) {
            if (Files.isDirectory(c)) {
                return c;
            }
        }
        return fail("src/main/java not found; tried: " + candidates);
    }
}
