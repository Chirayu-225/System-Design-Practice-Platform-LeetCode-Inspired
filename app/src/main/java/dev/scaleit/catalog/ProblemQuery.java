package dev.scaleit.catalog;

import dev.scaleit.domain.Category;
import dev.scaleit.domain.Level;
import org.springframework.web.util.UriComponentsBuilder;

/**
 * Everything the problem board can be filtered by, plus the page. Immutable: every "with" returns a
 * new query and resets the page (a new filter starts at page 1), except withPage.
 * Templates build every link from it, e.g. ${query.withLevel(l).url()}, so links keep the other filters.
 */
public record ProblemQuery(Category category, Level level, String tag, String q, Progress progress, int page) {

    public static final int PAGE_SIZE = 25;
    public static final int MAX_QUERY_CHARS = 100;

    public ProblemQuery {
        q = q == null || q.isBlank() ? null : q.strip();
        if (q != null && q.length() > MAX_QUERY_CHARS) {
            q = q.substring(0, MAX_QUERY_CHARS);
        }
        tag = tag == null || tag.isBlank() ? null : tag.strip();
        page = Math.max(page, 1);
    }

    public ProblemQuery withCategory(Category c) { return new ProblemQuery(c, level, tag, q, progress, 1); }
    public ProblemQuery withLevel(Level l) { return new ProblemQuery(category, l, tag, q, progress, 1); }
    public ProblemQuery withTag(String t) { return new ProblemQuery(category, level, t, q, progress, 1); }
    public ProblemQuery withProgress(Progress p) { return new ProblemQuery(category, level, tag, q, p, 1); }
    public ProblemQuery withPage(int p) { return new ProblemQuery(category, level, tag, q, progress, p); }

    public boolean isFiltered() {
        return category != null || level != null || tag != null || q != null || progress != null;
    }

    public String url() {
        UriComponentsBuilder b = UriComponentsBuilder.fromPath("/problems");
        if (category != null) b.queryParam("category", category.name());
        if (level != null) b.queryParam("level", level.name());
        if (tag != null) b.queryParam("tag", tag);
        if (q != null) b.queryParam("q", q);
        if (progress != null) b.queryParam("progress", progress.name());
        if (page > 1) b.queryParam("page", page);
        return b.encode().build().toUriString();
    }
}
