package com.booksmith.novela.internal.video;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;

/**
 * Vídeo de teste, sem custo (desenvolvimento e testes automáticos): pronto na primeira consulta. É um MP4 de verdade
 * (5 segundos, 11 KB, um degradê), para a moderação dos quadros e a montagem do filme funcionarem como em produção.
 */
class FakeVideoModel implements VideoModel {

    private static final byte[] BYTES = mp4();

    private static byte[] mp4() {
        try (InputStream in = FakeVideoModel.class.getResourceAsStream("/novela/fake-scene.mp4")) {
            if (in == null) {
                throw new IllegalStateException("novela/fake-scene.mp4 não encontrado");
            }
            return in.readAllBytes();
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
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
    public boolean canEdit() {
        return true;
    }

    /** Como o Seedance (o de produção): o quadro e as folhas vão como referência, e a continuidade também. */
    @Override
    public boolean usesReferences() {
        return true;
    }

    @Override
    public Job submit(Shot shot) {
        return new Job("fake://status", "fake://result");
    }

    /** Sem fornecedor de verdade: qualquer chave no formato serve (para testar o cadastro). */
    @Override
    public KeyCheck verifyKey(String apiKey) {
        return KeyCheck.VALID;
    }

    @Override
    public Check check(Job job) {
        return new Check("ready", BYTES.clone(), null);
    }
}
