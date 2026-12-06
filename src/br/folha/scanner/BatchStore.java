package br.folha.scanner;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

final class BatchStore {
    private final File root;

    /**
     * Trava das escritas (1.55, P4): todas as mutações do lote passam por
     * ela, então duas gravações (worker e thread de UI) nunca se intercalam
     * no disco. As leituras não usam a trava: o save() escreve num
     * temporário e move atomicamente, então um leitor vê o lote velho ou o
     * novo, nunca um arquivo pela metade. A trava sozinha não basta contra
     * lost update de base velha — ver o reload dentro das tarefas do
     * worker na MainActivity (applyReviewAdjustments, setBatchPageFilter,
     * editBatchPage, updateBatch) e o reload interno de rename/complete.
     */
    private final Object writeLock = new Object();

    BatchStore(File root) { this.root = root; }

    static final class Edit {
        final float[] corners;
        final int turns;
        final ScanFilters filter;
        final BookCurve curve;
        final int format;
        /** Deslocamento do meio de cada borda (1.45, corrigido na 1.46): um
         * (dx, dy) por lado no quadrado unitário da página endireitada,
         * 0 = borda reta. Ver PageGeometry.bentEdgePoint. */
        final float[] edgeBends;
        /** Ajustes do painel da sessão de edição (1.54): Brilho, Contraste
         * e Detalhe, 0–100, 50 = neutro. Na foto única e na foto importada
         * o Edit é a fonte dos ajustes até virar Page (ver
         * {@link BatchStore#append}); na página de lote, a fonte é a Page
         * (ver {@link BatchStore#renderAdjustments}) — nunca somar as duas. */
        final int brightness, contrast, detail;

        Edit(float[] corners, int turns, ScanFilters filter) {
            this(corners, turns, filter, BookCurve.FLAT);
        }

        Edit(float[] corners, int turns, ScanFilters filter, BookCurve curve) {
            this(corners, turns, filter, curve, 0);
        }

        Edit(float[] corners, int turns, ScanFilters filter, BookCurve curve, int format) {
            this(corners, turns, filter, curve, format, null);
        }

        Edit(float[] corners, int turns, ScanFilters filter, BookCurve curve, int format, float[] edgeBends) {
            this(corners, turns, filter, curve, format, edgeBends, 50, 50, 50);
        }

        Edit(float[] corners, int turns, ScanFilters filter, BookCurve curve, int format,
             float[] edgeBends, int brightness, int contrast, int detail) {
            this.curve = curve;
            this.format = format;
            this.corners = corners.clone();
            this.turns = Math.floorMod(turns, 4);
            this.filter = filter;
            this.edgeBends = edgeBends == null ? new float[8] : edgeBends.clone();
            this.brightness = Page.clampAdjustment(brightness);
            this.contrast = Page.clampAdjustment(contrast);
            this.detail = Page.clampAdjustment(detail);
        }

        /** Igual a {@code this}, só com outros ajustes do painel: mesma
         * geometria (cantos, turns, filtro, curva, formato, dobras). */
        Edit withAdjustments(int brightness, int contrast, int detail) {
            return new Edit(corners, turns, filter, curve, format, edgeBends,
                    brightness, contrast, detail);
        }
    }

    static final class Page {
        final File source;
        final boolean selected;
        final Edit edit;
        /** Recorte automático pouco confiável: a página entra no PDF com o melhor
         * recorte disponível, mas a revisão marca "Recorte a conferir". */
        final boolean cropUncertain;
        /** Filtro desta foto, independente do recorte. Nulo = filtro padrão
         * das configurações: a foto já entra com o filtro aplicado, mesmo
         * sem recorte guardado. Quando há edit, este filtro prevalece sobre
         * {@link Edit#filter} na renderização. */
        final ScanFilters filter;
        /** Ajustes do painel (1.52: só Realce avançado; 1.53: todos os
         * filtros): Brilho, Contraste e Detalhe, 0–100, 50 = neutro (só o
         * filtro, sem ajuste extra). Valem para o filtro ativo da página
         * e viajam com ela: trocar filtro, seleção ou recorte não os zera.
         * Persistidos em batch.json só quando diferentes de 50. */
        final int brightness, contrast, detail;

        Page(File source, boolean selected, Edit edit) {
            this(source, selected, edit, false);
        }

