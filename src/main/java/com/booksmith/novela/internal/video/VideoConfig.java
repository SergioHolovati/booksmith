package com.booksmith.novela.internal.video;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Slf4j
@Configuration
class VideoConfig {

    @Bean
    VideoModel videoModel(VideoProperties properties,
                          org.springframework.context.ApplicationEventPublisher publisher) {
        String provider = properties.effectiveProvider();
        log.info("Vídeo da novela: {} ({})", provider, "fal".equals(provider) ? properties.model() : "-");
        return switch (provider) {
            case "fal" -> new FalVideoClient(properties).publishingTo(publisher::publishEvent);
            case "fake" -> new FakeVideoModel();
            default -> new OffVideoModel();
        };
    }
}
