package br.folha.scanner;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Rascunho de tinta (1.55, P9): o desenho sobrevive à morte do processo —
 * save/load, apagar sem traços, descarte, JSON corrompido e tolerância do
 * fromJson (traço vazio e ponto malformado ignorados; ponto fora de 0–1 é
 * limitado ao intervalo).
 */
public final class InkDraftTest {
    public static void main(String[] args) throws Exception {
        File cache = Files.createTempDirectory("inkdraft-test").toFile();
        try {
            File source = new File(cache, "foto.jpg");
            List<List<float[]>> strokes = new ArrayList<>();
            strokes.add(Arrays.asList(new float[]{0.1f, 0.2f}, new float[]{0.3f, 0.4f}));
            strokes.add(Arrays.asList(new float[]{0.5f, 0.5f}));

            // Round-trip: salva e carrega os mesmos traços.
            InkDraft.save(cache, source, 0, strokes);
            check(InkDraft.file(cache, source, 0).isFile(), "O rascunho existe após o save.");
            List<List<float[]>> loaded = InkDraft.load(cache, source, 0);
            check(loaded.size() == 2, "Carrega os 2 traços.");
            check(loaded.get(0).size() == 2 && loaded.get(0).get(1)[0] == 0.3f && loaded.get(0).get(1)[1] == 0.4f,
                    "As coordenadas sobrevivem ao round-trip.");
            check(InkDraft.load(cache, source, 1).isEmpty(),
                    "Outro índice não vê o rascunho (o arquivo é por página).");

            // Sem traços, o save apaga o rascunho; discard também apaga.
            InkDraft.save(cache, source, 0, new ArrayList<>());
            check(!InkDraft.file(cache, source, 0).isFile(), "Salvar sem traços apaga o rascunho.");
            InkDraft.save(cache, source, 0, strokes);
            InkDraft.discard(cache, source, 0);
            check(!InkDraft.file(cache, source, 0).isFile(), "discard() apaga o rascunho.");

            // JSON corrompido no disco: load devolve vazio, sem lançar.
            Files.write(InkDraft.file(cache, source, 0).toPath(), "isto não é json".getBytes(StandardCharsets.UTF_8));
            check(InkDraft.load(cache, source, 0).isEmpty(), "Rascunho corrompido carrega vazio.");

            // fromJson tolerante: traço vazio e ponto malformado somem; ponto
            // fora de 0–1 é limitado ao intervalo, não descartado.
            List<List<float[]>> tolerant = InkDraft.fromJson(
                    "[[[0.1,0.2],[1.5,-0.2]],[],[[0.5]],\"lixo\",[[0.3,0.4]]]");
            check(tolerant.size() == 2, "fromJson() ignora traço vazio e entrada malformada.");
            check(tolerant.get(0).get(1)[0] == 1f && tolerant.get(0).get(1)[1] == 0f,
                    "Ponto fora de 0–1 é limitado para (1, 0).");
            check(tolerant.get(1).get(0)[0] == 0.3f, "O traço válido depois do lixo sobrevive.");
            check(InkDraft.fromJson(null).isEmpty(), "fromJson(null) é vazio.");
            check(InkDraft.fromJson("não-json").isEmpty(), "fromJson() com JSON inválido é vazio.");

            System.out.println("InkDraft: round-trip, apagar, descarte, corrompido e tolerância passaram.");
        } finally {
            deleteTree(cache);
        }
    }

    private static void deleteTree(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) deleteTree(child);
        }
        file.delete();
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
