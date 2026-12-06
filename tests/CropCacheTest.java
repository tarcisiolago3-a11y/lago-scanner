package br.folha.scanner;

import java.io.File;
import java.nio.file.Files;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * P10c: o cache de inspectCrop (PagePreparation.CropCache) prova, em JVM, que
 * a segunda chamada com a mesma foto não re-detecta e que, após a invalidação,
 * a detecção roda de novo. O cache é testado pelo seu seam puro-Java
 * (CropKey + getOrDetect com fornecedor): o inspectCrop com Bitmap não roda
 * em JVM, mas o caminho de produção (inspectCropCached) passa por este mesmo
 * getOrDetect, com o fornecedor () -> inspectCrop(image).
 */
final class CropCacheTest {
    public static void main(String[] args) throws Exception {
        PagePreparation.CROP_CACHE.clear();
        File photo = File.createTempFile("foto-", ".jpg");
        Files.write(photo.toPath(), new byte[1000]);
        PagePreparation.CropKey key = PagePreparation.CropKey.of(photo, 1200, 1600);
        AtomicInteger detections = new AtomicInteger();
        float[] corners = {.1f, .1f, .9f, .1f, .9f, .9f, .1f, .9f};
        java.util.function.Supplier<PagePreparation.DetectedCrop> detect = () -> {
            detections.incrementAndGet();
            return new PagePreparation.DetectedCrop(corners.clone(), true);
        };

        // 1. Segunda chamada com a mesma foto não re-detecta.
        PagePreparation.DetectedCrop first = PagePreparation.CROP_CACHE.getOrDetect(key, detect);
        PagePreparation.DetectedCrop second = PagePreparation.CROP_CACHE.getOrDetect(key, detect);
        check(detections.get() == 1, "segunda chamada re-detectou: " + detections.get());
        check(java.util.Arrays.equals(first.corners, corners), "cantos da 1a chamada errados");
        check(java.util.Arrays.equals(second.corners, corners), "cantos da 2a chamada errados");

        // 2. Mesma foto decodificada com outras dimensões é outra entrada.
        PagePreparation.CROP_CACHE.getOrDetect(PagePreparation.CropKey.of(photo, 176, 234), detect);
        check(detections.get() == 2, "dimensões diferentes deviam re-detectar: " + detections.get());

        // 3. Mutar o array devolvido não corrompe o cache.
        second.corners[0] = .99f;
        PagePreparation.DetectedCrop third = PagePreparation.CROP_CACHE.getOrDetect(key, detect);
        check(detections.get() == 2, "leitura após mutação re-detectou: " + detections.get());
        check(third.corners[0] == .1f, "mutação vazou para o cache: " + third.corners[0]);

        // 4. Após a invalidação (página removida do lote), re-detecta.
        PagePreparation.CROP_CACHE.invalidate(photo);
        PagePreparation.CROP_CACHE.getOrDetect(key, detect);
        check(detections.get() == 3, "após invalidação não re-detectou: " + detections.get());

        // 5. Mesmo caminho com outro conteúdo (arquivo reescrito) não reaproveita.
        Files.write(photo.toPath(), new byte[2000]);
        PagePreparation.CROP_CACHE.getOrDetect(PagePreparation.CropKey.of(photo, 1200, 1600), detect);
        check(detections.get() == 4, "conteúdo diferente reaproveitou o cache: " + detections.get());

        // 6. Resultado sem contorno (cantos nulos) também é cacheado: a detecção
        // é determinística para os mesmos pixels, então falhar de novo é desperdício.
        AtomicInteger failures = new AtomicInteger();
        PagePreparation.CropKey missing = PagePreparation.CropKey.of(photo, 800, 600);
        java.util.function.Supplier<PagePreparation.DetectedCrop> noContour = () -> {
            failures.incrementAndGet();
            return new PagePreparation.DetectedCrop(null, false);
        };
        PagePreparation.CROP_CACHE.getOrDetect(missing, noContour);
        PagePreparation.DetectedCrop again = PagePreparation.CROP_CACHE.getOrDetect(missing, noContour);
        check(failures.get() == 1, "falha sem contorno re-detectou: " + failures.get());
        check(again.corners == null && !again.reliable, "falha cacheada perdeu o valor");

        // 7. Limite de entradas: o cache nunca retém mais que MAX_ENTRIES fotos.
        PagePreparation.CROP_CACHE.clear();
        for (int i = 0; i < 12; i++) {
            File other = File.createTempFile("foto-" + i + "-", ".jpg");
            Files.write(other.toPath(), new byte[100 + i]);
            PagePreparation.CROP_CACHE.getOrDetect(PagePreparation.CropKey.of(other, 1200, 1600), detect);
        }
        check(PagePreparation.CROP_CACHE.size() <= PagePreparation.CropCache.MAX_ENTRIES,
                "cache estourou o limite: " + PagePreparation.CROP_CACHE.size());
        check(PagePreparation.CROP_CACHE.size() == PagePreparation.CropCache.MAX_ENTRIES,
                "cache devia estar cheio no limite: " + PagePreparation.CROP_CACHE.size());

        System.out.println("CropCacheTest OK (deteccoes=" + detections.get()
                + ", falhas=" + failures.get() + ", tamanho=" + PagePreparation.CROP_CACHE.size() + ")");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
