package com.booksmith.novela.internal.video;

import com.booksmith.common.error.ApiException;
import org.springframework.http.HttpStatus;

/** Sem chave do fal.ai: o vídeo fica desligado (o resto da novela funciona). */
class OffVideoModel implements VideoModel {

    @Override
    public String provider() {
        return "off";
    }

    @Override
    public String model() {
        return "";
    }

    @Override
    public int seconds() {
        return 5;
    }

    @Override
    public Job submit(String prompt, String image) {
        throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "video_disabled",
                "O vídeo da novela está desligado neste servidor.");
    }

    @Override
    public Check check(Job job) {
        return new Check("failed", null, "O vídeo da novela está desligado neste servidor.");
    }
}
