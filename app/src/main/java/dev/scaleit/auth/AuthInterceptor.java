package dev.scaleit.auth;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.method.HandlerMethod;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.util.Optional;
import java.util.Set;

/**
 * Two checks before any controller runs:
 *  1. CSRF: every state-changing request (POST, PUT, PATCH, DELETE) must carry the session's token.
 *  2. Access: handlers marked @RequireUser need a signed-in user, @RequireAdmin an admin.
 *     Guests are sent to /login, or /admin/login for admin pages (htmx requests get an HX-Redirect, since htmx won't follow a 302 into a full page).
 *     A signed-in non-admin gets 404 on admin pages: no hint that they exist.
 */
@Component
public class AuthInterceptor implements HandlerInterceptor {

    private static final Set<String> SAFE_METHODS = Set.of("GET", "HEAD", "OPTIONS", "TRACE");

    private final DevAuth devAuth;

    public AuthInterceptor(DevAuth devAuth) {
        this.devAuth = devAuth;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) throws Exception {
        if (request.getDispatcherType() == DispatcherType.ERROR) {
            return true; // rendering the error page for a request that was already refused
        }
        if (!SAFE_METHODS.contains(request.getMethod()) && !CsrfTokens.isValid(request)) {
            response.sendError(HttpStatus.FORBIDDEN.value(),
                    "This form has expired (missing or invalid CSRF token). Reload the page and try again.");
            return false;
        }
        if (devAuth.active()) {
            devAuth.signInIfNeeded(request); // testing mode: everyone is the dev admin, so no access check can fail
        }
        if (!(handler instanceof HandlerMethod method)) {
            return true; // static resources, error pages
        }
        boolean needsAdmin = has(method, RequireAdmin.class);
        boolean needsUser = needsAdmin || has(method, RequireUser.class);
        if (!needsUser) {
            return true;
        }
        Optional<CurrentUser> user = Sessions.current(request);
        if (user.isEmpty()) {
            sendToLogin(needsAdmin ? "/admin/login" : "/login", request, response);
            return false;
        }
        if (needsAdmin && !user.get().isAdmin()) {
            response.sendError(HttpStatus.NOT_FOUND.value());
            return false;
        }
        return true;
    }

    private static boolean has(HandlerMethod m, Class<? extends java.lang.annotation.Annotation> a) {
        return m.hasMethodAnnotation(a) || m.getBeanType().isAnnotationPresent(a);
    }

    private static void sendToLogin(String page, HttpServletRequest request, HttpServletResponse response) throws Exception {
        boolean htmx = request.getHeader("HX-Request") != null;
        // For htmx the request URL is a fragment endpoint; come back to the page the user was on instead.
        String back = htmx ? pagePath(request.getHeader("HX-Current-URL")) : currentPath(request);
        if (!"GET".equals(request.getMethod()) && !htmx) {
            back = null; // can't replay a POST after login
        }
        String login = UriComponentsBuilder.fromPath(page)
                .queryParamIfPresent("next", Optional.ofNullable(back))
                .encode().build().toUriString();
        if (htmx) {
            response.setHeader("HX-Redirect", login);
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
        } else {
            response.sendRedirect(login);
        }
    }

    private static String currentPath(HttpServletRequest request) {
        String query = request.getQueryString();
        return request.getRequestURI() + (query == null ? "" : "?" + query);
    }

    /** Path and query of HX-Current-URL (a full URL); never trust its host. */
    private static String pagePath(String currentUrl) {
        if (currentUrl == null) {
            return null;
        }
        try {
            URI uri = URI.create(currentUrl);
            String path = uri.getRawPath();
            if (path == null || path.isEmpty()) {
                return null;
            }
            return path + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
