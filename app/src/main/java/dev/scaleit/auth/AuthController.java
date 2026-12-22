package dev.scaleit.auth;

import dev.scaleit.auth.UserService.RegistrationException;
import dev.scaleit.auth.UserService.ThrottledException;
import dev.scaleit.domain.AppUser;
import dev.scaleit.domain.Role;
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

@Controller
public class AuthController {

    private static final Logger log = LoggerFactory.getLogger(AuthController.class);

    private final UserService users;
    private final AuthProperties props;

    public AuthController(UserService users, AuthProperties props) {
        this.users = users;
        this.props = props;
    }

    @GetMapping("/login")
    public String loginPage(@RequestParam(required = false) String next, Model model, HttpServletRequest request) {
        if (Sessions.current(request).isPresent()) {
            return "redirect:" + Sessions.safeNext(next);
        }
        model.addAttribute("next", Sessions.safeNext(next));
        model.addAttribute("registrationOpen", props.registrationOpen());
        return "auth/login";
    }

    @PostMapping("/login")
    public String login(@RequestParam(defaultValue = "") String username,
                        @RequestParam(defaultValue = "") String password,
                        @RequestParam(required = false) String next,
                        Model model, HttpServletRequest request, HttpServletResponse response) {
        Optional<AppUser> user;
        try {
            user = users.authenticate(username, password, request.getRemoteAddr());
        } catch (ThrottledException e) {
            response.setStatus(HttpStatus.TOO_MANY_REQUESTS.value());
            return loginError(model, username, next, "Too many failed sign-ins. Wait 15 minutes and try again.");
        }
        if (user.isEmpty()) {
            // The address is what throttling counts: after deploying, this shows the proxy setup is right.
            log.info("Failed sign-in from {}", request.getRemoteAddr());
            // Same message whether the username exists or not.
            response.setStatus(HttpStatus.UNAUTHORIZED.value());
            return loginError(model, username, next, "Wrong username or password.");
        }
        Sessions.signIn(request, user.get());
        return "redirect:" + Sessions.safeNext(next);
    }

    private String loginError(Model model, String username, String next, String error) {
        model.addAttribute("error", error);
        model.addAttribute("username", username);
        model.addAttribute("next", Sessions.safeNext(next));
        model.addAttribute("registrationOpen", props.registrationOpen());
        return "auth/login";
    }

    @GetMapping("/register")
    public String registerPage(@RequestParam(required = false) String next, Model model) {
        if (!props.registrationOpen()) {
            return "redirect:/login";
        }
        model.addAttribute("next", Sessions.safeNext(next));
        return "auth/register";
    }

    @PostMapping("/register")
    public String register(@RequestParam(defaultValue = "") String username,
                           @RequestParam(defaultValue = "") String password,
                           @RequestParam(defaultValue = "") String confirm,
                           @RequestParam(required = false) String next,
                           Model model, HttpServletRequest request, HttpServletResponse response) {
        if (!props.registrationOpen()) {
            return "redirect:/login";
        }
        try {
            if (!password.equals(confirm)) {
                throw new RegistrationException("The two passwords don't match.");
            }
            AppUser user = users.register(username, password, Role.USER);
            Sessions.signIn(request, user);
            return "redirect:" + Sessions.safeNext(next);
        } catch (RegistrationException e) {
            response.setStatus(HttpStatus.BAD_REQUEST.value());
            model.addAttribute("error", e.getMessage());
            model.addAttribute("username", username);
            model.addAttribute("next", Sessions.safeNext(next));
            return "auth/register";
        }
    }

    /** POST (with the CSRF token), so another site can't sign you out with an image tag. */
    @PostMapping("/logout")
    public String logout(HttpServletRequest request) {
        Sessions.signOut(request);
        return "redirect:/problems";
    }
}
