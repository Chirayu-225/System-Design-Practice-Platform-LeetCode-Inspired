package dev.scaleit;

import org.slf4j.LoggerFactory;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.context.properties.ConfigurationPropertiesScan;
import org.springframework.scheduling.annotation.EnableScheduling;

@SpringBootApplication
@ConfigurationPropertiesScan
@EnableScheduling
public class ScaleItApplication {

    public static void main(String[] args) {
        SpringApplication.run(ScaleItApplication.class, args);
        // On a small host this explains slowness: with one CPU, one busy virtual thread could stop all others.
        int cpus = Runtime.getRuntime().availableProcessors();
        LoggerFactory.getLogger(ScaleItApplication.class).info("CPUs seen by the JVM: {}, carrier threads for requests: {}",
                cpus, System.getProperty("jdk.virtualThreadScheduler.parallelism", String.valueOf(cpus)));
    }
}