        Page(File source, boolean selected, Edit edit, boolean cropUncertain) {
            this(source, selected, edit, cropUncertain, null);
        }

        Page(File source, boolean selected, Edit edit, boolean cropUncertain, ScanFilters filter) {
            this(source, selected, edit, cropUncertain, filter, 50, 50, 50);
        }

        Page(File source, boolean selected, Edit edit, boolean cropUncertain, ScanFilters filter,
             int brightness, int contrast, int detail) {
            this.source = source;
            this.selected = selected;
            this.edit = edit;
            this.cropUncertain = cropUncertain;
            this.filter = filter;
            this.brightness = clampAdjustment(brightness);
            this.contrast = clampAdjustment(contrast);
            this.detail = clampAdjustment(detail);
        }

        /** Limita um ajuste do painel a 0–100 (50 = neutro); fora da faixa, vale o extremo. */
        static int clampAdjustment(int value) { return Math.max(0, Math.min(100, value)); }

        /** Igual a {@code page}, só com outros ajustes do painel. */
        static Page withAdjustments(Page page, int brightness, int contrast, int detail) {
            return new Page(page.source, page.selected, page.edit, page.cropUncertain, page.filter,
                    brightness, contrast, detail);
        }
    }

    /**
     * Decisão de "qual fonte vale" na renderização (1.54) — nunca somar as
     * duas fontes:
     * <ul>
     * <li>Página de lote: vale a Page ({@code page.brightness} etc.), mesmo
     * que o Edit guardado tenha ajustes diferentes — a Page é a única fonte
     * de verdade depois que a foto vira lote.</li>
     * <li>Renderização direta de um Edit (foto importada, foto única antes
     * de virar lote): vale o Edit.</li>
     * </ul>
     * A Frente 2 usa exatamente estes métodos em {@code readBatchPage} e
     * {@code applyImportedPage}.
     */
    static int[] renderAdjustments(Page page) {
        return new int[]{page.brightness, page.contrast, page.detail};
    }

    /** Ver {@link #renderAdjustments(Page)}: na renderização direta de um Edit, vale o Edit. */
    static int[] renderAdjustments(Edit edit) {
        return new int[]{edit.brightness, edit.contrast, edit.detail};
    }

    static final class Batch {
        final File directory;
        final long updated;
        final String title;
        final boolean complete;
        final List<Page> pages;

        Batch(File directory, long updated, String title, List<Page> pages, boolean complete) {
            this.directory = directory;
            this.updated = updated;
            this.title = title;
            this.complete = complete;
            this.pages = new ArrayList<>(pages);
        }

        String id() { return directory.getName(); }

        List<Page> selectedPages() {
            List<Page> result = new ArrayList<>();
            for (Page page : pages) if (page.selected) result.add(page);
            return result;
        }
    }

    Batch append(Batch batch, List<File> incoming) throws IOException {
        return append(batch, incoming, null, null, null, false);
    }

    /**
     * Variante com um Edit por foto (e a marca de recorte incerto de cada uma),
     * usada na entrada do lote: cada foto já entra com o recorte automático e
     * o filtro padrão guardados. {@code edits} e {@code uncertain} podem ser
     * nulos (todas as páginas sem edit e sem marca); quando presentes, têm o
     * mesmo tamanho de {@code incoming}.
     */
    Batch append(Batch batch, List<File> incoming, List<Edit> edits, boolean[] uncertain) throws IOException {
        return append(batch, incoming, edits, uncertain, null, false);
    }

    /**
     * Variante com um filtro por foto. {@code filters} pode ser nulo (todas as
     * páginas sem filtro próprio, isto é, filtro padrão); quando presente, tem
     * o mesmo tamanho de {@code incoming} e cada entrada nula também vale como
     * filtro padrão. Sem filtro próprio, a página herda o filtro do edit,
     * quando houver um.
     */
    Batch append(Batch batch, List<File> incoming, List<Edit> edits, boolean[] uncertain,
                 List<ScanFilters> filters) throws IOException {
        return append(batch, incoming, edits, uncertain, filters, false);
    }

    Batch createSingle(File source, Edit edit) throws IOException {
        return append(null, java.util.Collections.singletonList(source),
                java.util.Collections.singletonList(edit), null, null, true);
    }

