package dev.scaleit.catalog;

import java.text.Normalizer;
import java.util.Locale;

/** "Design a URL Shortener!" -> "design-a-url-shortener". Matches the CHECK-free slug column's conventions. */
public final class Slugs {

    static final int MAX = 80;

    private Slugs() {
    }

    public static String from(String title) {
        String ascii = Normalizer.normalize(title == null ? "" : title, Normalizer.Form.NFKD)
                .replaceAll("\\p{M}", "");
        String slug = ascii.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-+|-+$)", "");
        if (slug.length() > MAX) {
            slug = slug.substring(0, MAX).replaceAll("-+$", "");
        }
        return slug.isEmpty() ? "problem" : slug;
    }

    public static boolean isValid(String slug) {
        return slug != null && slug.length() >= 3 && slug.length() <= 120 && slug.matches("^[a-z0-9]+(-[a-z0-9]+)*$");
    }
}
