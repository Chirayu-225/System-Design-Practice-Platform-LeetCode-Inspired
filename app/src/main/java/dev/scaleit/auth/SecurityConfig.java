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
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.DefaultOAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestRedirectFilter;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizedClientRepository;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.endpoint.OAuth2AuthorizationRequest;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.context.NullSecurityContextRepository;
import org.springframework.security.web.header.writers.CacheControlHeadersWriter;
import org.springframework.security.web.header.writers.DelegatingRequestMatcherHeaderWriter;
import org.springframework.security.web.util.matcher.AnyRequestMatcher;

import java.io.IOException;

/**
 * Spring Security does one job here: the OAuth2 handshake with Google. Who may open what, CSRF
 * tokens and our own session stay with AuthInterceptor, CsrfTokens and Sessions, so its versions of those are
 * off. With no provider configured the handshake endpoints don't exist and nothing else changes.
 */
@Configuration
public class SecurityConfig {

    private static final Logger log = LoggerFactory.getLogger(SecurityConfig.class);

    /**
     * The second barrier behind escaping: even if text from an answer reaches the page as markup, the browser runs
     * only our own script files and loads nothing from other sites. Inline styles are allowed because Mermaid's
     * drawings and our templates use them. Google sign-in is a link and a redirect, so form-action needs no exception.
     */
    private static final String CONTENT_SECURITY_POLICY = "default-src 'self'; script-src 'self'; style-src 'self' 'unsafe-inline'; "
            + "img-src 'self' data:; font-src 'self' data:; object-src 'none'; base-uri 'none'; form-action 'self'; "
            + "frame-ancestors 'none'";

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
                .headers(h -> h
                        // Pages hold private answers: no copy may stay in the browser. Static files stay cacheable.
                        .cacheControl(c -> c.disable())
                        .addHeaderWriter(new DelegatingRequestMatcherHeaderWriter(
                                request -> !isStaticFile(request), new CacheControlHeadersWriter()))
                        .contentSecurityPolicy(c -> c.policyDirectives(CONTENT_SECURITY_POLICY))
                        // For any request: behind the hosting proxy we only see plain http. Browsers ignore it on http://localhost.
                        .httpStrictTransportSecurity(c -> c.requestMatcher(AnyRequestMatcher.INSTANCE)
                                .maxAgeInSeconds(31_536_000).includeSubDomains(false)))
                // The signed-in user lives in our session attribute, never in a second place.
                .securityContext(c -> c.securityContextRepository(new NullSecurityContextRepository()));
        if (!clients.registrations().isEmpty()) {
            var registrations = new InMemoryClientRegistrationRepository(clients.registrations());
            http.oauth2Login(o -> o
                    .loginPage("/login")
                    .clientRegistrationRepository(registrations)
                    .authorizationEndpoint(a -> a.authorizationRequestResolver(new KnownProvidersOnly(registrations)))
                    .authorizedClientRepository(new ForgetTokens())
                    .userInfoEndpoint(u -> u.oidcUserService(new OAuthUserServices.Google()))
                    .successHandler((request, response, auth) -> signIn(request, response, auth, accounts))
                    .failureHandler(SecurityConfig::failed));
        }
        return http.build();
    }

    private static boolean isStaticFile(HttpServletRequest request) {
        String path = request.getRequestURI();
        return path.startsWith("/css/") || path.startsWith("/js/") || path.startsWith("/vendor/") || path.equals("/favicon.svg");
    }

    private static void signIn(HttpServletRequest request, HttpServletResponse response, Authentication auth,
                               OAuthAccounts accounts) throws IOException {
        AuthProvider provider = AuthProvider.of(((OAuth2AuthenticationToken) auth).getAuthorizedClientRegistrationId());
        OAuth2User profile = (OAuth2User) auth.getPrincipal();
        String email = profile.getAttribute("email"); // verified: OAuthUserServices let it through
        String name = email.split("@", 2)[0];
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

    /** An unknown provider in the URL is an ordinary 404; Spring's own resolver answers it with a 500. */
    private static final class KnownProvidersOnly implements OAuth2AuthorizationRequestResolver {
        private final DefaultOAuth2AuthorizationRequestResolver spring;

        KnownProvidersOnly(ClientRegistrationRepository registrations) {
            this.spring = new DefaultOAuth2AuthorizationRequestResolver(registrations,
                    OAuth2AuthorizationRequestRedirectFilter.DEFAULT_AUTHORIZATION_REQUEST_BASE_URI);
        }

        @Override
        public OAuth2AuthorizationRequest resolve(HttpServletRequest request) {
            try {
                return spring.resolve(request);
            } catch (IllegalArgumentException unknownProvider) {
                return null;
            }
        }

        @Override
        public OAuth2AuthorizationRequest resolve(HttpServletRequest request, String registrationId) {
            return spring.resolve(request, registrationId);
        }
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
