package dev.scaleit.auth;

import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserService;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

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

    private static OAuth2AuthenticationException refused(OAuthError reason) {
        return new OAuth2AuthenticationException(new OAuth2Error(reason.code()), reason.code());
    }
}