    private Batch append(Batch batch, List<File> incoming, List<Edit> edits, boolean[] uncertain,
                         List<ScanFilters> filters, boolean complete) throws IOException {
        synchronized (writeLock) {
            return appendLocked(batch, incoming, edits, uncertain, filters, complete);
        }
    }

    private Batch appendLocked(Batch batch, List<File> incoming, List<Edit> edits, boolean[] uncertain,
                         List<ScanFilters> filters, boolean complete) throws IOException {
        File directory = batch == null ? new File(root, UUID.randomUUID().toString()) : batch.directory;
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Pasta do lote indisponível");
        List<Page> pages = batch == null ? new ArrayList<>() : new ArrayList<>(batch.pages);
        List<File> newFiles = new ArrayList<>();
        boolean saved = false;
        try {
            for (int i = 0; i < incoming.size(); i++) {
                File source = incoming.get(i);
                File target = new File(directory, UUID.randomUUID() + ".jpg");
                newFiles.add(target);
                Files.copy(source.toPath(), target.toPath());
                Edit edit = edits == null ? null : edits.get(i);
                boolean review = uncertain != null && i < uncertain.length && uncertain[i];
                ScanFilters filter = filters == null ? null : filters.get(i);
                if (filter == null && edit != null) filter = edit.filter;
                // A Page herda os ajustes do Edit (1.54): na foto única
                // (createSingle) o Edit da sessão de edição é a fonte dos
                // ajustes; sem edit, 50/50/50 como antes. A entrada do lote
                // passa edits=null e não muda. A partir daqui a Page é a
                // única fonte de ajustes da página — ver renderAdjustments.
                pages.add(new Page(target, true, edit, review, filter,
                        edit == null ? 50 : edit.brightness,
                        edit == null ? 50 : edit.contrast,
                        edit == null ? 50 : edit.detail));
            }
            Batch result = save(directory, batch == null ? defaultTitle(System.currentTimeMillis()) : batch.title, pages, complete);
            saved = true;
            return result;
        } finally {
            if (!saved) {
                for (File file : newFiles) file.delete();
                if (batch == null) directory.delete();
            }
        }
    }

    Batch update(Batch batch, List<Page> pages) throws IOException {
        synchronized (writeLock) {
            Batch updated = save(batch.directory, batch.title, pages, false);
            java.util.Set<File> retained = new java.util.HashSet<>();
            for (Page page : pages) retained.add(page.source);
            for (Page page : batch.pages) if (!retained.contains(page.source)) page.source.delete();
            return updated;
        }
    }

    Batch editPage(Batch batch, int index, Edit edit) throws IOException {
        synchronized (writeLock) {
            List<Page> pages = new ArrayList<>(batch.pages);
            Page page = pages.get(index);
            // Editar a página confirma o recorte: a marca de incerto some. O
            // filtro da página passa a ser o do edit salvo: editor, revisão e
            // PDF usam a mesma fonte de verdade. Os ajustes da página passam a
            // ser os do edit salvo (1.55, P1): o Edit que chega aqui carrega os
            // valores da prévia no momento do save — mover os sliders e tocar
            // "Salvar ajuste" sem apertar ✓ não pode mais perdê-los em
            // silêncio, como acontecia quando o editPage preservava os da Page
            // e descartava os do Edit. A prévia já nasce com os valores da Page
            // e o ✓ também os atualiza nela, então nenhum caminho regrede.
            ScanFilters filter = edit == null ? page.filter : edit.filter;
            int brightness = edit == null ? page.brightness : edit.brightness;
            int contrast = edit == null ? page.contrast : edit.contrast;
            int detail = edit == null ? page.detail : edit.detail;
            pages.set(index, new Page(page.source, page.selected, edit, false, filter,
                    brightness, contrast, detail));
            return save(batch.directory, batch.title, pages, batch.complete);
        }
    }

    /**
     * Atualiza só os três ajustes do painel de uma página (1.52: só Realce
     * avançado; 1.53: todos os filtros): recorte, filtro, seleção e o resto
     * da página não mudam. Persiste pelo save() de sempre e devolve o lote
     * salvo — o chamador aquece o PDF em cache, como setBatchPageFilter faz
     * na MainActivity. Valores fora de 0–100 são limitados pelo construtor
     * de Page.
     */
    Batch setPageAdjustments(Batch batch, int index, int brightness, int contrast, int detail)
            throws IOException {
        synchronized (writeLock) {
            List<Page> pages = new ArrayList<>(batch.pages);
            pages.set(index, Page.withAdjustments(pages.get(index), brightness, contrast, detail));
            return save(batch.directory, batch.title, pages, batch.complete);
        }
    }

