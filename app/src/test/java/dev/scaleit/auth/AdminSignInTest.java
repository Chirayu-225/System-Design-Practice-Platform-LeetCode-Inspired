package dev.scaleit.auth;

import dev.scaleit.auth.UserService.BusyException;
import dev.scaleit.auth.UserService.ThrottledException;
import dev.scaleit.domain.AppUser;
import dev.scaleit.domain.Role;
import dev.scaleit.repo.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

/** A password check costs a lot of CPU, so strangers must not be able to start many of them. */
class AdminSignInTest {

    private final PasswordHasher fast = new PasswordHasher(1_000);
    private final PasswordHasher hasher = spy(fast);
    private final UserRepository repo = mock(UserRepository.class);
    private final UserService users = new UserService(repo, hasher);

    private String attempt(String name, String password, String address) {
        try {
            return users.authenticateAdmin(name, password, address).isPresent() ? "in" : "wrong";
        } catch (ThrottledException e) {
            return "throttled";
        } catch (BusyException e) {
            return "busy";
        }
    }

    @Test
    void aBurstOfParallelGuessesGetsNoMoreChecksThanTheLimitAndNeverTwoAtOnce() throws Exception {
        var running = new java.util.concurrent.atomic.AtomicInteger();
        var most = new java.util.concurrent.atomic.AtomicInteger();
        doAnswer(call -> {
            most.accumulateAndGet(running.incrementAndGet(), Math::max);
            Thread.sleep(20);
            running.decrementAndGet();
            return false;
        }).when(hasher).matches(any(), any());

        CountDownLatch go = new CountDownLatch(1);
        List<Future<String>> results = new ArrayList<>();
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            for (int i = 0; i < 40; i++) {
                results.add(pool.submit((Callable<String>) () -> {
                    go.await();
                    return attempt("boss", "wrong-password", "203.0.113.7");
                }));
            }
            go.countDown();
        }
        long checked = 0;
        for (Future<String> r : results) {
            checked += r.get().equals("wrong") ? 1 : 0;
        }
        assertTrue(checked >= 1 && checked <= 10, checked + " guesses were checked");
        assertEquals(1, most.get(), "checks at the same time");
    }

    @Test
    void aRefusalBecauseOfAnotherCheckCostsNoAttempt() throws Exception {
        CountDownLatch checking = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        doAnswer(call -> {
            checking.countDown();
            finish.await();
            return false;
        }).doReturn(false).when(hasher).matches(any(), any());
        try (var pool = Executors.newVirtualThreadPerTaskExecutor()) {
            pool.submit(() -> attempt("boss", "wrong-password", "203.0.113.7"));
            checking.await();
            try {
                for (int i = 0; i < 50; i++) {
                    assertEquals("busy", attempt("boss", "wrong-password", "203.0.113.7"));
                }
            } finally {
                finish.countDown();
            }
        }
        for (int i = 0; i < 9; i++) { // the 10 allowed failures, minus the one above
            assertEquals("wrong", attempt("boss", "wrong-password", "203.0.113.7"));
        }
        assertEquals("throttled", attempt("boss", "wrong-password", "203.0.113.7"));
    }

    @Test
    void aNameThatNoAccountCanHaveIsRefusedWithoutACheckOrALookup() {
        for (String name : new String[]{"x".repeat(2_000), "ab", "", null, "boss\nadmin"}) {
            assertEquals("wrong", attempt(name, "wrong-password", "203.0.113.7"));
        }
        verify(hasher, never()).matches(any(), any());
        verifyNoInteractions(repo);
    }

    @Test
    void theRightPasswordStillWorksAndClearsTheFailures() {
        AppUser boss = new AppUser("boss", fast.hash("the-right-password"), Role.ADMIN);
        when(repo.findByUsername("boss")).thenReturn(Optional.of(boss));
        for (int round = 0; round < 2; round++) {
            for (int i = 0; i < 9; i++) {
                assertEquals("wrong", attempt("boss", "wrong-password", "203.0.113.7"));
            }
            assertEquals("in", attempt("boss", "the-right-password", "203.0.113.7"));
        }
    }

    @Test
    void oneIpv6NetworkCountsAsOneAddress() {
        for (int i = 0; i < 30; i++) {
            assertEquals("wrong", attempt("nobody" + i, "wrong-password", "2001:db8:1:2::" + Integer.toHexString(i + 1)));
        }
        assertEquals("throttled", attempt("nobody30", "wrong-password", "2001:db8:1:2:ffff:1:2:3"), "same /64");
        assertEquals("wrong", attempt("nobody31", "wrong-password", "2001:db8:1:3::1"), "the next /64");
        assertEquals("wrong", attempt("nobody32", "wrong-password", "203.0.113.7"), "an IPv4 address");
    }

    @Test
    void noDatabaseConnectionIsHeldDuringTheCheck() throws Exception {
        assertNull(UserService.class.getMethod("authenticateAdmin", String.class, String.class, String.class)
                .getAnnotation(Transactional.class));
    }
}
