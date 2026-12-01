package dev.scaleit.web;

import dev.scaleit.auth.CsrfTokens;
import dev.scaleit.auth.CurrentUser;
import dev.scaleit.auth.Sessions;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ModelAttribute;

/** Values every page needs: who is signed in (for the nav), and the CSRF token (for forms and htmx). */
@ControllerAdvice
public class GlobalModel {

    @ModelAttribute("currentUser")
    public CurrentUser currentUser(HttpServletRequest request) {
        return Sessions.current(request).orElse(null);
    }

    @ModelAttribute("csrfToken")
    public String csrfToken(HttpServletRequest request) {
        return CsrfTokens.tokenFor(request);
    }
}
