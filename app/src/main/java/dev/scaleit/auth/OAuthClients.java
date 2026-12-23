package dev.scaleit.auth;

import dev.scaleit.domain.AuthProvider;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.config.oauth2.client.CommonOAuth2Provider;
import org.springframework.security.oauth2.client.registration.ClientRegistration;

import java.util.ArrayList;
import java.util.List;

/**
 * The providers that are configured, possibly none. Built by hand instead of with Spring Boot's
 * spring.security.oauth2.client.* properties, because those refuse to start with an empty client id.
 */
public record OAuthClients(List<ClientRegistration> registrations) {

    private static final Logger log = LoggerFactory.getLogger(OAuthClients.class);

    static OAuthClients from(OAuthProperties props, boolean authEnabled) {
        List<ClientRegistration> out = new ArrayList<>();
        if (authEnabled) { // with AUTH_ENABLED=false everyone is already signed in as the dev admin
            add(out, AuthProvider.GOOGLE, CommonOAuth2Provider.GOOGLE, props.googleClientId(),
                    props.googleClientSecret(), props.siteUrl(), "openid", "email");
            add(out, AuthProvider.GITHUB, CommonOAuth2Provider.GITHUB, props.githubClientId(),
                    props.githubClientSecret(), props.siteUrl(), "user:email");
        }
        return new OAuthClients(List.copyOf(out));
    }

    private static void add(List<ClientRegistration> out, AuthProvider provider, CommonOAuth2Provider defaults,
                            String id, String secret, String siteUrl, String... scopes) {
        if (OAuthProperties.blank(id) || OAuthProperties.blank(secret)) {
            if (OAuthProperties.blank(id) != OAuthProperties.blank(secret)) {
                log.warn("{} sign-in is off: set both its client id and its client secret", provider.label());
            }
            return;
        }
        // Behind Render the app itself sees plain http, so the callback must come from the configured address.
        String base = siteUrl == null ? "{baseUrl}" : siteUrl;
        out.add(defaults.getBuilder(provider.registrationId())
                .clientId(id.strip())
                .clientSecret(secret.strip())
                .scope(scopes)
                .redirectUri(base + "/login/oauth2/code/{registrationId}")
                .build());
        log.info("{} sign-in is on (callback {})", provider.label(), base + "/login/oauth2/code/" + provider.registrationId());
    }

    /** For the sign-in buttons. */
    public List<AuthProvider> providers() {
        return registrations.stream().map(r -> AuthProvider.of(r.getRegistrationId())).toList();
    }
}
