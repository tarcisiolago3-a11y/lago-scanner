package br.folha.scanner;

import java.util.Arrays;

/** 1.49 (P1/P2): amostra a ~360 px com média de bloco e sinal cromático NV21. */
public final class PreviewLumaTest {
    public static void main(String[] args) {
        verifySize360();
        verifyBlockAverage();
        verifyRotation90();
        verifyChromaFallback();
        System.out.println("PreviewLuma: 360 px, média de bloco, rotação e fallback cromático passaram.");
    }

    private static void verifySize360() {
        byte[] frame = nv21(960, 720, 150, 128, 128);
        PreviewLuma sample = PreviewLuma.read(frame, 960, 720, 0);
        assertTrue(sample != null && sample.width == 360 && sample.height == 270,
                "Amostra 960x720 vira 360x270, não " + (sample == null ? "null" : sample.width + "x" + sample.height));
    }

    private static void verifyBlockAverage() {
        // Listras verticais 0/255 por pixel: ponto mais próximo devolveria 0 ou
        // 255; a média de bloco fica no meio.
        int width = 960, height = 720;
        byte[] frame = new byte[width * height * 3 / 2];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) frame[y * width + x] = (byte) (x % 2 == 0 ? 0 : 255);
        }
        Arrays.fill(frame, width * height, frame.length, (byte) 128);
        PreviewLuma sample = PreviewLuma.read(frame, width, height, 0);
        for (int y = 10; y < sample.height - 10; y++) {
            for (int x = 10; x < sample.width - 10; x++) {
                int value = sample.pixels[y * sample.width + x] & 255;
                assertTrue(value >= 64 && value <= 192,
                        "Média de bloco fora do meio nas listras: " + value + " em (" + x + "," + y + ")");
            }
        }
    }

    private static void verifyRotation90() {
        int width = 400, height = 300;
        byte[] frame = nv21(width, height, 0, 128, 128);
        frame[0] = (byte) 255; // pixel cru (0,0): com rotação 90 vai para o canto superior direito.
        PreviewLuma sample = PreviewLuma.read(frame, width, height, 90);
        assertTrue(sample.width == 270 && sample.height == 360,
                "Rotação 90 troca os lados: " + sample.width + "x" + sample.height);
        int brightest = 0, bx = -1, by = -1;
        for (int y = 0; y < sample.height; y++) {
            for (int x = 0; x < sample.width; x++) {
                int value = sample.pixels[y * sample.width + x] & 255;
                if (value > brightest) { brightest = value; bx = x; by = y; }
            }
        }
        assertTrue(brightest > 0 && bx > sample.width / 2 && by < sample.height / 2,
                "Pixel claro da rotação 90 fora do canto superior direito: (" + bx + "," + by + ")");
    }

    private static void verifyChromaFallback() {
        // Y uniforme (luma não separa nada) e retângulo só de cor.
        int width = 480, height = 360;
        byte[] frame = nv21(width, height, 150, 128, 128);
        int uv = width * height;
        for (int y = 50; y < 310; y++) {
            for (int x = 60; x < 420; x += 2) {
                int index = uv + (y / 2) * width + (x / 2) * 2;
                frame[index] = (byte) 250; // V alto dentro do retângulo
                frame[index + 1] = (byte) 128;
            }
        }
        PreviewLuma luma = PreviewLuma.read(frame, width, height, 0);
        assertTrue(DocumentEdges.detect(luma.pixels, luma.width, luma.height) == null,
                "Luma uniforme não devia achar contorno.");
        PreviewLuma chroma = PreviewLuma.readChroma(frame, width, height, 0);
        assertTrue(chroma != null && chroma.width == luma.width && chroma.height == luma.height,
                "Croma na mesma grade da luma.");
        int inside = chroma.pixels[135 * chroma.width + 180] & 255;
        int outside = chroma.pixels[10 * chroma.width + 10] & 255;
        assertTrue(inside > 100 && outside < 10,
                "Sinal cromático dentro/fora: " + inside + "/" + outside);
        float[] detected = DocumentEdges.detect(chroma.pixels, chroma.width, chroma.height);
        assertTrue(PageGeometry.validCrop(detected), "Fallback cromático detecta o retângulo.");
        float[] expected = {60f / width, 50f / height, 420f / width, 50f / height,
                420f / width, 310f / height, 60f / width, 310f / height};
        for (int i = 0; i < 8; i++) {
            assertTrue(Math.abs(detected[i] - expected[i]) < .03f,
                    "Canto cromático " + i + ": " + detected[i] + " esperado " + expected[i]);
        }
        assertTrue(PreviewLuma.readChroma(new byte[10], width, height, 0) == null,
                "Buffer sem plano UV devolve null, não lixo.");
    }

    /** NV21 com Y uniforme e UV uniforme (V, U). */
    static byte[] nv21(int width, int height, int y, int v, int u) {
        byte[] frame = new byte[width * height * 3 / 2];
        Arrays.fill(frame, 0, width * height, (byte) y);
        for (int i = width * height; i < frame.length; i += 2) {
            frame[i] = (byte) v;
            frame[i + 1] = (byte) u;
        }
        return frame;
    }

    private static void assertTrue(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
