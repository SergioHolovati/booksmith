package com.booksmith.novela.internal.video;

import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Slf4j
@Configuration
class VideoConfig {

    @Bean
    VideoModel videoModel(VideoProperties properties) {
        String provider = properties.effectiveProvider();
        log.info("Vídeo da novela: {} ({})", provider, "fal".equals(provider) ? properties.model() : "-");
        return switch (provider) {
            case "fal" -> new FalVideoClient(properties);
            case "fake" -> new FakeVideoModel();
            default -> new OffVideoModel();
        };
    }

    @Bean
    VideoProviders videoProviders(VideoModel videoModel, VideoProperties properties, HiggsfieldProperties higgsfield,
                                  @org.springframework.beans.factory.annotation.Value("${booksmith.novela.video.usd-per-second:0.48}")
                                  double usdPerSecond) {
        String provider = higgsfield.effectiveProvider();
        log.info("Vídeo da novela, segundo gerador: {}", provider);
        VideoModel second = switch (provider) {
            case "higgsfield" -> new HiggsfieldVideoClient(higgsfield, properties.seconds());
            case "fake" -> new FakeVideoModel();
            default -> null;
        };
        return new VideoProviders(videoModel, second, usdPerSecond, higgsfield.usdPerSecond());
    }
}
