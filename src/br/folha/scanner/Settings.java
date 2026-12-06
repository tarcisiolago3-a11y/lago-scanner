package br.folha.scanner;

import android.content.Context;
import android.content.SharedPreferences;

/** Preferências do Lago Scanner, guardadas só no aparelho. */
final class Settings {
    static final String[] QUALITY = {"Alta", "Equilibrada", "Compacta"};
    static final int PAGE_A4 = 0;
    static final String[] PAGE = DocumentFormat.pageNames();
    static final String[] OCR = {"Português e inglês", "Português", "Inglês"};
    private static final int[] QUALITY_VALUE = {91, 80, 66};
    private static final int[] PDF_QUALITY = {98, 92, 82};
    private static final String[] OCR_CODE = {"por+eng", "por", "eng"};
    /** Ordem dos filtros antes da 1.48, quando o filtro padrão era salvo como índice inteiro. */
    private static final String[] LEGACY_FILTER_NAMES = {
            "CLEAN", "ORIGINAL", "ENHANCE", "HIGH_CONTRAST", "LIGHTEN",
            "WARM", "INK_BLUE", "GRAY", "BLACK_WHITE", "INVERT", "SHADOW"};
    /** Chave da ordem de exibição dos filtros (1.51): nomes separados por vírgula. */
    private static final String FILTER_ORDER_KEY = "filterOrder";

    /** Converte um índice antigo (ordem pré-1.48) para o filtro correspondente. */
    static ScanFilters filterFromLegacyIndex(int index) {
        if (index < 0 || index >= LEGACY_FILTER_NAMES.length) return ScanFilters.CLEAN;
        try {
            return ScanFilters.valueOf(LEGACY_FILTER_NAMES[index]);
        } catch (IllegalArgumentException e) {
            return ScanFilters.CLEAN;
        }
    }

    private static int indexOfFilterName(String name) {
        if (name == null) return 0;
        try {
            return ScanFilters.valueOf(name).ordinal();
        } catch (IllegalArgumentException e) {
            return 0;
        }
    }
    static final String[] EXPORT = {"Padrão · até 3600 px", "Alta · até 4200 px", "Máxima · até 4800 px (usa mais memória)"};
    static final String[] IMAGE_FIT = {"Preencher folha", "Manter imagem inteira"};
    private static final int[] EXPORT_VALUE = {3600, 4200, 4800};
    static final int THEME_RED = 0, THEME_GREEN = 1, THEME_BLUE = 2, THEME_DYNAMIC = 3, THEME_LOCH = 4;
    static final String[] THEME_COLOR = {"Vermelho (padrão)", "Verde", "Azul", "Dinâmico (sistema)",
            "Verde-água (Loch)"};
    static final String DEFAULT_PREFIX = "Digitalização";

    private static volatile int quality, page, ocr, filter, export, themeColor, imageFit;
    /** Tipo de documento do modo "Tamanho real" (1.57) e as medidas próprias, em milímetros. */
    private static volatile int realSizeDoc;
    private static volatile float realSizeManualWidthMm, realSizeManualHeightMm;
    /** Verdadeiro quando um documento (não um papel) está selecionado no seletor de formato (1.57). */
    private static volatile boolean realSizeSelected;
    /** Tamanho do conteúdo na folha quando é um papel (1.59, aba "Tamanhos"): índice em DocumentFormat. */
    private static volatile int sizePaper;
    /** Última versão vista pelo usuário (1.55, "O que há de novo"): 0 = nunca vista. */
    private static volatile int lastSeenVersionCode;
    /** Identidade escolhida (1.55): "lago"/"loch"; nula = nunca escolheu (vale Lago). */
    private static volatile String identity;
    private static volatile String pictureSize = ResolutionOptions.AUTO;
    private static volatile boolean auto, lock, lockOnReturn;
    private static volatile String prefix = DEFAULT_PREFIX;
    /** Ordem de exibição dos filtros (1.51); nula até o load(), quando vale a padrão. */
    private static volatile java.util.List<ScanFilters> filterOrder;

