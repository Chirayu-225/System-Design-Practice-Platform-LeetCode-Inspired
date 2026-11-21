package dev.scaleit.web;

import dev.scaleit.domain.Category;
import dev.scaleit.domain.Dimension;
import dev.scaleit.domain.Level;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

/** Template helpers, e.g. ${@fmt.dateTime(instant)}. Thymeleaf 3.1 restricts T(...) static calls, so helpers live on a bean. */
@Component("fmt")
public class Formatters {

    private static final DateTimeFormatter DATE_TIME =
            DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm").withZone(ZoneId.systemDefault());

    public String dateTime(Instant instant) {
        return instant == null ? "" : DATE_TIME.format(instant);
    }

    public String dimensionLabel(String key) {
        return Dimension.labelFor(key);
    }

    /** Filter link for the problem board; omits empty filters so URLs stay clean. */
    public String filterUrl(Category category, Level level) {
        StringBuilder url = new StringBuilder("/problems");
        String sep = "?";
        if (category != null) {
            url.append(sep).append("category=").append(category.name());
            sep = "&";
        }
        if (level != null) {
            url.append(sep).append("level=").append(level.name());
        }
        return url.toString();
    }
}
