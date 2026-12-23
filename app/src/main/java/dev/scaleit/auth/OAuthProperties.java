package dev.scaleit.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Google and GitHub sign-in. Everything is optional: a provider without both values is simply not offered.
 * publicUrl (PUBLIC_URL) or renderUrl (RENDER_EXTERNAL_URL, set by Render) is the site's own address, used
 * for the callback URL; with neither, it comes from the request, which is right on localhost.
 */
@ConfigurationProperties(prefix = "scaleit.oauth")
public record OAuthProperties(String googleClientId, String googleClientSecret,
                              String githubClientId, String githubClientSecret,
                              String publicUrl, String renderUrl) {

    /** "https://host" without a trailing slash, or null if unknown. */
    String siteUrl() {
        String url = !blank(publicUrl) ? publicUrl : renderUrl;
        return blank(url) ? null : url.strip().replaceAll("/+$", "");
    }

    static boolean blank(String s) {
        return s == null || s.isBlank();
    }

    /** The default would print the secrets. */
    @Override
    public String toString() {
        return "OAuthProperties[siteUrl=" + siteUrl() + "]";
    }
}
