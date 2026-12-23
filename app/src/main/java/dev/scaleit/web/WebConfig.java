package dev.scaleit.web;

import dev.scaleit.auth.AuthInterceptor;
import org.springframework.context.annotation.Configuration;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

@Configuration
public class WebConfig implements WebMvcConfigurer {

    private final AuthInterceptor auth;

    private final GraderWaker waker;

    public WebConfig(AuthInterceptor auth, GraderWaker waker) {
        this.auth = auth;
        this.waker = waker;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        // /error renders the error page for a request that already failed; checking it again would loop.
        registry.addInterceptor(auth).excludePathPatterns("/error");
        registry.addInterceptor(waker).excludePathPatterns("/error");
    }
}
