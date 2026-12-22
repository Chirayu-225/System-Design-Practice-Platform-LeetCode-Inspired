package dev.scaleit.web;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletRequestWrapper;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.regex.Pattern;

/**
 * Behind a hosting proxy the socket address is the proxy's, so every visitor would share one sign-in
 * throttle. This makes getRemoteAddr() return the address from ONE header that the proxy always overwrites
 * (scaleit.proxy.client-ip-header). X-Forwarded-For is deliberately ignored: a proxy appends to it, so its
 * first entries are whatever the client typed. With no header configured, or a missing or odd value,
 * the socket address stays: stricter, never looser.
 */
@Component
public class ClientIpFilter extends OncePerRequestFilter {

    /** Shape of an IPv4 or IPv6 literal. Only used as a throttle key, so it is never resolved. */
    private static final Pattern ADDRESS = Pattern.compile("[0-9A-Fa-f:.]{2,45}");

    private final String header;

    public ClientIpFilter(@Value("${scaleit.proxy.client-ip-header:}") String header) {
        this.header = header.strip();
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        String value = header.isEmpty() ? null : request.getHeader(header);
        if (value == null || !ADDRESS.matcher(value.strip()).matches()) {
            chain.doFilter(request, response);
            return;
        }
        String client = value.strip();
        chain.doFilter(new HttpServletRequestWrapper(request) {
            @Override
            public String getRemoteAddr() {
                return client;
            }
        }, response);
    }
}
