package dev.scaleit.catalog;

import com.fasterxml.jackson.databind.ObjectMapper;
import dev.scaleit.catalog.ProblemReviewService.InvalidProblemException;
import dev.scaleit.catalog.ProblemReviewService.PortableProblem;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;

/**
 * On startup, publishes every problem found in classpath:seed/problems/*.json (a JSON array per file,
 * the same format as /admin/import). A slug that already exists is left alone, so restarting is safe,
 * an admin's edits are never overwritten, and adding a new file later just works. An invalid item or an
 * unreadable file is logged and skipped; it never stops the application from starting.
 */
@Component
public class SeedLoader implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(SeedLoader.class);

    static final String DEFAULT_LOCATION = "classpath:seed/problems/*.json";

    /** What one run did: slugs created, slugs that already existed, and a reason for each skipped item or file. */
    public record Report(List<String> created, List<String> existing, List<String> skipped) {
    }

    private final ProblemReviewService review;
    private final ObjectMapper json;
    private final boolean enabled;

    public SeedLoader(ProblemReviewService review, ObjectMapper json,
                      @Value("${scaleit.seed.enabled:true}") boolean enabled) {
        this.review = review;
        this.json = json;
        this.enabled = enabled;
    }

    @Override
    public void run(ApplicationArguments args) {
        if (!enabled) {
            log.info("Problem seed loader is off (scaleit.seed.enabled=false)");
            return;
        }
        try {
            load(DEFAULT_LOCATION);
        } catch (RuntimeException e) {
            // Startup must never fail because of seed data.
            log.error("Problem seed loader failed; continuing without it", e);
        }
    }

    public Report load(String locationPattern) {
        List<String> created = new ArrayList<>();
        List<String> existing = new ArrayList<>();
        List<String> skipped = new ArrayList<>();

        Resource[] files;
        try {
            files = new PathMatchingResourcePatternResolver().getResources(locationPattern);
        } catch (IOException e) {
            log.warn("No seed problems found at {}: {}", locationPattern, e.getMessage());
            return new Report(created, existing, skipped);
        }
        Arrays.sort(files, Comparator.comparing(r -> String.valueOf(r.getFilename())));

        for (Resource file : files) {
            String name = String.valueOf(file.getFilename());
            PortableProblem[] items;
            try (InputStream in = file.getInputStream()) {
                items = json.readValue(in, PortableProblem[].class);
            } catch (IOException | RuntimeException e) {
                log.warn("Seed file {} skipped: not a readable JSON array of problems ({})", name, e.getMessage());
                skipped.add(name + ": unreadable");
                continue;
            }
            for (int i = 0; i < items.length; i++) {
                PortableProblem item = items[i];
                String label = name + " #" + (i + 1) + (item == null || item.slug() == null ? "" : " (" + item.slug() + ")");
                try {
                    if (review.seed(item)) {
                        created.add(item.slug().strip());
                    } else {
                        existing.add(item.slug().strip());
                    }
                } catch (InvalidProblemException e) {
                    log.warn("Seed problem {} skipped: {}", label, String.join("; ", e.errors()));
                    skipped.add(label + ": " + String.join("; ", e.errors()));
                } catch (RuntimeException e) {
                    log.warn("Seed problem {} skipped: {}", label, e.toString());
                    skipped.add(label + ": " + e);
                }
            }
        }
        log.info("Problem seed: {} created, {} already present, {} skipped", created.size(), existing.size(), skipped.size());
        return new Report(created, existing, skipped);
    }
}