    Batch rename(Batch batch, String title) throws IOException {
        String name = title.trim();
        if (name.isEmpty() || name.length() > 80) throw new IOException("Nome inválido");
        synchronized (writeLock) {
            // 1.55 (P4): só o título muda — relê o lote do disco dentro da
            // trava, para o renomear não reverter uma gravação concorrente
            // com a lista de páginas velha da memória.
            Batch fresh = load(batch.id());
            return save(fresh.directory, name, fresh.pages, fresh.complete);
        }
    }

    Batch complete(Batch batch) throws IOException {
        synchronized (writeLock) {
            // 1.55 (P4): como o rename — só a marca muda, relê do disco.
            Batch fresh = load(batch.id());
            if (fresh.selectedPages().isEmpty()) throw new IOException("Nenhuma página selecionada");
            return save(fresh.directory, fresh.title, fresh.pages, true);
        }
    }

    /** Nome de filtro gravado em batch.json; ausente ou inválido vira nulo. */
    private static ScanFilters parseFilter(String name) {
        if (name == null) return null;
        try { return ScanFilters.valueOf(name); }
        catch (IllegalArgumentException invalid) { return null; }
    }

    private static String defaultTitle(long time) {
        String date = java.text.DateFormat.getDateTimeInstance(
                java.text.DateFormat.SHORT, java.text.DateFormat.SHORT).format(new java.util.Date(time));
        return Settings.prefix() + " · " + date;
    }

