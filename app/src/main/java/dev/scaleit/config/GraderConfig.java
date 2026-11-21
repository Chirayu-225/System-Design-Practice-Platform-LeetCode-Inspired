package dev.scaleit.config;

import dev.scaleit.grading.GraderProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.RestClient;

import java.net.http.HttpClient;

@Configuration
public class GraderConfig {

    /**
     * Blocking RestClient is fine here: jobs run on virtual threads, so a blocked call doesn't pin
     * an OS thread. The read timeout is checked at startup to exceed the budget sent to Python.
     */
    @Bean
    RestClient graderRestClient(RestClient.Builder builder, GraderProperties props, GradingContract contract) {
        HttpClient httpClient = HttpClient.newBuilder()
                // uvicorn speaks HTTP/1.1 only. The JDK default sends an h2c Upgrade header, which uvicorn
                // rejects on POSTs with a body ("Invalid HTTP request received" -> 400).
                .version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(props.connectTimeout())
                .build();
        JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
        factory.setReadTimeout(props.readTimeout());

        return builder
                .baseUrl(props.baseUrl())
                .requestFactory(factory)
                .defaultHeader("X-Grader-Token", props.token())
                .defaultHeader("X-Contract-Version", String.valueOf(contract.version()))
                .build();
    }
}
