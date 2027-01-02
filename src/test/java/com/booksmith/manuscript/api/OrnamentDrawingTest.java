package com.booksmith.manuscript.api;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class OrnamentDrawingTest {

    private static final List<OrnamentDrawing.Stroke> VOLUTE = List.of(
            OrnamentDrawing.Stroke.line("M30 30 C 110 18, 150 74, 232 54 S 360 22, 466 34"),
            OrnamentDrawing.Stroke.line("M168 62 Q 200 110 250 84 L 254 60 Z"),
            OrnamentDrawing.Stroke.dot(476, 35, 6));

    @Test
    void goodStrokesAreKeptAndRewrittenWithOneDecimal() {
        var drawing = OrnamentDrawing.cleaned(List.of(
                OrnamentDrawing.Stroke.line("M30,30 C110.26,18 150,74 232,54")));
        assertThat(drawing.strokes()).singleElement()
                .extracting(OrnamentDrawing.Stroke::d).isEqualTo("M30 30 C110.3 18 150 74 232 54");
    }

    @Test
    void anythingOutsideTheRulesIsDropped() {
        var drawing = OrnamentDrawing.cleaned(List.of(
                // Abaixo da diagonal (o espelho cruzaria o outro braço)
                OrnamentDrawing.Stroke.line("M30 30 L 40 300"),
                // Arco, minúscula, fora da tela, lixo e script
                OrnamentDrawing.Stroke.line("M30 30 A 10 10 0 0 1 60 40"),
                OrnamentDrawing.Stroke.line("M30 30 l 40 10"),
                OrnamentDrawing.Stroke.line("M30 30 L 600 20"),
                OrnamentDrawing.Stroke.line("<script>alert(1)</script>"),
                OrnamentDrawing.Stroke.line("M30 30 C 1 2 3"),
                OrnamentDrawing.Stroke.line("L 30 30"),
                new OrnamentDrawing.Stroke("image", "x", null, null, null),
                OrnamentDrawing.Stroke.dot(40, 38, 30),
                OrnamentDrawing.Stroke.dot(40, 300, 5)));
        assertThat(drawing.empty()).isTrue();
    }

    @Test
    void atMostSixteenStrokes() {
        var many = java.util.stream.IntStream.range(0, 30)
                .mapToObj(i -> OrnamentDrawing.Stroke.dot(100 + i, 50, 4)).toList();
        assertThat(OrnamentDrawing.cleaned(many).strokes()).hasSize(16);
    }

    @Test
    void theDrawingBecomesAMirroredTransparentPngInEachCorner() throws Exception {
        var drawing = OrnamentDrawing.cleaned(VOLUTE);
        assertThat(drawing.strokes()).hasSize(3);
        BufferedImage tl = ImageIO.read(new ByteArrayInputStream(drawing.png("tl")));
        assertThat(tl.getWidth()).isEqualTo(500);
        assertThat(tl.getColorModel().hasAlpha()).isTrue();
        // O ponto do braço de cima (476, 35) e o espelho dele no braço da esquerda (35, 476); o miolo fica vazio
        assertThat(alpha(tl, 476, 35)).isGreaterThan(200);
        assertThat(alpha(tl, 35, 476)).isGreaterThan(200);
        assertThat(alpha(tl, 250, 250)).isZero();
        // No canto de cima à direita, espelhado no eixo x
        BufferedImage tr = ImageIO.read(new ByteArrayInputStream(drawing.png("tr")));
        assertThat(alpha(tr, 500 - 476, 35)).isGreaterThan(200);
        BufferedImage br = ImageIO.read(new ByteArrayInputStream(drawing.png("br")));
        assertThat(alpha(br, 500 - 476, 500 - 35)).isGreaterThan(200);
    }

    @Test
    void theAiOrnamentIsAcceptedInTheLayoutOnlyWithAValidId() {
        var id = java.util.UUID.randomUUID();
        assertThat(BookLayout.customOrnament("custom:" + id)).isEqualTo(id);
        assertThat(BookLayout.customOrnament("custom:nada")).isNull();
        assertThat(BookLayout.customOrnament("custom:" + id.toString().toUpperCase())).isNull();
        assertThat(BookLayout.customOrnament("floral")).isNull();
    }

    private static int alpha(BufferedImage image, int x, int y) {
        return image.getRGB(x, y) >>> 24;
    }
}
