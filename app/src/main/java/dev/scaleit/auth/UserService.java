package dev.scaleit.auth;

import dev.scaleit.domain.AppUser;
import dev.scaleit.domain.Role;
import dev.scaleit.repo.UserRepository;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.net.InetAddress;
import java.net.UnknownHostException;
import java.time.Clock;
import java.time.Duration;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;

import dev.scaleit.web.SlidingWindowLimiter;

@Service
public class UserService {

    /** A user-facing reason the registration was refused. */
    public static class RegistrationException extends RuntimeException {
        public RegistrationException(String message) {
            super(message);
        }
    }

    /** Too many failed logins for this account or this address: wait. */
    public static class ThrottledException extends RuntimeException {
    }

    /** Another password is being checked right now: try again in a moment. */
    public static class BusyException extends RuntimeException {
    }

    static final Pattern USERNAME = Pattern.compile("^[A-Za-z0-9_.-]{3,30}$");
    static final int MIN_PASSWORD = 10;
    static final int MAX_PASSWORD = 128;

    private final UserRepository users;
    private final PasswordHasher hasher;
    /** Hash of a random password: unknown usernames still pay for one PBKDF2, so timing doesn't reveal which names exist. */
    private final String dummyHash;
    private final Semaphore checking = new Semaphore(1);
    private final SlidingWindowLimiter failuresPerAccount = new SlidingWindowLimiter(10, Duration.ofMinutes(15), Clock.systemUTC());
    private final SlidingWindowLimiter failuresPerAddress = new SlidingWindowLimiter(30, Duration.ofMinutes(15), Clock.systemUTC());

    @Autowired
    public UserService(UserRepository users) {
        this(users, new PasswordHasher());
    }

    UserService(UserRepository users, PasswordHasher hasher) {
        this.users = users;
        this.hasher = hasher;
        this.dummyHash = hasher.hash(java.util.UUID.randomUUID().toString());
    }

    /** Accounts with a password: the admin and the dev user. People sign in through OAuthAccounts instead. */
    @Transactional
    public AppUser register(String username, String password, Role role) {
        String name = username == null ? "" : username.strip();
        if (!USERNAME.matcher(name).matches()) {
            throw new RegistrationException("Username must be 3-30 characters: letters, digits, '.', '_' or '-'.");
        }
        checkPassword(password);
        if (users.findByUsername(name).isPresent()) {
            throw new RegistrationException("That username is taken.");
        }
        try {
            return users.saveAndFlush(new AppUser(name, hasher.hash(password), role));
        } catch (DataIntegrityViolationException e) {
            throw new RegistrationException("That username is taken."); // lost a race with the same name
        }
    }

    /**
     * Password sign-in, for admins only: any other account behaves exactly like an unknown username.
     *
     * Not transactional: the lookup returns its database connection before the slow password check starts.
     *
     * @param address client address, for the per-address failure limit
     * @throws ThrottledException after too many recent failures for this account or address
     * @throws BusyException      if another sign-in is being checked at this moment
     */
    public Optional<AppUser> authenticateAdmin(String username, String password, String address) {
        String name = username == null ? "" : username.strip();
        // No account can have such a name; refusing it here also keeps huge names out of the limiter's memory.
        if (!USERNAME.matcher(name).matches() || password == null || password.length() > MAX_PASSWORD) {
            return Optional.empty();
        }
        // One check at a time: a check is pure CPU work, and a burst of them would starve every other request.
        // It also means no guess can slip between looking at the limit and recording a failure.
        if (!checking.tryAcquire()) {
            throw new BusyException();
        }
        try {
            return check(name, password, name.toLowerCase(Locale.ROOT), network(address));
        } finally {
            checking.release();
        }
    }

    private Optional<AppUser> check(String name, String password, String accountKey, String addressKey) {
        // Refuse before checking the password, otherwise a locked-out guesser still learns when a guess is right.
        if (failuresPerAccount.isExhausted(accountKey) || failuresPerAddress.isExhausted(addressKey)) {
            throw new ThrottledException();
        }
        Optional<AppUser> user = users.findByUsername(name).filter(AppUser::isAdmin);
        boolean ok = hasher.matches(password, user.map(AppUser::getPasswordHash).orElse(dummyHash)) && user.isPresent();
        if (ok) {
            failuresPerAccount.reset(accountKey);
            return user;
        }
        failuresPerAccount.tryAcquire(accountKey);
        failuresPerAddress.tryAcquire(addressKey);
        return Optional.empty();
    }

    /** The throttle key for an address. An IPv6 client usually owns a whole /64 and can change the rest at will. */
    static String network(String address) {
        if (address == null) {
            return "?";
        }
        if (address.indexOf(':') < 0) {
            return address;
        }
        try {
            byte[] bytes = InetAddress.getByName(address).getAddress(); // with a colon it is parsed, never looked up
            return bytes.length == 16 ? HexFormat.of().formatHex(bytes, 0, 8) + "/64" : address;
        } catch (UnknownHostException e) {
            return address;
        }
    }

    static void checkPassword(String password) {
        if (password == null || password.length() < MIN_PASSWORD || password.length() > MAX_PASSWORD) {
            throw new RegistrationException("Password must be " + MIN_PASSWORD + "-" + MAX_PASSWORD + " characters.");
        }
        if (password.isBlank()) {
            throw new RegistrationException("Password can't be only spaces.");
        }
    }
}
