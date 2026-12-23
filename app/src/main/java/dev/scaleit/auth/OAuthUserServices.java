package dev.scaleit.auth;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.client.userinfo.DefaultOAuth2UserService;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

import java.time.Duration;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/** Loads the provider's profile and lets it through only with a verified email, left in the "email" attribute. */
final class OAuthUserServices {

    private OAuthUserServices() {
    }

    /** Google: the signed ID token must say email_verified = true. */
    static final class Google extends OidcUserService {
        @Override
        public OidcUser loadUser(OidcUserRequest request) {
            if (!Boolean.TRUE.equals(request.getIdToken().getEmailVerified())
                    || OAuthProperties.blank(request.getIdToken().getEmail())) {
                throw refused(OAuthError.EMAIL_NOT_VERIFIED);
            }
            return super.loadUser(request);
        }
    }

    /**
     * GitHub: /user carries only the public email, which says nothing about verification, so ask
     * /user/emails and take the address that is both primary and verified.
     */
    static final class GitHub extends DefaultOAuth2UserService {

        @JsonIgnoreProperties(ignoreUnknown = true)
        record Email(String email, boolean primary, boolean verified) {
        }

        private final RestClient http;

        GitHub() {
            SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
            factory.setConnectTimeout(Duration.ofSeconds(5));
            factory.setReadTimeout(Duration.ofSeconds(10));
            this.http = RestClient.builder().requestFactory(factory).build();
        }

        @Override
        public OAuth2User loadUser(OAuth2UserRequest request) {
            OAuth2User user = super.loadUser(request);
            String emailsUri = request.getClientRegistration().getProviderDetails().getUserInfoEndpoint().getUri() + "/emails";
            Email[] emails;
            try {
                emails = http.get().uri(emailsUri)
                        .headers(h -> h.setBearerAuth(request.getAccessToken().getTokenValue()))
                        .retrieve().body(Email[].class);
            } catch (RestClientException e) {
                throw new OAuth2AuthenticationException(new OAuth2Error(OAuthError.FAILED.code()),
                        "Could not read the email addresses", e);
            }
            String verified = Arrays.stream(emails == null ? new Email[0] : emails)
                    .filter(e -> e.primary() && e.verified() && !OAuthProperties.blank(e.email()))
                    .map(Email::email).findFirst()
                    .orElseThrow(() -> refused(OAuthError.EMAIL_NOT_VERIFIED));
            Map<String, Object> attributes = new HashMap<>(user.getAttributes());
            attributes.put("email", verified);
            return new DefaultOAuth2User(user.getAuthorities(), attributes, "id");
        }
    }

    private static OAuth2AuthenticationException refused(OAuthError reason) {
        return new OAuth2AuthenticationException(new OAuth2Error(reason.code()), reason.code());
    }
}
