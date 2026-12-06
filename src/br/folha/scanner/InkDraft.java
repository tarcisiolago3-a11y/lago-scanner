package br.folha.scanner;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;

/**
 * Rascunho dos traços de tinta (1.55, P9): antes, os traços viviam só em
 * memória e a morte do processo antes de "Concluir" perdia o desenho.
 * O rascunho é um JSON no cache, um por documento e página, salvo a cada
 * traço concluído e restaurado ao reabrir a mesma página; some quando o
 * PDF assinado é gerado, ou quando não resta nenhum traço. O cache não
 * tem retenção garantida, mas o rascunho é efêmero por natureza e a
 * limpeza de órfãos só o apaga com mais de 24 h (ver cleanOrphanCache).
 * Coordenadas normalizadas 0–1, no mesmo formato de PageInk.strokes.
 */
final class InkDraft {
    static File file(File cacheDir, File source, int index) {
        return new File(cacheDir, "ink-draft-"
                + Math.abs(source.getAbsolutePath().hashCode()) + "-" + index + ".json");
    }

    /** Salva o rascunho (escrita atômica via temporário); sem traços, apaga. */
    static void save(File cacheDir, File source, int index, List<List<float[]>> strokes) throws IOException {
        File target = file(cacheDir, source, index);
        if (strokes == null || strokes.isEmpty()) { target.delete(); return; }
        File temporary = new File(cacheDir, target.getName() + ".tmp");
        Files.write(temporary.toPath(), toJson(strokes).getBytes(StandardCharsets.UTF_8));
        if (!temporary.renameTo(target)) {
            temporary.delete();
            throw new IOException("Não foi possível salvar o rascunho.");
        }
    }

    /** Carrega o rascunho; ausente ou corrompido devolve lista vazia. */
    static List<List<float[]>> load(File cacheDir, File source, int index) {
        File target = file(cacheDir, source, index);
        if (!target.isFile()) return new ArrayList<>();
        try {
            return fromJson(new String(Files.readAllBytes(target.toPath()), StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException ignored) {
            return new ArrayList<>();
        }
    }

    static void discard(File cacheDir, File source, int index) {
        file(cacheDir, source, index).delete();
    }

    static String toJson(List<List<float[]>> strokes) {
        // O put(double) do stub de org.json do android.jar declara
        // JSONException (o org.json de verdade não lança aqui); o catch
        // existe só para o build compilar contra o stub.
        try {
            JSONArray all = new JSONArray();
            for (List<float[]> stroke : strokes) {
                JSONArray points = new JSONArray();
                for (float[] point : stroke) {
                    JSONArray pair = new JSONArray();
                    pair.put(point[0]);
                    pair.put(point[1]);
                    points.put(pair);
                }
                all.put(points);
            }
            return all.toString();
        } catch (JSONException impossible) {
            throw new IllegalStateException(impossible);
        }
    }

    /** Tolerante: traço vazio, ponto fora de 0–1 ou malformado é ignorado. */
    static List<List<float[]>> fromJson(String json) {
        List<List<float[]>> strokes = new ArrayList<>();
        if (json == null) return strokes;
        try {
            JSONArray all = new JSONArray(json);
            for (int i = 0; i < all.length(); i++) {
                JSONArray points = all.optJSONArray(i);
                if (points == null) continue;
                List<float[]> stroke = new ArrayList<>();
                for (int j = 0; j < points.length(); j++) {
                    JSONArray pair = points.optJSONArray(j);
                    if (pair == null || pair.length() < 2) continue;
                    float x = (float) pair.optDouble(0, Double.NaN);
                    float y = (float) pair.optDouble(1, Double.NaN);
                    if (!Float.isFinite(x) || !Float.isFinite(y)) continue;
                    stroke.add(new float[] {Math.min(1, Math.max(0, x)), Math.min(1, Math.max(0, y))});
                }
                if (!stroke.isEmpty()) strokes.add(stroke);
            }
        } catch (JSONException ignored) {
            // JSON inválido: rascunho perdido, não o desenho da tela.
        }
        return strokes;
    }
}
