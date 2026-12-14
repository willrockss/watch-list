package io.kluev.watchlist;

import io.nflow.engine.config.EngineConfiguration;
import io.nflow.rest.config.RestConfiguration;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Import;
import org.springframework.scheduling.annotation.EnableAsync;
import org.springframework.scheduling.annotation.EnableScheduling;

@EnableAsync
@EnableScheduling
@SpringBootApplication
@Import({EngineConfiguration.class, RestConfiguration.class})
public class WatchListApplication {

    static void main(final String[] args) {
        SpringApplication.run(WatchListApplication.class, args);
    }

}