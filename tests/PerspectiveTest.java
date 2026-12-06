package br.folha.scanner;

import java.util.Arrays;

public final class PerspectiveTest {
    private static final int PHOTO_WIDTH = 4000;
    private static final int PHOTO_HEIGHT = 3000;
    private static final double PAPER_ASPECT = .7;

    public static void main(String[] args) {
        assertAspect(65, 12, 3450, .005);
        assertAspect(55, -20, 3100, .005);
        assertAspect(12, 3, 3950, .01);
        assertAspect(38, 0, 3600, .005);
        assertAspect(0, 35, 3600, .005);
        verifyCornerSearch();
        verifyCoarseDetectionAndRefinement();
        verifyLowLuminanceContrastWithColor();
        assertTrue(!PageGeometry.validCrop(new float[] {0,0,1,1,1,0,0,1}), "Recorte cruzado");
        assertTrue(!PageGeometry.validCrop(new float[] {0,0,1,0,1,1,0,Float.NaN}), "Recorte não finito");
        System.out.println("Perspectiva: proporção em cinco inclinações, detecção, refinamento e recortes inválidos passaram.");
    }

    private static void assertAspect(double tilt, double turn, double focal, double tolerance) {
        float[] corners = projectedCorners(tilt, turn, focal);
        double actual = PageGeometry.aspect(corners, PHOTO_WIDTH, PHOTO_HEIGHT, 0);
        assertTrue(Math.abs(actual - PAPER_ASPECT) < tolerance,
                "Proporção em " + tilt + "° e " + turn + "°: " + actual);
    }

    private static float[] projectedCorners(double tilt, double turn, double focal) {
        double a = Math.toRadians(tilt), b = Math.toRadians(turn);
        float[] result = new float[8];
        for (int corner = 0; corner < 4; corner++) {
            double x = (corner == 0 || corner == 3 ? -.5 : .5) * PAPER_ASPECT;
            double y = corner < 2 ? -.5 : .5;
            double cameraX = Math.cos(b) * x + Math.sin(b) * Math.sin(a) * y;
            double cameraY = Math.cos(a) * y;
            double depth = 1.8 - Math.sin(b) * x + Math.cos(b) * Math.sin(a) * y;
            result[2 * corner] = (float) (PHOTO_WIDTH / 2.0 + focal * cameraX / depth);
            result[2 * corner + 1] = (float) (PHOTO_HEIGHT / 2.0 + focal * cameraY / depth);
        }
        return result;
    }

    private static void verifyCornerSearch() {
        int width = 1400, height = 1000;
        int left = 100, top = 90, right = 1100, bottom = 900;
        int[] luma = new int[width * height];
        Arrays.fill(luma, 205);
        for (int y = top; y < bottom; y++) {
            for (int x = left; x < right; x++) {
                int distance = Math.min(Math.min(x - left, right - x - 1),
                        Math.min(y - top, bottom - y - 1));
                luma[y * width + x] = distance >= 11 && distance < 14 ? 48 : 236;
            }
        }
        float[] coarse = {left/(float) width, top/(float) height, right/(float) width, top/(float) height,
                right/(float) width, bottom/(float) height, left/(float) width, bottom/(float) height};
        float[] result = CornerRefiner.refine(luma, width, height, coarse);
        for (int i = 0; i < 8; i++) {
            int size = i % 2 == 0 ? width : height;
            assertTrue(Math.abs(result[i] - coarse[i]) * size < 2,
                    "Margem impressa confundida com a borda no canto " + (i / 2));
        }
    }

    private static void verifyCoarseDetectionAndRefinement() {
        int width = 440, height = 330;
        float[] corners = projectedCorners(40, 22, 3400);
        for (int i = 0; i < corners.length; i++) {
            corners[i] /= i % 2 == 0 ? PHOTO_WIDTH : PHOTO_HEIGHT;
        }
        int[] image = new int[width * height];
        int[] luma = new int[image.length];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                boolean inside = true;
                for (int side = 0; side < 4; side++) {
                    int from = 2 * side, to = (from + 2) % 8;
                    float cross = (corners[to] - corners[from]) * ((y + .5f) / height - corners[from + 1])
                            - (corners[to + 1] - corners[from + 1]) * ((x + .5f) / width - corners[from]);
                    if (cross < 0) { inside = false; break; }
                }
                int level = inside ? 225 - y / 9 : 92 - y / 9;
                image[y * width + x] = 0xff000000 | level * 0x010101;
                luma[y * width + x] = level;
            }
        }
        float[] detected = DocumentEdges.detect(image, width, height);
        assertTrue(PageGeometry.validCrop(detected), "Página inclinada detectada na imagem");
        float[] refined = CornerRefiner.refine(luma, width, height, detected);
        for (int i = 0; i < 8; i++) {
            assertTrue(Math.abs(refined[i] - corners[i]) < .014, "Canto inclinado incorreto: " + i);
        }
    }

    private static void verifyLowLuminanceContrastWithColor() {
        int width = 300, height = 280;
        int desk = 0xffe25c6e;
        int luminance = DocumentEdges.edgeSignal(desk, false);
        int paper = 0xff000000 | luminance * 0x010101;
        int[] pixels = new int[width * height];
        Arrays.fill(pixels, desk);
        for (int y = 33; y < 248; y++) {
            int x1 = 42 + (y - 33) / 18;
            int x2 = 265 - (y - 33) / 10;
            Arrays.fill(pixels, y * width + x1, y * width + x2, paper);
        }
        assertTrue(DocumentEdges.detect(pixels, width, height) == null, "A luminância sozinha não separa o fundo.");
        DocumentEdges.PhotoContour contour = DocumentEdges.detectPhoto(pixels, width, height);
        assertTrue(contour != null && contour.chromatic, "A diferença de cor revela a borda.");
        assertTrue(Math.abs(contour.points[0] - 42f / width) < .02f, "Borda cromática no canto superior esquerdo.");
        assertTrue(Math.abs(contour.points[5] - 248f / height) < .02f, "Borda cromática no canto inferior direito.");
    }

    private static void assertTrue(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