    private Batch save(File directory, String title, List<Page> pages, boolean complete) throws IOException {
        long updated = System.currentTimeMillis();
        File temporary = File.createTempFile("batch-", ".tmp", directory);
        try {
            JSONObject metadata = new JSONObject();
            metadata.put("updated", updated);
            metadata.put("title", title);
            metadata.put("complete", complete);
            JSONArray entries = new JSONArray();
            for (Page page : pages) {
                JSONObject item = new JSONObject();
                item.put("source", page.source.getName());
                item.put("selected", page.selected);
                if (page.cropUncertain) item.put("reviewCrop", true);
                if (page.edit != null) {
                    JSONArray corners = new JSONArray();
                    for (float position : page.edit.corners) corners.put(position);
                    item.put("corners", corners);
                    item.put("turns", page.edit.turns);
                    item.put("filter", page.edit.filter.name());
                    if (page.edit.format != 0) item.put("format", page.edit.format);
                    if (page.edit.curve.curved()) {
                        item.put("curveVertical", page.edit.curve.vertical);
                        item.put("curveStart", page.edit.curve.start);
                        item.put("curveEnd", page.edit.curve.end);
                    }
                    // Dobras do meio da borda (1.46): gravadas na chave
                    // "edgeBendsV2", já no espaço unitário da página. A chave
                    // antiga "edgeBends" (1.45, espaço misturado) só é lida
                    // na carga e convertida — ver o load abaixo. Edição sem
                    // dobra não grava o campo (lotes antigos continuam iguais).
                    if (PageGeometry.hasEdgeBends(page.edit.edgeBends)) {
                        JSONArray bends = new JSONArray();
                        for (float bend : page.edit.edgeBends) bends.put(bend);
                        item.put("edgeBendsV2", bends);
                    }
                    // Ajustes do painel da sessão de edição (1.54):
                    // chaves PRÓPRIAS, diferentes das da Page ("brightness"
                    // / "contrast" / "detail" já são da Page e colidiriam).
                    // Gravadas só quando diferentes do neutro 50, como as
                    // da Page — lotes antigos e edições neutras continuam
                    // com o batch.json limpo.
                    if (page.edit.brightness != 50) item.put("editBrightness", page.edit.brightness);
                    if (page.edit.contrast != 50) item.put("editContrast", page.edit.contrast);
                    if (page.edit.detail != 50) item.put("editDetail", page.edit.detail);
                }
                // O filtro da página é a fonte única de verdade e prevalece
                // sobre o filtro do edit: gravado por último, sobrescreve o
                // "filter" do edit quando os dois existem.
                if (page.filter != null) item.put("filter", page.filter.name());
                // Ajustes do painel (1.52: só Realce avançado; 1.53: todos
                // os filtros): gravados só quando diferentes do neutro 50
                // — lotes antigos e páginas sem ajuste continuam com o
                // batch.json limpo.
                if (page.brightness != 50) item.put("brightness", page.brightness);
                if (page.contrast != 50) item.put("contrast", page.contrast);
                if (page.detail != 50) item.put("detail", page.detail);
                entries.put(item);
            }
            metadata.put("pages", entries);
            Files.write(temporary.toPath(), metadata.toString().getBytes(StandardCharsets.UTF_8));
            // Cópia de segurança (1.55, P3): o batch.json atual — só se ele
            // for legível — vira batch.json.bak antes de ser substituído,
            // para uma gravação interrompida não deixar o lote sem nenhuma
            // versão válida. O .bak nunca é apagado aqui: o load() tenta
            // ele quando o batch.json não abre.
            File current = new File(directory, "batch.json");
            if (current.isFile() && parsesAsBatch(current)) {
                try {
                    Files.copy(current.toPath(), new File(directory, "batch.json.bak").toPath(),
                            StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException ignored) {
                    android.util.Log.w("Folha", "Não foi possível guardar o backup do lote", ignored);
                }
            }
            Files.move(temporary.toPath(), current.toPath(),
                    StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            return new Batch(directory, updated, title, pages, complete);
        } catch (JSONException exception) {
            throw new IOException("Ajustes inválidos", exception);
        } finally { temporary.delete(); }
    }

    Batch load(String id) throws IOException {
        if (id == null || !id.matches("[a-f0-9-]{36}")) throw new IOException("Lote inválido");
        File directory = new File(root, id);
        // 1.55 (P3): se o batch.json não abre (gravação interrompida,
        // arquivo truncado), tenta o batch.json.bak da última gravação
        // boa — o lote volta com os dados da gravação anterior, em vez de
        // sumir da lista. Só quando os dois falham o lote é inválido.
        JSONObject metadata = readMetadata(directory);
        try {
            List<Page> pages = new ArrayList<>();
            JSONArray entries = metadata.getJSONArray("pages");
            for (int i = 0; i < entries.length(); i++) {
                // Leitura tolerante por página (1.55, P2): uma página com um
                // campo malformado é ignorada — o lote inteiro não pode mais
                // sumir por causa dela. O .jpg fica no diretório e as páginas
                // boas continuam acessíveis; nada é apagado aqui.
                try {
                    Page page = parsePage(directory, entries.optJSONObject(i));
                    if (page != null) pages.add(page);
                } catch (IllegalArgumentException ignored) {
                    android.util.Log.w("Folha", "Página ignorada no lote " + id + " (índice " + i + ")", ignored);
                }
            }
            long updated = metadata.optLong("updated", 0);
            return new Batch(directory, updated, metadata.optString("title", defaultTitle(updated)), pages,
                    metadata.optBoolean("complete", false));
        } catch (JSONException | IllegalArgumentException exception) {
            throw new IOException("Lote inválido", exception);
        }
    }

    /** batch.json, ou o .bak quando ele não abre ou não tem o array "pages" (1.55, P3). */
    private static JSONObject readMetadata(File directory) throws IOException {
        File current = new File(directory, "batch.json");
        File backup = new File(directory, "batch.json.bak");
        IOException failure = null;
        for (File candidate : new File[]{current, backup}) {
            try {
                JSONObject metadata = new JSONObject(new String(Files.readAllBytes(candidate.toPath()),
                        StandardCharsets.UTF_8));
                if (!metadata.has("pages")) throw new JSONException("Sem o array pages");
                return metadata;
            } catch (IOException | JSONException exception) {
                if (failure == null) failure = new IOException("Lote inválido", exception);
                android.util.Log.w("Folha", "Não foi possível ler " + candidate.getName()
                        + " do lote " + directory.getName(), exception);
            }
        }
        throw failure;
    }

    /** O arquivo é um batch.json legível (JSON com o array "pages")? Usado antes de virar .bak (P3). */
    private static boolean parsesAsBatch(File file) {
        try {
            return new JSONObject(new String(Files.readAllBytes(file.toPath()),
                    StandardCharsets.UTF_8)).has("pages");
        } catch (IOException | JSONException ignored) {
            return false;
        }
    }

    /**
     * Uma página de batch.json, lida com tolerância (1.55, P2). Devolve null
     * quando a página não pode ser aproveitada (sem fonte válida): o chamador
     * a ignora e segue para as outras. Campos ausentes ou com tipo errado
     * caem no padrão — nunca lançam. O edit só é reconstruído quando os 8
     * cantos são números válidos; sem eles, a página entra sem edit (o .jpg
     * continua no lote).
     */
    private static Page parsePage(File directory, JSONObject item) {
        if (item == null) return null;
        String name = item.optString("source", null);
        if (name == null || !name.matches("[a-f0-9-]{36}\\.jpg")) return null;
        Edit edit = null;
        // O filtro da página (1.41) usa a mesma chave "filter" do
        // edit: lotes antigos sem ele carregam com filtro nulo
        // (padrão); valor inválido também vira nulo, nunca crash.
        // Quando a página tem edit, o filtro lido vale para os dois.
        ScanFilters pageFilter = parseFilter(item.optString("filter", null));
        if (item.has("corners")) {
            float[] values = readCorners(item.optJSONArray("corners"));
            if (values != null) {
                ScanFilters editFilter = pageFilter != null ? pageFilter : Settings.defaultFilter();
                float[] bends = new float[8];
                if (item.has("edgeBendsV2")) {
                    readBends(item.optJSONArray("edgeBendsV2"), bends);
                } else if (item.has("edgeBends")) {
                    // Formato 1.45: espaço misturado — convertido para o
                    // unitário exatamente uma vez (a chave antiga nunca
                    // é regravada). Se a conversão resultar num contorno
                    // inválido (ex.: o valor bateu no clamp da 1.45 e
                    // perdeu informação), as dobras são zeradas e só os
                    // cantos são preservados.
                    float[] savedBends = new float[8];
                    readBends(item.optJSONArray("edgeBends"), savedBends);
                    bends = PageGeometry.convertEdgeBendsV1(values, savedBends);
                }
                if (PageGeometry.hasEdgeBends(bends)
                        && !PageGeometry.validBentOutline(values, bends)) {
                    bends = new float[8];
                }
                edit = new Edit(values, item.optInt("turns", 0), editFilter,
                        new BookCurve(item.optBoolean("curveVertical"), (float) item.optDouble("curveStart", 0),
                                (float) item.optDouble("curveEnd", 0)), item.optInt("format", 0), bends,
                        // Ajustes do Edit (1.54): ausente = 50 (lote
                        // antigo); fora de 0–100, o construtor limita.
                        item.optInt("editBrightness", 50), item.optInt("editContrast", 50),
                        item.optInt("editDetail", 50));
            }
        }
        return new Page(new File(directory, name), item.optBoolean("selected", true), edit,
                item.optBoolean("reviewCrop", false), pageFilter,
                // Ajustes do painel (1.52: só Realce avançado; 1.53:
                // todos os filtros): ausente = 50 (lote antigo);
                // fora de 0–100, o construtor limita.
                item.optInt("brightness", 50), item.optInt("contrast", 50),
                item.optInt("detail", 50));
    }

    /** Os 8 cantos, ou null quando algum não é número válido (a página entra sem edit). */
    private static float[] readCorners(JSONArray corners) {
        if (corners == null || corners.length() < 8) return null;
        float[] values = new float[8];
        for (int j = 0; j < values.length; j++) {
            double value = corners.optDouble(j, Double.NaN);
            if (!Double.isFinite(value)) return null;
            values[j] = (float) value;
        }
        return values;
    }

    /** Dobras gravadas (até 8 valores); o que faltar ou não for número fica zero. */
    private static void readBends(JSONArray saved, float[] bends) {
        if (saved == null) return;
        for (int j = 0; j < bends.length && j < saved.length(); j++) {
            bends[j] = PageGeometry.clampBend((float) saved.optDouble(j, 0));
        }
    }

    void delete(Batch batch) throws IOException {
        synchronized (writeLock) {
            // 1.55 (P6): cada falha é registrada — antes, os deletes
            // ignoravam o resultado e o diretório órfão ficava para trás
            // sem deixar rastro. Inclui os temporários scan-*.tmp, que
            // antes nem eram tentados. Se o diretório sobreviver (algum
            // arquivo não saiu), a varredura de órfãos da abertura (P8)
            // o limpa depois.
            File metadata = new File(batch.directory, "batch.json");
            deleteQuietly(metadata, batch);
            deleteQuietly(new File(batch.directory, "batch.json.bak"), batch);
            for (Page page : batch.pages) deleteQuietly(page.source, batch);
            removeGeneratedPdfs(batch, null);
            File[] temporaries = batch.directory.listFiles((dir, name) -> name.matches("scan-.*\\.tmp"));
            if (temporaries != null) for (File temporary : temporaries) deleteQuietly(temporary, batch);
            if (!batch.directory.delete()) {
                android.util.Log.w("Folha", "Diretório órfão após excluir o lote " + batch.id()
                        + " (algum arquivo não saiu)");
            }
        }
    }

    /** Apaga sem lançar, registrando a falha (1.55, P6). */
    private static void deleteQuietly(File file, Batch batch) {
        if (file.isFile() && !file.delete()) {
            android.util.Log.w("Folha", "Não foi possível apagar " + file.getName()
                    + " do lote " + batch.id());
        }
    }

    void removeGeneratedPdfs(Batch batch, File retained) {
        File[] generated = batch.directory.listFiles((dir, name) -> name.matches("scan-v[1-4]-.*\\.pdf"));
        if (generated == null) return;
        for (File file : generated) {
            if (!file.equals(retained)) file.delete();
        }
    }

    /**
     * Varredura de órfãos (1.55, P8): apaga os .jpg de um lote que nenhuma
     * página referencia — morte do processo entre a cópia da foto e o
     * save() do append() deixava a foto órfã (o finally só limpa em
     * exceção) — e os diretórios que nunca chegaram a ter lote (sem
     * batch.json nem .bak: o append morreu antes do primeiro save). Não
     * toca em diretório com batch.json (mesmo corrompido: o lote pode
     * voltar com o .bak, e apagar ali destruiria fotos recuperáveis).
     * Roda no worker na abertura (MainActivity.onCreate), nunca na UI.
     * Devolve quantos arquivos/diretórios foram removidos.
     */
    int sweepOrphans() {
        int removed = 0;
        File[] directories = root.listFiles(File::isDirectory);
        if (directories == null) return 0;
        for (File directory : directories) {
            File metadata = new File(directory, "batch.json");
            File backup = new File(directory, "batch.json.bak");
            if (!metadata.isFile() && !backup.isFile()) {
                if (deleteDirectory(directory)) removed++;
                continue;
            }
            Batch batch;
            try { batch = load(directory.getName()); }
            catch (IOException ignored) { continue; }
            if (batch.pages.isEmpty()) {
                // 1.55 (P2+P8): lote que carregou vazio (todas as páginas
                // ruins) — não apagar nada: os .jpg podem voltar com o .bak
                // ou reparo manual; só não há página boa para referenciá-los.
                continue;
            }
            java.util.Set<String> kept = new java.util.HashSet<>();
            for (Page page : batch.pages) kept.add(page.source.getName());
            File[] files = directory.listFiles();
            if (files == null) continue;
            for (File file : files) {
                if (file.isFile() && file.getName().endsWith(".jpg")
                        && !kept.contains(file.getName()) && file.delete()) removed++;
            }
        }
        return removed;
    }

    private static boolean deleteDirectory(File directory) {
        File[] files = directory.listFiles();
        boolean ok = true;
        if (files != null) for (File file : files) {
            if (file.isDirectory()) ok &= deleteDirectory(file);
            else ok &= file.delete();
        }
        return directory.delete() && ok;
    }

    List<Batch> recent() {
        List<Batch> result = new ArrayList<>();
        File[] directories = root.listFiles(File::isDirectory);
        if (directories != null) for (File directory : directories) {
            try {
                Batch loaded = load(directory.getName());
                // 1.55 (P2): lote que carregou vazio (todas as páginas
                // ruins) não entra na lista — não há nada para abrir (a
                // revisão voltaria à home) e os dados ficam no disco.
                if (loaded.pages.isEmpty()) continue;
                result.add(loaded);
            }
            catch (IOException ignored) { android.util.Log.w("Folha", "Lote ignorado: " + directory.getName(), ignored); }
        }
        result.sort(Comparator.comparingLong((Batch item) -> item.updated).reversed());
        return result;
    }
}
