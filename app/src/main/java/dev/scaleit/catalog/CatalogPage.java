package dev.scaleit.catalog;

import dev.scaleit.domain.Category;
import dev.scaleit.domain.Level;

import java.math.BigDecimal;
import java.util.List;

/** One page of the problem board. */
public record CatalogPage(List<Row> rows, long total, int page, int pageSize) {

    public record Row(long id, String slug, String title, Category category, Level level, List<String> tags,
                      BigDecimal bestScore, long attempts, Progress progress) {
    }

    public int totalPages() {
        return (int) Math.max(1, (total + pageSize - 1) / pageSize);
    }

    public boolean hasPrevious() { return page > 1; }
    public boolean hasNext() { return page < totalPages(); }

    /** Page numbers to link to: the current page and up to two either side. */
    public List<Integer> nearbyPages() {
        int from = Math.max(1, page - 2);
        int to = Math.min(totalPages(), page + 2);
        return java.util.stream.IntStream.rangeClosed(from, to).boxed().toList();
    }

    /** 1-based position of the row on the whole board, for the "#" column. */
    public long position(int indexOnPage) {
        return (long) (page - 1) * pageSize + indexOnPage + 1;
    }
}
