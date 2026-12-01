package dev.scaleit.auth;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SessionsTest {

    @Test
    void keepsLocalPaths() {
        assertEquals("/attempts/5", Sessions.safeNext("/attempts/5"));
        assertEquals("/problems?tag=rag&page=2", Sessions.safeNext("/problems?tag=rag&page=2"));
    }

    @Test
    void refusesAnythingThatCouldLeaveTheSite() {
        for (String bad : new String[]{null, "", "  ", "https://evil.com", "//evil.com", "/\\evil.com",
                "evil.com", "javascript:alert(1)", "/ok\r\nSet-Cookie: x=1"}) {
            assertEquals("/problems", Sessions.safeNext(bad), String.valueOf(bad));
        }
    }
}
