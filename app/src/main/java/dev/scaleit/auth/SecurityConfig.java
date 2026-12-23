package dev.scaleit.auth;

import dev.scaleit.domain.AppUser;
import dev.scaleit.domain.AuthProvider;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.client.OAuth2AuthorizedClient;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.NullSecurityContextRepository;

import java.io.IOException;

/**
 * Spring Security does one job here: the OAuth2 handshake with Google and GitHub. Who may open what, CSRF
 * tokens and our own session stay with AuthInterceptor, CsrfTokens and Sessions, so its versions of those are
 * off. With no provider configured the handshake endpoints don't exist and nothing else changes.
 */
@Configuration
public class SecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);

    @Bean
    OAuthClients oAuthClients(OAuthProperties oauth, AuthProperties auth) {
        return OAuthClients.from(oauth, auth.enabled());
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, OAuthClients clients, OAuthAccounts accounts) throws Exception {
        http.authorizeHttpRequests(a -> a.anyRequest().permitAll()) // AuthInterceptor decides
                .csrf(AbstractHttpConfigurer::disable)              // AuthInterceptor checks our own token
                .logout(AbstractHttpConfigurer::disable)            // AuthController
                .formLogin(AbstractHttpConfigurer::disable)
                .httpBasic(AbstractHttpConfigurer::disable)
                .requestCache(AbstractHttpConfigurer::disable)      // we carry "next" ourselves
                // Static files stay cacheable.
                .headers(h -> h.cacheControl(c -> c.disable()))
                // The signed-in user lives in our session attribute, never in a second place.
                .securityContext(c -> c.securityContextRepository(new NullSecurityContextRepository()));
        if (!clients.registrations().isEmpty()) {
            http.oauth2Login(o -> o
                    .loginPage("/login")
                    .clientRegistrationRepository(new InMemoryClientRegistrationRepository(clients.registrations()))
                    .authorizedClientRepository(new ForgetTokens())
                    .userInfoEndpoint(u -> u
                            .oidcUserService(new OAuthUserServices.Google())
                            .userService(new OAuthUserServices.GitHub()))
                    .successHandler((request, response, auth) -> signIn(request, response, auth, accounts))
                    .failureHandler(SecurityConfig::failed));
        }
        return http.build();
    }

    private static void signIn(HttpServletRequest request, HttpServletResponse response, Authentication auth,
                               OAuthAccounts accounts) throws IOException {
        AuthProvider provider = AuthProvider.of(((OAuth2AuthenticationToken) auth).getAuthorizedClientRegistrationId());
        OAuth2User profile = (OAuth2User) auth.getPrincipal();
        String email = profile.getAttribute("email"); // verified: OAuthUserServices let it through
        String name = provider == AuthProvider.GITHUB ? profile.getAttribute("login") : email.split("@", 2)[0];
        String next = Sessions.takeNext(request); // before signIn replaces the session
        try {
            AppUser user = accounts.signIn(provider, auth.getName(), email, name);
            Sessions.signIn(request, user);
            response.sendRedirect(Sessions.safeNext(next));
        } catch (OAuthAccounts.RefusedException e) {
            log.info("{} sign-in refused: {}", provider.label(), e.reason());
            backToLogin(response, e.reason());
        }
    }

    private static void failed(HttpServletRequest request, HttpServletResponse response, AuthenticationException e)
            throws IOException {
        String code = e instanceof OAuth2AuthenticationException o ? o.getError().getErrorCode() : "";
        // Includes "access_denied" (the person pressed Cancel) and an expired session half way through.
        log.info("Provider sign-in failed: {}", code.isEmpty() ? e.getClass().getSimpleName() : code.replaceAll("[^\\w-]", "?"));
        backToLogin(response, OAuthError.of(code));
    }

    private static void backToLogin(HttpServletResponse response, OAuthError reason) throws IOException {
        response.sendRedirect("/login?error=" + reason.code());
    }

    /** The access token is needed only during sign-in, so it is never stored. */
    private static final class ForgetTokens implements OAuth2AuthorizedClientRepository {
        @Override
        public <T extends OAuth2AuthorizedClient> T loadAuthorizedClient(String id, Authentication principal,
                                                                        HttpServletRequest request) {
            return null;
        }

        @Override
        public void saveAuthorizedClient(OAuth2AuthorizedClient client, Authentication principal,
                                         HttpServletRequest request, HttpServletResponse response) {
        }

        @Override
        public void removeAuthorizedClient(String id, Authentication principal, HttpServletRequest request,
                                           HttpServletResponse response) {
        }
    }
}
