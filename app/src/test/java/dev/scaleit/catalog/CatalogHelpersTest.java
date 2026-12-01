package dev.scaleit.catalog;

import dev.scaleit.domain.Category;
import dev.scaleit.domain.Level;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class CatalogHelpersTest {

    @Test
    void slugsAreUrlSafe() {
        assertEquals("design-a-url-shortener", Slugs.from("Design a URL Shortener!"));
        assertEquals("cafe-menu-api", Slugs.from("  Café   menu -- API  "));
        assertEquals("problem", Slugs.from("!!!"));
        assertTrue(Slugs.from("x".repeat(300)).length() <= Slugs.MAX);
        assertTrue(Slugs.isValid("rate-limiter-2"));
        assertFalse(Slugs.isValid("Bad Slug"));
        assertFalse(Slugs.isValid("-leading"));
    }

    @Test
    void formListsAreOneItemPerLineAndTolerateBullets() {
        assertEquals(List.of("first", "second", "third"), ProblemForm.split("- first\n\n* second\r\n  • third  \n"));
        assertEquals(List.of(), ProblemForm.split(null));
    }

    @Test
    void formRoundTripsContent() {
        var content = ProblemValidatorTest.valid();
        assertEquals(content, ProblemForm.of(content).toContent());
    }

    @Test
    void queryUrlsKeepOtherFiltersAndEncodeSearch() {
        ProblemQuery q = new ProblemQuery(Category.DBMS, null, "caching", "cache & queue", null, 3);
        assertEquals("/problems?category=DBMS&tag=caching&q=cache%20%26%20queue&page=3", q.url());
        assertEquals(1, q.withLevel(Level.SENIOR).page(), "a new filter starts at page 1");
        assertEquals("/problems?category=DBMS&tag=caching&q=cache%20%26%20queue&page=4", q.withPage(4).url());
        assertEquals("/problems", new ProblemQuery(null, null, " ", "  ", null, -5).url());
        assertEquals(ProblemQuery.MAX_QUERY_CHARS, new ProblemQuery(null, null, null, "a".repeat(500), null, 1).q().length());
    }

    @Test
    void likePatternsAreEscaped() {
        assertEquals("100\\%\\_off\\\\", ProblemCatalog.escapeLike("100%_off\\"));
    }

    @Test
    void pagerShowsNearbyPages() {
        CatalogPage page = new CatalogPage(List.of(), 260, 5, 25);
        assertEquals(11, page.totalPages());
        assertEquals(List.of(3, 4, 5, 6, 7), page.nearbyPages());
        assertEquals(101, page.position(0));
        assertEquals(List.of(1), new CatalogPage(List.of(), 0, 1, 25).nearbyPages());
    }
}