    private Settings() {}

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences("folha-settings", Context.MODE_PRIVATE);
    }

    private static int within(int value, int size) { return value >= 0 && value < size ? value : 0; }

    static void load(Context context) {
        SharedPreferences saved = prefs(context);
        quality = within(saved.getInt("quality", 0), QUALITY.length);
        page = within(saved.getInt("page", 0), PAGE.length);
        // Migração 1.59: RG/CNH e Foto 3×4 deixam de ser papéis e viram
        // tamanhos (aba "Tamanhos" do seletor): o papel volta para A4 e o
        // tamanho guarda o formato antigo, para nenhum formato sumir. Quem
        // nunca guardou um tamanho vê o tamanho igual ao papel (o
        // comportamento de antes, sem mudar nada).
        if (page == DocumentFormat.RG_CNH.ordinal() || page == DocumentFormat.FOTO_3X4.ordinal()) {
            int migratedSize = page;
            page = DocumentFormat.A4.ordinal();
            saved.edit().putInt("page", page).putInt("sizePaper", migratedSize).apply();
            sizePaper = migratedSize;
        } else {
            sizePaper = saved.contains("sizePaper")
                    ? within(saved.getInt("sizePaper", 0), DocumentFormat.values().length)
                    : page;
        }
        ocr = within(saved.getInt("ocr", 0), OCR.length);
        // O filtro padrão é guardado pelo NOME desde a 1.48. Quem ainda tem o
        // inteiro antigo (ordem pré-1.48) é migrado uma única vez: o índice é
        // convertido para o nome pela ordem antiga e o inteiro nunca mais é lido.
        String savedFilter = saved.getString("filterName", null);
        if (savedFilter != null) {
            filter = indexOfFilterName(savedFilter);
        } else if (saved.contains("filter")) {
            filter = filterFromLegacyIndex(saved.getInt("filter", 0)).ordinal();
            saved.edit().putString("filterName", ScanFilters.values()[filter].name())
                    .remove("filter").apply();
        } else {
            filter = 0;
        }
        export = within(saved.getInt("export", 0), EXPORT.length);
        imageFit = within(saved.getInt("imageFit", 0), IMAGE_FIT.length);
        // Tipo de documento do modo "Tamanho real" (1.57): 0 = CIN Nacional —
        // cartão, o padrão. Medidas próprias em milímetros, com o mesmo padrão.
        // realSizeSelected diz se a escolha atual é um documento (a folha é
        // o papel escolhido + tamanho real) ou um papel (folha e ajuste escolhidos).
        realSizeDoc = within(saved.getInt("realSizeDoc", 0), RealSizeDoc.values().length);
        realSizeManualWidthMm = saved.getFloat("realSizeManualWidthMm", 85.6f);
        realSizeManualHeightMm = saved.getFloat("realSizeManualHeightMm", 53.98f);
        realSizeSelected = saved.getBoolean("realSizeSelected", false);
        themeColor = within(saved.getInt("themeColor", THEME_RED), THEME_COLOR.length);
        pictureSize = saved.getString("pictureSize", ResolutionOptions.AUTO);
        auto = saved.getBoolean("auto", false);
        lock = saved.getBoolean("lock", false);
        lockOnReturn = saved.getBoolean("lockOnReturn", true);
        prefix = cleanPrefix(saved.getString("prefix", DEFAULT_PREFIX));
        // Última versão vista (1.55): 0 = instalação nova ou versão anterior
        // à tela de novidades — nunca houve marcação.
        lastSeenVersionCode = saved.getInt("lastSeenVersionCode", 0);
        // Identidade do app (1.55): só "loch" vale Loch; qualquer outro
        // valor guardado (incluindo ausente) é "sem escolha" e vale Lago.
        String savedIdentity = saved.getString("identity", null);
        identity = Identity.LOCH.equals(savedIdentity) ? Identity.LOCH
                : Identity.LAGO.equals(savedIdentity) ? Identity.LAGO : null;
        // A ordem de exibição dos filtros (1.51) é guardada por nome. Quem não
        // tem a preferência salva vê a ordem padrão (PB Documento, PB Adaptativo,
        // Cinza, Colorido, Colorido Adaptativo, Realce avançado, Nitidez e
        // o restante) sem perder nada — o filtro padrão continua por nome.
        filterOrder = parseFilterOrder(saved.getString(FILTER_ORDER_KEY, null));
    }

    static String cleanPrefix(String raw) {
        String text = raw == null ? "" : raw.replace("/", "").replace("\\", "").trim();
        if (text.length() > 40) text = text.substring(0, 40).trim();
        return text.isEmpty() ? DEFAULT_PREFIX : text;
    }

    static int jpegQuality() { return QUALITY_VALUE[quality]; }
    static int pdfQuality() { return PDF_QUALITY[quality]; }
    static int qualityIndex() { return quality; }
    static int pageIndex() { return page; }
    static int ocrIndex() { return ocr; }
    static String ocrLanguages() { return OCR_CODE[ocr]; }
    static ScanFilters defaultFilter() { return ScanFilters.values()[filter]; }

    /**
     * Ordem padrão de exibição dos filtros (1.56): PB Documento, PB
     * Adaptativo, Cinza, Colorido, Colorido Adaptativo, Realce avançado e
     * Nitidez em 1º–7º, e o restante na ordem do enum. A ordem do enum
     * não muda — só a exibição. O "restante aleatória" do pedido foi lido
     * como "o restante na ordem atual, tanto faz": nada é embaralhado.
     */
    static ScanFilters[] defaultFilterOrder() {
        ScanFilters[] values = ScanFilters.values();
        ScanFilters[] order = new ScanFilters[values.length];
        int at = 0;
        order[at++] = ScanFilters.PB_DOCUMENT;
        order[at++] = ScanFilters.PB_ADAPTATIVO;
        order[at++] = ScanFilters.CINZA;
        order[at++] = ScanFilters.COLORIDO;
        order[at++] = ScanFilters.COLORIDO_ADAPTATIVO;
        order[at++] = ScanFilters.REALCE_AVANCADO;
        order[at++] = ScanFilters.NITIDEZ;
        for (ScanFilters filter : values) {
            if (filter != ScanFilters.PB_DOCUMENT && filter != ScanFilters.PB_ADAPTATIVO
                    && filter != ScanFilters.CINZA && filter != ScanFilters.COLORIDO
                    && filter != ScanFilters.COLORIDO_ADAPTATIVO
                    && filter != ScanFilters.REALCE_AVANCADO && filter != ScanFilters.NITIDEZ) {
                order[at++] = filter;
            }
        }
        return order;
    }

    /**
     * Normaliza uma ordem guardada (nomes separados por vírgula): nomes
     * desconhecidos são ignorados, repetições valem uma vez, e os filtros
     * que faltarem são acrescentados no fim, na ordem do enum — um filtro
     * novo futuro nunca some da lista. Exceções (1.52/1.56): os filtros
     * novos entram junto do grupo deles, não no fim — PB Adaptativo
     * depois de PB Documento, Cinza depois de PB Adaptativo, Colorido
     * Adaptativo depois de Colorido, Realce avançado depois de Colorido
     * Adaptativo (ou de Colorido) e Nitidez depois de Realce avançado.
     * Quem já os moveu para outra posição mantém onde colocou; quem
     * atualiza de uma versão sem eles vê o grupo junto, como na padrão.
     * Sem nada guardado, vale a padrão.
     */
    static java.util.List<ScanFilters> parseFilterOrder(String saved) {
        java.util.List<ScanFilters> order = new java.util.ArrayList<>();
        if (saved != null) {
            for (String name : saved.split(",")) {
                try {
                    ScanFilters filter = ScanFilters.valueOf(name.trim());
                    if (!order.contains(filter)) order.add(filter);
                } catch (IllegalArgumentException ignored) {
                    // Nome desconhecido (filtro removido/renomeado): ignora.
                }
            }
        }
        // Sem nada guardado (ou só nomes desconhecidos): vale a ordem padrão,
        // não a do enum — é o que o usuário existente vê ao atualizar.
        if (order.isEmpty()) return java.util.Arrays.asList(defaultFilterOrder());
        insertAfter(order, ScanFilters.PB_ADAPTATIVO, ScanFilters.PB_DOCUMENT);
        insertAfter(order, ScanFilters.CINZA, ScanFilters.PB_ADAPTATIVO, ScanFilters.PB_DOCUMENT);
        insertAfter(order, ScanFilters.COLORIDO_ADAPTATIVO, ScanFilters.COLORIDO);
        insertAfter(order, ScanFilters.REALCE_AVANCADO,
                ScanFilters.COLORIDO_ADAPTATIVO, ScanFilters.COLORIDO);
        insertAfter(order, ScanFilters.NITIDEZ, ScanFilters.REALCE_AVANCADO);
        for (ScanFilters filter : ScanFilters.values()) {
            if (!order.contains(filter)) order.add(filter);
        }
        return order;
    }

    /**
     * Insere {@code filter} logo depois do primeiro âncora presente na
     * lista (na ordem dada); sem nenhuma âncora presente, vai para o fim.
     * Não faz nada quando o filtro já está na lista.
     */
    private static void insertAfter(java.util.List<ScanFilters> order, ScanFilters filter,
                                    ScanFilters... anchors) {
        if (order.contains(filter)) return;
        for (ScanFilters anchor : anchors) {
            int at = order.indexOf(anchor);
            if (at >= 0) {
                order.add(at + 1, filter);
                return;
            }
        }
        order.add(filter);
    }

    /** Serializa uma ordem para guardar: nomes separados por vírgula. */
    static String serializeFilterOrder(java.util.List<ScanFilters> order) {
        StringBuilder joined = new StringBuilder();
        for (ScanFilters filter : order) {
            if (joined.length() > 0) joined.append(',');
            joined.append(filter.name());
        }
        return joined.toString();
    }

    /**
     * Move o filtro da posição {@code index} de {@code delta} (-1 sobe, +1
     * desce) e devolve a nova ordem, sem mudar a lista recebida. No primeiro
     * ou no último lugar, subir/descer para fora não faz nada.
     */
    static java.util.List<ScanFilters> movedFilterOrder(java.util.List<ScanFilters> order, int index, int delta) {
        java.util.List<ScanFilters> moved = new java.util.ArrayList<>(order);
        int target = index + delta;
        if (index < 0 || index >= moved.size() || target < 0 || target >= moved.size()) return moved;
        java.util.Collections.swap(moved, index, target);
        return moved;
    }

    /** Ponto único de acesso à ordem de exibição: usada por toda a UI que lista filtros. */
    static ScanFilters[] orderedFilters() {
        java.util.List<ScanFilters> order = filterOrder;
        if (order == null) return defaultFilterOrder();
        return order.toArray(new ScanFilters[0]);
    }

    /** Posição do filtro padrão dentro da ordem de exibição. */
    static int orderedFilterIndex() {
        ScanFilters current = defaultFilter();
        ScanFilters[] ordered = orderedFilters();
        for (int i = 0; i < ordered.length; i++) if (ordered[i] == current) return i;
        return 0;
    }

    /** Guarda a ordem de exibição (por nome) e aplica na hora. */
    static void setFilterOrder(Context context, java.util.List<ScanFilters> order) {
        filterOrder = parseFilterOrder(serializeFilterOrder(order));
        prefs(context).edit().putString(FILTER_ORDER_KEY, serializeFilterOrder(filterOrder)).apply();
    }

    /** Volta a ordem de exibição para a padrão. */
    static void resetFilterOrder(Context context) {
        setFilterOrder(context, java.util.Arrays.asList(defaultFilterOrder()));
    }
    static boolean autoCapture() { return auto; }
    static boolean lockEnabled() { return lock; }
    /** Pede o bloqueio de tela de novo ao voltar ao app depois de 1 minuto fora; padrão ativado. */
    static boolean lockOnReturn() { return lockOnReturn; }
    static String prefix() { return prefix; }
    static int exportIndex() { return export; }
    /** Ajuste da imagem na folha do PDF (0 = Preencher folha, padrão; 1 = Manter imagem inteira; 2 = Tamanho real). */
    static int imageFitIndex() { return imageFit; }

    /** Tipo de documento do modo "Tamanho real" (0 = CIN Nacional — cartão, o padrão). */
    static int realSizeDocIndex() { return realSizeDoc; }

    /** Tipo de documento do modo "Tamanho real". */
    static RealSizeDoc realSizeDoc() { return RealSizeDoc.forIndex(realSizeDoc); }

    /** Medidas próprias do modo "Tamanho real", em milímetros. */
    static float realSizeManualWidthMm() { return realSizeManualWidthMm; }

    /** Medidas próprias do modo "Tamanho real", em milímetros. */
    static float realSizeManualHeightMm() { return realSizeManualHeightMm; }

    /** Verdadeiro quando um documento está selecionado no seletor de formato (1.57). */
    static boolean realSizeSelected() { return realSizeSelected; }

    /**
     * Rótulo da escolha atual do seletor de formato: o documento (com as
     * medidas) e o papel, ou o papel e o tamanho — ex.: "CIN Nacional —
     * cartão · 85,6 × 53,98 mm · em A5" ou "A4 · tamanho A5". Quando o
     * tamanho é o próprio papel, mostra só o papel. Usado na linha de
     * Ajustes e no botão da câmera.
     */
    static String pageFormatLabel() {
        return pageFormatLabel(realSizeSelected, realSizeDoc(),
                realSizeManualWidthMm, realSizeManualHeightMm, page, sizePaper);
    }

    /** Rótulo da escolha, sem ler as configurações (usado nos testes). */
    static String pageFormatLabel(boolean documentSelected, RealSizeDoc doc, double manualWidthMm,
                                  double manualHeightMm, int pageIndex) {
        return pageFormatLabel(documentSelected, doc, manualWidthMm, manualHeightMm, pageIndex, pageIndex);
    }

    /** Rótulo da escolha com o tamanho, sem ler as configurações (usado nos testes). */
    static String pageFormatLabel(boolean documentSelected, RealSizeDoc doc, double manualWidthMm,
                                  double manualHeightMm, int pageIndex, int sizePaperIndex) {
        DocumentFormat paper = DocumentFormat.forPageIndex(pageIndex);
        if (documentSelected) {
            RealSizeDoc type = doc == null ? RealSizeDoc.CIN_CARTAO : doc;
            return type.labelWithSize(manualWidthMm, manualHeightMm) + " · em " + paper.name;
        }
        DocumentFormat size = DocumentFormat.forPageIndex(sizePaperIndex);
        if (size == paper) return paper.name;
        return paper.name + " · tamanho " + size.name;
    }

    /** Nome curto da escolha atual: o documento (sem as medidas) e o papel, ou o papel e o tamanho. */
    static String pageFormatShortLabel() {
        return pageFormatShortLabel(realSizeSelected, realSizeDoc(), page, sizePaper);
    }

    /** Nome curto da escolha, sem ler as configurações (usado nos testes). */
    static String pageFormatShortLabel(boolean documentSelected, RealSizeDoc doc, int pageIndex) {
        return pageFormatShortLabel(documentSelected, doc, pageIndex, pageIndex);
    }

    /** Nome curto da escolha com o tamanho, sem ler as configurações (usado nos testes). */
    static String pageFormatShortLabel(boolean documentSelected, RealSizeDoc doc, int pageIndex,
                                       int sizePaperIndex) {
        DocumentFormat paper = DocumentFormat.forPageIndex(pageIndex);
        if (documentSelected) {
            RealSizeDoc type = doc == null ? RealSizeDoc.CIN_CARTAO : doc;
            return type.name + " · em " + paper.name;
        }
        DocumentFormat size = DocumentFormat.forPageIndex(sizePaperIndex);
        if (size == paper) return paper.name;
        return paper.name + " · tamanho " + size.name;
    }

    /** Índice do tamanho do conteúdo quando é um papel (1.59, aba "Tamanhos"). */
    static int sizePaperIndex() { return sizePaper; }

    /** Tamanho do conteúdo na folha quando é um papel (1.59, aba "Tamanhos"). */
    static DocumentFormat sizePaper() { return DocumentFormat.forPageIndex(sizePaper); }
    static int themeColorIndex() { return themeColor; }
    /** Limite do lado maior da página recortada, em pixels. */
    static int exportLimitPixels() { return EXPORT_VALUE[export]; }
    /** Resolução escolhida na câmera ("4000x3000"); vazio é Automática. */
    static String pictureSize() { return pictureSize; }

    static void setQuality(Context context, int index) {
        quality = within(index, QUALITY.length);
        prefs(context).edit().putInt("quality", quality).apply();
    }

    static void setPage(Context context, int index) {
        page = within(index, PAGE.length);
        prefs(context).edit().putInt("page", page).apply();
    }

    static void setOcr(Context context, int index) {
        ocr = within(index, OCR.length);
        prefs(context).edit().putInt("ocr", ocr).apply();
    }

    /** Escolhe o filtro padrão pelo filtro (não pela posição): a ordem de exibição não muda o padrão. */
    static void setDefaultFilter(Context context, ScanFilters selected) {
        filter = selected.ordinal();
        prefs(context).edit().putString("filterName", selected.name())
                .remove("filter").apply();
    }

    static void setAutoCapture(Context context, boolean enabled) {
        auto = enabled;
        prefs(context).edit().putBoolean("auto", enabled).apply();
    }

    static void setLock(Context context, boolean enabled) {
        lock = enabled;
        prefs(context).edit().putBoolean("lock", enabled).apply();
    }

    static void setLockOnReturn(Context context, boolean enabled) {
        lockOnReturn = enabled;
        prefs(context).edit().putBoolean("lockOnReturn", enabled).apply();
    }

    static void setExport(Context context, int index) {
        export = within(index, EXPORT.length);
        prefs(context).edit().putInt("export", export).apply();
    }

    static void setImageFit(Context context, int index) {
        imageFit = within(index, IMAGE_FIT.length);
        prefs(context).edit().putInt("imageFit", imageFit).apply();
    }

    /** Guarda o tipo de documento do modo "Tamanho real" (1.57). */
    static void setRealSizeDoc(Context context, int index) {
        realSizeDoc = within(index, RealSizeDoc.values().length);
        prefs(context).edit().putInt("realSizeDoc", realSizeDoc).apply();
    }

    /** Guarda as medidas próprias do modo "Tamanho real", em milímetros. */
    static void setRealSizeManual(Context context, float widthMm, float heightMm) {
        realSizeManualWidthMm = widthMm;
        realSizeManualHeightMm = heightMm;
        prefs(context).edit().putFloat("realSizeManualWidthMm", widthMm)
                .putFloat("realSizeManualHeightMm", heightMm).apply();
    }

    /** Guarda se a escolha atual do seletor de formato é um documento (1.57). */
    static void setRealSizeSelected(Context context, boolean selected) {
        realSizeSelected = selected;
        prefs(context).edit().putBoolean("realSizeSelected", selected).apply();
    }

    /** Guarda o tamanho do conteúdo quando é um papel (1.59, aba "Tamanhos"). */
    static void setSizePaper(Context context, int index) {
        sizePaper = within(index, DocumentFormat.values().length);
        prefs(context).edit().putInt("sizePaper", sizePaper).apply();
    }

    static void setThemeColor(Context context, int index) {
        themeColor = within(index, THEME_COLOR.length);
        prefs(context).edit().putInt("themeColor", themeColor).apply();
    }

    static void setPictureSize(Context context, String size) {
        pictureSize = size == null ? ResolutionOptions.AUTO : size;
        prefs(context).edit().putString("pictureSize", pictureSize).apply();
    }

    static void setPrefix(Context context, String text) {
        prefix = cleanPrefix(text);
        prefs(context).edit().putString("prefix", prefix).apply();
    }

    /** Última versão cujas novidades já foram mostradas (0 = nenhuma). */
    static int lastSeenVersionCode() { return lastSeenVersionCode; }

    /** Marca a versão como vista (1.55): grava no momento de exibir a tela. */
    static void setLastSeenVersionCode(Context context, int code) {
        lastSeenVersionCode = code;
        prefs(context).edit().putInt("lastSeenVersionCode", code).apply();
    }

    /** Identidade em vigor ("lago"/"loch"); sem escolha, Lago. */
    static String identity() { return Identity.normalize(identity); }

    /** Verdadeiro quando o usuário já escolheu uma identidade (qualquer uma). */
    static boolean hasIdentityChoice() { return identity != null; }

    /** Guarda a escolha de identidade (1.55): vale até trocar nos Ajustes. */
    static void setIdentity(Context context, String value) {
        identity = Identity.normalize(value);
        prefs(context).edit().putString("identity", identity).apply();
    }
}
