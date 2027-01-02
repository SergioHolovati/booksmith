package com.booksmith.manuscript.api;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Um ornamento de canto desenhado por traços (01/01/2027, "ornamentos com IA"): a metade de cima de um canto de 500 x
 * 500 (o braço da borda de cima e a metade do motivo do canto), que é espelhada na diagonal para formar o canto todo,
 * no mesmo traço fino dos ornamentos da casa. O que a IA devolve nunca vira SVG ou HTML direto: só estes traços,
 * conferidos por {@link #cleaned}, e o desenho sai daqui (PNG com Java2D, sem dependência de SVG).
 *
 * @param strokes os traços aceitos, na ordem
 */
public record OrnamentDrawing(List<Stroke> strokes) {

    /** Lado do desenho (o mesmo dos PNGs dos ornamentos da casa). */
    public static final int SIZE = 500;
    /** Traço fino: ~0,14 mm no PDF com 14 mm, acima do mínimo da gráfica. */
    static final float WIDTH = 5f;
    static final int MAX_STROKES = 16;
    static final int MAX_PATH = 700;
    /** Folga acima da diagonal: um ponto de controle pode passar um pouco dela sem estragar o espelho. */
    static final double DIAGONAL_SLACK = 12;
    private static final Color INK = new Color(0x2b, 0x2b, 0x2b);
    private static final Pattern COMMAND = Pattern.compile("([MLCQSZ])([^MLCQSZ]*)");
    private static final Pattern NUMBER = Pattern.compile("-?\\d+(?:\\.\\d+)?");
    private static final Pattern ALLOWED = Pattern.compile("[MLCQSZ0-9.,\\s-]+");

    /**
     * Um traço: {@code line} (dados de path só com M, L, C, Q, S e Z absolutos) ou {@code dot} (bolinha cheia).
     */
    public record Stroke(String kind, String d, Double cx, Double cy, Double r) {

        public static Stroke line(String d) {
            return new Stroke("line", d, null, null, null);
        }

        public static Stroke dot(double cx, double cy, double r) {
            return new Stroke("dot", null, cx, cy, r);
        }
    }

    public OrnamentDrawing {
        strokes = strokes == null ? List.of() : List.copyOf(strokes);
    }

    /** Sem nenhum traço aceito: não serve como ornamento. */
    public boolean empty() {
        return strokes.isEmpty();
    }

    /**
     * Só os traços que cabem nas regras: dentro da tela, acima da diagonal (com folga), path curto com os comandos
     * permitidos e o número certo de valores, bolinha de raio 2 a 10. O resto fica de fora, sem erro; até
     * {@link #MAX_STROKES} traços.
     */
    public static OrnamentDrawing cleaned(List<Stroke> strokes) {
        List<Stroke> kept = new ArrayList<>();
        for (Stroke stroke : strokes == null ? List.<Stroke>of() : strokes) {
            if (kept.size() == MAX_STROKES) {
                break;
            }
            Stroke clean = clean(stroke);
            if (clean != null) {
                kept.add(clean);
            }
        }
        return new OrnamentDrawing(kept);
    }

    private static Stroke clean(Stroke stroke) {
        if (stroke == null || stroke.kind() == null) {
            return null;
        }
        if ("line".equals(stroke.kind())) {
            String d = normalizedPath(stroke.d());
            return d == null ? null : Stroke.line(d);
        }
        if ("dot".equals(stroke.kind()) && stroke.cx() != null && stroke.cy() != null && stroke.r() != null) {
            double cx = stroke.cx();
            double cy = stroke.cy();
            double r = stroke.r();
            if (inside(cx, cy) && r >= 2 && r <= 10) {
                return Stroke.dot(round(cx), round(cy), round(r));
            }
        }
        return null;
    }

    /** O path conferido e reescrito (números com no máximo 1 casa, separados por espaço), ou null se não serve. */
    static String normalizedPath(String d) {
        if (d == null) {
            return null;
        }
        String text = d.strip();
        if (text.isEmpty() || text.length() > MAX_PATH || !ALLOWED.matcher(text).matches() || text.charAt(0) != 'M') {
            return null;
        }
        StringBuilder out = new StringBuilder();
        Matcher command = COMMAND.matcher(text);
        int consumed = 0;
        while (command.find()) {
            if (!text.substring(consumed, command.start()).isBlank()) {
                return null;
            }
            consumed = command.end();
            char letter = command.group(1).charAt(0);
            List<Double> numbers = numbers(command.group(2));
            int arity = arity(letter);
            if (arity == 0 ? !numbers.isEmpty() : numbers.isEmpty() || numbers.size() % arity != 0) {
                return null;
            }
            for (int i = 0; i < numbers.size(); i += 2) {
                if (!inside(numbers.get(i), numbers.get(i + 1))) {
                    return null;
                }
            }
            if (!out.isEmpty()) {
                out.append(' ');
            }
            out.append(letter);
            for (int i = 0; i < numbers.size(); i++) {
                out.append(i == 0 ? "" : " ").append(format(round(numbers.get(i))));
            }
        }
        return consumed == text.length() || text.substring(consumed).isBlank() ? out.toString() : null;
    }

    private static List<Double> numbers(String args) {
        List<Double> numbers = new ArrayList<>();
        Matcher number = NUMBER.matcher(args);
        while (number.find()) {
            numbers.add(Double.parseDouble(number.group()));
        }
        return numbers;
    }

    private static int arity(char command) {
        return switch (command) {
            case 'M', 'L' -> 2;
            case 'C' -> 6;
            case 'Q', 'S' -> 4;
            default -> 0;
        };
    }

    private static boolean inside(double x, double y) {
        return x >= 0 && x <= SIZE && y >= 0 && y <= SIZE && y <= x + DIAGONAL_SLACK;
    }

    private static double round(double value) {
        return Math.round(value * 10) / 10.0;
    }

    private static String format(double value) {
        return value == Math.rint(value) ? Long.toString((long) value) : String.format(Locale.ROOT, "%.1f", value);
    }

    /** Os quatro cantos do PDF: tl (o desenho), tr, bl e br (espelhados). */
    public static final List<String> CORNERS = List.of("tl", "tr", "bl", "br");

    /** O canto em PNG 500 x 500 com fundo transparente. */
    public byte[] png(String corner) {
        BufferedImage image = new BufferedImage(SIZE, SIZE, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            g.setColor(INK);
            g.setStroke(new BasicStroke(WIDTH, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
            g.transform(cornerTransform(corner));
            Path2D lines = new Path2D.Double();
            List<Ellipse2D> dots = new ArrayList<>();
            for (Stroke stroke : strokes) {
                if ("line".equals(stroke.kind())) {
                    lines.append(path(stroke.d()), false);
                } else {
                    dots.add(new Ellipse2D.Double(stroke.cx() - stroke.r(), stroke.cy() - stroke.r(), 2 * stroke.r(),
                            2 * stroke.r()));
                }
            }
            // A metade desenhada e o espelho na diagonal (x ↔ y)
            for (AffineTransform half : List.of(new AffineTransform(), new AffineTransform(0, 1, 1, 0, 0, 0))) {
                g.draw(half.createTransformedShape(lines));
                dots.forEach(dot -> g.fill(half.createTransformedShape(dot)));
            }
        } finally {
            g.dispose();
        }
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try {
            javax.imageio.ImageIO.write(image, "png", bytes);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return bytes.toByteArray();
    }

    private static AffineTransform cornerTransform(String corner) {
        return switch (corner == null ? "tl" : corner) {
            case "tr" -> new AffineTransform(-1, 0, 0, 1, SIZE, 0);
            case "bl" -> new AffineTransform(1, 0, 0, -1, 0, SIZE);
            case "br" -> new AffineTransform(-1, 0, 0, -1, SIZE, SIZE);
            default -> new AffineTransform();
        };
    }

    /** O path já conferido em forma geométrica (S reflete o último ponto de controle da curva anterior). */
    static Path2D path(String d) {
        Path2D path = new Path2D.Double();
        double x = 0;
        double y = 0;
        double startX = 0;
        double startY = 0;
        double lastControlX = Double.NaN;
        double lastControlY = Double.NaN;
        Matcher command = COMMAND.matcher(d);
        while (command.find()) {
            char letter = command.group(1).charAt(0);
            List<Double> n = numbers(command.group(2));
            int arity = arity(letter);
            if (arity == 0) {
                path.closePath();
                x = startX;
                y = startY;
                lastControlX = Double.NaN;
                continue;
            }
            for (int i = 0; i + arity <= n.size(); i += arity) {
                switch (letter) {
                    case 'M' -> {
                        if (i == 0) {
                            path.moveTo(n.get(0), n.get(1));
                            startX = n.get(0);
                            startY = n.get(1);
                        } else {
                            path.lineTo(n.get(i), n.get(i + 1));
                        }
                        lastControlX = Double.NaN;
                    }
                    case 'L' -> {
                        path.lineTo(n.get(i), n.get(i + 1));
                        lastControlX = Double.NaN;
                    }
                    case 'C' -> {
                        path.curveTo(n.get(i), n.get(i + 1), n.get(i + 2), n.get(i + 3), n.get(i + 4), n.get(i + 5));
                        lastControlX = n.get(i + 2);
                        lastControlY = n.get(i + 3);
                    }
                    case 'Q' -> {
                        path.quadTo(n.get(i), n.get(i + 1), n.get(i + 2), n.get(i + 3));
                        lastControlX = Double.NaN;
                    }
                    default -> {
                        double c1x = Double.isNaN(lastControlX) ? x : 2 * x - lastControlX;
                        double c1y = Double.isNaN(lastControlX) ? y : 2 * y - lastControlY;
                        path.curveTo(c1x, c1y, n.get(i), n.get(i + 1), n.get(i + 2), n.get(i + 3));
                        lastControlX = n.get(i);
                        lastControlY = n.get(i + 1);
                    }
                }
                x = n.get(i + arity - 2);
                y = n.get(i + arity - 1);
            }
        }
        return path;
    }
}
