package br.folha.scanner;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Testa a persistência de lotes em JVM. Precisa de um org.json de verdade no classpath:
 * o android.jar só traz stubs que lançam "Stub!". O recent() também precisa do stub de
 * android.util.Log gerado pelo run.sh, porque o Log do android.jar é outro stub.
 */
public final class BatchStoreTest {
    public static void main(String[] args) throws Exception {
        File root = Files.createTempDirectory("batchstore-test").toFile();
        try {
            BatchStore store = new BatchStore(root);

            // Salva um lote com 2 páginas, uma com edit, e carrega de volta.
            File first = photo(root, "foto1.jpg");
            File second = photo(root, "foto2.jpg");
            float[] corners = {0.1f, 0.2f, 0.9f, 0.15f, 0.95f, 0.85f, 0.05f, 0.9f};
            BatchStore.Edit edit = new BatchStore.Edit(corners, 5, ScanFilters.CLEAN);
            BatchStore.Batch batch = store.createSingle(first, edit);
            check(batch.pages.size() == 1, "Lote criado com 1 página.");
            check(batch.title.startsWith(Settings.prefix()), "Título padrão usa o prefixo.");
            check(batch.id().matches("[a-f0-9-]{36}"), "Id do lote é um UUID.");
            batch = store.append(batch, Collections.singletonList(second));
            BatchStore.Edit curved = new BatchStore.Edit(corners, 2, ScanFilters.ENHANCE,
                    new BookCurve(true, 0.1f, -0.05f), 1);
            batch = store.editPage(batch, 1, curved);
            batch = store.rename(batch, "Prova de história");
            check(batch.pages.size() == 2, "Lote com 2 páginas após o append.");

            BatchStore.Batch loaded = store.load(batch.id());
            check(loaded.title.equals("Prova de história"), "Título sobrevive ao save/load.");
            check(loaded.pages.size() == 2, "Carrega as 2 páginas.");
            check(loaded.complete == batch.complete, "Flag complete sobrevive ao save/load.");
            check(loaded.updated == batch.updated, "Carimbo updated sobrevive ao save/load.");
            BatchStore.Edit firstEdit = loaded.pages.get(0).edit;
            check(firstEdit != null, "A primeira página mantém o edit.");
            check(Arrays.equals(firstEdit.corners, corners), "Os cantos sobrevivem ao save/load.");
            check(firstEdit.turns == 1, "turns 5 vira 1 (floorMod 4) no save/load.");
            check(firstEdit.filter == ScanFilters.CLEAN, "O filtro sobrevive ao save/load.");
            check(firstEdit.curve == BookCurve.FLAT || !firstEdit.curve.curved(),
                    "Edit sem curva volta sem curva.");
            BatchStore.Edit secondEdit = loaded.pages.get(1).edit;
            check(secondEdit != null, "A segunda página mantém o edit aplicado depois.");
            check(secondEdit.filter == ScanFilters.ENHANCE, "O filtro do segundo edit sobrevive.");
            check(secondEdit.turns == 2, "turns do segundo edit sobrevive.");
            check(secondEdit.format == 1, "O formato do segundo edit sobrevive.");
            check(secondEdit.curve.vertical, "A curva vertical sobrevive.");
            check(Math.abs(secondEdit.curve.start - 0.1f) < 0.001f, "O início da curva sobrevive.");
            check(Math.abs(secondEdit.curve.end + 0.05f) < 0.001f, "O fim da curva sobrevive.");
            check(loaded.selectedPages().size() == 2, "As duas páginas nascem selecionadas.");
            check(loaded.pages.get(0).source.isFile(), "A foto da página existe no disco.");
            check(loaded.pages.get(0).source.getName().endsWith(".jpg"), "A foto é copiada como .jpg.");

            // O save é atômico: não sobra arquivo temporário no diretório do lote.
            String[] leftovers = batch.directory.list((dir, name) -> name.endsWith(".tmp"));
            check(leftovers != null && leftovers.length == 0, "Save não deixa .tmp no lote.");
            check(new File(batch.directory, "batch.json").isFile(), "batch.json existe no lote.");

            // rename inválido e complete sem seleção falham com IOException.
            final BatchStore.Batch renamedBatch = batch;
            expectIo(() -> store.rename(renamedBatch, "   "), "rename vazio");
            BatchStore.Batch single = store.createSingle(photo(root, "foto3.jpg"), null);
            BatchStore.Batch unselected = store.update(single,
                    Collections.singletonList(new BatchStore.Page(single.pages.get(0).source, false, null)));
            expectIo(() -> store.complete(unselected), "complete sem seleção");
            BatchStore.Batch done = store.complete(batch);
            check(store.load(done.id()).complete, "complete() marca o lote como completo.");

            // batch.json corrompido: JSON inválido e JSON válido sem o campo
            // pages ainda falham; uma página ruim (1.55, P2) não apaga mais
            // o lote inteiro — ela é ignorada e as boas ficam.
            String badId = "11111111-2222-3333-4444-555555555555";
            writeBatch(root, badId, "{isto nao e json");
            expectLoadIo(store, badId, "JSON inválido");
            writeBatch(root, badId, "{\"updated\": 1, \"title\": \"x\", \"complete\": false}");
            expectLoadIo(store, badId, "JSON válido sem o campo pages");
            writeBatch(root, badId, "{\"updated\": 1, \"pages\": [{\"selected\": true}]}");
            check(store.load(badId).pages.isEmpty(),
                    "página sem o campo source é ignorada, sem apagar o lote.");
            writeBatch(root, badId, "{\"updated\": 1, \"pages\": [{\"source\": \"foto.png\", \"selected\": true}]}");
            check(store.load(badId).pages.isEmpty(),
                    "nome de foto fora do padrão uuid.jpg é ignorado.");
            expectLoadIo(store, "nao-um-uuid", "id fora do padrão");
            expectLoadIo(store, "22222222-3333-4444-5555-666666666666", "lote inexistente");
            // Uma página ruim no meio das boas: só ela some (P2).
            String mixedId = "12121212-3434-5656-7878-909090909090";
            writeBatch(root, mixedId, "{\"updated\": 1, \"title\": \"misto\", \"complete\": false, \"pages\": ["
                    + "{\"source\": \"aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee.jpg\", \"selected\": true}, "
                    + "{\"selected\": true}, "
                    + "{\"source\": \"bbbbbbbb-cccc-dddd-eeee-ffffffffffff.jpg\", \"selected\": false}]}");
            new File(new File(root, mixedId), "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee.jpg").createNewFile();
            new File(new File(root, mixedId), "bbbbbbbb-cccc-dddd-eeee-ffffffffffff.jpg").createNewFile();
            BatchStore.Batch mixed = store.load(mixedId);
            check(mixed.pages.size() == 2, "página ruim no meio das boas: só ela some, as boas ficam.");
            check(mixed.pages.get(0).selected && !mixed.pages.get(1).selected,
                    "as páginas boas mantêm a seleção.");
            store.delete(mixed);

            // recent() ignora o lote corrompido e lista os válidos, do mais recente ao mais antigo.
            Thread.sleep(10);
            BatchStore.Batch newer = store.createSingle(photo(root, "foto4.jpg"), null);
            List<BatchStore.Batch> recent = store.recent();
            check(recent.size() == 3, "recent() lista os 3 lotes válidos e ignora o corrompido.");
            check(recent.get(0).id().equals(newer.id()), "recent() ordena do mais recente ao mais antigo.");
            for (BatchStore.Batch item : recent) {
                check(!item.id().equals(badId), "recent() não inclui o lote corrompido.");
            }

            // Marca de recorte incerto (1.38): append com um edit por foto,
            // persistência em batch.json, compatibilidade com lotes antigos
            // (sem "reviewCrop") e limpeza da marca ao editar a página.
            BatchStore.Batch uncertain = store.append(batch,
                    Collections.singletonList(photo(root, "foto5.jpg")),
                    Collections.singletonList(edit), new boolean[] {true});
            check(uncertain.pages.size() == 3, "Append com edit por foto adiciona a página.");
            check(uncertain.pages.get(2).edit != null, "A página nova guarda o edit automático.");
            check(uncertain.pages.get(2).cropUncertain, "A página nova nasce marcada como incerta.");
            check(!uncertain.pages.get(0).cropUncertain && !uncertain.pages.get(1).cropUncertain,
                    "As páginas antigas do lote não ganham a marca.");
            BatchStore.Batch reloaded = store.load(uncertain.id());
            check(reloaded.pages.get(2).cropUncertain, "A marca de incerto sobrevive ao save/load.");
            check(!reloaded.pages.get(0).cropUncertain, "Página sem marca continua sem marca após o load.");
            BatchStore.Batch edited = store.editPage(reloaded, 2, edit);
            check(!edited.pages.get(2).cropUncertain, "Editar a página limpa a marca de incerto.");
            check(store.load(edited.id()).pages.get(2).cropUncertain == false,
                    "A limpeza da marca sobrevive ao save/load.");
            String legacyId = "33333333-4444-5555-6666-777777777777";
            writeBatch(root, legacyId, "{\"updated\": 1, \"title\": \"antigo\", \"complete\": false, "
                    + "\"pages\": [{\"source\": \"aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee.jpg\", \"selected\": true}]}");
            // A foto do lote antigo precisa existir para o load não falhar em outro ponto;
            // aqui só interessa que a ausência de "reviewCrop" não quebra o load.
            new File(new File(root, legacyId), "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee.jpg").createNewFile();
            BatchStore.Batch legacy = store.load(legacyId);
            check(!legacy.pages.get(0).cropUncertain,
                    "Lote antigo sem reviewCrop carrega com a marca desligada.");
            store.delete(legacy);

            // Filtro por foto (1.41): append com filtro por foto, persistência
            // em batch.json, compatibilidade com lotes antigos (sem "filter"
            // ou com valor inválido) e sobrevivência a update e a editPage.
            float[] corners2 = {0.2f, 0.2f, 0.8f, 0.2f, 0.8f, 0.8f, 0.2f, 0.8f};
            BatchStore.Edit edit2 = new BatchStore.Edit(corners2, 0, ScanFilters.GRAY);
            BatchStore.Batch filtered = store.append(uncertain,
                    Collections.singletonList(photo(root, "foto6.jpg")),
                    Collections.singletonList(edit2), null,
                    Collections.singletonList(ScanFilters.ENHANCE));
            check(filtered.pages.size() == 4, "Append com filtro por foto adiciona a página.");
            check(filtered.pages.get(3).filter == ScanFilters.ENHANCE,
                    "A página nova guarda o filtro passado no append.");
            check(filtered.pages.get(3).edit.filter == ScanFilters.GRAY,
                    "O edit da página mantém o próprio filtro no append.");
            String savedJson = new String(Files.readAllBytes(
                    new File(filtered.directory, "batch.json").toPath()), StandardCharsets.UTF_8);
            check(savedJson.contains("\"filter\":\"ENHANCE\""),
                    "batch.json persiste o filtro da página.");
            BatchStore.Batch filteredLoad = store.load(filtered.id());
            check(filteredLoad.pages.get(3).filter == ScanFilters.ENHANCE,
                    "O filtro da página sobrevive ao save/load.");
            check(filteredLoad.pages.get(3).edit.filter == ScanFilters.ENHANCE,
                    "O filtro da página prevalece sobre o do edit no load.");
            // update (troca de seleção) e editPage não resetam o filtro.
            List<BatchStore.Page> toggled = new java.util.ArrayList<>();
            for (BatchStore.Page page : filteredLoad.pages) {
                toggled.add(new BatchStore.Page(page.source, !page.selected, page.edit, page.cropUncertain,
                        page.filter));
            }
            BatchStore.Batch toggledBatch = store.update(filteredLoad, toggled);
            check(store.load(toggledBatch.id()).pages.get(3).filter == ScanFilters.ENHANCE,
                    "O filtro sobrevive ao update (troca de seleção).");
            BatchStore.Edit reedited = new BatchStore.Edit(corners2, 1, ScanFilters.WARM);
            BatchStore.Batch editedFilter = store.editPage(toggledBatch, 3, reedited);
            check(store.load(editedFilter.id()).pages.get(3).filter == ScanFilters.WARM,
                    "editPage sincroniza o filtro da página com o do edit salvo.");
            check(store.load(editedFilter.id()).pages.get(3).edit.filter == ScanFilters.WARM,
                    "O edit salvo guarda o filtro novo.");
            // Lote antigo sem "filter": filtro nulo; valor inválido: nulo também.
            String legacyFilterId = "44444444-5555-6666-7777-888888888888";
            writeBatch(root, legacyFilterId, "{\"updated\": 1, \"title\": \"antigo\", \"complete\": false, "
                    + "\"pages\": [{\"source\": \"aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee.jpg\", \"selected\": true}]}");
            new File(new File(root, legacyFilterId), "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee.jpg").createNewFile();
            BatchStore.Batch legacyFilter = store.load(legacyFilterId);
            check(legacyFilter.pages.get(0).filter == null,
                    "Lote antigo sem filter carrega com filtro nulo.");
            String badFilterId = "55555555-6666-7777-8888-999999999999";
            writeBatch(root, badFilterId, "{\"updated\": 1, \"title\": \"filtro ruim\", \"complete\": false, "
                    + "\"pages\": [{\"source\": \"aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee.jpg\", \"selected\": true, "
                    + "\"filter\": \"INEXISTENTE\"}]}");
            new File(new File(root, badFilterId), "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee.jpg").createNewFile();
            BatchStore.Batch badFilter = store.load(badFilterId);
            check(badFilter.pages.get(0).filter == null,
                    "Filtro inválido em batch.json carrega com filtro nulo.");
            store.delete(legacyFilter);
            store.delete(badFilter);

            // Ajustes do Realce avançado (1.52): persistência por página.
            // Página nova nasce com 50/50/50 e o batch.json continua limpo.
            BatchStore.Batch adjusted = store.createSingle(photo(root, "foto7.jpg"), edit2);
            check(adjusted.pages.get(0).brightness == 50 && adjusted.pages.get(0).contrast == 50
                            && adjusted.pages.get(0).detail == 50,
                    "Página nova nasce com ajustes 50/50/50.");
            String defaultJson = new String(Files.readAllBytes(
                    new File(adjusted.directory, "batch.json").toPath()), StandardCharsets.UTF_8);
            check(!defaultJson.contains("brightness") && !defaultJson.contains("contrast")
                            && !defaultJson.contains("detail"),
                    "Ajustes 50/50/50 não são gravados em batch.json.");
            // setPageAdjustments persiste só os ajustes, sem tocar no resto.
            BatchStore.Batch withAdjust = store.setPageAdjustments(adjusted, 0, 70, 60, 80);
            check(withAdjust.pages.get(0).brightness == 70, "setPageAdjustments guarda o brilho.");
            check(withAdjust.pages.get(0).contrast == 60, "setPageAdjustments guarda o contraste.");
            check(withAdjust.pages.get(0).detail == 80, "setPageAdjustments guarda o detalhe.");
            check(withAdjust.pages.get(0).edit.filter == ScanFilters.GRAY,
                    "setPageAdjustments não muda o edit.");
            check(withAdjust.pages.get(0).filter == ScanFilters.GRAY,
                    "setPageAdjustments não muda o filtro da página.");
            String adjustedJson = new String(Files.readAllBytes(
                    new File(withAdjust.directory, "batch.json").toPath()), StandardCharsets.UTF_8);
            check(adjustedJson.contains("\"brightness\":70") && adjustedJson.contains("\"contrast\":60")
                            && adjustedJson.contains("\"detail\":80"),
                    "batch.json persiste os três ajustes.");
            BatchStore.Batch adjustedLoad = store.load(withAdjust.id());
            check(adjustedLoad.pages.get(0).brightness == 70 && adjustedLoad.pages.get(0).contrast == 60
                            && adjustedLoad.pages.get(0).detail == 80,
                    "Os ajustes sobrevivem ao save/load.");
            // O caso do painel: Realce avançado com 70/60/80.
            // 1.55 (P1): o editPage usa os ajustes DO EDIT — antes, o save
            // do editor envolvia o snapshot com os valores da prévia e o
            // editPage os descartava: mover os sliders e tocar "Salvar
            // ajuste" sem apertar ✓ perdia os ajustes em silêncio.
            BatchStore.Edit advancedEdit = new BatchStore.Edit(corners2, 0, ScanFilters.REALCE_AVANCADO)
                    .withAdjustments(70, 60, 80);
            BatchStore.Batch advancedBatch = store.editPage(adjustedLoad, 0, advancedEdit);
            check(advancedBatch.pages.get(0).filter == ScanFilters.REALCE_AVANCADO,
                    "editPage com Realce avançado guarda o filtro.");
            check(advancedBatch.pages.get(0).brightness == 70 && advancedBatch.pages.get(0).contrast == 60
                            && advancedBatch.pages.get(0).detail == 80,
                    "editPage guarda os ajustes do Edit.");
            BatchStore.Batch advancedLoad = store.load(advancedBatch.id());
            check(advancedLoad.pages.get(0).filter == ScanFilters.REALCE_AVANCADO
                            && advancedLoad.pages.get(0).brightness == 70
                            && advancedLoad.pages.get(0).contrast == 60
                            && advancedLoad.pages.get(0).detail == 80,
                    "Página com Realce avançado e ajustes 70/60/80 sobrevive ao save/load.");
            // O caso do bug: a Page tinha 30/40/50 e o Edit traz 70/60/80 —
            // valem os do Edit, não os da Page.
            BatchStore.Batch resetPage = store.setPageAdjustments(advancedBatch, 0, 30, 40, 50);
            BatchStore.Batch fixedBatch = store.editPage(resetPage, 0, advancedEdit);
            check(fixedBatch.pages.get(0).brightness == 70 && fixedBatch.pages.get(0).contrast == 60
                            && fixedBatch.pages.get(0).detail == 80,
                    "editPage com Edit 70/60/80 sobre Page 30/40/50 guarda 70/60/80 (P1).");
            // E o inverso: Edit neutro zera os ajustes da Page (o Edit é a
            // fonte — o editor sempre o constrói com os valores da prévia).
            BatchStore.Edit neutralEdit = new BatchStore.Edit(corners2, 0, ScanFilters.REALCE_AVANCADO);
            BatchStore.Batch neutralBatch = store.editPage(fixedBatch, 0, neutralEdit);
            check(neutralBatch.pages.get(0).brightness == 50 && neutralBatch.pages.get(0).contrast == 50
                            && neutralBatch.pages.get(0).detail == 50,
                    "editPage com Edit neutro sobre Page 70/60/80 guarda 50/50/50.");
            // Valores fora de 0–100 são limitados, no save e no load.
            BatchStore.Batch clamped = store.setPageAdjustments(advancedBatch, 0, 150, -20, 101);
            check(clamped.pages.get(0).brightness == 100, "Brilho acima de 100 é limitado a 100.");
            check(clamped.pages.get(0).contrast == 0, "Contraste abaixo de 0 é limitado a 0.");
            check(clamped.pages.get(0).detail == 100, "Detalhe acima de 100 é limitado a 100.");
            check(store.load(clamped.id()).pages.get(0).brightness == 100
                            && store.load(clamped.id()).pages.get(0).contrast == 0
                            && store.load(clamped.id()).pages.get(0).detail == 100,
                    "Os limites sobrevivem ao save/load.");
            // update (troca de seleção) com a página reconstruída preserva os ajustes.
            List<BatchStore.Page> reselected = new java.util.ArrayList<>();
            for (BatchStore.Page page : store.load(clamped.id()).pages) {
                reselected.add(new BatchStore.Page(page.source, !page.selected, page.edit, page.cropUncertain,
                        page.filter, page.brightness, page.contrast, page.detail));
            }
            BatchStore.Batch reselectedBatch = store.update(store.load(clamped.id()), reselected);
            BatchStore.Page reselectedPage = store.load(reselectedBatch.id()).pages.get(0);
            check(reselectedPage.brightness == 100 && reselectedPage.contrast == 0
                            && reselectedPage.detail == 100,
                    "Os ajustes sobrevivem ao update (troca de seleção).");
            // Lote antigo sem as chaves carrega com 50/50/50; valores fora
            // da faixa no JSON cru são limitados no load.
            String legacyAdjustId = "66666666-7777-8888-9999-aaaaaaaaaaaa";
            writeBatch(root, legacyAdjustId, "{\"updated\": 1, \"title\": \"antigo\", \"complete\": false, "
                    + "\"pages\": [{\"source\": \"aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee.jpg\", \"selected\": true}]}");
            new File(new File(root, legacyAdjustId), "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee.jpg").createNewFile();
            BatchStore.Batch legacyAdjust = store.load(legacyAdjustId);
            check(legacyAdjust.pages.get(0).brightness == 50 && legacyAdjust.pages.get(0).contrast == 50
                            && legacyAdjust.pages.get(0).detail == 50,
                    "Lote antigo sem as chaves carrega com 50/50/50.");
            store.delete(legacyAdjust);
            String clampedJsonId = "77777777-8888-9999-aaaa-bbbbbbbbbbbb";
            writeBatch(root, clampedJsonId, "{\"updated\": 1, \"title\": \"faixa\", \"complete\": false, "
                    + "\"pages\": [{\"source\": \"aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee.jpg\", \"selected\": true, "
                    + "\"brightness\": 250, \"contrast\": -30, \"detail\": 42}]}");
            new File(new File(root, clampedJsonId), "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee.jpg").createNewFile();
            BatchStore.Batch clampedJson = store.load(clampedJsonId);
            check(clampedJson.pages.get(0).brightness == 100,
                    "Brilho 250 no JSON é limitado a 100 no load.");
            check(clampedJson.pages.get(0).contrast == 0,
                    "Contraste -30 no JSON é limitado a 0 no load.");
            check(clampedJson.pages.get(0).detail == 42, "Detalhe dentro da faixa sobrevive ao load.");
            store.delete(clampedJson);
            store.delete(reselectedBatch);

            // delete() remove o diretório do lote.
            store.delete(newer);
            check(!newer.directory.exists(), "delete() remove o diretório do lote.");
            check(store.recent().size() == 2, "recent() não lista mais o lote apagado.");

            // Cópia de segurança do batch.json (1.55, P3): corromper o
            // batch.json faz o load cair para o .bak.
            BatchStore.Batch backed = store.createSingle(photo(root, "foto8.jpg"), null);
            store.rename(backed, backed.title); // segundo save: cria o .bak com o JSON bom
            check(new File(backed.directory, "batch.json.bak").isFile(), "o .bak existe após o segundo save.");
            File backedJson = new File(backed.directory, "batch.json");
            String goodJson = new String(Files.readAllBytes(backedJson.toPath()), StandardCharsets.UTF_8);
            Files.write(backedJson.toPath(), "{isto nao e json".getBytes(StandardCharsets.UTF_8));
            BatchStore.Batch fromBackup = store.load(backed.id());
            check(fromBackup.pages.size() == 1, "batch.json corrompido carrega do .bak (P3).");
            // Sem .bak válido, o lote continua inválido.
            Files.write(new File(backed.directory, "batch.json.bak").toPath(),
                    "{tambem nao e json".getBytes(StandardCharsets.UTF_8));
            expectLoadIo(store, backed.id(), "batch.json e .bak corrompidos");
            // Restaurar o bom: o próximo save recria o .bak.
            Files.write(backedJson.toPath(), goodJson.getBytes(StandardCharsets.UTF_8));
            new File(backed.directory, "batch.json.bak").delete();
            store.rename(store.load(backed.id()), backed.title);
            check(store.load(backed.id()).pages.size() == 1, "o lote volta após restaurar o JSON.");
            check(new File(backed.directory, "batch.json.bak").isFile(), "o .bak é recriado no save seguinte.");

            // rename relê do disco (1.55, P4): uma mudança feita fora
            // (outro caminho) entre o load e o rename não se perde.
            BatchStore.Batch fresh = store.load(backed.id());
            org.json.JSONObject disk = new org.json.JSONObject(goodJson);
            disk.getJSONArray("pages").getJSONObject(0).put("filter", "ENHANCE");
            Files.write(backedJson.toPath(), disk.toString().getBytes(StandardCharsets.UTF_8));
            BatchStore.Batch renamed = store.rename(fresh, "renomeado");
            BatchStore.Batch renamedReloaded = store.load(renamed.id());
            check(renamedReloaded.title.equals("renomeado"), "rename muda o título.");
            check(renamedReloaded.pages.get(0).filter == ScanFilters.ENHANCE,
                    "rename preserva a mudança feita no disco (P4).");

            // delete() limpa temporários scan-*.tmp do diretório (1.55, P6).
            new File(backed.directory, "scan-1234.tmp").createNewFile();
            new File(backed.directory, "scan-5678.tmp").createNewFile();
            store.delete(renamed);
            check(!renamed.directory.exists(), "delete() remove o diretório com os .tmp (P6).");

            // Varredura de órfãos (1.55, P8): .jpg sem página some; o
            // referenciado fica; diretório sem batch.json some inteiro.
            BatchStore.Batch swept = store.createSingle(photo(root, "foto9.jpg"), null);
            File orphanJpg = new File(swept.directory, "11111111-2222-3333-4444-555555555555.jpg");
            orphanJpg.createNewFile();
            File noBatch = new File(root, "99999999-8888-7777-6666-555555555555");
            noBatch.mkdirs();
            new File(noBatch, "22222222-3333-4444-5555-666666666666.jpg").createNewFile();
            int removed = store.sweepOrphans();
            check(removed >= 2, "sweepOrphans remove o .jpg órfão e o diretório sem lote (P8).");
            check(!orphanJpg.exists(), "o .jpg órfão some na varredura.");
            check(!noBatch.exists(), "o diretório sem batch.json some na varredura.");
            check(swept.pages.get(0).source.isFile(), "o .jpg referenciado fica na varredura.");
            // Lote que carregou vazio: os .jpg ficam (P2+P8) — a varredura
            // não apaga o que pode voltar com o .bak.
            String emptyId = "12121212-1212-1212-1212-121212121212";
            writeBatch(root, emptyId, "{\"updated\": 1, \"pages\": [{\"selected\": true}]}");
            File keptJpg = new File(new File(root, emptyId), "33333333-4444-5555-6666-777777777777.jpg");
            keptJpg.createNewFile();
            store.sweepOrphans();
            check(keptJpg.isFile(), "lote vazio: os .jpg ficam na varredura (P2+P8).");
            deleteTree(new File(root, emptyId));
            store.delete(swept);

            System.out.println("Todos os testes do BatchStore passaram.");
        } finally {
            deleteTree(root);
        }
    }

    private static File photo(File root, String name) throws IOException {
        File file = new File(root, name);
        Files.write(file.toPath(), new byte[]{(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0, 1, 2, 3});
        return file;
    }

    private static void writeBatch(File root, String id, String json) throws IOException {
        File directory = new File(root, id);
        directory.mkdirs();
        Files.write(new File(directory, "batch.json").toPath(), json.getBytes(StandardCharsets.UTF_8));
    }

    private static void expectLoadIo(BatchStore store, String id, String description) {
        try {
            store.load(id);
            throw new AssertionError("load deveria falhar: " + description + ".");
        } catch (IOException expected) {
            // Comportamento esperado: lote inválido vira IOException, nunca crash.
        }
    }

    private interface StoreAction { void run() throws IOException; }

    private static void expectIo(StoreAction action, String description) {
        try {
            action.run();
            throw new AssertionError("A operação deveria falhar: " + description + ".");
        } catch (IOException expected) {
            // Comportamento esperado.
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
