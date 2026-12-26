package dev.scaleit.auth;

import dev.scaleit.auth.UserService.BusyException;
import dev.scaleit.auth.UserService.ThrottledException;
import dev.scaleit.domain.AppUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.Optional;

/** Two doors: /login for everyone (Google, see SecurityConfig) and /admin/login (password, admins only). */
@Controller
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);
    private static final String ADMIN_HOME = "/admin/problems";

    private final UserService users;
    private final AuthProperties props;
    private final OAuthClients clients;

    public AuthController(UserService users, AuthProperties props, OAuthClients clients) {
        this.users = users;
        this.props = props;
        this.clients = clients;
    }

    @GetMapping("/login")
    public String loginPage(@RequestParam(required = false) String next, @RequestParam(required = false) String error,
                            Model model, HttpServletRequest request) {
        if (Sessions.current(request).isPresent()) {
            return "redirect:" + Sessions.safeNext(next);
        }
        if (error == null) { // after a failed try, keep the page the person was heading for
            Sessions.rememberNext(request, next);
        } else {
            model.addAttribute("error", OAuthError.of(error).message());
        }
        model.addAttribute("providers", clients.providers());
        model.addAttribute("registrationOpen", props.registrationOpen());
        return "auth/login";
    }

    @GetMapping("/admin/login")
    public String adminLoginPage(@RequestParam(required = false) String next, Model model, HttpServletRequest request) {
        if (Sessions.current(request).filter(CurrentUser::isAdmin).isPresent()) {
            return "redirect:" + adminNext(next);
        }
        model.addAttribute("next", adminNext(next));
        return "auth/admin-login";
    }

    @PostMapping("/admin/login")
    public String adminLogin(@RequestParam(defaultValue = "") String username,
                             @RequestParam(defaultValue = "") String password,
                             @RequestParam(required = false) String next,
                             Model model, HttpServletRequest request, HttpServletResponse response) {
        Optional<AppUser> admin;
        try {
            admin = users.authenticateAdmin(username, password, request.getRemoteAddr());
        } catch (ThrottledException e) {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            return loginError(model, username, next, "Too many failed sign-ins. Wait 15 minutes and try again.");
        } catch (BusyException e) {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            return loginError(model, username, next, "Another sign-in is being checked. Try again in a few seconds.");
        }
        if (admin.isEmpty()) {
            // The address is what throttling counts: after deploying, this shows the proxy setup is right.
            log.info("Failed sign-in from {}", request.getRemoteAddr());
            // Same message for a wrong password, an unknown name and an account that isn't an admin.
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
            return loginError(model, username, next, "Wrong username or password.");
        }
        Sessions.signIn(request, admin.get());
        return "redirect:" + adminNext(next);
    }

    private static String loginError(Model model, String username, String next, String error) {
        model.addAttribute("error", error);
        model.addAttribute("username", username);
        model.addAttribute("next", adminNext(next));
        return "auth/admin-login";
    }

    private static String adminNext(String next) {
        return next == null || next.isBlank() ? ADMIN_HOME : Sessions.safeNext(next);
    }

    /** POST (with the CSRF token), so another site can't sign you out with an image tag. */
    @PostMapping("/logout")
    public String logout(HttpServletRequest request) {
        Sessions.signOut(request);
        return "redirect:/problems";
    }
}
