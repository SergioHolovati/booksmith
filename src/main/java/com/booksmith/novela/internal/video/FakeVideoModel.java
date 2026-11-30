package com.booksmith.novela.internal.video;

import java.nio.charset.StandardCharsets;

/** Vídeo de teste, sem custo (desenvolvimento e testes automáticos): pronto na primeira consulta. */
class FakeVideoModel implements VideoModel {

    /** O começo de um MP4 (caixa ftyp): o suficiente para o armazenamento aceitar; não toca. */
    private static final byte[] BYTES = mp4();

    private static byte[] mp4() {
        byte[] box = new byte[24];
        box[3] = 24;
        System.arraycopy("ftypisom".getBytes(StandardCharsets.US_ASCII), 0, box, 4, 8);
        box[14] = 2;
        System.arraycopy("isommp41".getBytes(StandardCharsets.US_ASCII), 0, box, 16, 8);
        return box;
    }

    @Override
    public String provider() {
        return "fake";
    }

    @Override
    public String model() {
        return "fake";
    }

    @Override
    public int seconds() {
        return 5;
    }

    @Override
    public Job submit(String prompt, String image) {
        return new Job("fake://status", "fake://result");
    }

    @Override
    public Check check(Job job) {
        return new Check("ready", BYTES.clone(), null);
    }
}
