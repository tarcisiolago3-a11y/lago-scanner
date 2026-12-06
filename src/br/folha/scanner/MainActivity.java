package br.folha.scanner;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipData;
import android.content.Intent;
import android.graphics.*;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.io.*;
import java.nio.file.Files;
import java.util.*;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;

public final class MainActivity extends Activity {
    private static final int CAMERA = 1, IMPORT = 2, SAVE = 3, OPEN_PDF = 5, BATCH_CAMERA = 6, SAVE_BATCH = 7, MERGE_INPUT = 8, SAVE_TOOL = 9, ARCHIVE_INPUT = 10, UNLOCK = 11, BACKUP_OPEN = 12;
    private int INK, ACCENT, FILL, BACK, SURFACE, LINE, MINT, MUTED, PLATE;
    private String shownTitle;
    private static final String APP_NAME_LAGO = "Lago Scanner";

    /** Nome do app na tela inicial, conforme a identidade escolhida (1.55). */
    private String appName() { return Identity.label(Settings.identity()); }
    private static boolean unlocked;
    private Bundle startState;
    /** Instante (elapsedRealtime) da última ida para o segundo plano; 0 se nunca pausou. */
    private long pausedAt;
    /** Verdadeiro enquanto uma activity iniciada pelo app (câmera, seletor, credencial…) está na frente. */
    private boolean expectingResult;
    /** Verdadeiro quando onActivityResult já entregou o retorno de uma activity do próprio app. */
    private boolean returnedFromInternal;
    /** Verdadeiro enquanto a tela de confirmação de credencial está na frente. */
    private boolean unlocking;
    /** Verdadeiro no onResume imediatamente após um desbloqueio bem-sucedido. */
    private boolean justUnlocked;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService images = Executors.newFixedThreadPool(2);
    private final ExecutorService pdfImages = Executors.newFixedThreadPool(2);
    private final android.util.LruCache<Integer, PdfPreview.Page> pdfPages = new android.util.LruCache<Integer, PdfPreview.Page>(3) {
        @Override protected void entryRemoved(boolean evicted, Integer key,
                                             PdfPreview.Page oldValue, PdfPreview.Page newValue) {
            // 1.55 (E7): o despejo não reciclava nada — até ~16 MB por
            // página aguardando o GC. A página despejada nunca é a exibida
            // (a exibida é sempre a mais recente: put ou get a tornam MRU),
            // então reciclar aqui é seguro.
            if (evicted && oldValue != null && oldValue.image != null && !oldValue.image.isRecycled()) {
                oldValue.image.recycle();
            }
        }
    };
    private final Set<Integer> pdfRenders = new HashSet<>();
    private File pdfCacheSource;
    private int wantedPdfPage = -1;
    private View pdfReaderRoot;
    private ProgressBar pdfPageProgress;
    private PageImageView pdfPageView;
    /** Barra de busca do leitor de PDF e seus controles (recriados a cada reader()). */
    private LinearLayout pdfSearchBar;
    private EditText pdfSearchField;
    private TextView pdfSearchCount;
    private Button pdfSearchPrevious, pdfSearchNext;
    /** Estado da busca ativa: ocorrências em todo o documento, índice da atual e termo buscado. */
    private List<PdfSearch.Hit> pdfSearchHits = new ArrayList<>();
    private int pdfSearchIndex = -1;
    private String pdfSearchQuery;
    /** A última busca ficou incompleta (OCR indisponível em alguma página, 1.55, E4). */
    private volatile boolean pdfSearchPartial;
    private boolean pdfSearchVisible;
    private Future<?> cancellableJob;
    private boolean editedPdf, retainOpenDocument;
    private int jobId;
    private File folder, library, pendingTool;
    private LinearLayout root;
    private boolean busy;
    private AlertDialog waiting;
    private File openDocument, openLibraryFile;
    private String openPdfName;
    private Runnable backToHome;
    private final ArrayList<String> captured = new ArrayList<>();
    private BatchStore batches;
    private BatchStore.Batch activeBatch;
    private boolean appendToBatch, showingFinished, pdfFromDocuments;
    private int currentPdfPage, batchPhotoIndex;
    /** Verdadeiro quando esta instância foi aberta pela câmera só para os Ajustes;
     * voltar fecha a tela e devolve o usuário à câmera, com o lote intacto. */
    private boolean settingsFromCamera;
    /** Foto do lote (arquivo de origem) cuja edição deve abrir depois de
     * guardar as fotos — toque na miniatura da câmera. */
    private File pendingEditPage;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        com.tom_roush.pdfbox.android.PDFBoxResourceLoader.init(getApplicationContext());
        Settings.load(this);
        applyPalette();
        enableEdgeToEdge();
        folder = new File(getFilesDir(), "pages");
        folder.mkdirs();
        library = new File(getFilesDir(), "documents");
        library.mkdirs();
        batches = new BatchStore(new File(getFilesDir(), "recent-batches"));
        worker.execute(() -> {
            cleanOrphanCache();
            // 1.55 (P8): varredura de órfãos dos lotes na abertura.
            batches.sweepOrphans();
        });
        if (state != null) {
            String pendingName = state.getString("pendingPdf");
            if (pendingName != null) pendingTool = new File(getCacheDir(), pendingName);
        }
        if (Settings.lockEnabled() && !unlocked && deviceSecure()) {
            startState = state;
            lockScreen();
            return;
        }
        start(state);
    }

    private void start(Bundle state) {
        home();
        if (state != null) {
            String workingPdf = state.getString("workingPdf");
            if (workingPdf != null && workingPdf.matches("(pdf-preview|edited-reader)-[0-9A-Za-z-]+\\.pdf")) {
                File file = new File(getCacheDir(), workingPdf);
                if (file.isFile()) {
                    int index = state.getInt("currentPdfPage");
                    process(() -> PdfPreview.render(file, index, 2000), page -> {
                        openDocument = file;
                        openPdfName = state.getString("workingName");
                        editedPdf = state.getBoolean("editedPdf");
                        String libraryName = state.getString("workingLibraryName");
                        if (libraryName != null && new File(libraryName).getName().equals(libraryName)) {
                            File original = new File(library, libraryName);
                            if (original.isFile()) openLibraryFile = original;
                        }
                        reader(index, page);
                    }, "Não foi possível retomar o PDF.");
                    return;
                }
            }
            String batchId = state.getString("activeBatch");
            if (batchId != null) {
                try {
                    activeBatch = batches.load(batchId);
                    appendToBatch = state.getBoolean("appendToBatch");
                    batchPhotoIndex = state.getInt("batchPhotoIndex");
                    if (state.getBoolean("viewingBatchPdf")) {
                        restoreBatchPdf(state.getBoolean("pdfFromDocuments"), state.getInt("currentPdfPage"));
                    } else if (state.getBoolean("showingFinished") && activeBatch.complete) showFinishedDocument();
                    else reviewBatch();
                    return;
                } catch (IOException exception) { message("Este lote não está disponível."); }
            }
            ArrayList<String> remaining = state.getStringArrayList(LiveScanActivity.CAPTURES);
            if (remaining != null && !remaining.isEmpty()) {
                captured.addAll(remaining);
                if (state.getBoolean("reviewingBatch")) {
                    List<String> previous = new ArrayList<>(captured);
                    captured.clear();
                    saveIncoming(previous, null, null, -1);
                } else reviewSingle();
                return;
            }
        }
        if (state != null) return;
        Intent intent = getIntent();
        if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) openPdf(intent.getData());
        else if (Intent.ACTION_SEND.equals(intent.getAction()) || Intent.ACTION_SEND_MULTIPLE.equals(intent.getAction()))
            receiveShare(intent);
        else if ("br.folha.scanner.SCAN".equals(intent.getAction())) capture(false);
        else if ("br.folha.scanner.SCAN_BATCH".equals(intent.getAction())) capture(true);
        else if ("br.folha.scanner.OPEN_SETTINGS".equals(intent.getAction())) {
            // Engrenagem da câmera: abre os Ajustes por cima da câmera, sem
            // fechá-la — a câmera continua na pilha com o lote parcial, e
            // voltar aqui fecha esta tela e devolve o usuário a ela.
            settingsFromCamera = true;
            settings();
        } else maybeShowIdentityChoice();
    }

    /**
     * Escolha de identidade (1.55) na abertura normal do app: sem escolha
     * guardada (instalação nova ou primeira abertura após atualizar para a
     * 1.55), pergunta Lago ou Loch; com escolha, segue para o "O que há de
     * novo". O diálogo aparece só uma vez: fechar sem escolher vale Lago
     * (a identidade padrão) e grava a escolha. Depois da escolha — por
     * qualquer caminho — o "O que há de novo" roda, se for o caso.
     * Nunca por cima da câmera nem durante captura/exportação: este gancho
     * só roda no fim de start(), no lançamento normal (ver maybeShowWhatsNew).
     */
    private void maybeShowIdentityChoice() {
        if (Settings.hasIdentityChoice()) { maybeShowWhatsNew(); return; }
        showIdentityChoice(true);
    }

    /**
     * Diálogo de escolha de identidade: as duas logos com os nomes. Na
     * primeira abertura ({@code firstLaunch}), fechar sem escolher vale
     * Lago e grava; nos Ajustes, fechar sem escolher mantém a atual.
     * Ao escolher, aplica na hora (nome, cor e ícone do launcher) e
     * reconstrói a tela atual; o "O que há de novo" roda ao fechar.
     */
    private void showIdentityChoice(boolean firstLaunch) {
        LinearLayout content = column();
        content.setPadding(dp(8), dp(4), dp(8), dp(4));
        TextView hint = label("O nome, o ícone e a cor do app mudam conforme a escolha. "
                + "Dá para trocar depois em Ajustes → Identidade do app.", 14, MUTED);
        hint.setPadding(dp(6), dp(2), dp(6), dp(10));
        content.addView(hint);
        final boolean[] picked = {false};
        final AlertDialog[] dialog = {null};
        for (String identity : new String[] {Identity.LAGO, Identity.LOCH}) {
            LinearLayout row = row();
            row.setPadding(dp(6), dp(6), dp(6), dp(6));
            row.setBackground(tappable(SURFACE, LINE, 16));
            row.setFocusable(true);
            row.setContentDescription("Usar " + Identity.label(identity));
            ImageView tile = identityTile(identity);
            row.addView(tile, new LinearLayout.LayoutParams(dp(40), dp(40)));
            TextView name = label(Identity.label(identity), 17, INK);
            name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            name.setPadding(dp(12), 0, 0, 0);
            row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            if (identity.equals(Settings.identity())) {
                TextView current = label("Atual", 13, ACCENT);
                current.setPadding(dp(8), 0, 0, 0);
                row.addView(current);
            }
            final String chosen = identity;
            row.setOnClickListener(view -> {
                picked[0] = true;
                applyIdentity(chosen, !firstLaunch);
                if (dialog[0] != null) dialog[0].dismiss();
            });
            content.addView(row);
            LinearLayout.LayoutParams size = (LinearLayout.LayoutParams) row.getLayoutParams();
            size.setMargins(0, 0, 0, dp(8));
        }
        dialog[0] = new AlertDialog.Builder(this).setTitle("Escolha a identidade do app")
                .setView(content)
                .setNegativeButton(firstLaunch ? "Manter Lago Scanner" : "Cancelar", null)
                .create();
        dialog[0].setOnDismissListener(dismissed -> {
            if (firstLaunch && !picked[0]) applyIdentity(Identity.LAGO, false);
            if (firstLaunch) maybeShowWhatsNew();
        });
        dialog[0].show();
    }

    /**
     * Aplica a identidade escolhida: guarda a preferência, aplica a cor
     * dela (Lago = vermelho, Loch = verde-água do logo) e habilita o
     * alias do launcher correspondente, desabilitando o outro. A troca de
     * ícone no launcher pode levar alguns segundos (comportamento do
     * launcher, não do app). Reconstrói a tela atual com a nova paleta:
     * os Ajustes, quando a troca vem de lá; a home, quando vem do diálogo
     * da primeira abertura.
     */
    private void applyIdentity(String identity, boolean rebuildSettings) {
        String normalized = Identity.normalize(identity);
        Settings.setIdentity(this, normalized);
        Settings.setThemeColor(this, Identity.themeColor(normalized));
        applyPalette();
        applyLauncherIdentity(normalized);
        if (rebuildSettings) settings();
        else home();
    }

    /** Habilita o alias do launcher da identidade e desabilita o outro. */
    private void applyLauncherIdentity(String identity) {
        android.content.pm.PackageManager manager = getPackageManager();
        String wanted = Identity.launcherAlias(identity);
        for (String alias : new String[] {Identity.launcherAlias(Identity.LAGO),
                Identity.launcherAlias(Identity.LOCH)}) {
            android.content.ComponentName component =
                    new android.content.ComponentName(this, getPackageName() + alias);
            manager.setComponentEnabledSetting(component,
                    alias.equals(wanted)
                            ? android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_ENABLED
                            : android.content.pm.PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
                    android.content.pm.PackageManager.DONT_KILL_APP);
        }
    }

    /** versionCode instalado, via PackageManager — nunca hardcoded na lógica de exibição. */
    private int currentVersionCode() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionCode;
        } catch (Exception ignored) {
            return 0;
        }
    }

    /** versionName instalado ("1.55"); vazio se o PackageManager não responder. */
    private String currentVersionName() {
        try {
            String name = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            if (name != null) return name;
        } catch (Exception ignored) {
            // Cai no fallback abaixo.
        }
        String known = WhatsNew.versionName(currentVersionCode());
        return known != null ? known : "";
    }

    /**
     * "O que há de novo" (1.55) na abertura normal do app: compara a versão
     * instalada com a última vista (Settings.lastSeenVersionCode).
     * <ul>
     *   <li>Instalação nova (última vista 0): não mostra nada; só marca a versão atual.</li>
     *   <li>Atualização: mostra as novidades do intervalo, da mais nova para a mais antiga.</li>
     *   <li>Mesma versão, ou intervalo sem entradas: não mostra nada (nunca tela vazia).</li>
     * </ul>
     * A marcação de "visto" acontece ao EXIBIR, sem depender do botão
     * "Entendi": se o app fechar antes do toque, a tela não reaparece.
     * Nunca por cima da câmera nem durante captura/exportação: este gancho
     * só roda no fim de start(), no lançamento normal — intents de PDF,
     * compartilhamento, atalhos de captura e a instância aberta pela câmera
     * só para os Ajustes (settingsFromCamera) caem nos outros ramos e não
     * passam por aqui. Restauração de estado (rotação, volta do segundo
     * plano) também não: start(state != null) retorna antes.
     */
    private void maybeShowWhatsNew() {
        int current = currentVersionCode();
        if (current <= 0) return;
        int lastSeen = Settings.lastSeenVersionCode();
        if (lastSeen == 0) {
            Settings.setLastSeenVersionCode(this, current);
            return;
        }
        if (current <= lastSeen) return;
        java.util.List<WhatsNew.Entry> entries = WhatsNew.entriesSince(lastSeen, current);
        Settings.setLastSeenVersionCode(this, current);
        if (entries.isEmpty()) return;
        showWhatsNew(entries);
    }

    /** Abertura manual pelos Ajustes: a mesma tela, só com a versão atual. Não muda o "visto". */
    private void showWhatsNewCurrent() {
        java.util.List<WhatsNew.Entry> entries = WhatsNew.entriesFor(currentVersionCode());
        if (entries.isEmpty()) {
            message("Sem novidades para esta versão.");
            return;
        }
        showWhatsNew(entries);
    }

    /** Diálogo "O que há de novo": seções por versão com os bullets, botão "Entendi" que fecha. */
    private void showWhatsNew(java.util.List<WhatsNew.Entry> entries) {
        LinearLayout content = column();
        content.setPadding(dp(8), dp(4), dp(8), dp(4));
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.addView(content);
        for (WhatsNew.Entry entry : entries) {
            sectionTitle(content, "Versão " + entry.versionName);
            for (String bullet : entry.bullets) {
                TextView line = label("•  " + bullet, 15, INK);
                line.setPadding(dp(6), dp(3), dp(6), dp(3));
                content.addView(line);
            }
        }
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("O que há de novo")
                .setView(scroll)
                .setPositiveButton("Entendi", null)
                .create();
        dialog.show();
        // Sem escurecer a tela inicial atrás (1.53): ver WhatsNewWindow.
        WhatsNewWindow.configure(dialog.getWindow());
    }

    private boolean deviceSecure() {
        android.app.KeyguardManager keys = (android.app.KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        return keys != null && keys.isDeviceSecure();
    }

    private void lockScreen() {
        LinearLayout box = column();
        box.setGravity(Gravity.CENTER);
        box.setPadding(dp(28), dp(28), dp(28), dp(28));
        box.setBackgroundColor(BACK);
        ImageView icon = new ImageView(this);
        int logo = getResources().getIdentifier("lago_logo", "drawable", getPackageName());
        if (logo != 0) icon.setImageResource(logo);
        else icon.setImageDrawable(new ActionIcon(ActionIcon.Kind.PAGE, ACCENT, dp(48)));
        icon.setClipToOutline(true);
        icon.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override public void getOutline(View view, android.graphics.Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(26));
            }
        });
        box.addView(icon, new LinearLayout.LayoutParams(dp(104), dp(104)));
        TextView title = label("Lago Scanner bloqueado", 22, INK);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setPadding(0, dp(14), 0, dp(4));
        box.addView(title);
        TextView detail = label("Use o bloqueio de tela do aparelho para abrir seus documentos.", 14, ACCENT);
        detail.setGravity(Gravity.CENTER);
        detail.setPadding(0, 0, 0, dp(18));
        box.addView(detail);
        Button open = new Button(this);
        open.setAllCaps(false);
        open.setText("Desbloquear");
        open.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        open.setMinHeight(dp(48));
        primary(open);
        open.setOnClickListener(view -> requestUnlock());
        box.addView(open, new LinearLayout.LayoutParams(dp(220), -2));
        setContentView(box);
        requestUnlock();
    }

    private void requestUnlock() {
        android.app.KeyguardManager keys = (android.app.KeyguardManager) getSystemService(KEYGUARD_SERVICE);
        Intent credential = keys == null ? null
                : keys.createConfirmDeviceCredentialIntent("Lago Scanner", "Confirme para abrir seus documentos");
        if (credential == null) {
            // Sem intent de credencial não há como confirmar quem está abrindo:
            // nunca liberar o app neste caso; o usuário tenta de novo pelo botão.
            unlocking = false;
            message("Não foi possível pedir o desbloqueio. Defina um bloqueio de tela no aparelho e tente de novo.");
            return;
        }
        unlocking = true;
        launch(credential, UNLOCK, "Não foi possível pedir o desbloqueio.");
    }

    @Override protected void onPause() {
        super.onPause();
        pausedAt = android.os.SystemClock.elapsedRealtime();
    }

    @Override protected void onResume() {
        super.onResume();
        boolean justReturned = returnedFromInternal;
        returnedFromInternal = false;
        boolean unlockedNow = justUnlocked;
        justUnlocked = false;
        // Não bloquear: retorno de uma activity do próprio app (câmera, seletor,
        // compartilhamento…), desbloqueio em curso ou recém-concluído, ou tela
        // de bloqueio já exibida (unlocked == false). O onResume também dispara
        // durante o próprio desbloqueio, por isso os flags acima são necessários.
        if (justReturned || expectingResult || unlocking || unlockedNow || !unlocked) return;
        if (!Settings.lockEnabled() || !Settings.lockOnReturn() || !deviceSecure()) return;
        if (pausedAt == 0) return;
        // Tolerância de 1 minuto: idas rápidas ao segundo plano não pedem o PIN.
        if (android.os.SystemClock.elapsedRealtime()-pausedAt <= 60_000) return;
        unlocked = false;
        lockScreen();
    }

    private void receiveShare(Intent intent) {
        LinkedHashSet<Uri> streams = new LinkedHashSet<>();
        ClipData clips = intent.getClipData();
        if (clips != null) for (int i = 0; i < clips.getItemCount(); i++) streams.add(clips.getItemAt(i).getUri());
        if (Intent.ACTION_SEND.equals(intent.getAction())) streams.add(intent.getParcelableExtra(Intent.EXTRA_STREAM));
        else {
            List<Uri> extra = intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (extra != null) streams.addAll(extra);
        }
        streams.removeIf(uri -> uri == null || !"content".equals(uri.getScheme())
                || "br.folha.scanner.files".equals(uri.getAuthority()));
        if (streams.isEmpty()) { message("Nenhum arquivo disponível."); return; }
        if ("application/pdf".equals(intent.getType())) {
            if (streams.size() == 1) openPdf(streams.iterator().next());
            else reviewMerge(new ArrayList<>(streams));
        } else {
            ClipData photos = null;
            for (Uri uri : streams) {
                if (photos == null) photos = ClipData.newRawUri("Fotos", uri);
                else photos.addItem(new ClipData.Item(uri));
            }
            Intent images = new Intent();
            images.setClipData(photos);
            importPhotos(images);
        }
    }

    private int dp(int size) { return Math.round(size * getResources().getDisplayMetrics().density); }

    private LinearLayout column() {
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        return layout;
    }

    private LinearLayout row() {
        LinearLayout layout = new LinearLayout(this);
        layout.setGravity(Gravity.CENTER_VERTICAL);
        return layout;
    }

    private TextView label(String text, int size, int color) {
        TextView view = new TextView(this);
        view.setText(text);
        view.setTextSize(size);
        view.setTextColor(color);
        return view;
    }

    private void enableEdgeToEdge() {
        android.view.Window window = getWindow();
        window.setStatusBarColor(Color.TRANSPARENT);
        window.setNavigationBarColor(Color.TRANSPARENT);
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
        } else {
            window.getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    /** Paleta Material 3 Expressive configurável (Vermelho como principal). */
    private void applyPalette() {
        boolean night = (getResources().getConfiguration().uiMode
                & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                == android.content.res.Configuration.UI_MODE_NIGHT_YES;
        int theme = Settings.themeColorIndex();
        if (theme == Settings.THEME_DYNAMIC && android.os.Build.VERSION.SDK_INT >= 31) {
            INK = getColor(night ? android.R.color.system_neutral1_50 : android.R.color.system_neutral1_900);
            ACCENT = getColor(night ? android.R.color.system_accent1_200 : android.R.color.system_accent1_600);
            FILL = getColor(night ? android.R.color.system_accent1_700 : android.R.color.system_accent1_600);
            BACK = night ? 0xff141518 : getColor(android.R.color.system_neutral1_50);
            SURFACE = night ? 0xff202126 : getColor(android.R.color.system_neutral1_10);
            LINE = getColor(night ? android.R.color.system_neutral1_700 : android.R.color.system_neutral1_200);
            MINT = getColor(night ? android.R.color.system_accent1_800 : android.R.color.system_accent1_100);
            MUTED = getColor(night ? android.R.color.system_neutral1_200 : android.R.color.system_neutral1_700);
            PLATE = getColor(night ? android.R.color.system_neutral1_700 : android.R.color.system_neutral1_100);
            CropView.accent = ACCENT;
            return;
        }
        if (theme == Settings.THEME_GREEN) {
            INK = night ? 0xffe9f2ec : 0xff11241e;
            ACCENT = night ? 0xff85dfc2 : 0xff1b6b53;
            FILL = night ? 0xff2a8268 : 0xff1b6b53;
            BACK = night ? 0xff141518 : 0xfff4f8f4;
            SURFACE = night ? 0xff202126 : 0xffffffff;
            LINE = night ? 0xff34363e : 0xffdce7df;
            MINT = night ? 0xff1f2b25 : 0xffd6efe4;
            MUTED = night ? 0xffbcc8c2 : 0xff425e55;
            PLATE = night ? 0xff262b29 : 0xffe2ede5;
            CropView.accent = ACCENT;
            return;
        }
        if (theme == Settings.THEME_BLUE) {
            INK = night ? 0xffeaf1f8 : 0xff111d2e;
            ACCENT = night ? 0xff9ecaff : 0xff1a5fb4;
            FILL = night ? 0xff2366ba : 0xff1a5fb4;
            BACK = night ? 0xff141518 : 0xfff4f7fc;
            SURFACE = night ? 0xff202126 : 0xffffffff;
            LINE = night ? 0xff34363e : 0xffdce4f0;
            MINT = night ? 0xff202a38 : 0xffd8e8fc;
            MUTED = night ? 0xffbcc8d8 : 0xff445973;
            PLATE = night ? 0xff262b33 : 0xffe3ebf5;
            CropView.accent = ACCENT;
            return;
        }
        if (theme == Settings.THEME_LOCH) {
            // Verde-água do Loch (1.55): o verde é o do logo (#00E3C8,
            // matiz 173° — ver Identity). À noite vale o verde exato
            // (11,15:1 sobre o grafite); de dia, o mesmo matiz escurecido
            // (#007A6C, 5,22:1 sobre branco), porque o verde claro como
            // texto sobre fundo claro seria ilegível (1,64:1). O FILL
            // (botão com texto branco) usa o tom escuro nos dois modos.
            INK = night ? 0xffe9f4f1 : 0xff0f2420;
            ACCENT = night ? 0xff00e3c8 : 0xff007a6c;
            FILL = 0xff007a6c;
            BACK = night ? 0xff141518 : 0xfff2f8f6;
            SURFACE = night ? 0xff202126 : 0xffffffff;
            LINE = night ? 0xff34363e : 0xffd8e8e2;
            MINT = night ? 0xff0a3833 : 0xffd9fcf8;
            MUTED = night ? 0xffbcc8c2 : 0xff3d5a50;
            PLATE = night ? 0xff262b29 : 0xffddf0ea;
            CropView.accent = ACCENT;
            return;
        }
        // Padrão: Vermelho Lago (#D72F38); à noite, fundo grafite #141518 e cartões #202126.
        INK = night ? 0xfff5f2f2 : 0xff2b1416;
        ACCENT = night ? 0xfff26a5e : 0xffd72f38;
        FILL = 0xffd72f38;
        BACK = night ? 0xff141518 : 0xfffbf7f7;
        SURFACE = night ? 0xff202126 : 0xffffffff;
        LINE = night ? 0xff34363e : 0xffe9dcdc;
        MINT = night ? 0xff332326 : 0xfffbe9e7;
        MUTED = night ? 0xffc9c4c6 : 0xff6e4c4a;
        PLATE = night ? 0xff2a2b31 : 0xfff6e9e8;
        CropView.accent = ACCENT;
    }

    /**
     * Tile 40dp com o logo da identidade (1.55): Lago usa o monograma
     * branco sobre o vermelho (como antes); Loch usa o logo enviado sobre
     * o azul-marinho dele. O drawable do Loch é resolvido por nome (o
     * projeto não gera R.java) e o fallback é o monograma.
     */
    private ImageView identityTile(String identity) {
        ImageView logo = new ImageView(this);
        logo.setContentDescription(Identity.label(identity));
        if (Identity.LOCH.equals(identity)) {
            int foreground = getResources().getIdentifier(
                    Identity.foregroundResource(identity), "mipmap", getPackageName());
            if (foreground != 0) {
                logo.setImageDrawable(getDrawable(foreground));
                logo.setPadding(dp(2), dp(2), dp(2), dp(2));
                logo.setBackground(rounded(Identity.LOCH_NAVY, 0, 12));
                logo.setScaleType(ImageView.ScaleType.FIT_CENTER);
                return logo;
            }
        }
        logo.setImageDrawable(new ActionIcon(ActionIcon.Kind.LOGO, Color.WHITE, dp(24)));
        logo.setPadding(dp(8), dp(8), dp(8), dp(8));
        logo.setBackground(rounded(FILL, 0, 12));
        return logo;
    }

    private void screen(String title, String subtitle) {
        wantedPdfPage = -1;
        root = column();
        boolean start = appName().equals(title);
        final int padH = dp(18), padTop = dp(start ? 16 : 10), padBottom = dp(12);
        root.setPadding(padH, padTop, padH, padBottom);
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(
                        android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
                view.setPadding(padH + bars.left, padTop + bars.top, padH + bars.right, padBottom + bars.bottom);
            } else {
                view.setPadding(padH + insets.getSystemWindowInsetLeft(), padTop + insets.getSystemWindowInsetTop(),
                        padH + insets.getSystemWindowInsetRight(), padBottom + insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
        root.setBackgroundColor(BACK);
        if (start) {
            // Cabeçalho compacto da tela inicial: monograma + nome + Ajustes.
            LinearLayout header = row();
            ImageView logo = identityTile(Settings.identity());
            header.addView(logo, new LinearLayout.LayoutParams(dp(40), dp(40)));
            TextView heading = label(title, 20, INK);
            heading.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            heading.setLetterSpacing(-.02f);
            heading.setPadding(dp(10), 0, 0, 0);
            header.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
            ImageView gear = new ImageView(this);
            gear.setImageDrawable(new ActionIcon(ActionIcon.Kind.GEAR, INK, dp(24)));
            gear.setPadding(dp(10), dp(10), dp(10), dp(10));
            gear.setBackground(tappable(SURFACE, LINE, 22));
            gear.setFocusable(true);
            gear.setContentDescription("Ajustes");
            gear.setOnClickListener(view -> { if (!busy) settings(); });
            header.addView(gear, new LinearLayout.LayoutParams(dp(44), dp(44)));
            header.setPadding(0, 0, 0, dp(10));
            root.addView(header);
        } else {
            LinearLayout titles = column();
            TextView heading = label(title, 22, INK);
            heading.setMaxLines(1);
            heading.setEllipsize(android.text.TextUtils.TruncateAt.END);
            heading.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            heading.setLetterSpacing(-.025f);
            titles.addView(heading);
            TextView detail = label(subtitle, 14, ACCENT);
            detail.setPadding(0, dp(3), 0, dp(8));
            titles.addView(detail);
            if (backToHome != null) {
                LinearLayout bar = row();
                ImageView back = new ImageView(this);
                back.setImageDrawable(new ActionIcon(ActionIcon.Kind.BACK, INK, dp(24)));
                back.setPadding(dp(10), dp(10), dp(10), dp(10));
                back.setBackground(tappable(SURFACE, LINE, 22));
                back.setFocusable(true);
                back.setContentDescription("Voltar");
                back.setOnClickListener(view -> { if (!busy && backToHome != null) backToHome.run(); });
                bar.addView(back, new LinearLayout.LayoutParams(dp(44), dp(44)));
                titles.setPadding(dp(12), 0, 0, 0);
                bar.addView(titles, new LinearLayout.LayoutParams(0, -2, 1));
                root.addView(bar);
            } else root.addView(titles);
        }
        setContentView(root);
        if (!title.equals(shownTitle)) {
            root.setAlpha(0f);
            root.setTranslationY(dp(8));
            root.animate().alpha(1f).translationY(0f).setDuration(200)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        }
        shownTitle = title;
    }

    private static int darken(int color, float factor) {
        return Color.argb(Color.alpha(color),
                Math.round(Color.red(color) * factor),
                Math.round(Color.green(color) * factor),
                Math.round(Color.blue(color) * factor));
    }

    private android.graphics.drawable.GradientDrawable rounded(int color, int stroke, int radius) {
        android.graphics.drawable.GradientDrawable background = new android.graphics.drawable.GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(radius));
        if (stroke != 0) background.setStroke(dp(1), stroke);
        return background;
    }

    private android.graphics.drawable.Drawable tappable(int color, int stroke, int radius) {
        int ripple = (ACCENT & 0x00ffffff) | 0x24000000;
        return new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(ripple),
                rounded(color, stroke, radius),
                rounded(Color.WHITE, 0, radius));
    }

    private void action(LinearLayout bar, String title, Runnable task) {
        Button button = new Button(this);
        button.setAllCaps(false);
        button.setText(title);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setTextColor(ACCENT);
        button.setMinHeight(dp(46));
        button.setPadding(dp(12), dp(6), dp(12), dp(6));
        button.setBackground(tappable(SURFACE, 0, 24));
        button.setOnClickListener(view -> { if (!busy) task.run(); });
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, -2, 1);
        size.setMargins(dp(3), dp(3), dp(3), dp(3));
        bar.addView(button, size);
    }

    private View featureCard(String title, String detail, ActionIcon.Kind kind, boolean primary, Runnable task) {
        LinearLayout card = column();
        card.setPadding(dp(16), dp(15), dp(16), dp(14));
        card.setBackground(tappable(primary ? MINT : SURFACE, 0, 24));
        card.setFocusable(true);
        card.setMinimumHeight(dp(114));
        card.setContentDescription(title + ". " + detail);
        ImageView icon = new ImageView(this);
        icon.setImageDrawable(new ActionIcon(kind, ACCENT, dp(22)));
        icon.setPadding(dp(9), dp(9), dp(9), dp(9));
        icon.setBackground(rounded(primary ? SURFACE : PLATE, 0, 20));
        card.addView(icon, new LinearLayout.LayoutParams(dp(40), dp(40)));
        TextView name = label(title, 16, INK);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        name.setPadding(0, dp(10), 0, dp(2));
        card.addView(name);
        TextView description = label(detail, 12, MUTED);
        card.addView(description);
        card.setOnClickListener(view -> { if (!busy) task.run(); });
        return card;
    }

    private void featureRow(LinearLayout parent, View first, View second) {
        LinearLayout row = row();
        row.setGravity(Gravity.TOP);
        for (View card : new View[] {first, second}) {
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, -1, 1);
            size.setMargins(dp(3), dp(4), dp(3), dp(4));
            row.addView(card, size);
        }
        parent.addView(row);
    }

    private void iconAction(LinearLayout bar, String title, ActionIcon.Kind icon, Runnable task) {
        action(bar, title, task);
        Button button = (Button) bar.getChildAt(bar.getChildCount() - 1);
        button.setCompoundDrawablePadding(dp(4));
        button.setCompoundDrawables(new ActionIcon(icon, ACCENT, dp(21)), null, null, null);
    }

    /** Botão secundário no padrão visual do app (substitui o estilo padrão do Android). */
    private void quiet(Button button) {
        button.setAllCaps(false);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setTextColor(ACCENT);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinimumHeight(dp(44));
        button.setBackground(tappable(SURFACE, 0, 24));
    }

    /** Botão principal (ação de destaque). */
    private void primary(Button button) {
        button.setTextColor(Color.WHITE);
        button.setBackground(tappable(FILL, 0, 24));
    }

    /** Carrega uma imagem fora da thread principal para não travar a rolagem. */
    private void loadImage(ImageView view, Work<Bitmap> source) {
        images.execute(() -> {
            Bitmap bitmap;
            try { bitmap = source.run(); } catch (IOException | RuntimeException exception) { return; }
            if (bitmap == null) return;
            runOnUiThread(() -> { if (!isDestroyed() && !isFinishing()) view.setImageBitmap(bitmap); });
        });
    }

    private void heroButton(LinearLayout bar, String title, ActionIcon.Kind kind, Runnable task) {
        IconButton button = new IconButton(this);
        button.setAllCaps(false);
        button.setText(title);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setTextColor(0xff202126);
        button.setMinHeight(dp(48));
        button.setBackground(tappable(Color.WHITE, 0, 26));
        button.setIcon(new ActionIcon(kind, FILL, dp(21)), dp(6));
        button.setOnClickListener(view -> { if (!busy) task.run(); });
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, -2, 1);
        size.setMargins(dp(4), 0, dp(4), 0);
        bar.addView(button, size);
    }

    private View hero() {
        LinearLayout card = column();
        card.setPadding(dp(18), dp(16), dp(18), dp(14));
        android.graphics.drawable.GradientDrawable heroBg = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.TL_BR,
                new int[] {FILL, darken(FILL, 0.84f)});
        heroBg.setCornerRadius(dp(28));
        card.setBackground(heroBg);
        TextView title = label("Digitalizar", 22, Color.WHITE);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setLetterSpacing(-.02f);
        card.addView(title);
        TextView detail = label("Recorte automático e papel limpo, tudo no aparelho.", 14, 0xdfffffff);
        detail.setPadding(0, dp(3), 0, dp(10));
        card.addView(detail);
        LinearLayout buttons = row();
        heroButton(buttons, "Uma página", ActionIcon.Kind.CAMERA, () -> capture(false));
        heroButton(buttons, "Várias páginas", ActionIcon.Kind.STACK, () -> capture(true));
        card.addView(buttons);
        return card;
    }

    private File[] pages() {
        File[] pages = folder.listFiles((dir, name) -> name.endsWith(".jpg"));
        if (pages == null) return new File[0];
        Arrays.sort(pages);
        return pages;
    }

    private void home() {
        backToHome = null;
        activeBatch = null;
        batchPhotoIndex = 0;
        appendToBatch = false;
        showingFinished = false;
        pdfFromDocuments = false;
        clearOpenPreview();
        File[] pages = pages();
        screen(appName(), "Documentos no seu dispositivo");
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout content = column();
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout.LayoutParams heroSize = new LinearLayout.LayoutParams(-1, -2);
        heroSize.setMargins(dp(3), dp(4), dp(3), dp(6));
        content.addView(hero(), heroSize);
        LinearLayout tools = row();
        tool(tools, "Importar fotos", ActionIcon.Kind.PHOTO, this::pick);
        tool(tools, "Abrir PDF", ActionIcon.Kind.OPEN, this::pickExistingPdf);
        tool(tools, "Backup", ActionIcon.Kind.SAVE, this::backupMenu);
        tool(tools, "Ferramentas", ActionIcon.Kind.TOOLS, this::homePdfTools);
        content.addView(tools);
        showDocuments(content);
        if (pages.length > 0) {
            TextView draft = label("Rascunho · " + pages.length + (pages.length == 1 ? " página" : " páginas"), 17, INK);
            draft.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            draft.setPadding(dp(5), dp(19), 0, dp(5));
            content.addView(draft);
        }
        for (int i = 0; i < pages.length; i++) {
            File page = pages[i];
            LinearLayout entry = row();
            entry.setPadding(dp(8), dp(6), dp(5), dp(6));
            entry.setBackground(rounded(SURFACE, LINE, 16));
            ImageView thumb = new ImageView(this);
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = 8;
            loadImage(thumb, () -> BitmapFactory.decodeFile(page.getPath(), options));
            thumb.setContentDescription("Miniatura da página " + (i + 1));
            thumb.setScaleType(ImageView.ScaleType.FIT_CENTER);
            entry.addView(thumb, new LinearLayout.LayoutParams(dp(72), dp(82)));
            TextView name = label("Página " + (i + 1), 17, INK);
            name.setPadding(dp(12), 0, 0, 0);
            entry.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            Button remove = new Button(this);
            Button share = new Button(this);
            quiet(remove);
            quiet(share);
            share.setPadding(0, 0, 0, 0);
            share.setContentDescription("Compartilhar página " + (i + 1));
            share.setCompoundDrawables(new ActionIcon(ActionIcon.Kind.SHARE, ACCENT, dp(24)), null, null, null);
            share.setMinWidth(dp(48));
            share.setOnClickListener(view -> { if (!busy) sharePdf(new File[] {page}, "pagina"); });
            entry.addView(share, new LinearLayout.LayoutParams(dp(54), dp(52)));
            remove.setText("Remover");
            remove.setAllCaps(false);
            remove.setOnClickListener(view -> new AlertDialog.Builder(this).setMessage("Remover esta página?")
                    .setNegativeButton("Cancelar", null).setPositiveButton("Remover", (dialog, which) -> {
                        if (page.delete()) home(); else message("Não foi possível remover a página.");
                    }).show());
            entry.addView(remove);
            LinearLayout.LayoutParams entrySize = new LinearLayout.LayoutParams(-1, -2);
            entrySize.setMargins(dp(3), dp(3), dp(3), dp(3));
            content.addView(entry, entrySize);
        }
        if (pages.length > 0) {
            LinearLayout export = row();
            action(export, "Salvar PDF", this::pickPdf);
            primary((Button) export.getChildAt(0));
            iconAction(export, "Compartilhar PDF", ActionIcon.Kind.SHARE, () -> sharePdf(pages(), "documento"));
            root.addView(export);
            LinearLayout more = row();
            action(more, "Mais opções do PDF", () -> new AlertDialog.Builder(this).setTitle("Mais opções do PDF")
                    .setItems(new String[] {"Guardar cópia no Lago Scanner", "PDF pesquisável (OCR)"}, (dialog, which) -> {
                        File[] snapshot = pages();
                        if (which == 0) nameDocument(Settings.prefix(), target -> archiveExport(target, snapshot.length,
                                index -> PagePreparation.decodeForCrop(ImageDecoder.createSource(snapshot[index]),
                                        Settings.exportLimitPixels()), estimatePdfBytes(snapshot)));
                        else createSearchable(snapshot.length, index -> PagePreparation.decodeForCrop(
                                ImageDecoder.createSource(snapshot[index]), Settings.exportLimitPixels()),
                                estimatePdfBytes(snapshot));
                    }).show());
            root.addView(more);
        }
    }

    private void launch(Intent intent, int request, String error) {
        expectingResult = true;
        try { startActivityForResult(intent, request); }
        catch (android.content.ActivityNotFoundException exception) { expectingResult = false; message(error); }
    }

    private void capture(boolean batch) {
        int request = batch ? BATCH_CAMERA : CAMERA;
        String permission = android.Manifest.permission.CAMERA;
        if (checkSelfPermission(permission) != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            expectingResult = true;
            requestPermissions(new String[] {permission}, request);
            return;
        }
        launch(new Intent(this, LiveScanActivity.class).putExtra(LiveScanActivity.BATCH, batch), request, "Câmera indisponível.");
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        expectingResult = false;
        if (request != CAMERA && request != BATCH_CAMERA) return;
        if (results.length > 0 && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED) capture(request == BATCH_CAMERA);
        else message("Permita o acesso à câmera ou importe uma imagem.");
    }

    private void pick() {
        Intent photos = new Intent(android.provider.MediaStore.ACTION_PICK_IMAGES).setType("image/*");
        int maximum = android.os.Build.VERSION.SDK_INT >= 33
                ? android.provider.MediaStore.getPickImagesMaxLimit() : 25;
        if (maximum > 1) photos.putExtra(android.provider.MediaStore.EXTRA_PICK_IMAGES_MAX, maximum);
        try {
            expectingResult = true;
            startActivityForResult(photos, IMPORT);
            return;
        } catch (android.content.ActivityNotFoundException unavailable) {
            expectingResult = false;
            Intent gallery = new Intent(Intent.ACTION_PICK);
            gallery.setDataAndType(android.provider.MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*");
            gallery.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            try {
                expectingResult = true;
                startActivityForResult(gallery, IMPORT);
                return;
            } catch (android.content.ActivityNotFoundException noGallery) {
                expectingResult = false;
                Intent compatible = new Intent(Intent.ACTION_GET_CONTENT).setType("image/*");
                compatible.addCategory(Intent.CATEGORY_OPENABLE);
                compatible.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                launch(compatible, IMPORT, "Nenhuma galeria disponível.");
            }
        }
    }

    private void importPhotos(Intent data) {
        Set<Uri> selected = new LinkedHashSet<>();
        ClipData photos = data.getClipData();
        if (photos != null) {
            for (int i = 0; i < photos.getItemCount(); i++) {
                Uri uri = photos.getItemAt(i).getUri();
                if (uri != null) selected.add(uri);
            }
        }
        if (selected.isEmpty() && data.getData() != null) selected.add(data.getData());
        if (selected.isEmpty()) return;
        BatchStore.Batch target = appendToBatch ? activeBatch : null;
        appendToBatch = false;
        boolean single = selected.size() == 1 && target == null;
        process(() -> {
            List<String> copied = new ArrayList<>();
            boolean complete = false;
            try {
                for (Uri uri : selected) {
                    String name = "capture-" + UUID.randomUUID() + ".jpg";
                    copied.add(name);
                    File photo = ScanFiles.temporary(this, name);
                    try (InputStream input = getContentResolver().openInputStream(uri)) {
                        if (input == null) throw new IOException("Foto indisponível");
                        Files.copy(input, photo.toPath());
                    }
                }
                complete = true;
                return copied;
            } finally {
                if (!complete) for (String name : copied) ScanFiles.temporary(this, name).delete();
            }
        }, copied -> {
            if (single) {
                captured.addAll(copied);
                reviewSingle();
            } else saveIncoming(copied, target);
        }, "Não foi possível importar as fotos selecionadas.");
    }

    private void pickExistingPdf() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/pdf");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        launch(intent, OPEN_PDF, "Nenhum seletor de arquivos encontrado.");
    }

    private void openPdf(Uri source) {
        String name = displayName(source);
        process(() -> {
            File file = PdfPreview.copy(getContentResolver(), source, getCacheDir());
            try {
                return new OpenPdf(file, PdfPreview.render(file, 0, 1600));
            } catch (IOException | RuntimeException exception) {
                file.delete();
                throw exception;
            }
        }, result -> {
            clearOpenPreview();
            openDocument = result.file;
            openPdfName = name;
            reader(0, result.page);
        }, "Não foi possível abrir o PDF. O arquivo pode estar protegido ou danificado.");
    }

    private void reader(int index, PdfPreview.Page page) {
        boolean fromBatch = showingFinished && activeBatch != null && isBatchPdfOpen();
        currentPdfPage = index;
        File source = openDocument;
        if (!Objects.equals(pdfCacheSource, source)) {
            pdfCacheSource = source;
            pdfPages.evictAll();
            pdfRenders.clear();
            // Outro documento: a busca anterior não vale mais.
            clearSearchState();
        }
        pdfPages.put(index, page);
        Runnable close = fromBatch && !pdfFromDocuments ? this::returnToFinishedDocument : this::home;
        backToHome = close;
        String title = fromBatch ? activeBatch.title : openPdfName == null ? "Visualizar PDF" : openPdfName;
        screen(title, editedPdf ? "Cópia em edição" : "PDF");
        pdfReaderRoot = root;
        LinearLayout navigation = row();
        action(navigation, "Página " + (index + 1) + " de " + page.count,
                () -> showPageGrid("Páginas do PDF", page.count, index,
                        pageIndex -> PdfPreview.render(source, pageIndex, 176).image, this::readPage, null, null, null));
        iconAction(navigation, "Renomear", ActionIcon.Kind.EDIT,
                () -> renameOpenPdf(index, page, fromBatch));
        iconAction(navigation, "Buscar", ActionIcon.Kind.SEARCH, this::togglePdfSearch);
        root.addView(navigation);
        buildPdfSearchBar();

        FrameLayout stage = new FrameLayout(this);
        PageImageView document = new PageImageView(this, index, page.count,
                next -> { if (!busy) readPage(next); }, true, (start, end) -> {
                    if (!busy) readSelectedPdfText(index, start, end);
                });
        document.setPageBitmap(page.image);
        pdfPageView = document;
        // 1.55 (E5): em Android < 15 não há seleção de trecho — a descrição
        // promete só a leitura da página, para não anunciar o que não existe.
        document.setContentDescription("Página " + (index + 1) + (android.os.Build.VERSION.SDK_INT >= 35
                ? ". Pressione o texto para selecionar." : ". Pressione para ler o texto da página."));
        document.setBackgroundColor(PLATE);
        stage.addView(document, new FrameLayout.LayoutParams(-1, -1));
        pdfPageProgress = new ProgressBar(this);
        pdfPageProgress.setContentDescription("Carregando página");
        pdfPageProgress.setVisibility(View.GONE);
        FrameLayout.LayoutParams progressPlacement = new FrameLayout.LayoutParams(dp(25), dp(25),
                Gravity.TOP | Gravity.RIGHT);
        progressPlacement.setMargins(dp(8), dp(8), dp(8), dp(8));
        stage.addView(pdfPageProgress, progressPlacement);
        root.addView(stage, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout tools = row();
        tool(tools, "Editar", ActionIcon.Kind.CROP, () -> {
            if (fromBatch) {
                BatchStore.Page current = activeBatch.selectedPages().get(index);
                int photoIndex = activeBatch.pages.indexOf(current);
                boolean fromDocuments = pdfFromDocuments;
                editBatchPage(photoIndex, () -> previewBatchPdf(fromDocuments, index));
            } else {
                Runnable returnToPage = () -> reader(index, page);
                // Foto importada (1.54): applier no-op, como na foto única —
                // os valores vivem no EditorPreview até o save, que os grava
                // no Edit; o applier só existe para o host existir e o painel
                // abrir. O applyImportedPage renderiza com os ajustes do Edit.
                process(() -> PagePreparation.preparePage(PdfPreview.render(source, index, 3200).image, false, null),
                        editable -> editor(editable, returnToPage, "Voltar", "Aplicar à cópia",
                                null, edit -> applyImportedPage(source, index, editable.image, edit), true,
                                50, 50, 50, (brightness, contrast, detail) -> {}),
                        "Não foi possível preparar esta página.");
            }
        });
        tool(tools, "Texto", ActionIcon.Kind.TEXT, () -> pdfTextOptions(index, page.count));
        tool(tools, "Salvar", ActionIcon.Kind.SAVE, () -> {
            if (fromBatch) pickPdf(true);
            else createToolPdf(pdfFilename(editedPdf ? pdfStem(title) + " - editado" : title),
                    output -> Files.copy(source.toPath(), output.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING));
        });
        tool(tools, "Enviar", ActionIcon.Kind.SHARE, this::shareOpenPdf);
        tool(tools, "Mais", ActionIcon.Kind.MORE, () -> showPdfTools(index, page));
        root.addView(tools);

        if (index + 1 < page.count) loadPdfPage(source, index + 1);
        if (index > 0) loadPdfPage(source, index - 1);
        applySearchHighlight();
    }

    /**
     * Barra de busca do leitor de PDF: campo, botão Buscar, contador
     * ("3 de 12") e navegação entre ocorrências. Recriada a cada reader();
     * o estado (termo, ocorrências, visibilidade) vive nos campos e é
     * restaurado aqui.
     */
    private void buildPdfSearchBar() {
        LinearLayout bar = column();
        bar.setVisibility(pdfSearchVisible ? View.VISIBLE : View.GONE);
        LinearLayout query = row();
        pdfSearchField = new EditText(this);
        pdfSearchField.setHint("Buscar no PDF");
        pdfSearchField.setSingleLine(true);
        pdfSearchField.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        pdfSearchField.setInputType(android.text.InputType.TYPE_CLASS_TEXT);
        if (pdfSearchQuery != null) pdfSearchField.setText(pdfSearchQuery);
        pdfSearchField.setOnEditorActionListener((view, actionId, event) -> {
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) {
                runPdfSearch(pdfSearchField.getText().toString());
                return true;
            }
            return false;
        });
        pdfSearchField.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {}
            @Override public void afterTextChanged(android.text.Editable text) {
                // O termo mudou: os resultados anteriores não valem mais.
                if (!text.toString().equals(pdfSearchQuery == null ? "" : pdfSearchQuery)) {
                    clearSearchResults();
                    if (pdfSearchCount != null) pdfSearchCount.setText("");
                    updateSearchButtons();
                }
            }
        });
        LinearLayout.LayoutParams fieldSize = new LinearLayout.LayoutParams(0, -2, 1);
        fieldSize.setMargins(dp(3), dp(3), dp(3), dp(3));
        query.addView(pdfSearchField, fieldSize);
        Button search = new Button(this);
        quiet(search);
        search.setText("Buscar");
        search.setOnClickListener(view -> runPdfSearch(pdfSearchField.getText().toString()));
        query.addView(search);
        Button close = new Button(this);
        quiet(close);
        close.setText("✕");
        close.setContentDescription("Fechar busca");
        close.setOnClickListener(view -> togglePdfSearch());
        query.addView(close);
        bar.addView(query);

        LinearLayout status = row();
        pdfSearchCount = label(pdfSearchHits.isEmpty() ? ""
                : (pdfSearchIndex + 1) + " de " + pdfSearchHits.size(), 14, MUTED);
        pdfSearchCount.setPadding(dp(6), 0, 0, 0);
        status.addView(pdfSearchCount, new LinearLayout.LayoutParams(0, -2, 1));
        pdfSearchPrevious = new Button(this);
        quiet(pdfSearchPrevious);
        pdfSearchPrevious.setText("‹");
        pdfSearchPrevious.setContentDescription("Ocorrência anterior");
        pdfSearchPrevious.setOnClickListener(view -> goToSearchHit(-1));
        status.addView(pdfSearchPrevious);
        pdfSearchNext = new Button(this);
        quiet(pdfSearchNext);
        pdfSearchNext.setText("›");
        pdfSearchNext.setContentDescription("Próxima ocorrência");
        pdfSearchNext.setOnClickListener(view -> goToSearchHit(1));
        status.addView(pdfSearchNext);
        bar.addView(status);

        root.addView(bar);
        pdfSearchBar = bar;
        updateSearchButtons();
    }

    private void togglePdfSearch() {
        if (pdfSearchBar == null) return;
        pdfSearchVisible = !pdfSearchVisible;
        pdfSearchBar.setVisibility(pdfSearchVisible ? View.VISIBLE : View.GONE);
        if (pdfSearchVisible) pdfSearchField.requestFocus();
        else {
            clearSearchResults();
            if (pdfSearchCount != null) pdfSearchCount.setText("");
            updateSearchButtons();
        }
    }

    private void updateSearchButtons() {
        boolean enabled = !pdfSearchHits.isEmpty();
        if (pdfSearchPrevious != null) pdfSearchPrevious.setEnabled(enabled);
        if (pdfSearchNext != null) pdfSearchNext.setEnabled(enabled);
    }

    private void updateSearchCounter() {
        if (pdfSearchCount != null && !pdfSearchHits.isEmpty()) {
            pdfSearchCount.setText((pdfSearchIndex + 1) + " de " + pdfSearchHits.size());
        }
    }

    private void clearSearchResults() {
        pdfSearchHits = new ArrayList<>();
        pdfSearchIndex = -1;
        if (pdfPageView != null) pdfPageView.clearHighlights();
    }

    private void clearSearchState() {
        pdfSearchVisible = false;
        pdfSearchQuery = null;
        clearSearchResults();
        if (pdfSearchBar != null) pdfSearchBar.setVisibility(View.GONE);
        if (pdfSearchCount != null) pdfSearchCount.setText("");
    }

    /**
     * Busca o termo em todo o documento, em segundo plano (process()
     * cancelável: o diálogo mostra "Cancelar" enquanto o OCR trabalha).
     * O progresso aparece no contador da barra ("Buscando na página X de N…").
     */
    private void runPdfSearch(String query) {
        File source = openDocument;
        String wanted = query == null ? "" : query.trim();
        if (source == null || wanted.isEmpty()) { message("Digite uma palavra para buscar."); return; }
        if (busy) return;
        clearSearchResults();
        pdfSearchQuery = wanted;
        pdfSearchPartial = false;
        if (pdfSearchCount != null) pdfSearchCount.setText("Buscando…");
        int count = pdfPageCount(source);
        process(() -> searchPdf(source, count, wanted, progress -> runOnUiThread(() -> {
            if (pdfSearchCount != null && wanted.equals(pdfSearchQuery)) pdfSearchCount.setText(progress);
        })), hits -> {
            pdfSearchHits = hits;
            if (hits.isEmpty()) {
                pdfSearchIndex = -1;
                if (pdfSearchCount != null) pdfSearchCount.setText("Nenhum resultado");
                message("Nenhum resultado para \"" + wanted + "\"."
                        + (pdfSearchPartial ? " Algumas páginas não puderam ser lidas." : ""));
            } else {
                pdfSearchIndex = -1;
                if (pdfSearchPartial) message("Busca incompleta: algumas páginas não puderam ser lidas pelo OCR.");
                goToSearchHit(1);
            }
            updateSearchButtons();
        }, "Não foi possível buscar no PDF.", true);
    }

    private int pdfPageCount(File source) {
        PdfPreview.Page cached = pdfPages.get(currentPdfPage);
        if (cached != null) return cached.count;
        try { return PdfTools.pageCount(source); }
        catch (IOException failure) { return 0; }
    }

    /**
     * Varre as páginas: texto embutido via PDFBox; página sem camada de
     * texto vai para o OCR offline (um único motor reutilizado). Tudo que o
     * OCR reconhecer entra na busca. Roda no worker; interrompe por página
     * quando o usuário cancela.
     */
    private List<PdfSearch.Hit> searchPdf(File source, int count, String query,
                                          java.util.function.Consumer<String> progress) throws IOException {
        List<PdfSearch.Hit> hits = new ArrayList<>();
        com.googlecode.tesseract.android.TessBaseAPI engine = null;
        boolean ocrUnavailable = false;
        try (com.tom_roush.pdfbox.pdmodel.PDDocument document =
                com.tom_roush.pdfbox.pdmodel.PDDocument.load(source,
                        com.tom_roush.pdfbox.io.MemoryUsageSetting.setupTempFileOnly().setTempDir(getCacheDir()))) {
            for (int index = 0; index < count; index++) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                progress.accept("Buscando na página " + (index + 1) + " de " + count + "…");
                PdfSearch.PageResult embedded = PdfSearch.searchEmbedded(document, index, query);
                if (!embedded.hits.isEmpty()) { hits.addAll(embedded.hits); continue; }
                // 1.55 (E2): texto embutido existe mas NÃO contém o termo —
                // tenta o OCR mesmo assim (a camada pode estar incompleta ou
                // errada); antes, qualquer texto embutido pulava o OCR e o
                // termo nunca era achado nessas páginas. A busca continua
                // cancelável e mostra o progresso por página.
                if (ocrUnavailable) continue;
                if (engine == null) {
                    try { engine = LocalOcr.open(this); }
                    catch (IOException | RuntimeException failure) {
                        // 1.55 (E4): o OCR não abriu — as páginas seguintes
                        // seguem só com o texto embutido e os resultados já
                        // coletados são preservados, em vez de abortar tudo.
                        android.util.Log.w("Folha", "OCR indisponível na busca", failure);
                        ocrUnavailable = true;
                        pdfSearchPartial = true;
                        continue;
                    }
                }
                Bitmap bitmap = null;
                try {
                    bitmap = PdfPreview.render(source, index, 2600).image;
                    for (LocalOcr.Line line : LocalOcr.lines(engine, bitmap)) {
                        for (PdfSearch.Occurrence occurrence : PdfSearch.findOccurrences(line.text, query)) {
                            PdfSearch.Hit hit = PdfSearch.ocrHit(index, line.text, line.bounds,
                                    bitmap.getWidth(), bitmap.getHeight(), occurrence.start, occurrence.length);
                            if (hit != null) hits.add(hit);
                        }
                    }
                } catch (IOException | RuntimeException failure) {
                    // 1.55 (E4): falha numa página (render ou OCR) não
                    // descarta os resultados das outras — pula a página.
                    android.util.Log.w("Folha", "Busca sem OCR na página " + (index + 1), failure);
                    pdfSearchPartial = true;
                } finally {
                    if (bitmap != null) bitmap.recycle();
                }
            }
        } finally {
            if (engine != null) engine.recycle();
        }
        return hits;
    }

    /** Vai para a ocorrência seguinte (delta 1) ou anterior (delta -1), com volta ao início/fim. */
    private void goToSearchHit(int delta) {
        if (pdfSearchHits.isEmpty() || busy) return;
        pdfSearchIndex = Math.floorMod(pdfSearchIndex + delta, pdfSearchHits.size());
        updateSearchCounter();
        PdfSearch.Hit hit = pdfSearchHits.get(pdfSearchIndex);
        if (hit.page == currentPdfPage) applySearchHighlight();
        else readPage(hit.page);
    }

    /** Aplica na página atual os destaques da busca ativa (ou limpa, se não houver). */
    private void applySearchHighlight() {
        if (pdfPageView == null) return;
        if (pdfSearchHits.isEmpty()) { pdfPageView.clearHighlights(); return; }
        List<RectF> rects = new ArrayList<>();
        int current = -1;
        for (int i = 0; i < pdfSearchHits.size(); i++) {
            PdfSearch.Hit hit = pdfSearchHits.get(i);
            if (hit.page != currentPdfPage) continue;
            if (i == pdfSearchIndex) current = rects.size();
            rects.add(new RectF(hit.left, hit.top, hit.right, hit.bottom));
        }
        pdfPageView.setHighlights(rects, current);
    }

    private static String pdfStem(String name) {
        return name.replaceFirst("(?i)\\.pdf$", "");
    }

    private void applyImportedPage(File source, int index, Bitmap original, BatchStore.Edit edit) {
        int limit = Settings.exportLimitPixels();
        int quality = Settings.pdfQuality();
        // 1.55 (E12): a página editada perde a camada de texto (o
        // replacePage reescreve só com a imagem) — avisar quando a página
        // tinha texto. Preservar a camada não seria correto: o recorte muda
        // a geometria e o texto antigo ficaria desalinhado da imagem nova.
        final boolean[] hadText = {false};
        process(() -> {
            File revised = File.createTempFile("edited-reader-", ".pdf", getCacheDir());
            Bitmap bitmap = null;
            boolean success = false;
            try {
                try { hadText[0] = PdfTools.pageHasText(source, index); }
                catch (IOException | RuntimeException ignored) { /* sem texto conhecido: sem aviso */ }
                // Ajustes do Edit (1.54): a importada renderiza com os
                // valores guardados no Edit — antes o renderEdit neutro
                // descartava os ajustes em silêncio na exportação.
                int[] adjustments = BatchStore.renderAdjustments(edit);
                bitmap = CropView.renderEdit(original, edit, limit,
                        adjustments[0], adjustments[1], adjustments[2]);
                PdfTools.replacePage(source, index, bitmap, quality, revised);
                bitmap.recycle();
                bitmap = null;
                OpenPdf opened = new OpenPdf(revised, PdfPreview.render(revised, index, 2000));
                success = true;
                return opened;
            } finally {
                if (bitmap != null) bitmap.recycle();
                if (!success) revised.delete();
            }
        }, edited -> {
            String name = openPdfName;
            clearOpenPreview();
            openDocument = edited.file;
            openPdfName = name;
            editedPdf = true;
            reader(index, edited.page);
            message(hadText[0]
                    ? "Alteração aplicada à cópia. A página perdeu o texto pesquisável. Use Salvar para guardar o PDF."
                    : "Alteração aplicada à cópia. Use Salvar para guardar o PDF.");
        }, "Não foi possível aplicar a edição à página.");
    }

    private void pdfTextOptions(int index, int count) {
        File source = openDocument;
        if (source == null) return;
        String[] actions = {"Ler e copiar texto da página", "Extrair texto do PDF", "Salvar PDF pesquisável com OCR"};
        new AlertDialog.Builder(this).setTitle("Texto do PDF").setItems(actions, (dialog, choice) -> {
            switch (choice) {
                case 0: readPdfText(index); break;
                case 1: process(() -> readDocumentText(source, count),
                        text -> {
                            showText("Texto do PDF", text);
                            if (documentTextPartial) message("Algumas páginas não puderam ser lidas e ficaram de fora.");
                        }, "Não foi possível extrair o texto do PDF.", true); break;
                case 2: createToolPdf("Lago-pesquisavel.pdf", output -> {
                    searchableMissingPages = PdfTools.addSearchableText(this, source, output);
                }); break;
                default: break;
            }
        }).show();
    }

    private void showPdfTools(int index, PdfPreview.Page page) {
        File source = openDocument;
        new AlertDialog.Builder(this).setTitle("Ferramentas do PDF")
                .setItems(new String[]{"Página", "Arquivo"}, (dialog, group) -> {
                    if (group == 0) {
                        new AlertDialog.Builder(this).setTitle("Página")
                                .setItems(new String[]{"Girar esta página", "Assinar ou desenhar",
                                        "Salvar esta página em JPEG", "Extrair páginas", "Organizar páginas"}, (menu, choice) -> {
                                    switch (choice) {
                                        case 0: createToolPdf("Lago-girado.pdf", output -> PdfTools.rotatePage(source, index, output)); break;
                                        case 1: inkPage(index, page); break;
                                        case 2: exportJpeg(() -> PdfPreview.render(source, index, 2400).image); break;
                                        case 3: extractPages(index, page.count); break;
                                        case 4: organizePdf(source, page.count); break;
                                        default: break;
                                    }
                                }).show();
                    } else {
                        new AlertDialog.Builder(this).setTitle("Arquivo")
                                .setItems(new String[]{"Compactar PDF", "Proteger cópia com senha",
                                        "Marca d’água no documento", "Imprimir"}, (menu, choice) -> {
                                    switch (choice) {
                                        case 0: chooseCompression(source); break;
                                        case 1: protectPdf(); break;
                                        case 2: watermarkPdf(source); break;
                                        case 3: printPdf(source, page.count); break;
                                        default: break;
                                    }
                                }).show();
                    }
                }).show();
    }

    private void inkPage(int index, PdfPreview.Page page) {
        File source = openDocument;
        backToHome = () -> reader(index, page);
        screen("Assinar ou desenhar", "Desenhe no local da página onde o traço deve aparecer. Aproxime com dois dedos para assinar em detalhe.");
        PageInk ink = new PageInk(this, page.image);
        // 1.55 (P9): rascunho — se o processo morreu antes de "Concluir",
        // o desenho volta ao reabrir a mesma página do mesmo documento.
        if (source != null) {
            List<List<float[]>> draft = InkDraft.load(getCacheDir(), source, index);
            if (!draft.isEmpty()) {
                ink.restoreStrokes(draft);
                message("Desenho anterior restaurado.");
            }
            ink.setOnStrokesChanged(() -> {
                try { InkDraft.save(getCacheDir(), source, index, ink.strokes); }
                catch (IOException ignored) {
                    // Rascunho é melhor esforço; o desenho continua na tela.
                }
            });
        }
        root.addView(ink, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout zoomBar = row();
        action(zoomBar, "Aproximar", ink::zoomIn);
        action(zoomBar, "Afastar", ink::zoomOut);
        action(zoomBar, "Tamanho normal", ink::resetZoom);
        root.addView(zoomBar);
        LinearLayout bar = row();
        action(bar, "Voltar", backToHome);
        action(bar, "Desfazer", ink::undo);
        action(bar, "Concluir", () -> {
            if (ink.strokes.isEmpty()) { message("Desenhe na página primeiro."); return; }
            // Cópia profunda da lista de pontos: o worker lê os traços
            // enquanto a tela ainda aceita desenho.
            List<List<float[]>> snapshot = new ArrayList<>();
            for (List<float[]> stroke : ink.strokes) snapshot.add(new ArrayList<>(stroke));
            createToolPdf("Lago-assinado.pdf", output -> {
                PdfTools.ink(source, index, snapshot, output);
                if (source != null) InkDraft.discard(getCacheDir(), source, index);
            });
        });
        root.addView(bar);
    }

    private void chooseCompression(File source) {
        new AlertDialog.Builder(this).setTitle("Compactar imagens do PDF")
                .setItems(new String[]{"Boa qualidade", "Menor tamanho"}, (dialog, choice) ->
                        createToolPdf("Lago-compactado.pdf", output ->
                                PdfTools.compress(source, output, choice == 0 ? 2000 : 1400, choice == 0 ? .8f : .55f)))
                .show();
    }

    private void organizePdf(File source, int count) {
        EditText field = new EditText(this);
        field.setSingleLine();
        field.setHint("3, 1-2, 5");
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Organizar páginas")
                .setMessage("Digite as páginas na ordem desejada. O PDF tem " + count + " páginas.")
                .setView(field).setNegativeButton("Voltar", null).setPositiveButton("Salvar cópia", null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            try {
                int[] order = PageOrder.parse(field.getText().toString(), count);
                List<Integer> repeated = PageOrder.duplicates(order);
                if (repeated.isEmpty()) { saveOrganizedPdf(source, order, dialog); return; }
                // 1.55 (E10): "1, 1, 2" duplicava a página sem aviso —
                // confirmar a repetição antes de salvar.
                StringBuilder pages = new StringBuilder();
                for (int i = 0; i < repeated.size(); i++) {
                    if (i > 0) pages.append(i == repeated.size() - 1 ? " e " : ", ");
                    pages.append(repeated.get(i));
                }
                new AlertDialog.Builder(MainActivity.this).setTitle("Páginas repetidas")
                        .setMessage("Páginas repetidas: " + pages + ". Elas serão duplicadas no PDF. Continuar mesmo assim?")
                        .setNegativeButton("Voltar", null)
                        .setPositiveButton("Continuar", (confirm, which) -> saveOrganizedPdf(source, order, dialog))
                        .show();
            } catch (IllegalArgumentException ex) { field.setError("Use números de 1 a " + count + " ou intervalos como 1-3."); }
        });
    }

    private void saveOrganizedPdf(File source, int[] order, AlertDialog dialog) {
        dialog.dismiss();
        createToolPdf("Lago-organizado.pdf", output -> PdfTools.extractSelected(source, order, output));
    }

    private void exportJpeg(Work<Bitmap> source) {
        createOutput("Lago-pagina.jpg", "image/jpeg", file -> {
            Bitmap image = source.run();
            try (OutputStream out = new FileOutputStream(file)) { ImageExport.jpeg(image, out, Settings.jpegQuality()); }
            finally { image.recycle(); }
        });
    }

    private void chooseTextFormat(Work<String> source) {
        TextExport.Format[] formats = TextExport.Format.values();
        String[] titles = new String[formats.length];
        for (int i = 0; i < titles.length; i++) titles[i] = formats[i].title;
        new AlertDialog.Builder(this).setTitle("Salvar texto como").setItems(titles, (dialog, index) -> {
            TextExport.Format format = formats[index];
            createOutput("Lago." + format.extension, format.mime, file -> {
                String text = source.run();
                if (text.trim().isEmpty()) throw new IOException("Nenhum texto encontrado");
                TextExport.write(this, file, text, format);
            });
        }).show();
    }

    private void printPdf(File source, int pageCount) {
        android.print.PrintManager manager = (android.print.PrintManager) getSystemService(PRINT_SERVICE);
        if (manager == null) { message("Impressão indisponível neste dispositivo."); return; }
        process(() -> {
            File copy = File.createTempFile("print-source-", ".pdf", getCacheDir());
            try {
                Files.copy(source.toPath(), copy.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                return copy;
            } catch (IOException | RuntimeException exception) {
                copy.delete();
                throw exception;
            }
        }, copy -> manager.print("Lago Scanner", new PdfPrintAdapter(copy, pageCount), null),
                "Não foi possível abrir a impressão.");
    }

    private void watermarkPdf(File source) {
        EditText text = new EditText(this);
        text.setSingleLine(true);
        text.setHint("Texto da marca d’água");
        text.setFilters(new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(80)});
        new AlertDialog.Builder(this).setTitle("Marca d’água").setView(text)
                .setNegativeButton("Cancelar", null).setPositiveButton("Salvar cópia", (dialog, which) -> {
                    String label = text.getText().toString().trim();
                    if (label.isEmpty()) { message("Digite o texto da marca d’água."); return; }
                    // 1.55 (E11): valida os caracteres com a fonte antes de
                    // gerar — emoji/CJK falhavam com erro genérico, sem
                    // dizer qual caractere. A validação roda no worker
                    // (carregar a fonte é I/O) e só então abre o salvamento.
                    worker.execute(() -> {
                        String unsupported = null;
                        try (InputStream stream = getAssets().open(
                                "com/tom_roush/pdfbox/resources/ttf/LiberationSans-Regular.ttf")) {
                            unsupported = PdfTools.firstUnsupportedWatermarkChar(label, stream);
                        } catch (IOException ignored) {
                            // Fonte indisponível: deixa o fluxo normal decidir.
                        }
                        String bad = unsupported;
                        runOnUiThread(() -> {
                            if (bad != null) {
                                message("O caractere '" + bad + "' não é suportado pela marca d’água.");
                                return;
                            }
                            createToolPdf("Lago-marca-dagua.pdf", output -> {
                                String font = "com/tom_roush/pdfbox/resources/ttf/LiberationSans-Regular.ttf";
                                try (InputStream stream = getAssets().open(font)) {
                                    PdfTools.watermark(source, label, stream, output);
                                }
                            });
                        });
                    });
                }).show();
    }

    private void readPage(int index) {
        File source = openDocument;
        if (source == null || root != pdfReaderRoot || busy) return;
        PdfPreview.Page cached = pdfPages.get(index);
        if (cached != null) {
            reader(index, cached);
            return;
        }
        wantedPdfPage = index;
        pdfPageProgress.setVisibility(View.VISIBLE);
        loadPdfPage(source, index);
    }

    private void loadPdfPage(File source, int index) {
        if (source == null || pdfPages.get(index) != null || !pdfRenders.add(index)) return;
        pdfImages.execute(() -> {
            PdfPreview.Page result;
            try {
                result = PdfPreview.render(source, index, 2000);
            } catch (IOException | RuntimeException failure) {
                result = null;
            } catch (OutOfMemoryError failure) {
                // 1.55 (E3): sem memória para renderizar — o erro é um
                // Error, não Exception, e antes escapava daqui: o callback
                // nunca rodava, o índice ficava em pdfRenders para sempre
                // e o spinner travava. Agora a página falha como as outras
                // e pode ser recarregada (o índice é liberado abaixo).
                android.util.Log.w("Folha", "Sem memória ao renderizar a página " + (index + 1), failure);
                result = null;
            }
            PdfPreview.Page rendered = result;
            runOnUiThread(() -> {
                if (isDestroyed() || !source.equals(pdfCacheSource) || !source.equals(openDocument)) {
                    // 1.55 (E3): libera o índice também neste caminho — sem
                    // isso, reabrir o documento nunca recarregava a página.
                    pdfRenders.remove(index);
                    if (rendered != null) rendered.image.recycle();
                    return;
                }
                pdfRenders.remove(index);
                if (rendered != null) pdfPages.put(index, rendered);
                if (root != pdfReaderRoot || wantedPdfPage != index) return;
                pdfPageProgress.setVisibility(View.GONE);
                wantedPdfPage = -1;
                if (rendered == null) message("Não foi possível abrir esta página.");
                else if (!busy) reader(index, rendered);
            });
        });
    }

    private static final class OpenPdf {
        final File file;
        final PdfPreview.Page page;
        OpenPdf(File file, PdfPreview.Page page) { this.file = file; this.page = page; }
    }

    /**
     * Backup manual dos documentos (1.55, P7): a saída de segurança dos
     * lotes — o app não faz backup automático (allowBackup=false) e nenhum
     * lote sai do aparelho sozinho. Exportar grava um .zip com todos os
     * documentos (fotos + dados) onde o usuário escolher; restaurar lê um
     * .zip desses e traz de volta os lotes que ainda não existem.
     */
    private void backupMenu() {
        new AlertDialog.Builder(this).setTitle("Backup dos documentos")
                .setMessage("O backup guarda uma cópia de todos os documentos num arquivo .zip. "
                        + "Guarde-o fora do aparelho (nuvem, computador). A restauração traz de volta "
                        + "os documentos que não existem mais no aparelho.")
                .setItems(new String[]{"Exportar backup (.zip)", "Restaurar backup (.zip)"}, (dialog, choice) -> {
                    if (choice == 0) backupExport();
                    else backupRestore();
                }).show();
    }

    private void backupExport() {
        File root = new File(getFilesDir(), "recent-batches");
        long total = 0;
        File[] directories = root.listFiles(File::isDirectory);
        if (directories != null) for (File directory : directories) {
            File[] files = directory.listFiles();
            if (files != null) for (File file : files) total += file.length();
        }
        if (total == 0) { message("Não há documentos para o backup."); return; }
        if (!checkSpace(getCacheDir(), total)) return;
        createOutput(BatchBackup.fileName(System.currentTimeMillis()), "application/zip",
                output -> {
                    int batches = BatchBackup.writeZip(root, output);
                    if (batches == 0) throw new IOException("Não há documentos para o backup.");
                });
    }

    private void backupRestore() {
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/zip");
        picker.addCategory(Intent.CATEGORY_OPENABLE);
        launch(picker, BACKUP_OPEN, "Nenhum seletor de arquivos encontrado.");
    }

    private void restoreBackup(Uri uri) {
        process(() -> {
            File zip = File.createTempFile("backup-", ".zip", getCacheDir());
            try (OutputStream stream = new FileOutputStream(zip)) {
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new IOException("Backup indisponível");
                    byte[] buffer = new byte[8192];
                    int read;
                    while ((read = in.read(buffer)) >= 0) stream.write(buffer, 0, read);
                }
                BatchBackup.RestoreResult result = BatchBackup.restoreZip(zip,
                        new File(getFilesDir(), "recent-batches"), batches);
                return result;
            } finally {
                zip.delete();
            }
        }, result -> {
            String text = result.restored == 0 && result.skipped == 0 && result.ignored == 0
                    ? "Nenhum documento válido no backup."
                    : "Backup restaurado: " + result.restored + (result.restored == 1 ? " documento" : " documentos")
                    + (result.skipped > 0 ? ", " + result.skipped + " já existiam" : "")
                    + (result.ignored > 0 ? ", " + result.ignored + " ignorados" : "") + ".";
            message(text);
            home();
        }, "Não foi possível restaurar o backup.");
    }

    private void pickPdf() { pickPdf(false); }

    private void pickPdf(boolean batch) {
        // Prévia do ajuste da imagem (só quando a folha é A4 — ou com um
        // documento selecionado, 1.58, na folha escolhida): mostra como a
        // primeira página vai ficar na folha e só abre o seletor de arquivo
        // depois que o usuário confirma o modo escolhido no diálogo.
        ImageFitPreview.FirstPage firstPage = new ImageFitPreview.FirstPage() {
            @Override public Bitmap load() throws IOException {
                if (batch) {
                    if (activeBatch == null || activeBatch.selectedPages().isEmpty()) return null;
                    return readBatchPage(activeBatch.selectedPages().get(0), 1200);
                }
                File[] snapshot = pages();
                if (snapshot.length == 0) return null;
                return PagePreparation.decodeForCrop(ImageDecoder.createSource(snapshot[0]), 1200);
            }

            @Override public DocumentFormat sheetFormat() {
                // Com um documento selecionado, a folha do PDF é o papel
                // escolhido (1.58: antes era sempre A4): o modelo de
                // recorte da página não muda a folha do documento.
                if (Settings.realSizeSelected()) {
                    return DocumentFormat.forPageIndex(Settings.pageIndex());
                }
                DocumentFormat global = DocumentFormat.forPageIndex(Settings.pageIndex());
                if (!batch || activeBatch == null || activeBatch.selectedPages().isEmpty()) return global;
                BatchStore.Edit edit = activeBatch.selectedPages().get(0).edit;
                DocumentFormat page = edit == null ? null : DocumentFormat.forCropFormat(edit.format);
                return page == null ? global : page;
            }

            @Override public int pageCount() {
                if (batch) {
                    return activeBatch == null ? 0 : activeBatch.selectedPages().size();
                }
                return pages().length;
            }
        };
        ImageFitPreview.show(this, firstPage, () -> launchCreateDocument(batch));
    }

    /** Abre o seletor de arquivo para salvar o PDF (depois da prévia do ajuste). */
    private void launchCreateDocument(boolean batch) {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT).setType("application/pdf");
        String title = batch && activeBatch != null ? pdfFilename(activeBatch.title) : "Lago.pdf";
        intent.addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, title);
        launch(intent, batch ? SAVE_BATCH : SAVE, "Nenhum seletor de arquivos encontrado.");
    }

    /** Ferramenta com ícone sobre o rótulo, para barras compactas. */
    private void tool(LinearLayout bar, String title, ActionIcon.Kind kind, Runnable task) {
        LinearLayout item = column();
        item.setGravity(Gravity.CENTER);
        item.setPadding(dp(4), dp(9), dp(4), dp(7));
        item.setBackground(tappable(SURFACE, 0, 18));
        item.setFocusable(true);
        item.setContentDescription(title);
        ImageView icon = new ImageView(this);
        icon.setImageDrawable(new ActionIcon(kind, ACCENT, dp(24)));
        item.addView(icon, new LinearLayout.LayoutParams(dp(24), dp(24)));
        TextView caption = label(title, 12, INK);
        caption.setGravity(Gravity.CENTER);
        caption.setMaxLines(2);
        caption.setPadding(0, dp(3), 0, 0);
        item.addView(caption, new LinearLayout.LayoutParams(-2, -2));
        item.setOnClickListener(view -> { if (!busy) task.run(); });
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, -2, 1);
        size.setMargins(dp(3), dp(6), dp(3), dp(3));
        bar.addView(item, size);
    }

    private void sectionTitle(LinearLayout list, String title) {
        TextView text = label(title.toUpperCase(Locale.ROOT), 12, ACCENT);
        text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        text.setLetterSpacing(.08f);
        text.setPadding(dp(6), dp(16), 0, dp(4));
        list.addView(text);
    }

    /** Cartão de um grupo de Ajustes; as linhas entram com settingRow(grupo, ...). */
    private LinearLayout settingGroup(LinearLayout list, String title) {
        sectionTitle(list, title);
        LinearLayout card = column();
        card.setBackground(rounded(SURFACE, 0, 22));
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, -2);
        size.setMargins(dp(3), dp(3), dp(3), dp(3));
        list.addView(card, size);
        return card;
    }

    /** Linha de ajuste dentro do cartão do grupo, com divisória leve entre linhas. */
    private void settingRow(LinearLayout group, String title, String value, String info, Runnable task) {
        settingRow(group, title, value, info, task, false);
    }

    /** Linha de ajuste; selector=true mostra a seta › quando a linha abre um seletor. */
    private void settingRow(LinearLayout group, String title, String value, String info, Runnable task, boolean selector) {
        if (group.getChildCount() > 0) {
            View divider = new View(this);
            divider.setBackgroundColor(LINE);
            LinearLayout.LayoutParams dividerSize = new LinearLayout.LayoutParams(-1, dp(1));
            dividerSize.setMargins(dp(16), 0, dp(16), 0);
            group.addView(divider, dividerSize);
        }
        LinearLayout card = column();
        card.setPadding(dp(16), dp(12), dp(16), dp(12));
        card.setBackground(tappable(SURFACE, 0, 22));
        card.setFocusable(true);
        card.setContentDescription(title + ". " + value);
        LinearLayout titleRow = row();
        TextView name = label(title, 16, INK);
        name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titleRow.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        // Ícone de informação: explica a opção sem disparar a ação da linha.
        // É clicável por conta própria, então o toque nele não chega ao cartão.
        TextView help = label("ⓘ", 18, ACCENT);
        help.setPadding(dp(10), dp(2), dp(2), dp(2));
        help.setFocusable(true);
        help.setContentDescription("Sobre " + title);
        help.setOnClickListener(view -> showSettingInfo(title, info));
        titleRow.addView(help, new LinearLayout.LayoutParams(-2, -2));
        card.addView(titleRow);
        LinearLayout valueRow = row();
        TextView current = label(value, 14, ACCENT);
        current.setPadding(0, dp(2), 0, 0);
        valueRow.addView(current, new LinearLayout.LayoutParams(0, -2, 1));
        if (selector) {
            TextView arrow = label("›", 20, MUTED);
            arrow.setPadding(dp(8), 0, 0, 0);
            valueRow.addView(arrow, new LinearLayout.LayoutParams(-2, -2));
        }
        card.addView(valueRow);
        card.setOnClickListener(view -> { if (!busy) task.run(); });
        group.addView(card, new LinearLayout.LayoutParams(-1, -2));
    }

    private void showSettingInfo(String title, String info) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(info)
                .setPositiveButton("Entendi", null).show();
    }

    private void chooseSetting(String title, String[] options, int current, java.util.function.IntConsumer apply) {
        new AlertDialog.Builder(this).setTitle(title)
                .setSingleChoiceItems(options, current, (dialog, which) -> {
                    apply.accept(which);
                    dialog.dismiss();
                    settings();
                }).setNegativeButton("Cancelar", null).show();
    }

    /** Medidas próprias do modo "Tamanho real", em milímetros. */
    private void editRealSizeManual() {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        EditText width = new EditText(this);
        width.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        width.setHint("Largura (mm)");
        width.setText(RealSizeDoc.mmLabel(Settings.realSizeManualWidthMm()));
        EditText height = new EditText(this);
        height.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        height.setHint("Altura (mm)");
        height.setText(RealSizeDoc.mmLabel(Settings.realSizeManualHeightMm()));
        row.addView(width, new LinearLayout.LayoutParams(0, -2, 1));
        row.addView(height, new LinearLayout.LayoutParams(0, -2, 1));
        new AlertDialog.Builder(this).setTitle("Medidas próprias").setView(row)
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Salvar", (dialog, which) -> {
                    double w = RealSizeDoc.parseMm(width.getText().toString(), Settings.realSizeManualWidthMm());
                    double h = RealSizeDoc.parseMm(height.getText().toString(), Settings.realSizeManualHeightMm());
                    Settings.setRealSizeManual(this, (float) w, (float) h);
                    settings();
                }).show();
    }

    private void editPrefix() {
        EditText name = new EditText(this);
        name.setSingleLine(true);
        name.setFilters(new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(40)});
        name.setText(Settings.prefix());
        name.selectAll();
        new AlertDialog.Builder(this).setTitle("Nome padrão").setView(name)
                .setNegativeButton("Cancelar", null).setPositiveButton("Salvar", (dialog, which) -> {
                    Settings.setPrefix(this, name.getText().toString());
                    settings();
                }).show();
    }

    private void settings() {
        // Aberta pela câmera, voltar fecha esta tela e volta à câmera;
        // aberta da tela inicial, voltar vai para a tela inicial.
        backToHome = settingsFromCamera ? this::finish : this::home;
        screen("Ajustes", "Câmera, documentos e privacidade");
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout list = column();
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        ScanFilters[] filters = Settings.orderedFilters();
        String[] filterNames = new String[filters.length];
        for (int i = 0; i < filters.length; i++)
            filterNames[i] = filters[i] == ScanFilters.CLEAN ? "Papel limpo (colorido)" : filters[i].title;
        LinearLayout appearance = settingGroup(list, "Aparência");
        settingRow(appearance, "Cor do aplicativo", Settings.THEME_COLOR[Settings.themeColorIndex()],
                "Muda a cor de destaque do aplicativo, usada em botões, títulos e ícones. A escolha vale para todas as telas.",
                () -> chooseSetting("Cor do aplicativo", Settings.THEME_COLOR, Settings.themeColorIndex(), i -> {
                    Settings.setThemeColor(this, i);
                    applyPalette();
                }), true);
        LinearLayout documents = settingGroup(list, "Documentos");
        settingRow(documents, "Nome padrão", Settings.prefix(),
                "Nome usado como base ao salvar novos documentos, antes de você renomear. Não altera documentos já salvos.",
                this::editPrefix, true);
        settingRow(documents, "Filtro padrão", filterNames[Settings.orderedFilterIndex()],
                "Filtro aplicado automaticamente às páginas novas que ainda não foram editadas. Você pode trocar o filtro de cada página no editor.",
                () -> chooseSetting("Filtro padrão", filterNames, Settings.orderedFilterIndex(), i -> Settings.setDefaultFilter(this, filters[i])), true);
        settingRow(documents, "Ordem dos filtros", filters[0].title + " e mais " + (filters.length - 1),
                "Muda a ordem em que os filtros aparecem na tira da revisão, no editor e no seletor de filtro padrão. A ordem não muda o filtro padrão nem os filtros já aplicados às páginas.",
                this::filterOrderScreen, true);
        LinearLayout export = settingGroup(list, "Exportação");
        settingRow(export, "Qualidade do arquivo", Settings.QUALITY[Settings.qualityIndex()],
                "Define a qualidade das imagens JPEG e dos PDFs gerados. Uma qualidade maior deixa o arquivo maior e mais nítido.",
                () -> chooseSetting("Qualidade do arquivo", Settings.QUALITY, Settings.qualityIndex(), i -> Settings.setQuality(this, i)), true);
        settingRow(export, "Resolução de exportação", Settings.EXPORT[Settings.exportIndex()],
                "Limita o tamanho das páginas na exportação, em pixels. Um detalhe maior preserva mais nitidez, mas usa mais memória.",
                () -> chooseSetting("Resolução de exportação", Settings.EXPORT, Settings.exportIndex(), i -> Settings.setExport(this, i)), true);
        settingRow(export, "Formato da página", Settings.pageFormatLabel(),
                "Papel: tamanho da folha do PDF gerado. Tamanhos: tamanho do conteúdo na folha — igual ao papel, preenche a folha; um documento vai no tamanho real.",
                this::showPageFormatSheet, true);
        settingRow(export, "Ajuste da imagem", Settings.IMAGE_FIT[Settings.imageFitIndex()],
                "Preenche a folha do PDF com a imagem ou mantém a imagem inteira, sem cortar.",
                () -> chooseSetting("Ajuste da imagem", Settings.IMAGE_FIT, Settings.imageFitIndex(), i -> Settings.setImageFit(this, i)), true);
        LinearLayout reading = settingGroup(list, "Leitura de texto");
        settingRow(reading, "Idioma do OCR", Settings.OCR[Settings.ocrIndex()],
                "Idiomas usados para reconhecer o texto das páginas no PDF pesquisável e em Ler texto. O reconhecimento acontece no aparelho.",
                () -> chooseSetting("Idioma do OCR", Settings.OCR, Settings.ocrIndex(), i -> Settings.setOcr(this, i)), true);
        LinearLayout camera = settingGroup(list, "Câmera");
        settingRow(camera, "Captura automática ao abrir a câmera", Settings.autoCapture() ? "Ativada" : "Desativada",
                "Quando ativada, a câmera fotografa sozinha ao detectar a folha parada e enquadrada. Você ainda pode fotografar manualmente.",
                () -> {
            Settings.setAutoCapture(this, !Settings.autoCapture());
            settings();
        });
        LinearLayout privacy = settingGroup(list, "Privacidade");
        settingRow(privacy, "Bloquear o Lago Scanner ao abrir", Settings.lockEnabled() ? "Ativado" : "Desativado",
                "Pede o PIN, a senha ou a biometria do aparelho ao abrir o Lago Scanner do zero. Exige um bloqueio de tela configurado no Android.",
                () -> {
            if (!Settings.lockEnabled() && !deviceSecure()) {
                message("Defina um bloqueio de tela no Android para usar esta opção.");
                return;
            }
            Settings.setLock(this, !Settings.lockEnabled());
            settings();
        });
        settingRow(privacy, "Pedir PIN ao voltar ao app", Settings.lockOnReturn() ? "Ativada" : "Desativada",
                "Quando ativada, pede o bloqueio de tela de novo ao voltar ao app depois de mais de 1 minuto em segundo plano. Só vale com o bloqueio ao abrir ativado; desligue-a para voltar direto ao app.",
                () -> {
            Settings.setLockOnReturn(this, !Settings.lockOnReturn());
            settings();
        });
        TextView note = label("O bloqueio usa o PIN, a senha ou a biometria do aparelho. Ele vale quando o app é aberto do zero e, se a opção acima estiver ativada, também ao voltar ao app depois de mais de 1 minuto em segundo plano. Voltas rápidas e o retorno da câmera do próprio app não pedem o PIN.", 12, MUTED);
        note.setPadding(dp(8), dp(10), dp(8), 0);
        list.addView(note);
        // Sobre (1.55): ver as novidades da versão atual quando quiser; a
        // abertura manual não muda o "visto" (a versão já está marcada).
        LinearLayout about = settingGroup(list, "Sobre");
        String versionLabel = currentVersionName();
        settingRow(about, "O que há de novo", versionLabel.isEmpty() ? "Versão atual" : "Versão " + versionLabel,
                "Veja as novidades desta versão do " + appName() + ". A tela também aparece sozinha quando o app é atualizado.",
                this::showWhatsNewCurrent, true);
        // Identidade do app (1.55): Lago Scanner ou Loch Scanner — nome,
        // ícone do launcher e cor principal. A troca vale na hora.
        settingRow(about, "Identidade do app", Identity.label(Settings.identity()),
                "Nome, ícone e cor do app: Lago Scanner (vermelho) ou Loch Scanner (verde).",
                () -> showIdentityChoice(false), true);
    }

    /**
     * Tela para reordenar os filtros (1.51): cada linha tem botões de subir
     * e descer (toque simples, sem arrastar — mais confiável que
     * drag-and-drop); "Restaurar padrão" volta para PB Documento, PB
     * Adaptativo, Cinza, Colorido, Colorido Adaptativo, Realce avançado,
     * Nitidez e o restante na ordem do enum. A mudança é aplicada e
     * persistida na hora, por nome; voltar retorna a Ajustes. O filtro
     * padrão não muda quando a ordem muda.
     */
    private void filterOrderScreen() {
        backToHome = this::settings;
        screen("Ordem dos filtros", "Toque nas setas para mover; vale na revisão, no editor e em Ajustes");
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout list = column();
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        ScanFilters[] order = Settings.orderedFilters();
        LinearLayout group = settingGroup(list, "Filtros");
        for (int i = 0; i < order.length; i++) {
            final int index = i;
            if (group.getChildCount() > 0) {
                View divider = new View(this);
                divider.setBackgroundColor(LINE);
                LinearLayout.LayoutParams dividerSize = new LinearLayout.LayoutParams(-1, dp(1));
                dividerSize.setMargins(dp(16), 0, dp(16), 0);
                group.addView(divider, dividerSize);
            }
            LinearLayout row = row();
            row.setPadding(dp(16), dp(10), dp(16), dp(10));
            TextView number = label((i + 1) + ".", 14, MUTED);
            number.setPadding(0, 0, dp(10), 0);
            row.addView(number, new LinearLayout.LayoutParams(-2, -2));
            TextView name = label(order[i].title, 16, INK);
            name.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            TextView up = orderArrow("↑", "Mover " + order[i].title + " para cima", i > 0);
            up.setOnClickListener(view -> {
                if (busy) return;
                Settings.setFilterOrder(this, Settings.movedFilterOrder(
                        java.util.Arrays.asList(Settings.orderedFilters()), index, -1));
                filterOrderScreen();
            });
            row.addView(up, new LinearLayout.LayoutParams(-2, -2));
            TextView down = orderArrow("↓", "Mover " + order[i].title + " para baixo", i < order.length - 1);
            down.setOnClickListener(view -> {
                if (busy) return;
                Settings.setFilterOrder(this, Settings.movedFilterOrder(
                        java.util.Arrays.asList(Settings.orderedFilters()), index, 1));
                filterOrderScreen();
            });
            row.addView(down, new LinearLayout.LayoutParams(-2, -2));
            group.addView(row, new LinearLayout.LayoutParams(-1, -2));
        }
        LinearLayout bar = row();
        bar.setPadding(dp(3), dp(12), dp(3), 0);
        action(bar, "Restaurar padrão", () -> {
            Settings.resetFilterOrder(this);
            filterOrderScreen();
        });
        list.addView(bar);
    }

    /** Seta de mover da tela de ordem: acesa e tocável, ou apagada nas pontas. */
    private TextView orderArrow(String symbol, String description, boolean enabled) {
        TextView arrow = label(symbol, 22, enabled ? ACCENT : MUTED);
        arrow.setPadding(dp(12), dp(2), dp(12), dp(2));
        arrow.setFocusable(enabled);
        arrow.setContentDescription(description);
        if (enabled) arrow.setBackground(tappable(SURFACE, LINE, 22));
        return arrow;
    }

    /**
     * Seletor de formato da página em painel inferior, com duas abas (1.59):
     * "Papel" (a folha) e "Tamanhos" (o tamanho do conteúdo na folha — um
     * papel repetido ou um documento no tamanho real), com rádio por linha
     * em cada aba. As duas escolhas só são confirmadas em Aplicar
     * (Settings.setPage / setSizePaper / setRealSizeDoc); Cancelar ou
     * fechar mantém o formato anterior. A lista rola e o rodapé fica fixo.
     */
    /**
     * Uma linha do seletor de formato (papel ou documento): ícone, nome,
     * medidas e rádio (só visual; o clique é na linha). Devolve o rádio,
     * para o chamador atualizar o marcado quando a escolha mudar.
     */
    private RadioButton formatSheetRow(LinearLayout list, String name, String dims, String description,
                                       boolean checked, Runnable onPick) {
        LinearLayout line = row();
        line.setPadding(dp(12), dp(10), dp(12), dp(10));
        line.setBackground(tappable(SURFACE, 0, 16));
        line.setFocusable(true);
        line.setContentDescription(description);
        ImageView icon = new ImageView(this);
        icon.setImageDrawable(new ActionIcon(ActionIcon.Kind.PAGE, ACCENT, dp(22)));
        icon.setPadding(dp(9), dp(9), dp(9), dp(9));
        icon.setBackground(rounded(PLATE, 0, 12));
        line.addView(icon, new LinearLayout.LayoutParams(dp(40), dp(40)));
        LinearLayout descriptionView = column();
        descriptionView.setPadding(dp(12), 0, dp(8), 0);
        TextView nameView = label(name, 16, INK);
        nameView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        descriptionView.addView(nameView);
        descriptionView.addView(label(dims, 13, MUTED));
        line.addView(descriptionView, new LinearLayout.LayoutParams(0, -2, 1));
        RadioButton radio = new RadioButton(this);
        radio.setChecked(checked);
        radio.setButtonTintList(android.content.res.ColorStateList.valueOf(ACCENT));
        radio.setClickable(false);
        radio.setFocusable(false);
        line.addView(radio, new LinearLayout.LayoutParams(-2, -2));
        line.setOnClickListener(view -> onPick.run());
        LinearLayout.LayoutParams lineSize = new LinearLayout.LayoutParams(-1, -2);
        lineSize.setMargins(dp(4), dp(3), dp(4), dp(3));
        list.addView(line, lineSize);
        return radio;
    }

    private void showPageFormatSheet() {
        // Duas abas, duas seleções separadas (1.59): "Papel" é a folha do
        // PDF; "Tamanhos" é o tamanho do conteúdo na folha — um papel
        // (igual ao papel, preenche a folha) ou um documento no tamanho
        // real (usa o papel escolhido como folha). As duas só são
        // confirmadas em Aplicar; Cancelar ou fechar mantém o anterior.
        final int[] selectedPaper = {Settings.pageIndex()};
        final int[] selectedSizePaper = {Settings.sizePaperIndex()};
        final int[] selectedDoc = {Settings.realSizeSelected() ? Settings.realSizeDocIndex() : -1};
        final int[] selectedTab = {0};
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout panel = column();
        android.graphics.drawable.GradientDrawable panelBg = new android.graphics.drawable.GradientDrawable();
        panelBg.setColor(SURFACE);
        panelBg.setCornerRadii(new float[] {dp(24), dp(24), dp(24), dp(24), 0, 0, 0, 0});
        panel.setBackground(panelBg);
        View handle = new View(this);
        handle.setBackground(rounded(MUTED, 0, 4));
        LinearLayout.LayoutParams handleSize = new LinearLayout.LayoutParams(dp(36), dp(4));
        handleSize.gravity = Gravity.CENTER_HORIZONTAL;
        handleSize.setMargins(0, dp(10), 0, dp(4));
        panel.addView(handle, handleSize);
        TextView title = label("Formato da página do PDF", 18, INK);
        title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        title.setPadding(dp(20), dp(6), dp(20), dp(4));
        panel.addView(title);
        TextView formatNote = label("Papel: a folha do PDF. Tamanhos: o tamanho do conteúdo na folha — igual ao papel, preenche a folha; um documento vai no tamanho real.", 13, MUTED);
        formatNote.setPadding(dp(20), 0, dp(20), dp(8));
        panel.addView(formatNote);
        LinearLayout tabs = row();
        tabs.setPadding(dp(16), dp(2), dp(16), dp(6));
        Button paperTab = new Button(this);
        paperTab.setAllCaps(false);
        paperTab.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        paperTab.setMinHeight(dp(44));
        paperTab.setText("Papel");
        Button sizesTab = new Button(this);
        sizesTab.setAllCaps(false);
        sizesTab.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        sizesTab.setMinHeight(dp(44));
        sizesTab.setText("Tamanhos");
        LinearLayout.LayoutParams tabSize = new LinearLayout.LayoutParams(0, -2, 1);
        tabSize.setMargins(dp(4), 0, dp(4), 0);
        tabs.addView(paperTab, tabSize);
        tabs.addView(sizesTab, tabSize);
        panel.addView(tabs);
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout lists = column();
        LinearLayout paperList = column();
        paperList.setPadding(dp(8), dp(4), dp(8), dp(8));
        LinearLayout sizeList = column();
        sizeList.setPadding(dp(8), dp(4), dp(8), dp(8));
        lists.addView(paperList);
        lists.addView(sizeList);
        scroll.addView(lists);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        final Runnable refreshTabs = () -> {
            if (selectedTab[0] == 0) {
                primary(paperTab);
                quiet(sizesTab);
                paperList.setVisibility(View.VISIBLE);
                sizeList.setVisibility(View.GONE);
            } else {
                quiet(paperTab);
                primary(sizesTab);
                paperList.setVisibility(View.GONE);
                sizeList.setVisibility(View.VISIBLE);
            }
        };
        paperTab.setOnClickListener(view -> {
            selectedTab[0] = 0;
            refreshTabs.run();
        });
        sizesTab.setOnClickListener(view -> {
            selectedTab[0] = 1;
            refreshTabs.run();
        });
        final List<RadioButton> radios = new ArrayList<>();
        final List<java.util.function.BooleanSupplier> checks = new ArrayList<>();
        final Runnable refreshRadios = () -> {
            for (int i = 0; i < radios.size(); i++) radios.get(i).setChecked(checks.get(i).getAsBoolean());
        };
        // Aba "Papel": os seis formatos de folha (A4, Carta, Ofício, A5,
        // A6, Quadrado). Aba "Tamanhos": os mesmos papéis repetidos e os
        // documentos — os 9 tipos do Tamanho real mais RG/CNH e Foto 3×4,
        // que já existiam como "Outros formatos" (a seção antiga some; os
        // itens vão para as abas e nada some).
        int[] paperFormats = {0, 1, 2, 3, 4, 7};
        for (int index : paperFormats) {
            DocumentFormat format = DocumentFormat.forPageIndex(index);
            final int choice = index;
            checks.add(() -> choice == selectedPaper[0]);
            radios.add(formatSheetRow(paperList, format.name,
                    format.widthMm() + " × " + format.heightMm() + " mm",
                    format.name + ", " + format.widthMm() + " por " + format.heightMm() + " milímetros",
                    choice == selectedPaper[0],
                    () -> {
                        selectedPaper[0] = choice;
                        refreshRadios.run();
                    }));
        }
        sectionTitle(sizeList, "Papéis");
        for (int index : paperFormats) {
            DocumentFormat format = DocumentFormat.forPageIndex(index);
            final int choice = index;
            checks.add(() -> selectedDoc[0] < 0 && choice == selectedSizePaper[0]);
            radios.add(formatSheetRow(sizeList, format.name,
                    format.widthMm() + " × " + format.heightMm() + " mm",
                    format.name + ", " + format.widthMm() + " por " + format.heightMm() + " milímetros",
                    choice == selectedSizePaper[0] && selectedDoc[0] < 0,
                    () -> {
                        selectedSizePaper[0] = choice;
                        selectedDoc[0] = -1;
                        refreshRadios.run();
                    }));
        }
        sectionTitle(sizeList, "Documentos");
        for (RealSizeDoc doc : RealSizeDoc.values()) {
            final int docIndex = doc.ordinal();
            checks.add(() -> docIndex == selectedDoc[0]);
            radios.add(formatSheetRow(sizeList, doc.name, doc.dimsLabel(),
                    doc.labelWithSize(Settings.realSizeManualWidthMm(),
                            Settings.realSizeManualHeightMm()),
                    docIndex == selectedDoc[0],
                    () -> {
                        selectedDoc[0] = docIndex;
                        refreshRadios.run();
                    }));
        }
        for (int index : new int[] {5, 6}) {
            DocumentFormat format = DocumentFormat.forPageIndex(index);
            final int choice = index;
            checks.add(() -> selectedDoc[0] < 0 && choice == selectedSizePaper[0]);
            radios.add(formatSheetRow(sizeList, format.name,
                    format.widthMm() + " × " + format.heightMm() + " mm",
                    format.name + ", " + format.widthMm() + " por " + format.heightMm() + " milímetros",
                    choice == selectedSizePaper[0] && selectedDoc[0] < 0,
                    () -> {
                        selectedSizePaper[0] = choice;
                        selectedDoc[0] = -1;
                        refreshRadios.run();
                    }));
        }
        refreshTabs.run();
        View divider = new View(this);
        divider.setBackgroundColor(LINE);
        panel.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
        LinearLayout footer = row();
        footer.setPadding(dp(12), dp(8), dp(12), dp(10));
        Button cancel = new Button(this);
        quiet(cancel);
        cancel.setText("Cancelar");
        cancel.setOnClickListener(view -> dialog.dismiss());
        LinearLayout.LayoutParams cancelSize = new LinearLayout.LayoutParams(0, -2, 1);
        cancelSize.setMargins(dp(4), 0, dp(4), 0);
        footer.addView(cancel, cancelSize);
        Button apply = new Button(this);
        apply.setAllCaps(false);
        apply.setText("Aplicar");
        apply.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        apply.setMinHeight(dp(48));
        primary(apply);
        apply.setOnClickListener(view -> {
            // As duas seleções são salvas: o papel sempre, e o tamanho
            // (documento ou papel).
            Settings.setPage(this, selectedPaper[0]);
            if (selectedDoc[0] >= 0) {
                Settings.setRealSizeSelected(this, true);
                Settings.setRealSizeDoc(this, selectedDoc[0]);
            } else {
                Settings.setRealSizeSelected(this, false);
                Settings.setSizePaper(this, selectedSizePaper[0]);
            }
            dialog.dismiss();
            settings();
            if (selectedDoc[0] == RealSizeDoc.MANUAL.ordinal()) editRealSizeManual();
        });
        LinearLayout.LayoutParams applySize = new LinearLayout.LayoutParams(0, -2, 1);
        applySize.setMargins(dp(4), 0, dp(4), 0);
        footer.addView(apply, applySize);
        panel.addView(footer);
        dialog.setContentView(panel, new android.view.ViewGroup.LayoutParams(-1, -1));
        dialog.setCanceledOnTouchOutside(true);
        android.view.Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            window.setGravity(Gravity.BOTTOM);
            window.setLayout(android.view.WindowManager.LayoutParams.MATCH_PARENT,
                    (int) (getResources().getDisplayMetrics().heightPixels * 0.9f));
        }
        dialog.show();
    }

    private void homePdfTools() {
        new AlertDialog.Builder(this).setTitle("Ferramentas")
                .setItems(new String[] {"Adicionar PDF a Documentos", "Juntar PDFs", "Criar QR Code"}, (dialog, choice) -> {
                    if (choice == 0) {
                        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/pdf");
                        picker.addCategory(Intent.CATEGORY_OPENABLE);
                        launch(picker, ARCHIVE_INPUT, "Nenhum seletor de arquivos encontrado.");
                    }
                    if (choice == 1) pickMerge();
                    if (choice == 2) makeQr();
                }).show();
    }

    private void makeQr() {
        EditText entry = new EditText(this);
        entry.setHint("Texto ou endereço");
        new AlertDialog.Builder(this).setTitle("Criar QR Code").setView(entry).setNegativeButton("Voltar", null)
                .setPositiveButton("Salvar PNG", (d, which) -> {
                    String text = entry.getText().toString().trim();
                    if (text.isEmpty()) { message("Digite o conteúdo do código."); return; }
                    createOutput("Lago-QR.png", "image/png", file -> {
                        Bitmap image = Codes.make(text);
                        try (OutputStream out = new FileOutputStream(file)) {
                            if (!image.compress(Bitmap.CompressFormat.PNG, 100, out)) throw new IOException("Falha ao salvar QR");
                        } finally { image.recycle(); }
                    });
                }).show();
    }

    private static final class DocumentEntry {
        final BatchStore.Batch batch;
        final File pdf;
        final long updated;

        DocumentEntry(BatchStore.Batch batch, File pdf) {
            this.batch = batch;
            this.pdf = pdf;
            this.updated = batch == null ? pdf.lastModified() : batch.updated;
        }
    }

    private void showDocuments(LinearLayout content) {
        LinearLayout documentsBar = row();
        documentsBar.setPadding(0, dp(18), 0, dp(8));
        TextView heading = label("Documentos", 22, INK);
        heading.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        heading.setPadding(dp(5), 0, 0, 0);
        documentsBar.addView(heading, new LinearLayout.LayoutParams(0, -2, 1));
        ImageView searchButton = new ImageView(this);
        searchButton.setImageDrawable(new ActionIcon(ActionIcon.Kind.SEARCH, INK, dp(22)));
        searchButton.setPadding(dp(10), dp(10), dp(10), dp(10));
        searchButton.setBackground(tappable(SURFACE, LINE, 22));
        searchButton.setFocusable(true);
        searchButton.setContentDescription("Buscar documentos");
        documentsBar.addView(searchButton, new LinearLayout.LayoutParams(dp(44), dp(44)));
        content.addView(documentsBar);
        List<DocumentEntry> documents = new ArrayList<>();
        for (BatchStore.Batch batch : batches.recent()) documents.add(new DocumentEntry(batch, null));
        File[] pdfs = library.listFiles((parent, name) -> name.endsWith(".pdf"));
        if (pdfs != null) for (File file : pdfs) documents.add(new DocumentEntry(null, file));
        documents.sort(Comparator.comparingLong((DocumentEntry entry) -> entry.updated).reversed());
        if (documents.isEmpty()) {
            searchButton.setVisibility(View.GONE);
            LinearLayout empty = column();
            empty.setGravity(Gravity.CENTER_HORIZONTAL);
            empty.setPadding(dp(20), dp(26), dp(20), dp(26));
            empty.setBackground(rounded(SURFACE, LINE, 20));
            ImageView emptyIcon = new ImageView(this);
            emptyIcon.setImageDrawable(new ActionIcon(ActionIcon.Kind.PAGE, ACCENT, dp(40)));
            empty.addView(emptyIcon, new LinearLayout.LayoutParams(dp(40), dp(40)));
            TextView emptyTitle = label("Nenhum documento ainda", 17, INK);
            emptyTitle.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            emptyTitle.setPadding(0, dp(10), 0, dp(2));
            empty.addView(emptyTitle);
            TextView emptyHint = label("Digitalize ou importe uma foto para começar.", 14, ACCENT);
            emptyHint.setGravity(Gravity.CENTER);
            empty.addView(emptyHint);
            LinearLayout.LayoutParams emptySize = new LinearLayout.LayoutParams(-1, -2);
            emptySize.setMargins(dp(3), dp(4), dp(3), dp(12));
            content.addView(empty, emptySize);
            return;
        }
        android.widget.SearchView search = new android.widget.SearchView(this);
        search.setQueryHint("Buscar documentos");
        search.setContentDescription("Buscar documentos por nome");
        search.setVisibility(View.GONE);
        content.addView(search);
        searchButton.setOnClickListener(view -> {
            boolean show = search.getVisibility() != View.VISIBLE;
            search.setVisibility(show ? View.VISIBLE : View.GONE);
            if (show) {
                search.setIconified(false);
                search.requestFocus();
            } else search.setQuery("", false);
        });
        LinearLayout drafts = column();
        LinearLayout recent = column();
        sectionTitle(drafts, "Rascunhos");
        sectionTitle(recent, "Recentes");
        content.addView(drafts);
        content.addView(recent);
        List<View> entries = new ArrayList<>();
        for (DocumentEntry entry : documents) {
            LinearLayout group = entry.batch != null && !entry.batch.complete ? drafts : recent;
            addDocumentRow(group, entry);
            entries.add(group.getChildAt(group.getChildCount() - 1));
        }
        drafts.setVisibility(drafts.getChildCount() > 1 ? View.VISIBLE : View.GONE);
        recent.setVisibility(recent.getChildCount() > 1 ? View.VISIBLE : View.GONE);
        TextView noResults = label("Nenhum documento com esse nome.", 14, ACCENT);
        noResults.setPadding(dp(8), dp(12), dp(8), dp(12));
        noResults.setVisibility(View.GONE);
        content.addView(noResults);
        search.setOnQueryTextListener(new android.widget.SearchView.OnQueryTextListener() {
            public boolean onQueryTextSubmit(String query) { search.clearFocus(); return true; }
            public boolean onQueryTextChange(String query) {
                String term = query.trim().toLowerCase(Locale.ROOT);
                boolean hasDraft = false, hasRecent = false;
                for (int i = 0; i < documents.size(); i++) {
                    DocumentEntry entry = documents.get(i);
                    String title = entry.batch == null ? entry.pdf.getName() : entry.batch.title;
                    boolean match = title.toLowerCase(Locale.ROOT).contains(term);
                    entries.get(i).setVisibility(match ? View.VISIBLE : View.GONE);
                    if (match && entries.get(i).getParent() == drafts) hasDraft = true;
                    else if (match) hasRecent = true;
                }
                drafts.setVisibility(hasDraft ? View.VISIBLE : View.GONE);
                recent.setVisibility(hasRecent ? View.VISIBLE : View.GONE);
                noResults.setVisibility(hasDraft || hasRecent ? View.GONE : View.VISIBLE);
                return true;
            }
        });
    }

    private void addDocumentRow(LinearLayout content, DocumentEntry entry) {
        BatchStore.Batch batch = entry.batch;
        String title = batch == null ? entry.pdf.getName() : batch.title;
        // Data e hora sempre em 24h, numa só ocorrência no cartão.
        String date = new java.text.SimpleDateFormat("dd/MM/yyyy, HH:mm", new Locale("pt", "BR"))
                .format(new Date(entry.updated));
        int count = batch == null ? 0 : batch.selectedPages().size();
        boolean draft = batch != null && !batch.complete;
        String info = batch == null ? "PDF" : draft ? "Rascunho · " + batch.pages.size()
                + (batch.pages.size() == 1 ? " foto" : " fotos")
                : "PDF · " + count + (count == 1 ? " página" : " páginas");

        LinearLayout line = row();
        line.setPadding(dp(8), dp(6), dp(5), dp(6));
        line.setBackground(rounded(SURFACE, LINE, 16));
        LinearLayout.LayoutParams outside = new LinearLayout.LayoutParams(-1, -2);
        outside.setMargins(dp(3), dp(3), dp(3), dp(3));

        LinearLayout open = row();
        open.setFocusable(true);
        open.setContentDescription((draft ? "Retomar rascunho " : "Abrir ") + title);
        open.setOnClickListener(view -> {
            if (busy) return;
            if (batch != null) {
                activeBatch = batch;
                batchPhotoIndex = 0;
                if (draft || count == 0) reviewBatch(); else previewBatchPdf(true, 0);
            } else {
                process(() -> copyForPreview(entry.pdf), result -> {
                    clearOpenPreview();
                    openDocument = result.file;
                    openLibraryFile = entry.pdf;
                    openPdfName = entry.pdf.getName();
                    reader(0, result.page);
                }, "Este PDF pode estar protegido ou danificado.");
            }
        });
        ImageView cover = new ImageView(this);
        cover.setScaleType(ImageView.ScaleType.FIT_CENTER);
        cover.setBackground(rounded(MINT, 0, 8));
        cover.setImageDrawable(new ActionIcon(ActionIcon.Kind.PAGE, ACCENT, dp(25)));
        LinearLayout description = column();
        description.setPadding(dp(11), 0, 0, 0);
        TextView name = label(title, 16, INK);
        name.setMaxLines(2);
        description.addView(name);
        TextView infoView = label(info + " · " + date, 12, ACCENT);
        description.addView(infoView);
        File coverPdf = batch == null ? entry.pdf : batchPdfPath(batch, new ScanPdf.Options());
        if (coverPdf.isFile()) {
            // A miniatura já renderiza a primeira página: aproveita o total de
            // páginas dela para os PDFs da biblioteca, que não é conhecido antes.
            images.execute(() -> {
                PdfPreview.Page first;
                try { first = PdfPreview.render(coverPdf, 0, 144); }
                catch (IOException | RuntimeException exception) {
                    android.util.Log.w("Folha", "Não foi possível renderizar a miniatura do PDF", exception);
                    return;
                }
                if (first == null || first.image == null) return;
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing()) return;
                    cover.setImageBitmap(first.image);
                    if (batch == null) infoView.setText("PDF · " + first.count
                            + (first.count == 1 ? " página" : " páginas") + " · " + date);
                });
            });
        } else if (batch != null && !batch.selectedPages().isEmpty()) {
            // Sem PDF em cache (o nome depende de updated e dos ajustes de
            // exportação, então o cache fica órfão a cada gravação do lote):
            // gera o PDF em segundo plano e usa a primeira página dele como
            // miniatura. A foto crua só aparece como placeholder transitório
            // enquanto a geração roda — nunca como miniatura final: se a
            // geração falhar, a capa volta ao ícone genérico de página.
            BatchStore.Page first = batch.selectedPages().get(0);
            final java.util.concurrent.atomic.AtomicBoolean pdfCoverReady =
                    new java.util.concurrent.atomic.AtomicBoolean(false);
            images.execute(() -> {
                Bitmap photo;
                try { photo = PagePreparation.decodeBitmap(ImageDecoder.createSource(first.source), 144); }
                catch (IOException | RuntimeException failure) { return; }
                if (photo == null) return;
                runOnUiThread(() -> {
                    if (isDestroyed() || isFinishing() || !cover.isAttachedToWindow()
                            || pdfCoverReady.get()) {
                        photo.recycle();
                        return;
                    }
                    cover.setImageBitmap(photo);
                });
            });
            images.execute(() -> {
                try {
                    File pdf = getOrCreateBatchPdf(batch, new ScanPdf.Options());
                    PdfPreview.Page rendered = PdfPreview.render(pdf, 0, 144);
                    if (rendered == null || rendered.image == null) {
                        throw new IOException("Miniatura do PDF indisponível");
                    }
                    runOnUiThread(() -> {
                        if (isDestroyed() || isFinishing() || !cover.isAttachedToWindow()) {
                            rendered.image.recycle();
                            return;
                        }
                        pdfCoverReady.set(true);
                        cover.setImageBitmap(rendered.image);
                    });
                } catch (IOException | RuntimeException failure) {
                    android.util.Log.w("Folha", "Não foi possível gerar a miniatura do PDF", failure);
                    runOnUiThread(() -> {
                        if (isDestroyed() || isFinishing() || !cover.isAttachedToWindow()
                                || pdfCoverReady.get()) return;
                        cover.setImageDrawable(new ActionIcon(ActionIcon.Kind.PAGE, ACCENT, dp(25)));
                    });
                }
            });
        }
        open.addView(cover, new LinearLayout.LayoutParams(dp(48), dp(60)));
        open.addView(description, new LinearLayout.LayoutParams(0, -2, 1));
        line.addView(open, new LinearLayout.LayoutParams(0, -2, 1));

        Button options = new Button(this);
        quiet(options);
        options.setPadding(0, 0, 0, 0);
        options.setText("⋯");
        options.setContentDescription("Opções de " + title);
        options.setOnClickListener(view -> {
            if (busy) return;
            if (batch == null) libraryOptions(entry.pdf); else documentOptions(batch);
        });
        line.addView(options, new LinearLayout.LayoutParams(dp(48), dp(48)));
        content.addView(line, outside);
    }

    private void documentOptions(BatchStore.Batch batch) {
        boolean complete = batch.complete && !batch.selectedPages().isEmpty();
        String[] actions = complete
                ? new String[] {"Compartilhar", "Editar páginas", "Renomear", "Excluir"}
                : new String[] {"Editar páginas", "Renomear", "Excluir"};
        new AlertDialog.Builder(this).setTitle(batch.title)
                .setItems(actions, (dialog, index) -> {
                    if (complete) {
                        if (index == 0) { activeBatch = batch; exportBatch(null); return; }
                        index--;
                    }
                    if (index == 0) { activeBatch = batch; batchPhotoIndex = 0; reviewBatch(); }
                    else if (index == 1) renameBatch(batch, this::home);
                    else new AlertDialog.Builder(this).setMessage("Excluir este documento e as fotos guardadas no Folha?")
                            .setNegativeButton("Cancelar", null).setPositiveButton("Excluir", (confirm, which) ->
                                    process(() -> {
                                        batches.delete(batch);
                                        // P10c: o documento inteiro saiu — esquece
                                        // o recorte cacheado de todas as fotos dele.
                                        for (BatchStore.Page page : batch.pages) {
                                            PagePreparation.invalidateCropCache(page.source);
                                        }
                                        return true;
                                    }, done -> home(),
                                            "Não foi possível excluir o documento.")).show();
                }).show();
    }

    private void renameBatch(BatchStore.Batch batch, Runnable done) {
        EditText title = new EditText(this);
        title.setSingleLine(true);
        title.setFilters(new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(80)});
        title.setText(batch.title);
        title.selectAll();
        new AlertDialog.Builder(this).setTitle("Nome do documento").setView(title)
                .setNegativeButton("Cancelar", null).setPositiveButton("Salvar", (dialog, which) -> {
                    String name = title.getText().toString().trim();
                    if (name.isEmpty() || name.contains("/") || name.contains("\\")) {
                        message("Escolha um nome válido.");
                        return;
                    }
                    try {
                        BatchStore.Batch updated = batches.rename(batch, name);
                        if (activeBatch != null && activeBatch.id().equals(batch.id())) activeBatch = updated;
                        done.run();
                    } catch (IOException exception) { message("Não foi possível renomear."); }
                }).show();
    }

    private void renameOpenPdf(int index, PdfPreview.Page page, boolean fromBatch) {
        if (fromBatch) {
            renameBatch(activeBatch, () -> reader(index, page));
            return;
        }
        File original = openLibraryFile;
        File source = openDocument;
        if (source == null) return;
        nameDocument(openPdfName == null ? "Documento" : openPdfName, target -> process(() -> {
            if (original != null) return Files.move(original.toPath(), target.toPath()).toFile();
            Files.copy(source.toPath(), target.toPath());
            return target;
        }, renamed -> {
            openLibraryFile = renamed;
            openPdfName = renamed.getName();
            reader(index, page);
            if (original == null) message("Cópia com o novo nome guardada em Documentos.");
        }, "Não foi possível renomear o PDF."));
    }

    private static String pdfFilename(String title) {
        String name = title.replace("/", "").replace("\\", "").trim().replaceFirst("(?i)\\.pdf$", "");
        return (name.isEmpty() ? "Digitalização" : name) + ".pdf";
    }

    private OpenPdf copyForPreview(File file) throws IOException {
        File copy = File.createTempFile("pdf-preview-", ".pdf", getCacheDir());
        try {
            java.nio.file.Files.copy(file.toPath(), copy.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return new OpenPdf(copy, PdfPreview.render(copy, 0, 1600));
        } catch (IOException | RuntimeException exception) {
            copy.delete();
            throw exception;
        }
    }

    private void libraryOptions(File file) {
        String[] actions = {"Compartilhar", "Renomear", "Excluir"};
        new AlertDialog.Builder(this).setTitle(file.getName()).setItems(actions, (dialog, index) -> {
            if (index == 0) shareExisting(file);
            if (index == 1) nameDocument(file.getName(), renamed -> {
                try {
                    Files.move(file.toPath(), renamed.toPath());
                    home();
                } catch (IOException exception) { message("Não foi possível renomear."); }
            });
            if (index == 2) new AlertDialog.Builder(this).setMessage("Excluir " + file.getName() + "?")
                    .setNegativeButton("Cancelar", null).setPositiveButton("Excluir", (confirm, which) -> {
                        if (file.delete()) home(); else message("Não foi possível excluir.");
                    }).show();
        }).show();
    }

    private void nameDocument(String suggestion, java.util.function.Consumer<File> accept) {
        EditText title = new EditText(this);
        title.setSingleLine(true);
        title.setFilters(new android.text.InputFilter[] {new android.text.InputFilter.LengthFilter(70)});
        title.setText(suggestion.replaceFirst("(?i)\\.pdf$", ""));
        title.selectAll();
        new AlertDialog.Builder(this).setTitle("Nome do documento").setView(title)
                .setNegativeButton("Cancelar", null).setPositiveButton("Confirmar", (dialog, which) -> {
                    String name = title.getText().toString().trim().replaceFirst("(?i)\\.pdf$", "");
                    if (name.isEmpty() || name.contains("/") || name.contains("\\")) {
                        message("Escolha um nome válido.");
                        return;
                    }
                    File target = new File(library, name + ".pdf");
                    if (target.exists()) { message("Já existe um PDF com esse nome."); return; }
                    accept.accept(target);
                }).show();
    }

    private void importLibrary(Uri uri) {
        nameDocument("Documento", target -> process(() -> {
            File temp = PdfPreview.copy(getContentResolver(), uri, getCacheDir());
            try { Files.move(temp.toPath(), target.toPath()); }
            finally { temp.delete(); }
            return true;
        }, result -> home(), "Não foi possível guardar este PDF."));
    }

    private void pickMerge() {
        Intent picker = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/pdf");
        picker.addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        launch(picker, MERGE_INPUT, "Nenhum seletor de arquivos encontrado.");
    }

    private void mergeSelected(Intent data) {
        List<Uri> selected = new ArrayList<>();
        if (data.getClipData() != null) {
            ClipData clips = data.getClipData();
            for (int i = 0; i < clips.getItemCount(); i++) {
                Uri uri = clips.getItemAt(i).getUri();
                if (uri != null) selected.add(uri);
            }
        } else if (data.getData() != null) selected.add(data.getData());
        if (selected.size() < 2) { message("Selecione dois ou mais PDFs."); return; }
        reviewMerge(selected);
    }

    private void reviewMerge(List<Uri> selected) {
        backToHome = this::home;
        screen("Juntar PDFs", "A ordem abaixo será usada no arquivo final");
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = column();
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        for (int i = 0; i < selected.size(); i++) {
            final int index = i;
            LinearLayout row = row();
            TextView name = label((i + 1) + ". " + displayName(selected.get(i)), 15, INK);
            name.setMaxLines(2);
            row.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            if (i > 0) {
                Button up = new Button(this);
                quiet(up);
                up.setPadding(0, 0, 0, 0);
                up.setText("↑");
                up.setContentDescription("Mover PDF para cima");
                up.setOnClickListener(view -> {
                    Collections.swap(selected, index, index - 1);
                    reviewMerge(selected);
                });
                row.addView(up, new LinearLayout.LayoutParams(dp(48), dp(48)));
            }
            list.addView(row);
        }
        LinearLayout actions = row();
        action(actions, "Cancelar", this::home);
        action(actions, "Juntar e salvar", () -> {
            List<Uri> ordered = new ArrayList<>(selected);
            createToolPdf("Lago-unificado.pdf", output -> {
                List<File> files = new ArrayList<>();
                try {
                    for (Uri uri : ordered) files.add(PdfPreview.copy(getContentResolver(), uri, getCacheDir()));
                    PdfTools.merge(files, output);
                } finally {
                    for (File file : files) file.delete();
                }
            });
        });
        root.addView(actions);
    }

    private String displayName(Uri uri) {
        try (android.database.Cursor cursor = getContentResolver().query(uri,
                new String[] {android.provider.OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (name != null && !name.isEmpty()) return name;
            }
        } catch (RuntimeException ignored) {}
        return "Documento PDF";
    }

    private void extractPages(int page, int count) {
        EditText range = new EditText(this);
        range.setSingleLine(true);
        range.setText(Integer.toString(page + 1));
        range.setHint("Exemplo: 2 ou 2-5");
        range.selectAll();
        File source = openDocument;
        new AlertDialog.Builder(this).setTitle("Extrair páginas").setMessage("Informe uma página ou um intervalo.")
                .setView(range).setNegativeButton("Cancelar", null).setPositiveButton("Extrair", (dialog, which) -> {
                    int first, last;
                    try {
                        String[] parts = range.getText().toString().trim().split("\\s*[-–]\\s*", -1);
                        if (parts.length > 2) throw new NumberFormatException();
                        first = Integer.parseInt(parts[0]);
                        last = parts.length == 1 ? first : Integer.parseInt(parts[1]);
                        if (first < 1 || first > last || last > count) throw new NumberFormatException();
                    } catch (NumberFormatException exception) {
                        message("Use páginas entre 1 e " + count + ".");
                        return;
                    }
                    createToolPdf("Lago-paginas.pdf", output -> PdfTools.extract(source, first, last, output));
                }).show();
    }

    private void readPdfText(int index) {
        File source = openDocument;
        if (source == null) return;
        process(() -> pageText(source, index), this::showText, "Não foi possível ler o texto desta página.");
    }

    /** A última extração de texto do documento ficou incompleta (OCR falhou em alguma página, 1.55, E4). */
    private volatile boolean documentTextPartial;
    /** Páginas sem camada de texto no último "PDF pesquisável" gerado (1.55, E6); 0 = todas com texto. */
    private volatile int searchableMissingPages;

    private void readSelectedPdfText(int index, PointF start, PointF stop) {
        File source = openDocument;
        if (source == null) return;
        // 1.55 (E5): a seleção de trecho (PdfRenderer.selectContent) só
        // existe no Android 15 (API 35) — antes, em aparelhos mais antigos
        // o tocar-e-segurar devolvia o texto da página inteira sem avisar.
        // Agora avisa e mostra a página inteira como fallback explícito.
        if (android.os.Build.VERSION.SDK_INT < 35) {
            message("A seleção de trecho precisa do Android 15 ou mais recente. Mostrando o texto da página inteira.");
        }
        process(() -> {
            String selection = PdfPreview.selectText(source, index, start, stop);
            return selection.trim().isEmpty() ? pageText(source, index) : selection;
        }, this::showText, "Não foi possível copiar o texto desta página.");
    }

    private String pageText(File source, int index) throws IOException {
        String text = PdfTools.readText(source, index + 1);
        return text.trim().isEmpty() ? recognize(PdfPreview.render(source, index, 2800).image) : text;
    }

    private String readDocumentText(File source, int count) throws IOException {
        StringBuilder text = new StringBuilder();
        // 1.55 (E4): o texto já extraído é preservado quando o OCR falha
        // numa página — antes, a falha abortava a extração inteira e o
        // texto das páginas anteriores era descartado.
        documentTextPartial = false;
        try (com.tom_roush.pdfbox.pdmodel.PDDocument document = com.tom_roush.pdfbox.pdmodel.PDDocument.load(source,
                com.tom_roush.pdfbox.io.MemoryUsageSetting.setupTempFileOnly().setTempDir(getCacheDir()))) {
            com.tom_roush.pdfbox.text.PDFTextStripper extractor = new com.tom_roush.pdfbox.text.PDFTextStripper();
            for (int index = 0; index < count; index++) {
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                extractor.setStartPage(index + 1);
                extractor.setEndPage(index + 1);
                String content = extractor.getText(document).trim();
                if (content.isEmpty()) {
                    try {
                        content = recognize(PdfPreview.render(source, index, 2600).image).trim();
                    } catch (IOException | RuntimeException failure) {
                        android.util.Log.w("Folha", "Texto sem OCR na página " + (index + 1), failure);
                        documentTextPartial = true;
                        continue;
                    }
                }
                if (Thread.currentThread().isInterrupted()) throw new InterruptedIOException();
                if (content.isEmpty()) continue;
                if (text.length() > 0) text.append("\n\n");
                text.append(content);
            }
        }
        return text.toString();
    }

    private String recognize(Bitmap bitmap) throws IOException {
        try { return LocalOcr.read(this, bitmap); }
        finally { bitmap.recycle(); }
    }

    private void showText(String text) { showText("Texto da página", text); }

    private void showText(String title, String text) {
        if (text.trim().isEmpty()) {
            message("Nenhum texto foi reconhecido.");
            return;
        }
        EditText preview = new EditText(this);
        preview.setText(text);
        preview.setGravity(Gravity.TOP);
        preview.setTextSize(16);
        preview.setMinLines(5);
        preview.setMaxLines(12);
        preview.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(title)
                .setMessage("Revise o texto ou selecione o trecho que quer copiar.")
                .setView(preview).setNegativeButton("Exportar", null)
                .setNeutralButton("Compartilhar", null).setPositiveButton("Copiar", null).create();
        dialog.show();
        if (dialog.getWindow() != null) {
            dialog.getWindow().setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        }
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            String result = selectedText(preview);
            if (result.isEmpty()) return;
            android.content.ClipboardManager clipboard =
                    (android.content.ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
            if (clipboard != null) clipboard.setPrimaryClip(ClipData.newPlainText("Texto do documento", result));
            message("Texto copiado.");
        });
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(view -> {
            String result = selectedText(preview);
            if (!result.trim().isEmpty()) chooseTextFormat(() -> result);
        });
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view -> {
            String result = selectedText(preview);
            if (result.isEmpty()) return;
            Intent share = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, result);
            launch(Intent.createChooser(share, "Compartilhar texto"), 4, "Nenhum app de compartilhamento encontrado.");
        });
    }

    private String selectedText(EditText editor) {
        String text = editor.getText().toString();
        int start = editor.getSelectionStart(), end = editor.getSelectionEnd();
        if (start >= 0 && end >= 0 && start != end) return text.substring(Math.min(start, end), Math.max(start, end));
        return text;
    }

    private void protectPdf() {
        EditText password = new EditText(this);
        password.setSingleLine(true);
        password.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        File source = openDocument;
        new AlertDialog.Builder(this).setTitle("Senha da cópia").setView(password)
                .setNegativeButton("Cancelar", null).setPositiveButton("Proteger", (dialog, which) -> {
                    String text = password.getText().toString();
                    if (text.trim().isEmpty()) { message("Digite uma senha."); return; }
                    createToolPdf("Lago-protegido.pdf", output -> PdfTools.protect(source, text, output));
                }).show();
    }

    private interface FileOperation { void write(File output) throws IOException; }

    private void createToolPdf(String name, FileOperation operation) {
        createOutput(name, "application/pdf", operation);
    }

    private void createOutput(String name, String mime, FileOperation operation) {
        process(() -> {
            File output = File.createTempFile("export-tool-", name.substring(name.lastIndexOf('.')), getCacheDir());
            try {
                operation.write(output);
                return output;
            } catch (IOException | RuntimeException exception) {
                output.delete();
                throw exception;
            }
        }, output -> {
            if (pendingTool != null) pendingTool.delete();
            pendingTool = output;
            Intent save = new Intent(Intent.ACTION_CREATE_DOCUMENT).setType(mime);
            save.addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE, name);
            launch(save, SAVE_TOOL, "Nenhum seletor de arquivos encontrado.");
        }, "Não foi possível gerar o arquivo.");
    }

    private void saveToolResult(Uri uri) {
        File source = pendingTool;
        pendingTool = null;
        if (source == null) return;
        if (uri == null) { searchableMissingPages = 0; source.delete(); return; }
        process(() -> {
            try (OutputStream stream = getContentResolver().openOutputStream(uri, "wt")) {
                if (stream == null) throw new IOException("Destino indisponível");
                Files.copy(source.toPath(), stream);
                return true;
            } finally {
                source.delete();
            }
        }, result -> {
            // 1.55 (E6): o "PDF pesquisável" avisa quantas páginas ficaram
            // sem camada de texto, em vez de salvar como sucesso total.
            if (searchableMissingPages > 0) {
                message("Arquivo salvo, mas " + searchableMissingPages
                        + (searchableMissingPages == 1 ? " página ficou sem camada de texto."
                                : " páginas ficaram sem camada de texto."));
                searchableMissingPages = 0;
            } else {
                message("Arquivo salvo.");
            }
        }, "Não foi possível salvar o arquivo.");
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        expectingResult = false;
        if (request == UNLOCK) {
            unlocking = false;
            if (result == RESULT_OK) {
                unlocked = true;
                justUnlocked = true;
                Bundle state = startState;
                startState = null;
                start(state);
            } else {
                // Desbloqueio cancelado ou negado: continua bloqueado, sem abrir o app.
                message("Desbloqueio cancelado. Toque em Desbloquear para tentar de novo.");
            }
            return;
        }
        // Retorno de uma activity do próprio app (câmera, seletor, compartilhamento…):
        // o onResume seguinte não deve pedir o PIN — não foi uma volta do segundo plano.
        returnedFromInternal = true;
        if (request == SAVE_TOOL) {
            saveToolResult(result == RESULT_OK && data != null ? data.getData() : null);
            return;
        }
        if (result != RESULT_OK) {
            if (request == IMPORT || request == BATCH_CAMERA) appendToBatch = false;
            return;
        }
        if (request == MERGE_INPUT && data != null) mergeSelected(data);
        if (request == ARCHIVE_INPUT && data != null && data.getData() != null) importLibrary(data.getData());
        if (request == BACKUP_OPEN && data != null && data.getData() != null) restoreBackup(data.getData());
        if ((request == CAMERA || request == BATCH_CAMERA) && data != null) {
            ArrayList<String> names = data.getStringArrayListExtra(LiveScanActivity.CAPTURES);
            if (names != null) {
                if (request == BATCH_CAMERA) {
                    BatchStore.Batch target = appendToBatch ? activeBatch : null;
                    appendToBatch = false;
                    // Toque na miniatura da câmera: abrir a revisão do lote
                    // na última foto fotografada (REVIEW_INDEX), sem abrir o
                    // editor — lá o usuário escolhe "Editar" ou "Salvar PDF".
                    int editIndex = data.getIntExtra(LiveScanActivity.EDIT_INDEX, -1);
                    if (editIndex >= 0 && editIndex >= names.size()) editIndex = -1;
                    int reviewIndex = data.getIntExtra(LiveScanActivity.REVIEW_INDEX, -1);
                    if (reviewIndex >= names.size()) reviewIndex = -1;
                    saveIncoming(names, target, null, editIndex, reviewIndex);
                } else {
                    captured.addAll(names);
                    reviewSingle();
                }
            }
        }
        if (request == IMPORT && data != null) importPhotos(data);
        if (request == OPEN_PDF && data != null && data.getData() != null) openPdf(data.getData());
        if (request == SAVE && data != null && data.getData() != null) export(data.getData(), null, pages());
        if (request == SAVE_BATCH && data != null && data.getData() != null) exportBatch(data.getData());
    }

    private interface Work<T> { T run() throws IOException; }

    private <T> void process(Work<T> job, java.util.function.Consumer<T> complete, String error) {
        process(job, complete, error, false);
    }

    /** Como process(), mas {@code onError} roda se o trabalho falhar. */
    private <T> void process(Work<T> job, java.util.function.Consumer<T> complete, String error, Runnable onError) {
        process(job, complete, error, false, onError);
    }

    private <T> void process(Work<T> job, java.util.function.Consumer<T> complete, String error,
                             boolean cancellable) {
        process(job, complete, error, cancellable, null);
    }

    private <T> void process(Work<T> job, java.util.function.Consumer<T> complete, String error,
                             boolean cancellable, Runnable onError) {
        busy = true;
        int id = ++jobId;
        Runnable closeOrCancel = () -> {
            if (id != jobId) return;
            waiting = null;
            if (cancellable) {
                jobId++;
                busy = false;
                if (cancellableJob != null) cancellableJob.cancel(true);
                cancellableJob = null;
            } else {
                Toast.makeText(this, "A operação continua em andamento.", Toast.LENGTH_SHORT).show();
            }
        };
        waiting = new AlertDialog.Builder(this)
                .setMessage("Processando no dispositivo…")
                .setOnCancelListener(dialog -> closeOrCancel.run())
                .setNegativeButton(cancellable ? "Cancelar" : "Fechar aviso", (dialog, which) -> closeOrCancel.run())
                .create();
        waiting.setCanceledOnTouchOutside(false);
        waiting.show();
        Future<?> future = worker.submit(() -> {
            try {
                T value = job.run();
                if (!Thread.currentThread().isInterrupted()) finishWork(id, () -> complete.accept(value));
            } catch (OutOfMemoryError oom) {
                // Falta de memória não é IOException nem RuntimeException:
                // sem este catch, o trabalho morria em silêncio no worker.
                // O aviso orienta a reduzir o Detalhe na exportação, que é
                // o ajuste que mais reduz o pico de memória do app.
                if (!Thread.currentThread().isInterrupted()) {
                    android.util.Log.e("Folha", error, oom);
                    finishWork(id, () -> {
                        message("Memória insuficiente para concluir. Tente com Detalhe menor na exportação.");
                        if (onError != null) onError.run();
                    });
                }
            } catch (IOException | RuntimeException exception) {
                if (!Thread.currentThread().isInterrupted()) {
                    android.util.Log.e("Folha", error, exception);
                    finishWork(id, () -> {
                        message(error);
                        if (onError != null) onError.run();
                    });
                }
            }
        });
        if (cancellable) cancellableJob = future;
    }

    private void finishWork(int id, Runnable result) {
        runOnUiThread(() -> {
            if (isDestroyed() || isFinishing() || id != jobId) return;
            if (waiting != null) waiting.dismiss();
            waiting = null;
            cancellableJob = null;
            busy = false;
            result.run();
        });
    }

    /**
     * Foto única na revisão: o recorte nasce Automático (0) — o formato
     * escolhido na câmera/Ajustes vale só para a folha do PDF, nunca para
     * fixar a proporção do recorte (1.39).
     */
    private void reviewSingle() {
        if (captured.isEmpty()) { home(); return; }
        String filename = captured.get(0);
        process(() -> {
            try { return decodePage(ScanFiles.uri(filename)); }
            catch (IOException | RuntimeException exception) {
                android.util.Log.w("Folha", "Falha ao abrir a captura", exception);
                return null;
            }
        }, page -> {
            if (page == null) {
                message("Não foi possível abrir a foto.");
                clearCaptures();
                return;
            }
            // Foto única (1.54): applier no-op documentado — os valores
            // vivem no EditorPreview até o save, que os grava no Edit (ver
            // o ✓ do editor); o applier só existe para o host existir e o
            // painel abrir. O createSingle transfere os ajustes do Edit
            // para a Page; nada é persistido aqui.
            editor(page, this::clearCaptures, "Cancelar", "Concluir", null,
                    edit -> process(() -> {
                        File source = ScanFiles.temporary(this, filename);
                        BatchStore.Batch document = batches.createSingle(source, edit);
                        source.delete();
                        return document;
                    }, saved -> {
                        captured.clear();
                        activeBatch = saved;
                        showFinishedDocument();
                        previewBatchPdf(false, 0);
                    }, "Não foi possível guardar a digitalização."), false, 50, 50, 50,
                    (brightness, contrast, detail) -> {});
        }, "Não foi possível abrir a foto.");
    }

    private void clearCaptures() {
        for (String filename : captured) ScanFiles.temporary(this, filename).delete();
        captured.clear();
        home();
    }

    private void saveIncoming(List<String> names, BatchStore.Batch target) {
        saveIncoming(names, target, null);
    }

    private void saveIncoming(List<String> names, BatchStore.Batch target, Runnable afterSave) {
        saveIncoming(names, target, afterSave, -1);
    }

    /**
     * Guarda as fotos no lote. Como na 1.37, as fotos entram SEM recorte
     * guardado (edit == null): o recorte automático é recalculado a cada
     * renderização por readBatchPage(), numa imagem de até 1400 px com
     * refinamento — em vez de congelar cantos detectados a 480 px, sem
     * refinamento, como a 1.38 fazia. O recorte nasce Automático (0): o
     * formato escolhido na câmera/Ajustes vale só para a folha do PDF
     * (ScanPdf.pageSheetFormat, com a chave global no momento da geração),
     * nunca para fixar a proporção do recorte da foto. A detecção a 480 px
     * aqui serve só para decidir a marca leve "Recorte a conferir"
     * (cropUncertain). Cada foto entra com o filtro padrão guardado
     * (page.filter): a foto "já entra com o filtro aplicado", independente
     * das bordas — a revisão, as miniaturas e o PDF renderizam pelo mesmo
     * caminho de readBatchPage(). {@code editIndex} é o índice em {@code names} da
     * página a editar depois de guardar (-1 para nenhuma); a edição abre
     * depois que a revisão abre. {@code reviewIndex} é o
     * índice em {@code names} da foto em que a revisão deve abrir (-1 para manter
     * a foto atual); usado pelo toque na miniatura da câmera.
     */
    private void saveIncoming(List<String> names, BatchStore.Batch target, Runnable afterSave, int editIndex) {
        saveIncoming(names, target, afterSave, editIndex, -1);
    }

    private void saveIncoming(List<String> names, BatchStore.Batch target, Runnable afterSave,
                              int editIndex, int reviewIndex) {
        if (names.isEmpty()) return;
        // 1.55 (P5): checa o espaço ANTES de copiar as fotos para o lote —
        // o append copia cada JPEG para o diretório do lote, então o
        // necessário é a soma dos arquivos. Sem espaço, avisa e não inicia
        // nada (as fotos temporárias continuam no cache para tentar depois).
        long incomingBytes = 0;
        for (String name : names) incomingBytes += ScanFiles.temporary(this, name).length();
        if (!checkSpace(new File(getFilesDir(), "recent-batches"), incomingBytes)) return;
        process(() -> {
            List<File> incoming = new ArrayList<>();
            for (String name : names) incoming.add(ScanFiles.temporary(this, name));
            boolean[] uncertain = new boolean[incoming.size()];
            for (int i = 0; i < incoming.size(); i++) {
                try {
                    Bitmap image = PagePreparation.decodeBitmap(ImageDecoder.createSource(incoming.get(i)), 480);
                    try {
                        // Só a marca de incerto: os cantos desta imagem de
                        // 480 px NÃO são guardados (ver o comentário acima).
                        uncertain[i] = !PagePreparation.inspectCrop(image).reliable;
                    } finally { image.recycle(); }
                } catch (IOException | RuntimeException failure) {
                    // Sem a marca: a página entra sem edit e o fallback
                    // preguiçoso de readBatchPage() cuida dela.
                    android.util.Log.w("Folha", "Verificação de recorte indisponível", failure);
                    uncertain[i] = false;
                }
            }
            // 1.55 (P4): relê o lote do disco dentro da tarefa — o target
            // veio da memória e um ✓/filtro gravado no worker entre o
            // toque e o save seria revertido pelo append com a base velha.
            BatchStore.Batch base = target == null ? null : batches.load(target.id());
            BatchStore.Batch saved = batches.append(base, incoming, null, uncertain,
                    java.util.Collections.nCopies(incoming.size(), Settings.defaultFilter()));
            for (File file : incoming) file.delete();
            return saved;
        }, saved -> {
            activeBatch = saved;
            if (editIndex >= 0) {
                int base = saved.pages.size() - names.size();
                int targetIndex = base + editIndex;
                if (targetIndex >= 0 && targetIndex < saved.pages.size()) {
                    pendingEditPage = saved.pages.get(targetIndex).source;
                }
            }
            if (reviewIndex >= 0) {
                // Toque na miniatura: a revisão abre na foto tocada (a última
                // capturada). Sem isso, reviewBatch() reabriria na foto em
                // que a revisão estava antes de voltar para a câmera.
                int base = saved.pages.size() - names.size();
                batchPhotoIndex = Math.max(0, Math.min(base + reviewIndex, saved.pages.size() - 1));
            }
            reviewBatch();
            if (afterSave != null) afterSave.run();
            else openPendingEditPage();
        }, "Não foi possível guardar as fotos em Documentos.");
    }

    /** Abre a edição da página pedida pelo toque na miniatura da câmera, se ainda existir no lote. */
    private void openPendingEditPage() {
        if (pendingEditPage == null || activeBatch == null) return;
        File target = pendingEditPage;
        pendingEditPage = null;
        for (int i = 0; i < activeBatch.pages.size(); i++) {
            if (target.equals(activeBatch.pages.get(i).source)) {
                editBatchPage(i);
                return;
            }
        }
    }

    private void reviewBatch() { reviewBatchAt(batchPhotoIndex); }

    private void reviewBatchAt(int index) {
        if (activeBatch == null || activeBatch.pages.isEmpty()) { home(); return; }
        showingFinished = false;
        backToHome = activeBatch.complete ? this::showFinishedDocument : this::home;
        int total = activeBatch.pages.size();
        batchPhotoIndex = Math.max(0, Math.min(index, total - 1));
        int position = batchPhotoIndex;
        BatchStore.Page page = activeBatch.pages.get(position);
        int selected = activeBatch.selectedPages().size();
        String subtitle = "Foto " + (position + 1) + " de " + total
                + (page.selected ? "" : " · Fora do PDF")
                + (page.cropUncertain ? " · Recorte a conferir" : "")
                + (total > 1 ? " · Deslize para navegar" : "");
        screen(activeBatch.title, subtitle);

        LinearLayout review = row();
        iconAction(review, "Editar página", ActionIcon.Kind.EDIT, () -> editBatchPage(position));
        iconAction(review, "Mais", ActionIcon.Kind.MORE, () -> batchOptions(position));
        root.addView(review);
        // 1.44: setas de navegação nas laterais da foto — botões clicáveis de
        // verdade (48 dp de largura, altura da área da foto), além do deslize.
        // A da esquerda só aparece com foto anterior; a da direita, só com
        // próxima; com uma só foto, nenhuma aparece. Não cobrem a foto: ficam
        // ao lado dela, fora da área da imagem.
        LinearLayout photoRow = row();
        photoRow.setGravity(Gravity.CENTER_VERTICAL);
        Button previous = navArrow("❮", "Foto anterior", position > 0,
                () -> { if (!busy) reviewBatchAt(position - 1); });
        photoRow.addView(previous, new LinearLayout.LayoutParams(dp(48), -1));
        PageImageView image = new PageImageView(this, position, total,
                next -> { if (!busy) reviewBatchAt(next); }, false, null);
        image.setBackgroundColor(PLATE);
        image.setContentDescription("Foto " + (position + 1) + " de " + total);
        image.setOnClickListener(view -> { if (!busy) editBatchPage(position); });
        photoRow.addView(image, new LinearLayout.LayoutParams(0, -1, 1));
        Button next = navArrow("❯", "Próxima foto", position + 1 < total,
                () -> { if (!busy) reviewBatchAt(position + 1); });
        photoRow.addView(next, new LinearLayout.LayoutParams(dp(48), -1));
        root.addView(photoRow, new LinearLayout.LayoutParams(-1, 0, 1));
        // A prévia é sempre a imagem filtrada: o mesmo caminho de
        // readBatchPage() do PDF, nunca a foto crua.
        renderReviewPhoto(image, page);
        root.addView(reviewFilterStrip(position, page, image));
        LinearLayout editRow = row();
        iconAction(editRow, "Editar", ActionIcon.Kind.EDIT, () -> editBatchPage(position));
        root.addView(editRow);
        LinearLayout manage = row();
        List<BatchStore.Page> pages = activeBatch.pages;
        boolean[] uncertain = new boolean[pages.size()];
        for (int i = 0; i < pages.size(); i++) uncertain[i] = pages.get(i).cropUncertain;
        iconAction(manage, "Miniaturas", ActionIcon.Kind.STACK,
                () -> showPageGrid("Fotos do lote", total, position, i -> batchThumbnail(pages.get(i)),
                        this::reviewBatchAt, null, null, uncertain));
        // "Miniaturas" quebrava em "Miniatura" + "s": com o ícone de 21 dp e o
        // padding de 12 dp, o rótulo não cabia no terço da linha. Ícone menor
        // e menos padding lateral só neste botão; o maxLines é só uma rede de
        // segurança para telas mais estreitas (não deve elidir neste aparelho).
        Button thumbnails = (Button) manage.getChildAt(0);
        thumbnails.setPadding(dp(8), dp(6), dp(8), dp(6));
        thumbnails.setCompoundDrawablePadding(dp(3));
        thumbnails.setCompoundDrawables(new ActionIcon(ActionIcon.Kind.STACK, ACCENT, dp(18)), null, null, null);
        thumbnails.setMaxLines(1);
        thumbnails.setEllipsize(android.text.TextUtils.TruncateAt.END);
        action(manage, "Selecionar (" + selected + ")", this::editBatchSelection);
        action(manage, "Adicionar", this::addBatchPhotos);
        root.addView(manage);
        LinearLayout footer = row();
        action(footer, "Voltar", () -> backToHome.run());
        action(footer, "Salvar PDF", this::completeBatch);
        Button finish = (Button) footer.getChildAt(1);
        finish.setEnabled(selected > 0);
        if (selected > 0) primary(finish);
        else {
            finish.setTextColor(MUTED);
            finish.setBackground(tappable(LINE, 0, 14));
        }
        root.addView(footer);
    }

    /**
     * Seta de navegação da revisão (1.44): botão clicável de verdade, com 48 dp
     * de largura e a altura da área da foto — tocar nela troca de foto, o mesmo
     * que o deslize. Some (GONE) quando não há foto daquele lado, então a foto
     * ocupa a largura toda; com uma só foto, as duas somem.
     */
    private Button navArrow(String glyph, String description, boolean visible, Runnable task) {
        Button arrow = new Button(this);
        arrow.setAllCaps(false);
        arrow.setText(glyph);
        arrow.setTextSize(26);
        arrow.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        arrow.setTextColor(ACCENT);
        arrow.setContentDescription(description);
        arrow.setMinWidth(0);
        arrow.setMinimumWidth(0);
        arrow.setMinHeight(dp(48));
        arrow.setMinimumHeight(dp(48));
        arrow.setPadding(0, 0, 0, 0);
        arrow.setBackground(tappable(SURFACE, 0, 24));
        arrow.setVisibility(visible ? View.VISIBLE : View.GONE);
        arrow.setOnClickListener(view -> { if (!busy) task.run(); });
        return arrow;
    }

    /**
     * Renderiza a foto da revisão em segundo plano, sempre filtrada pelo
     * mesmo caminho do PDF (readBatchPage). A checagem de isAttachedToWindow
     * descarta o resultado quando o usuário já deslizou para outra foto.
     * A geração descarta renders antigos quando um pedido mais recente
     * chegou — ao arrastar o slider do painel de ajuste (1.52), só a
     * última posição vale.
     */
    private volatile int reviewPhotoGeneration;

    private void renderReviewPhoto(PageImageView image, BatchStore.Page page) {
        renderReviewPhoto(image, page, page.brightness, page.contrast, page.detail);
    }

    private void renderReviewPhoto(PageImageView image, BatchStore.Page page,
                                   int brightness, int contrast, int detail) {
        int request = ++reviewPhotoGeneration;
        images.execute(() -> {
            Bitmap thumbnail;
            try {
                thumbnail = readBatchPage(page, 1250, Settings.defaultFilter(), brightness, contrast, detail);
            } catch (IOException | RuntimeException failure) {
                runOnUiThread(() -> {
                    if (request == reviewPhotoGeneration && image.isAttachedToWindow()) {
                        message("Não foi possível carregar esta foto.");
                    }
                });
                return;
            }
            runOnUiThread(() -> {
                if (request != reviewPhotoGeneration || !image.isAttachedToWindow()) {
                    thumbnail.recycle();
                    return;
                }
                image.setPageBitmap(thumbnail);
            });
        });
    }

    /**
     * Linha horizontal rolável de chips com todos os filtros, logo abaixo da
     * foto da revisão. O filtro é por foto: ao trocar de foto, os chips
     * mostram o filtro da foto exibida, com o atual destacado.
     */
    private View reviewFilterStrip(int position, BatchStore.Page page, PageImageView image) {
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setContentDescription("Filtro desta foto");
        LinearLayout chips = row();
        scroll.addView(chips);
        ScanFilters current = page.filter != null ? page.filter : Settings.defaultFilter();
        DoubleTapDetector doubleTap = new DoubleTapDetector();
        for (ScanFilters filter : Settings.orderedFilters()) {
            TextView chip = label(filter.title, 14, INK);
            chip.setPadding(dp(14), dp(9), dp(14), dp(9));
            chip.setGravity(Gravity.CENTER);
            chip.setContentDescription("Filtro " + filter.title);
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-2, -2);
            size.setMargins(0, dp(6), dp(7), 0);
            chips.addView(chip, size);
            chip.setOnClickListener(view -> {
                if (busy) return;
                if (doubleTap.tapped(filter)) {
                    // Segundo toque em ~500 ms no MESMO filtro: não
                    // re-seleciona — o primeiro toque já selecionou — e
                    // abre o painel de ajuste desse filtro (1.53: todos
                    // os filtros, não só o Realce avançado).
                    showAdjustmentsPanel(reviewAdjustmentsHost(position, page, image), filter, doubleTap);
                    return;
                }
                setBatchPageFilter(position, filter, image, chips);
            });
            indicateFilter(chip, filter == current);
        }
        return scroll;
    }

    /**
     * Host do painel de ajuste na revisão (1.52): os valores iniciais são
     * lidos da página atual do lote — não da capturada na abertura da tira —
     * para um segundo painel aberto depois de um ✓ ver os valores salvos.
     */
    private AdjustmentsHost reviewAdjustmentsHost(int position, BatchStore.Page page, PageImageView image) {
        return new AdjustmentsHost() {
            private BatchStore.Page currentPage() {
                BatchStore.Batch batch = activeBatch;
                if (batch != null && position >= 0 && position < batch.pages.size()) {
                    return batch.pages.get(position);
                }
                return page;
            }
            @Override public int initialBrightness() { return currentPage().brightness; }
            @Override public int initialContrast() { return currentPage().contrast; }
            @Override public int initialDetail() { return currentPage().detail; }
            @Override public void panelOpened() {}
            @Override public void preview(int brightness, int contrast, int detail) {
                renderReviewPhoto(image, currentPage(), brightness, contrast, detail);
            }
            @Override public void cancel(int brightness, int contrast, int detail) {
                renderReviewPhoto(image, currentPage(), brightness, contrast, detail);
            }
            @Override public void apply(int brightness, int contrast, int detail) {
                applyReviewAdjustments(position, image, brightness, contrast, detail);
            }
        };
    }

    /**
     * ✓ do painel na revisão (1.52): persiste só os ajustes via
     * BatchStore.setPageAdjustments e, quando a gravação confirma, aquece o
     * PDF em cache e re-renderiza a prévia — o mesmo fluxo de
     * setBatchPageFilter. A gravação roda no worker (single-thread): um save
     * de filtro do 1º toque do duplo toque, enviado antes, termina antes
     * deste; para não sobrescrever esse filtro com o lote capturado na
     * abertura do painel, o lote é relido do disco dentro da tarefa.
     */
    private void applyReviewAdjustments(int position, PageImageView image,
                                        int brightness, int contrast, int detail) {
        BatchStore.Batch target = activeBatch;
        if (target == null || position < 0 || position >= target.pages.size()) return;
        worker.execute(() -> {
            BatchStore.Batch saved;
            try {
                BatchStore.Batch fresh = batches.load(target.id());
                saved = batches.setPageAdjustments(fresh, position, brightness, contrast, detail);
            } catch (IOException failure) {
                runOnUiThread(() -> message("Não foi possível salvar os ajustes."));
                return;
            }
            runOnUiThread(() -> {
                // 1.55 (F1): a memória acompanha o disco mesmo quando o usuário
                // navegou durante a gravação — antes, o return antecipado
                // deixava o activeBatch com os valores antigos e o próximo
                // save sobrescrevia o ✓ com o lote velho.
                if (activeBatch != null && activeBatch.id().equals(target.id())) activeBatch = saved;
                if (activeBatch == null || !activeBatch.id().equals(target.id())
                        || !image.isAttachedToWindow() || batchPhotoIndex != position) return;
                warmBatchPdfCache(saved);
                renderReviewPhoto(image, saved.pages.get(position));
            });
        });
    }

    /**
     * Troca o filtro de UMA foto do lote: persiste em segundo plano (só o
     * batch.json, sem bloquear a UI) e, quando a gravação confirma, atualiza
     * o destaque dos chips e re-renderiza a prévia pelo mesmo caminho
     * assíncrono da revisão. Se o usuário já trocou de foto ou de tela, o
     * resultado é descartado — a gravação em si já ficou no disco.
     */
    private void setBatchPageFilter(int position, ScanFilters filter, PageImageView image, LinearLayout chips) {
        BatchStore.Batch target = activeBatch;
        if (target == null || position < 0 || position >= target.pages.size()) return;
        BatchStore.Page page = target.pages.get(position);
        ScanFilters current = page.filter != null ? page.filter : Settings.defaultFilter();
        if (filter == current) return;
        // A gravação roda no executor worker — o mesmo dos process() — para
        // as escritas no batch.json não concorrerem com um salvamento do
        // editor; a prévia continua renderizando no executor images. A
        // lista nova é montada dentro da tarefa, sobre o lote fresco.
        worker.execute(() -> {
            BatchStore.Batch saved;
            try {
                // 1.55 (P4): relê o lote do disco dentro da tarefa e aplica
                // o filtro na página fresca — antes, a lista vinha da
                // memória capturada no toque e um ✓ gravado no worker no
                // meio revertia os ajustes dele.
                BatchStore.Batch fresh = batches.load(target.id());
                List<BatchStore.Page> updated = new ArrayList<>(fresh.pages);
                updated.set(position, withFilter(fresh.pages.get(position), filter));
                saved = batches.update(fresh, updated);
            }
            catch (IOException failure) {
                runOnUiThread(() -> message("Não foi possível mudar o filtro."));
                return;
            }
            runOnUiThread(() -> {
                // 1.55 (F1): a memória acompanha o disco mesmo quando o usuário
                // navegou durante a gravação (mesmo caso do ✓ do painel).
                if (activeBatch != null && activeBatch.id().equals(target.id())) activeBatch = saved;
                if (activeBatch == null || !activeBatch.id().equals(target.id())
                        || !image.isAttachedToWindow() || batchPhotoIndex != position) return;
                // A gravação mudou o updated e orfanou o PDF em cache:
                // aquece o novo em segundo plano para a miniatura da lista
                // já existir.
                warmBatchPdfCache(saved);
                BatchStore.Page changed = saved.pages.get(position);
                for (int i = 0; i < chips.getChildCount(); i++) {
                    indicateFilter(chips.getChildAt(i), Settings.orderedFilters()[i] == filter);
                }
                renderReviewPhoto(image, changed);
            });
        });
    }

    /**
     * Nova página igual a {@code page}, só com outro filtro. O filtro da
     * página é a fonte única de verdade: quando há edit, ele é reconstruído
     * com os mesmos cantos, giros, curva e formato, só com o novo filtro —
     * trocar o filtro nunca remarca os cantos nem congela um recorte novo.
     * Os ajustes da página viajam junto (1.52): trocar de filtro não os zera.
     */
    private static BatchStore.Page withFilter(BatchStore.Page page, ScanFilters filter) {
        BatchStore.Edit edit = page.edit == null ? null
                : new BatchStore.Edit(page.edit.corners, page.edit.turns, filter, page.edit.curve, page.edit.format, page.edit.edgeBends);
        return new BatchStore.Page(page.source, page.selected, edit, page.cropUncertain, filter,
                page.brightness, page.contrast, page.detail);
    }

    /**
     * Destino do ✓ do painel de ajuste (1.52: só Realce avançado; 1.53:
     * todos os filtros): persiste os valores da página. Nulo = sem painel.
     * Desde a 1.54 a foto única e a importada passam um applier no-op (os
     * valores vivem no EditorPreview até o save, que os grava no Edit) —
     * o painel abre nos três casos e o duplo toque só seleciona quando o
     * host é nulo.
     */
    private interface AdjustmentsApplier {
        void apply(int brightness, int contrast, int detail);
    }

    /**
     * Origem dos valores e das ações do painel de ajuste (1.52: só Realce
     * avançado; 1.53: todos os filtros). A mesma interface serve à revisão
     * e ao editor: só muda onde a prévia é re-renderizada e onde os valores
     * são persistidos.
     */
    private interface AdjustmentsHost {
        int initialBrightness();
        int initialContrast();
        int initialDetail();
        /** Chamado quando o painel abre: o editor guarda se mostrava a prévia ou os cantos. */
        void panelOpened();
        /** Re-renderiza a prévia com os valores (sem persistir). */
        void preview(int brightness, int contrast, int detail);
        /** Restaura a prévia com os valores anteriores ao painel. */
        void cancel(int brightness, int contrast, int detail);
        /** Aplica os valores (persiste) e atualiza a UI. */
        void apply(int brightness, int contrast, int detail);
    }

    /**
     * Painel de ajuste (1.52: só Realce avançado; 1.53: todos os filtros),
     * o mesmo na revisão e no editor — referência visual: o painel do
     * CamScanner enviado pelo usuário. Um slider (0–100, padrão 50) e três
     * opções — Brilho, Contraste, Detalhe — com a ativa destacada; o slider
     * edita o parâmetro da opção ativa e mostra o valor. Mover o slider
     * re-renderiza a prévia pelo mesmo caminho de processamento, sem
     * persistir. Trocar de opção move o slider para o valor da nova opção.
     * ✕ cancela (descarta as mudanças e restaura os valores anteriores,
     * re-renderizando); ✓ aplica (persiste via {@link AdjustmentsHost#apply}
     * e atualiza a UI). Voltar ou tocar fora também cancela.
     *
     * O título mostra o filtro sendo ajustado ("Ajustes — Papel limpo").
     * A janela NÃO escurece a foto (1.53, Mudança 4): ver
     * {@link AdjustmentsPanelWindow} — o painel fica só na parte inferior
     * e a prévia continua totalmente visível acima dele enquanto o slider
     * se move. Abrir o painel não re-renderiza nem apaga a prévia: só
     * {@link AdjustmentsHost#panelOpened()} roda, e ele não toca na
     * renderização.
     */
    private void showAdjustmentsPanel(AdjustmentsHost host, ScanFilters filter, DoubleTapDetector detector) {
        int initialBrightness = host.initialBrightness();
        int initialContrast = host.initialContrast();
        int initialDetail = host.initialDetail();
        int[] values = {initialBrightness, initialContrast, initialDetail};
        String[] names = {"Brilho", "Contraste", "Detalhe"};
        host.panelOpened();
        // 1.55 (F7): o duplo toque que abriu o painel não vale para o
        // próximo toque — reseta ao abrir e ao fechar (ver o dismiss
        // abaixo); sem isso, um toque único logo após fechar reabria o painel.
        if (detector != null) detector.reset();
        // Referências partilhadas pelos listeners, declaradas antes deles:
        // a opção ativa, o slider e o diálogo (criado depois do painel).
        final int[] activeOption = {0};
        final AlertDialog[] dialog = {null};

        LinearLayout panel = column();
        panel.setPadding(dp(16), dp(4), dp(16), dp(8));
        TextView value = label("", 15, INK);
        value.setGravity(Gravity.CENTER);
        value.setPadding(0, 0, 0, dp(6));
        SeekBar slider = new SeekBar(this);
        slider.setMax(100);
        slider.setContentDescription("Valor do ajuste");
        slider.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar bar) {}
            public void onStopTrackingTouch(SeekBar bar) {}
            public void onProgressChanged(SeekBar bar, int progress, boolean user) {
                if (!user) return;
                values[activeOption[0]] = progress;
                value.setText(names[activeOption[0]] + ": " + progress);
                host.preview(values[0], values[1], values[2]);
            }
        });
        LinearLayout options = row();
        Button[] optionButtons = new Button[names.length];
        for (int i = 0; i < names.length; i++) {
            Button option = new Button(this);
            option.setAllCaps(false);
            option.setText(names[i]);
            option.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            option.setTextColor(INK);
            option.setMinHeight(dp(44));
            option.setPadding(dp(8), dp(6), dp(8), dp(6));
            option.setContentDescription("Ajustar " + names[i]);
            int index = i;
            option.setOnClickListener(view -> {
                if (activeOption[0] == index) return;
                activeOption[0] = index;
                for (int j = 0; j < optionButtons.length; j++) {
                    indicateFilter(optionButtons[j], j == index);
                }
                slider.setProgress(values[index]);
                value.setText(names[index] + ": " + values[index]);
            });
            optionButtons[i] = option;
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, -2, 1);
            size.setMargins(dp(3), 0, dp(3), 0);
            options.addView(option, size);
        }
        panel.addView(options);
        panel.addView(value);
        panel.addView(slider);
        LinearLayout buttons = row();
        Button cancel = new Button(this);
        cancel.setAllCaps(false);
        cancel.setText("✕");
        cancel.setTextSize(20);
        cancel.setContentDescription("Cancelar ajustes");
        quiet(cancel);
        cancel.setOnClickListener(view -> {
            host.cancel(initialBrightness, initialContrast, initialDetail);
            dialog[0].dismiss();
        });
        Button apply = new Button(this);
        apply.setAllCaps(false);
        apply.setText("✓");
        apply.setTextSize(20);
        apply.setContentDescription("Aplicar ajustes");
        primary(apply);
        apply.setOnClickListener(view -> {
            host.apply(values[0], values[1], values[2]);
            dialog[0].dismiss();
        });
        LinearLayout.LayoutParams cancelSize = new LinearLayout.LayoutParams(0, -2, 1);
        cancelSize.setMargins(dp(3), dp(6), dp(3), 0);
        buttons.addView(cancel, cancelSize);
        LinearLayout.LayoutParams applySize = new LinearLayout.LayoutParams(0, -2, 1);
        applySize.setMargins(dp(3), dp(6), dp(3), 0);
        buttons.addView(apply, applySize);
        panel.addView(buttons);
        dialog[0] = new AlertDialog.Builder(this).setTitle("Ajustes — " + filter.title)
                .setView(panel)
                .setOnCancelListener(cancelled -> host.cancel(initialBrightness, initialContrast, initialDetail))
                .create();
        // 1.55 (F7): fechar o painel (✓, ✕, voltar ou tocar fora) também
        // reseta o detector — o toque que abriu o painel não conta mais.
        if (detector != null) dialog[0].setOnDismissListener(dismissed -> detector.reset());
        // Estado inicial: Brilho ativo, slider no valor dele. O setProgress
        // dispara onProgressChanged com user=false, que o listener ignora.
        indicateFilter(optionButtons[0], true);
        indicateFilter(optionButtons[1], false);
        indicateFilter(optionButtons[2], false);
        slider.setProgress(values[0]);
        value.setText(names[0] + ": " + values[0]);
        dialog[0].show();
        // Folha inferior sem escurecer a foto (1.53, Mudança 4): sem o
        // véu escuro da janela, a prévia fica visível acima do painel
        // enquanto o slider se move. Ver AdjustmentsPanelWindow.
        AdjustmentsPanelWindow.configure(dialog[0].getWindow());
    }

    private void completeBatch() {
        BatchStore.Batch document = activeBatch;
        if (document == null || document.selectedPages().isEmpty()) return;
        // Sem varredura prévia nem diálogo de conferência: as páginas entram
        // no PDF com o recorte automático recalculado por readBatchPage()
        // (ou com o ajuste guardado, quando a página foi editada). É o
        // formato da 1.19.
        saveCompletedBatch(document);
    }

    private void saveCompletedBatch(BatchStore.Batch document) {
        process(() -> batches.complete(document), saved -> {
            activeBatch = saved;
            showFinishedDocument();
            previewBatchPdf(false, 0);
        }, "Não foi possível concluir o documento.");
    }

    private void showFinishedDocument() {
        if (activeBatch == null) { home(); return; }
        List<BatchStore.Page> pages = activeBatch.selectedPages();
        if (pages.isEmpty()) { reviewBatch(); return; }
        showingFinished = true;
        pdfFromDocuments = false;
        backToHome = this::home;
        int count = pages.size();
        screen(activeBatch.title, count == 1 ? "Documento concluído · 1 página"
                : "Documento concluído · " + count + " páginas");
        ImageView cover = new ImageView(this);
        cover.setScaleType(ImageView.ScaleType.FIT_CENTER);
        cover.setBackground(rounded(MINT, 0, 18));
        cover.setContentDescription("Prévia da primeira página");
        cover.setImageDrawable(new ActionIcon(ActionIcon.Kind.PAGE, ACCENT, dp(70)));
        File pdfFile = batchPdfPath(activeBatch, new ScanPdf.Options());
        if (pdfFile.isFile()) loadImage(cover, () -> PdfPreview.render(pdfFile, 0, 960).image);
        cover.setOnClickListener(view -> { if (!busy) previewBatchPdf(false, 0); });
        root.addView(cover, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout pdf = row();
        action(pdf, "Salvar PDF", () -> pickPdf(true));
        iconAction(pdf, "Compartilhar PDF", ActionIcon.Kind.SHARE, () -> exportBatch(null));
        Button share = (Button) pdf.getChildAt(1);
        primary(share);
        share.setCompoundDrawables(new ActionIcon(ActionIcon.Kind.SHARE, Color.WHITE, dp(21)), null, null, null);
        root.addView(pdf);

        LinearLayout edit = row();
        action(edit, "Editar páginas", this::reviewBatch);
        iconAction(edit, "Adicionar páginas", ActionIcon.Kind.CAMERA, this::addBatchPhotos);
        root.addView(edit);

        LinearLayout options = row();
        action(options, "Documentos", this::home);
        action(options, "Ver PDF", () -> previewBatchPdf(false, 0));
        action(options, "Mais opções", this::batchOutputOptions);
        root.addView(options);
    }

    private boolean isBatchPdfOpen() {
        return openDocument != null && !getCacheDir().equals(openDocument.getParentFile());
    }

    private void clearOpenPreview() {
        if (openDocument != null && !isBatchPdfOpen()) openDocument.delete();
        openDocument = null;
        openLibraryFile = null;
        openPdfName = null;
        editedPdf = false;
        pdfCacheSource = null;
        pdfReaderRoot = null;
        pdfPages.evictAll();
        pdfRenders.clear();
    }

    private void returnToFinishedDocument() {
        clearOpenPreview();
        showFinishedDocument();
    }

    private void restoreBatchPdf(boolean fromDocuments, int index) {
        // Set a usable screen while the PDF is reopened from disk.
        if (fromDocuments) {
            BatchStore.Batch batch = activeBatch;
            home();
            activeBatch = batch;
        } else showFinishedDocument();
        previewBatchPdf(fromDocuments, index);
    }

    private void previewBatchPdf(boolean fromDocuments, int index) {
        BatchStore.Batch batch = activeBatch;
        if (batch == null) return;
        int count = batch.selectedPages().size();
        if (count == 0) { reviewBatch(); return; }
        int pageIndex = Math.max(0, Math.min(index, count - 1));
        ScanPdf.Options options = new ScanPdf.Options();
        process(() -> {
            File file = getOrCreateBatchPdf(batch, options);
            return new OpenPdf(file, PdfPreview.render(file, pageIndex, 2400));
        }, result -> {
            clearOpenPreview();
            openDocument = result.file;
            showingFinished = true;
            pdfFromDocuments = fromDocuments;
            reader(pageIndex, result.page);
        }, "Não foi possível abrir o PDF da digitalização.");
    }

    /**
     * Fonte de páginas de um lote para o PDF: carrega cada página renderizada
     * e informa o modelo de recorte dela, para o PDF usar o tamanho daquele
     * modelo. Páginas sem edição usam a folha global das configurações.
     */
    private ScanPdf.PageSource batchPageSource(List<BatchStore.Page> pages, int limit, ScanFilters filter) {
        return new ScanPdf.PageSource() {
            @Override public Bitmap load(int index) throws IOException {
                return readBatchPage(pages.get(index), limit, filter);
            }
            @Override public int format(int index) {
                BatchStore.Edit edit = pages.get(index).edit;
                return edit == null ? 0 : edit.format;
            }
        };
    }

    private File batchPdfPath(BatchStore.Batch batch, ScanPdf.Options options) {
        return new File(batch.directory, options.cacheName(batch.updated));
    }

    private File getOrCreateBatchPdf(BatchStore.Batch batch, ScanPdf.Options options) throws IOException {
        File pdf = batchPdfPath(batch, options);
        if (pdf.isFile() && pdf.length() > 0) return pdf;
        List<BatchStore.Page> pages = batch.selectedPages();
        if (pages.isEmpty()) throw new IOException("Nenhuma página selecionada");
        File temporary = File.createTempFile("scan-", ".tmp", batch.directory);
        try {
            try (OutputStream output = new FileOutputStream(temporary)) {
                ScanPdf.write(output, getCacheDir(), options, pages.size(),
                        batchPageSource(pages, options.limit, options.filter));
            }
            Files.move(temporary.toPath(), pdf.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            batches.removeGeneratedPdfs(batch, pdf);
            return pdf;
        } finally { temporary.delete(); }
    }

    /** Geração do aquecimento do PDF em cache pedida por último; pedidos mais
     * antigos desistem sem trabalhar, para não gerar PDFs com o nome velho. */
    private volatile int pdfWarmGeneration;

    /**
     * Regenera o PDF em cache do lote em segundo plano, sem bloquear a UI e
     * sem avisar o usuário se falhar (o próximo acesso gera de novo, por
     * demanda). Serve para a miniatura da lista já existir quando o usuário
     * voltar à tela inicial depois de editar o lote: cada gravação muda
     * {@code batch.updated} e orfana o PDF em cache anterior. Só o pedido
     * mais recente trabalha; os anteriores desistem na largada.
     */
    private void warmBatchPdfCache(BatchStore.Batch batch) {
        if (batch == null || batch.selectedPages().isEmpty()) return;
        int generation = ++pdfWarmGeneration;
        images.execute(() -> {
            if (generation != pdfWarmGeneration) return;
            try {
                getOrCreateBatchPdf(batch, new ScanPdf.Options());
            } catch (IOException | RuntimeException failure) {
                android.util.Log.w("Folha", "Não foi possível aquecer o PDF em cache", failure);
            }
        });
    }

    private Bitmap batchThumbnail(BatchStore.Page page) throws IOException {
        // A miniatura é sempre a imagem filtrada, como a revisão e o PDF.
        return readBatchPage(page, 176);
    }

    private void editBatchSelection() {
        List<BatchStore.Page> pages = activeBatch.pages;
        boolean[] selection = new boolean[pages.size()];
        for (int i = 0; i < pages.size(); i++) selection[i] = pages.get(i).selected;
        showPageGrid("Fotos que entram no PDF", pages.size(), batchPhotoIndex, i -> batchThumbnail(pages.get(i)),
                null, selection, () -> {
                    List<BatchStore.Page> updated = new ArrayList<>();
                    for (int i = 0; i < pages.size(); i++) {
                        BatchStore.Page page = pages.get(i);
                        updated.add(new BatchStore.Page(page.source, selection[i], page.edit, page.cropUncertain,
                                page.filter, page.brightness, page.contrast, page.detail));
                    }
                    updateBatch(updated);
                }, null);
    }

    /**
     * Grade de páginas/miniaturas. {@code uncertain}, quando não nulo, marca as
     * células de páginas com recorte a conferir (grade de navegação do lote).
     */
    private void showPageGrid(String title, int count, int position, ScanPdf.PageSource thumbnails,
                              java.util.function.IntConsumer jump, boolean[] selection, Runnable confirm,
                              boolean[] uncertain) {
        GridView grid = new GridView(this);
        grid.setNumColumns(3);
        grid.setHorizontalSpacing(dp(5));
        grid.setVerticalSpacing(dp(5));
        grid.setPadding(dp(12), dp(8), dp(12), dp(8));
        grid.setStretchMode(GridView.STRETCH_COLUMN_WIDTH);
        TextView selectionCount = label("", 14, ACCENT);
        selectionCount.setPadding(dp(16), dp(8), dp(16), 0);
        Runnable refreshCount = () -> {
            if (selection == null) return;
            int selected = 0;
            for (boolean included : selection) if (included) selected++;
            selectionCount.setText(selected + " de " + count + " fotos selecionadas");
        };
        LinearLayout panel = column();
        if (selection != null) panel.addView(selectionCount);
        panel.addView(grid, new LinearLayout.LayoutParams(-1, dp(Math.min(390, ((count + 2) / 3) * 135 + 12))));
        AlertDialog.Builder builder = new AlertDialog.Builder(this).setTitle(title).setView(panel)
                .setNegativeButton(selection == null ? "Fechar" : "Cancelar", null);
        if (confirm != null) builder.setPositiveButton("Aplicar seleção", (dialog, which) -> confirm.run());
        AlertDialog dialog = builder.create();
        grid.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return count; }
            @Override public Object getItem(int index) { return index; }
            @Override public long getItemId(int index) { return index; }
            @Override public View getView(int index, View recycled, android.view.ViewGroup parent) {
                LinearLayout cell = recycled == null ? column() : (LinearLayout) recycled;
                if (recycled == null) {
                    ImageView image = new ImageView(MainActivity.this);
                    image.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    cell.addView(image, new LinearLayout.LayoutParams(-1, dp(91)));
                    TextView number = selection == null ? label("", 14, INK) : new CheckBox(MainActivity.this);
                    number.setGravity(Gravity.CENTER);
                    number.setTextColor(INK);
                    cell.addView(number, new LinearLayout.LayoutParams(-1, -2));
                }
                cell.setBackground(rounded(index == position ? MINT : SURFACE, LINE, 10));
                ImageView preview = (ImageView) cell.getChildAt(0);
                TextView number = (TextView) cell.getChildAt(1);
                preview.setImageDrawable(new ActionIcon(ActionIcon.Kind.PAGE, ACCENT, dp(24)));
                Object request = new Object();
                preview.setTag(request);
                images.execute(() -> {
                    Bitmap result;
                    try { result = thumbnails.load(index); }
                    catch (IOException | RuntimeException failure) { return; }
                    runOnUiThread(() -> {
                        if (result == null) return;
                        if (preview.getTag() == request && dialog.isShowing()) preview.setImageBitmap(result);
                        else result.recycle();
                    });
                });
                if (selection != null) {
                    CheckBox check = (CheckBox) number;
                    check.setOnCheckedChangeListener(null);
                    check.setText("Foto " + (index + 1));
                    check.setChecked(selection[index]);
                    check.setOnCheckedChangeListener((view, value) -> {
                        selection[index] = value;
                        refreshCount.run();
                    });
                    preview.setOnClickListener(view -> check.toggle());
                } else {
                    if (uncertain != null && uncertain[index]) {
                        number.setText((index + 1) + " · conferir");
                        cell.setContentDescription("Abrir página " + (index + 1) + " (recorte a conferir)");
                    } else {
                        number.setText(Integer.toString(index + 1));
                        cell.setContentDescription("Abrir página " + (index + 1));
                    }
                    cell.setOnClickListener(view -> { dialog.dismiss(); jump.accept(index); });
                }
                return cell;
            }
        });
        refreshCount.run();
        dialog.show();
        grid.setSelection(position);
    }

    private void addBatchPhotos() {
        new AlertDialog.Builder(this).setTitle("Adicionar fotos").setItems(
                new String[] {"Fotografar em lote", "Importar da galeria"}, (dialog, choice) -> {
                    appendToBatch = true;
                    if (choice == 0) capture(true); else pick();
                }).show();
    }

    private void batchOutputOptions() {
        List<BatchStore.Page> ordered = activeBatch.selectedPages();
        BatchStore.Batch batch = activeBatch;
        String[] options = {"Guardar cópia PDF", "PDF pesquisável", "Ler e copiar texto do lote", "Aplicar filtro à seleção",
                "Montar imagem vertical", "Frente e verso em uma folha A4", "Extrair texto do lote"};
        new AlertDialog.Builder(this).setTitle("Páginas selecionadas").setItems(options, (dialog, choice) -> {
            if (choice == 0) nameDocument("Lote digitalizado", target -> archiveExport(target, ordered.size(),
                    batchPageSource(ordered, Settings.exportLimitPixels(), Settings.defaultFilter()),
                    estimatePdfBytes(ordered)));
            if (choice == 1) {
                ScanPdf.Options pdfOptions = new ScanPdf.Options();
                createToolPdf("Lago-pesquisavel.pdf", output -> {
                    searchableMissingPages = PdfTools.addSearchableText(this,
                            getOrCreateBatchPdf(batch, pdfOptions), output);
                });
            }
            if (choice == 2) process(
                    () -> LocalOcr.readBatch(this, ordered.size(), index -> readBatchPage(ordered.get(index))),
                    text -> showText("Texto do lote", text), "Não foi possível reconhecer o texto do lote.");
            if (choice == 3) chooseBatchFilter();
            if (choice == 4) createOutput("Lago-vertical.jpg", "image/jpeg", output ->
                    ImageExport.vertical(output, ordered.size(), i -> readBatchPage(ordered.get(i), 320),
                            i -> readBatchPage(ordered.get(i), 1280)));
            if (choice == 5) {
                if (ordered.size() != 2) { message("Em Editar páginas, selecione a frente e o verso."); return; }
                createToolPdf("Lago-frente-e-verso.pdf", output -> ImageExport.card(output, i -> readBatchPage(ordered.get(i))));
            }
            if (choice == 6) chooseTextFormat(() -> LocalOcr.readBatch(this, ordered.size(), i -> readBatchPage(ordered.get(i))));
        }).show();
    }

    private void chooseBatchFilter() {
        ScanFilters[] filters = Settings.orderedFilters();
        String[] titles = new String[filters.length];
        for (int i = 0; i < filters.length; i++) titles[i] = filters[i].title;
        new AlertDialog.Builder(this).setTitle("Filtro das fotos selecionadas").setItems(titles, (dialog, index) -> {
            BatchStore.Batch target = activeBatch;
            ScanFilters filter = filters[index];
            process(() -> {
                // 1.55 (P4): relê o lote do disco dentro da tarefa — o
                // filtro é aplicado nas páginas frescas, para não reverter
                // um ✓ gravado no worker no meio com a lista velha.
                BatchStore.Batch fresh = batches.load(target.id());
                List<BatchStore.Page> updated = new ArrayList<>();
                for (BatchStore.Page page : fresh.pages) {
                    // Só o filtro muda: páginas sem edit continuam sem
                    // recorte guardado (o automático é recalculado), e as
                    // editadas mantêm os cantos — trocar o filtro nunca
                    // congela um recorte novo.
                    updated.add(!page.selected ? page : withFilter(page, filter));
                }
                return batches.update(fresh, updated);
            }, saved -> {
                activeBatch = saved;
                reviewBatch();
            }, "Não foi possível aplicar o filtro ao lote.");
        }).show();
    }

    private void updateBatch(List<BatchStore.Page> updated) {
        // P10c: as páginas que saem da lista têm a origem apagada pelo
        // batches.update — esquece o recorte cacheado delas. Reordenar, trocar
        // filtro ou seleção, editar bordas e restaurar o automático NÃO
        // invalidam: a foto-fonte é a mesma e o cache é da detecção, não do Edit.
        java.util.Set<File> kept = new java.util.HashSet<>();
        for (BatchStore.Page page : updated) kept.add(page.source);
        java.util.List<File> removed = new java.util.ArrayList<>();
        if (activeBatch != null) for (BatchStore.Page page : activeBatch.pages) {
            if (!kept.contains(page.source)) removed.add(page.source);
        }
        BatchStore.Batch target = activeBatch;
        if (target == null) return;
        // 1.55 (P4): a gravação passa pelo worker, com o lote relido do
        // disco — antes, era síncrona na UI com a lista da memória e um
        // ✓/filtro gravado no worker no meio era revertido. A intenção do
        // chamador é a ordem, a seleção e a remoção (e a restauração do
        // recorte, que zera o edit); o resto de cada página (filtro,
        // ajustes, edit) vem do disco.
        worker.execute(() -> {
            BatchStore.Batch saved;
            try {
                BatchStore.Batch fresh = batches.load(target.id());
                List<BatchStore.Page> rebased = new ArrayList<>();
                for (BatchStore.Page intended : updated) {
                    BatchStore.Page current = null;
                    for (BatchStore.Page page : fresh.pages) {
                        if (page.source.equals(intended.source)) { current = page; break; }
                    }
                    if (current == null) { rebased.add(intended); continue; }
                    if (intended.edit == null && current.edit != null) {
                        // Restauração do recorte automático: a página do
                        // chamador é a intenção — sem edit.
                        rebased.add(intended);
                    } else {
                        rebased.add(new BatchStore.Page(current.source, intended.selected, current.edit,
                                current.cropUncertain, current.filter,
                                current.brightness, current.contrast, current.detail));
                    }
                }
                saved = batches.update(fresh, rebased);
            } catch (IOException failure) {
                runOnUiThread(() -> message("Não foi possível atualizar o lote."));
                return;
            }
            runOnUiThread(() -> {
                if (activeBatch != null && activeBatch.id().equals(target.id())) activeBatch = saved;
                for (File source : removed) PagePreparation.invalidateCropCache(source);
                // A gravação mudou o updated e orfanou o PDF em cache: aquece o
                // novo em segundo plano para a miniatura da lista já existir.
                warmBatchPdfCache(saved);
                reviewBatch();
            });
        });
    }

    private void batchOptions(int index) {
        BatchStore.Page page = activeBatch.pages.get(index);
        String toggle = page.selected ? "Tirar da seleção" : "Incluir no PDF";
        ArrayList<String> actions = new ArrayList<>();
        actions.add(toggle);
        actions.add("Salvar página em JPEG");
        actions.add("Compartilhar esta página");
        actions.add("Dividir página de livro");
        if (activeBatch.pages.size() > 1) actions.add("Remover página");
        if (index > 0) actions.add("Mover para antes");
        if (index + 1 < activeBatch.pages.size()) actions.add("Mover para depois");
        if (page.edit != null) actions.add("Restaurar foto original");
        new AlertDialog.Builder(this).setTitle("Foto " + (index + 1))
                .setItems(actions.toArray(new String[0]), (dialog, action) -> {
                    List<BatchStore.Page> updated = new ArrayList<>(activeBatch.pages);
                    switch (actions.get(action)) {
                        case "Salvar página em JPEG": exportJpeg(() -> readBatchPage(page)); return;
                        case "Compartilhar esta página":
                            String filename = "Folha-pagina-" + UUID.randomUUID() + ".pdf";
                            export(ScanFiles.uri(filename), ScanFiles.temporary(this, filename), 1,
                                    batchPageSource(Collections.singletonList(page),
                                            Settings.exportLimitPixels(), Settings.defaultFilter()),
                                    page.source.length());
                            return;
                        case "Dividir página de livro": splitBook(index); return;
                        case "Remover página":
                            new AlertDialog.Builder(this).setMessage("Remover esta página do documento?")
                                    .setNegativeButton("Cancelar", null).setPositiveButton("Remover", (confirm, button) -> {
                                        updated.remove(index);
                                        updateBatch(updated);
                                    }).show();
                            return;
                        case "Mover para antes": Collections.swap(updated, index, index - 1); break;
                        case "Mover para depois": Collections.swap(updated, index, index + 1); break;
                        case "Restaurar foto original":
                            // Volta ao recorte automático (recalculado), com a
                            // marca de incerto quando for o caso — em vez de
                            // deixar a página sem edit e sem marca.
                            restoreAutomaticCrop(index, page);
                            return;
                        default: updated.set(index, new BatchStore.Page(page.source, !page.selected, page.edit,
                                page.cropUncertain, page.filter,
                                page.brightness, page.contrast, page.detail));
                    }
                    updateBatch(updated);
                }).show();
    }

    /**
     * Restaura o recorte automático de uma página ("Restaurar foto original"):
     * como na 1.37, a página volta a ficar sem recorte guardado (edit == null)
     * e o recorte é recalculado por readBatchPage() a cada renderização, em
     * alta resolução e com refinamento — em vez de congelar os cantos
     * detectados a 480 px num Edit guardado, como a 1.38 fazia. A detecção a
     * 480 px aqui serve só para manter a marca "Recorte a conferir".
     */
    private void restoreAutomaticCrop(int index, BatchStore.Page page) {
        BatchStore.Batch target = activeBatch;
        process(() -> {
            Bitmap image = PagePreparation.decodeBitmap(ImageDecoder.createSource(page.source), 480);
            try {
                // Só a marca de incerto: os cantos desta imagem de 480 px
                // NÃO são guardados (ver o comentário acima). O filtro da
                // página é mantido: restaurar a foto original não reseta o filtro.
                // Os ajustes do Realce avançado também são mantidos (1.52).
                return new BatchStore.Page(page.source, page.selected, null,
                        !PagePreparation.inspectCrop(image).reliable, page.filter,
                        page.brightness, page.contrast, page.detail);
            } finally { image.recycle(); }
        }, restored -> {
            if (activeBatch != target) return;
            List<BatchStore.Page> updated = new ArrayList<>(activeBatch.pages);
            if (index < 0 || index >= updated.size()
                    || !updated.get(index).source.equals(page.source)) return;
            updated.set(index, restored);
            updateBatch(updated);
        }, "Não foi possível restaurar a foto original.");
    }

    private void splitBook(int index) { splitBook(index, null, null); }

    /**
     * Abre o diálogo de divisão da página. {@code divided} roda após a divisão ser
     * salva; {@code cancelled} roda quando o usuário desiste — nesse caso a foto
     * original permanece no lote como página única.
     */
    private void splitBook(int index, Runnable divided, Runnable cancelled) {
        BatchStore.Batch target = activeBatch;
        BatchStore.Page page = target.pages.get(index);
        process(() -> {
            Bitmap source = PagePreparation.decodeBitmap(ImageDecoder.createSource(page.source), 1400);
            try {
                BatchStore.Edit edit = page.edit == null
                        ? CropView.automaticEdit(PagePreparation.inspectCrop(source).corners, Settings.defaultFilter()) : page.edit;
                BatchStore.Edit neutral = new BatchStore.Edit(edit.corners, edit.turns, ScanFilters.ORIGINAL, edit.curve, 0, edit.edgeBends);
                // Neutro auditado (1.54): a dobra do livro é estimada sobre
                // a luminância crua — Brilho/Contraste/Detalhe da sessão
                // enviesariam a detecção da dobra.
                Bitmap flat = CropView.renderEdit(source, neutral, 520);
                float[] fold = BookAnalysis.fold(bitmapPixels(flat), flat.getWidth(), flat.getHeight());
                return new BookSplitPreview(edit, flat, fold);
            } finally { source.recycle(); }
        }, preview -> showBookSplit(target, index, preview, divided, cancelled), "Não foi possível preparar a divisão.", cancelled);
    }

    private static final class BookSplitPreview {
        final BatchStore.Edit edit;
        final Bitmap image;
        final float[] fold;

        BookSplitPreview(BatchStore.Edit edit, Bitmap image, float[] fold) {
            this.edit = edit;
            this.image = image;
            this.fold = fold;
        }
    }

    private void showBookSplit(BatchStore.Batch target, int index, BookSplitPreview preview,
                               Runnable divided, Runnable cancelled) {
        float[] fold = preview.fold == null ? new float[]{.5f, .5f} : preview.fold;
        LinearLayout panel = column();
        panel.setPadding(dp(16), 0, dp(16), dp(8));
        ImageView image = new ImageView(this) {
            private final Paint marker = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(Canvas canvas) {
                super.onDraw(canvas);
                if (getDrawable() == null) return;
                android.graphics.Rect bounds = getDrawable().getBounds();
                float[] line = {bounds.width() * fold[0], 0, bounds.width() * fold[1], bounds.height()};
                getImageMatrix().mapPoints(line);
                marker.setColor(ACCENT);
                marker.setStrokeWidth(dp(3));
                canvas.drawLine(line[0], line[1], line[2], line[3], marker);
            }
        };
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setImageBitmap(preview.image);
        panel.addView(image, new LinearLayout.LayoutParams(-1, dp(200)));
        for (int i = 0; i < 2; i++) {
            int end = i;
            panel.addView(label(i == 0 ? "Topo da dobra" : "Base da dobra", 14, INK));
            SeekBar position = new SeekBar(this);
            position.setMax(70);
            position.setProgress(Math.round(fold[i] * 100) - 15);
            position.setContentDescription(i == 0 ? "Topo da dobra" : "Base da dobra");
            position.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                public void onStartTrackingTouch(SeekBar bar) {}
                public void onStopTrackingTouch(SeekBar bar) {}
                public void onProgressChanged(SeekBar bar, int value, boolean user) {
                    fold[end] = (15 + value) / 100f;
                    image.invalidate();
                }
            });
            panel.addView(position);
        }
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Dividir páginas do livro")
                .setMessage(preview.fold == null ? "Ajuste a linha sobre a dobra do livro."
                        : "Confira a dobra sugerida. Você pode ajustar as duas pontas.")
                .setView(panel).setNegativeButton("Cancelar", (choice, which) -> {
                    if (cancelled != null) cancelled.run();
                })
                .setOnCancelListener(cancelledDialog -> { if (cancelled != null) cancelled.run(); })
                .setPositiveButton("Dividir", (choice, which) -> finishBookSplit(target, index, preview.edit, fold.clone(), divided))
                .create();
        dialog.setOnDismissListener(dismissed -> {
            image.setImageDrawable(null);
            preview.image.recycle();
        });
        dialog.show();
    }

    private void finishBookSplit(BatchStore.Batch target, int index, BatchStore.Edit edit, float[] fold) {
        finishBookSplit(target, index, edit, fold, null);
    }

    private void finishBookSplit(BatchStore.Batch target, int index, BatchStore.Edit edit, float[] fold,
                                 Runnable divided) {
        process(() -> {
            // 1.55 (P4): relê o lote do disco dentro da tarefa — a divisão
            // usa a página fresca e as demais páginas frescas, para não
            // reverter uma gravação concorrente com a lista velha da memória.
            BatchStore.Batch fresh = batches.load(target.id());
            BatchStore.Page page = fresh.pages.get(index);
            float[] p = edit.corners;
            float[] midpoints = {fold[0], 0, fold[1], 1};
            edit.curve.bend(midpoints);
            Matrix projection = new Matrix();
            if (!projection.setPolyToPoly(new float[] {0,0,1,0,1,1,0,1}, 0, p, 0, 4))
                throw new IOException("Recorte inválido");
            projection.mapPoints(midpoints);
            for (int i = 0; i < midpoints.length; i++) midpoints[i] = Math.max(0, Math.min(1, midpoints[i]));
            float[][] halves = BookSplit.sides(p, midpoints);
            float[] left = halves[0], right = halves[1];
            if (!PageGeometry.validCrop(left) || !PageGeometry.validCrop(right)) throw new IOException("Dobra fora da página");
            Bitmap source = PagePreparation.decodeBitmap(ImageDecoder.createSource(page.source), 960);
            try {
                List<BatchStore.Page> pages = new ArrayList<>(fresh.pages);
                pages.set(index, bookSide(page, source, edit, left));
                pages.add(index + 1, bookSide(page, source, edit, right));
                return batches.update(fresh, pages);
            } finally { source.recycle(); }
        }, saved -> {
            activeBatch = saved;
            reviewBatchAt(index);
            if (divided != null) divided.run();
        }, "Não foi possível dividir as páginas.");
    }

    private BatchStore.Page bookSide(BatchStore.Page page, Bitmap source, BatchStore.Edit edit, float[] corners) {
        BatchStore.Edit unfiltered = new BatchStore.Edit(corners, edit.turns, ScanFilters.ORIGINAL);
        BookCurve curve = estimateBookCurve(source, unfiltered);
        // O filtro efetivo da página prevalece: o edit guardado fica
        // sincronizado com page.filter, sem divergência. Os ajustes do
        // Realce avançado valem para os dois lados da divisão (1.52).
        ScanFilters filter = page.filter != null ? page.filter : edit.filter;
        return new BatchStore.Page(page.source, page.selected,
                new BatchStore.Edit(corners, edit.turns, filter, curve), page.cropUncertain, page.filter,
                page.brightness, page.contrast, page.detail);
    }

    private BookCurve estimateBookCurve(Bitmap source, BatchStore.Edit edit) {
        BatchStore.Edit flat = new BatchStore.Edit(edit.corners, edit.turns, ScanFilters.ORIGINAL, BookCurve.FLAT, 0, edit.edgeBends);
        // Neutro auditado (1.54): a curvatura é estimada sobre a
        // luminância crua, como a dobra em splitBook — os ajustes da
        // sessão enviesariam a estimativa.
        Bitmap sample = CropView.renderEdit(source, flat, 410);
        try { return BookAnalysis.curve(bitmapPixels(sample), sample.getWidth(), sample.getHeight()); }
        finally { sample.recycle(); }
    }

    private static int[] bitmapPixels(Bitmap image) {
        int width = image.getWidth(), height = image.getHeight();
        int[] pixels = new int[width * height];
        image.getPixels(pixels, 0, width, 0, 0, width, height);
        return pixels;
    }

    private void editBatchPage(int index) { editBatchPage(index, () -> reviewBatchAt(index)); }

    private void editBatchPage(int index, Runnable finish) {
        BatchStore.Batch batch = activeBatch;
        BatchStore.Page original = batch.pages.get(index);
        // Guarda de duplo toque no "Salvar ajuste" (1.55, P4): o save agora
        // é assíncrono no worker e um segundo toque enfileiraria outro save.
        final boolean[] saving = new boolean[1];
        process(() -> PagePreparation.preparePage(PagePreparation.decodeForCrop(ImageDecoder.createSource(original.source),
                        Settings.exportLimitPixels()), true, original.edit),
                page -> editor(page, finish, "Voltar", "Salvar ajuste", original.edit, edit -> {
                    // 1.55 (P4): o save passa pelo worker single-thread, com
                    // o lote relido do disco — antes, era síncrono na UI com
                    // o lote da memória e um ✓ da revisão gravado no worker
                    // no meio era revertido. O worker serializa este save
                    // com as demais gravações na ordem de envio. Os ajustes
                    // valem os do Edit (1.55, P1): a prévia carrega os
                    // valores atuais e o ✓ também os atualiza nela. O
                    // guarda evita dois saves com um duplo toque no botão.
                    if (saving[0]) return;
                    saving[0] = true;
                    BatchStore.Batch current = activeBatch != null && activeBatch.id().equals(batch.id())
                            ? activeBatch : batch;
                    worker.execute(() -> {
                        BatchStore.Batch saved;
                        try {
                            saved = batches.editPage(batches.load(current.id()), index, edit);
                        } catch (IOException failure) {
                            runOnUiThread(() -> {
                                saving[0] = false;
                                message("Não foi possível salvar o ajuste.");
                            });
                            return;
                        }
                        runOnUiThread(() -> {
                            activeBatch = saved;
                            // A gravação mudou o updated e orfanou o PDF em cache:
                            // aquece o novo em segundo plano para a miniatura da
                            // lista já existir.
                            warmBatchPdfCache(saved);
                            finish.run();
                        });
                    });
                }, false, original.brightness, original.contrast, original.detail,
                (brightness, contrast, detail) -> {
                    // ✓ do painel no editor (1.55, F10): applier no-op, como
                    // na foto única e na importada — semântica única: o ✓
                    // confirma os valores NA SESSÃO (a prévia já os mostra)
                    // e só o "Salvar ajuste" persiste, via o Edit (1.55,
                    // P1: o save envolve o snapshot com os valores da
                    // prévia). Antes, no lote o ✓ persistia na Page na hora
                    // e cancelar o editor depois do ✓ mantinha os ajustes,
                    // enquanto na foto única/importada cancelar descartava
                    // tudo — o ✓ significava coisas diferentes. Isso também
                    // resolve o F8: o ✓ do editor não grava mais batch.json
                    // em lugar nenhum (a gravação da revisão continua no
                    // worker, ver applyReviewAdjustments).
                }), "Não foi possível abrir esta página.");
    }

    private PagePreparation.PageImage decodePage(Uri uri) throws IOException {
        ImageDecoder.Source source = ImageDecoder.createSource(getContentResolver(), uri);
        Bitmap image = PagePreparation.decodeForCrop(source, Settings.exportLimitPixels());
        // Recorte Automático (0, proporção medida): o formato escolhido na
        // câmera/Ajustes vale só para a folha do PDF (1.39).
        return PagePreparation.preparePage(image, true, null);
    }


    private void editor(PagePreparation.PageImage page, Runnable cancel, String cancelLabel, String saveLabel,
                        BatchStore.Edit previous, java.util.function.Consumer<BatchStore.Edit> saveEdit,
                        boolean imported) {
        editor(page, cancel, cancelLabel, saveLabel, previous, saveEdit, imported, 50, 50, 50, null);
    }

    /**
     * Como {@link #editor(PagePreparation.PageImage, Runnable, String, String, BatchStore.Edit, java.util.function.Consumer, boolean)},
     * com os ajustes da página (1.52: só Realce avançado; 1.53: todos os
     * filtros) e o destino do ✓ do painel. {@code applyAdjustments} nulo =
     * sem painel (nenhum chamador o deixa nulo desde a 1.54: a foto única
     * e a importada passam um applier no-op — os valores vivem no
     * EditorPreview até o save, que os grava no Edit, e o applier só existe
     * para o host existir e o painel abrir). Semântica única do ✓ no editor
     * (1.55, F10): o ✓ confirma os valores NA SESSÃO — a prévia passa a
     * mostrá-los — e só o botão de salvar persiste, via o Edit (1.55, P1);
     * cancelar o editor descarta tudo, no lote, na foto única e na
     * importada. Antes, no lote o ✓ persistia na Page na hora e o cancelar
     * depois do ✓ mantinha os ajustes, enquanto nos outros dois casos
     * descartava. O ✓ da REVISÃO continua persistindo na hora (ali não há
     * botão de salvar: o ✓ é o save). A pendência da 1.53 (guardar os
     * ajustes no Edit da foto avulsa sem criar duas fontes de verdade) foi
     * resolvida na 1.54 pelo Edit com ajustes: o save envolve o snapshot
     * com os valores da prévia e cada caminho de renderização lê uma só
     * fonte (ver readBatchPage e applyImportedPage).
     */
    private void editor(PagePreparation.PageImage page, Runnable cancel, String cancelLabel, String saveLabel,
                        BatchStore.Edit previous, java.util.function.Consumer<BatchStore.Edit> saveEdit,
                        boolean imported, int brightness, int contrast, int detail,
                        AdjustmentsApplier applyAdjustments) {
        backToHome = cancel;
        String hint = imported ? "O ajuste vira uma imagem na página editada da cópia."
                : previous == null && !PageGeometry.validCrop(page.corners)
                ? "Marque os quatro cantos da folha."
                : previous == null && !page.reliable
                    ? "Confira os cantos. Uma ou mais bordas estão pouco visíveis."
                    : "Ajuste os cantos, o meio de uma borda, ou toque em um filtro para conferir.";
        screen("Editar página", hint);
        CropView crop = new CropView(this, page.image, page.corners);
        if (previous != null) crop.restore(previous);
        crop.setBackgroundColor(0xff141518); // grafite, na cor do tema escuro
        EditorPreview preview = new EditorPreview(crop, page.image);
        preview.setAdjustments(brightness, contrast, detail);
        root.addView(preview, new LinearLayout.LayoutParams(-1, 0, 1));
        // Host do painel no editor (1.53: todos os filtros; 1.54: também
        // na foto única e na importada): a prévia é a do EditorPreview e
        // o ✓ só confirma os valores na sessão (1.55, F10: o applier é
        // no-op nos três casos e só o salvar persiste, via o Edit) — o
        // host existe para o painel abrir. Sem applier, host nulo = sem painel.
        // A tira vive num suporte (1.55, F3) para o ✓ do painel poder
        // reconstruí-la no mesmo lugar depois de confirmar os ajustes.
        // Declarado antes do host: o apply() dele usa o suporte.
        final View[] stripHolder = new View[1];
        AdjustmentsHost host = applyAdjustments == null ? null : new AdjustmentsHost() {
            private boolean wasShowing;
            private boolean wasOriginalShown;
            @Override public int initialBrightness() { return preview.adjustmentBrightness(); }
            @Override public int initialContrast() { return preview.adjustmentContrast(); }
            @Override public int initialDetail() { return preview.adjustmentDetail(); }
            @Override public void panelOpened() {
                wasShowing = preview.showing;
                wasOriginalShown = preview.originalShown;
            }
            @Override public void preview(int b, int c, int d) {
                preview.setAdjustments(b, c, d);
                preview.show(false);
            }
            @Override public void cancel(int b, int c, int d) {
                preview.setAdjustments(b, c, d);
                // O painel abriu por cima do editor: voltar a mostrar o que
                // estava na tela antes dele — a prévia ou os cantos. O estado
                // "Ver original" também volta (1.55, F6): antes, o ✕ sempre
                // voltava para a prévia filtrada.
                if (wasShowing) preview.show(wasOriginalShown); else preview.showCorners();
            }
            @Override public void apply(int b, int c, int d) {
                preview.setAdjustments(b, c, d);
                applyAdjustments.apply(b, c, d);
                // A prévia ao vivo já mostra estes valores; sem re-render.
                // 1.55 (F3): as miniaturas da tira foram montadas com os
                // ajustes antigos — reconstruir a tira no lugar para
                // refletir os valores confirmados (as cópias próprias da
                // tira antiga são recicladas ao sair da tela).
                if (stripHolder[0] != null) {
                    int at = root.indexOfChild(stripHolder[0]);
                    if (at >= 0) {
                        root.removeViewAt(at);
                        stripHolder[0] = filterStrip(page, crop, crop.currentFilter(), preview, this);
                        root.addView(stripHolder[0], at);
                    }
                }
            }
        };
        stripHolder[0] = filterStrip(page, crop, previous == null ? Settings.defaultFilter() : previous.filter, preview, host);
        root.addView(stripHolder[0]);
        LinearLayout edit = row();
        tool(edit, "Girar", ActionIcon.Kind.ROTATE, () -> {
            crop.rotate();
            if (preview.showing) preview.show(false);
        });
        tool(edit, "Recorte", ActionIcon.Kind.CROP, () -> {
            preview.showCorners();
            new AlertDialog.Builder(this).setTitle("Recorte e perspectiva")
                    .setItems(new String[]{"Ajustar cantos", "Detectar bordas", "Usar a foto inteira",
                            "Curvatura de livro", "Formato do papel", "Sugerir correção de curvatura"}, (dialog, which) -> {
                        switch (which) {
                            case 1: if (!crop.autoCrop()) message("Marque os quatro cantos manualmente."); break;
                            case 2: crop.reset(); break;
                            case 3: adjustCurve(crop); break;
                            case 4:
                                new AlertDialog.Builder(this).setTitle("Formato do papel")
                                        .setSingleChoiceItems(DocumentFormat.cropOptionLabels(),
                                                DocumentFormat.cropOptionIndex(crop.format()), (picker, choice) -> {
                                            crop.setFormat(DocumentFormat.cropOptionCodes()[choice]);
                                            picker.dismiss();
                                        }).setNegativeButton("Cancelar", null).show();
                                break;
                            case 5:
                                BatchStore.Edit current = crop.snapshot();
                                process(() -> estimateBookCurve(page.image, current), curve -> {
                                    if (!curve.curved()) {
                                        message("A curvatura não pôde ser estimada. Use o ajuste manual.");
                                        return;
                                    }
                                    crop.setCurve(curve);
                                    preview.show(false);
                                }, "Não foi possível estimar a curvatura.");
                                break;
                            default: break;
                        }
                    }).show();
        });
        tool(edit, "Texto", ActionIcon.Kind.TEXT, () -> new AlertDialog.Builder(this).setTitle("Ler página")
                .setItems(new String[]{"Reconhecer texto (OCR)", "Ler QR ou código de barras"}, (d, which) -> {
                    // OCR com filtro + ajustes da sessão (1.53): a mesma
                    // imagem que o PDF vai conter. Com 50/50/50 é o
                    // render() da 1.52.
                    if (which == 0) process(() -> recognize(crop.render(preview.adjustmentBrightness(),
                            preview.adjustmentContrast(), preview.adjustmentDetail())), this::showText, "Não foi possível reconhecer o texto.");
                    else process(() -> Codes.read(page.image), text -> showText("Conteúdo do código", text),
                            "Nenhum código legível na foto.");
                }).show());
        tool(edit, "Prévia", ActionIcon.Kind.PHOTO, () -> {
            if (preview.showing) preview.showCorners();
            else preview.show(false);
        });
        root.addView(edit);

        LinearLayout confirm = row();
        action(confirm, cancelLabel, cancel);
        action(confirm, "Ver original", () -> preview.show(!preview.originalShown));
        preview.compare = (Button) confirm.getChildAt(1);
        action(confirm, saveLabel, () -> {
            // Ajustes da prévia no Edit salvo (1.54): uma única fonte —
            // o Edit carrega os valores da sessão e nenhum caminho soma
            // ajustes depois. No lote, o editPage usa os do Edit (1.55,
            // P1): são estes mesmos valores, vindos da mesma prévia —
            // mover os sliders e salvar sem ✓ não os perde mais; na foto
            // única, o createSingle transfere os do Edit para a Page; na
            // importada, o applyImportedPage renderiza com os do Edit. Com
            // 50/50/50 é o snapshot da 1.53. O wrap cobre os dois destinos
            // abaixo ("Salvar assim" e o save direto).
            BatchStore.Edit adjusted = crop.snapshot().withAdjustments(
                    preview.adjustmentBrightness(), preview.adjustmentContrast(), preview.adjustmentDetail());
            if (!imported && previous == null && !page.reliable && !crop.cropAdjusted()) {
                new AlertDialog.Builder(this).setTitle("Conferir recorte")
                        .setMessage("As bordas não ficaram claras. Confira os cantos antes de salvar.")
                        .setNegativeButton("Revisar cantos", (dialog, which) -> preview.showCorners())
                        .setPositiveButton("Salvar assim", (dialog, which) -> saveEdit.accept(adjusted)).show();
                return;
            }
            saveEdit.accept(adjusted);
        });
        primary((Button) confirm.getChildAt(2));
        root.addView(confirm);
    }

    private final class EditorPreview extends FrameLayout {
        private final CropView crop;
        private final Bitmap source;
        private final ImageView image;
        private final ProgressBar progress;
        private Bitmap displayed;
        private int generation;
        private Future<?> rendering;
        private boolean showing, originalShown;
        private Button compare;
        /** Ajustes do painel nesta sessão de edição (1.53: todos os filtros). */
        private int brightness = 50, contrast = 50, detail = 50;

        void setAdjustments(int brightness, int contrast, int detail) {
            this.brightness = brightness;
            this.contrast = contrast;
            this.detail = detail;
        }

        int adjustmentBrightness() { return brightness; }
        int adjustmentContrast() { return contrast; }
        int adjustmentDetail() { return detail; }

        EditorPreview(CropView crop, Bitmap source) {
            super(MainActivity.this);
            this.crop = crop;
            this.source = source;
            addView(crop, new FrameLayout.LayoutParams(-1, -1));
            image = new ImageView(MainActivity.this);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            image.setBackgroundColor(PLATE);
            image.setVisibility(View.GONE);
            addView(image, new FrameLayout.LayoutParams(-1, -1));
            progress = new ProgressBar(MainActivity.this);
            progress.setVisibility(View.GONE);
            addView(progress, new FrameLayout.LayoutParams(dp(28), dp(28), Gravity.CENTER));
        }

        void show(boolean original) {
            BatchStore.Edit current = crop.snapshot();
            // "Ver original" (1.53): renderiza com o filtro ORIGINAL e
            // ajustes 50/50/50 — sem filtro E sem ajustes — e o caminho é
            // o mesmo da prévia filtrada (CropView.renderEdit com o
            // filtro e os ajustes), sem swap nem segundo processamento:
            // o filtro processa primeiro e a etapa de ajuste roda uma só
            // vez sobre o resultado. Com 50/50/50 é o caminho da 1.52.
            BatchStore.Edit snapshot = original
                    ? new BatchStore.Edit(current.corners, current.turns, ScanFilters.ORIGINAL,
                            current.curve, current.format, current.edgeBends)
                    : current;
            originalShown = original;
            showing = true;
            if (compare != null) compare.setText(original ? "Ver filtro" : "Ver original");
            int request = ++generation;
            if (rendering != null) rendering.cancel(false);
            progress.setVisibility(View.VISIBLE);
            // Os ajustes são capturados AQUI, na thread de UI, antes de
            // despachar (1.55, F9): antes, eram lidos dentro da thread de
            // imagens e um arrastar de slider podia ver o valor anterior
            // ao último movimento — dois renders pesados em paralelo, com
            // o guarda de geração descartando o defasado depois do trabalho
            // já feito. O snapshot acima já era capturado antes; agora os
            // ajustes também são.
            int showBrightness = original ? 50 : brightness;
            int showContrast = original ? 50 : contrast;
            int showDetail = original ? 50 : detail;
            rendering = images.submit(() -> {
                Bitmap result;
                try {
                    result = CropView.renderEdit(source, snapshot, 1350,
                            showBrightness, showContrast, showDetail);
                } catch (RuntimeException error) { result = null; }
                Bitmap rendered = result;
                runOnUiThread(() -> {
                    if (!isAttachedToWindow() || generation != request) {
                        if (rendered != null) rendered.recycle();
                        return;
                    }
                    progress.setVisibility(View.GONE);
                    if (rendered == null) {
                        showCorners();
                        message("Não foi possível gerar a prévia.");
                        return;
                    }
                    Bitmap old = displayed;
                    displayed = rendered;
                    image.setImageBitmap(rendered);
                    image.setContentDescription(original ? "Original recortado" : "Prévia com " + current.filter.title);
                    image.setVisibility(View.VISIBLE);
                    crop.setVisibility(View.INVISIBLE);
                    if (old != null) old.recycle();
                });
            });
        }

        void showCorners() {
            generation++;
            if (rendering != null) rendering.cancel(false);
            showing = false;
            originalShown = false;
            if (compare != null) compare.setText("Ver original");
            progress.setVisibility(View.GONE);
            image.setVisibility(View.GONE);
            image.setImageDrawable(null);
            crop.setVisibility(View.VISIBLE);
            if (displayed != null) {
                displayed.recycle();
                displayed = null;
            }
        }

        @Override protected void onDetachedFromWindow() {
            showCorners();
            super.onDetachedFromWindow();
        }
    }

    private void adjustCurve(CropView crop) {
        BookCurve previous = crop.curve();
        LinearLayout panel = column();
        boolean vertical = previous.vertical;
        panel.setPadding(dp(18), dp(10), dp(18), dp(10));
        SeekBar first = new SeekBar(this), second = new SeekBar(this);
        panel.addView(label(vertical ? "Borda esquerda" : "Borda superior", 15, INK));
        panel.addView(first);
        panel.addView(label(vertical ? "Borda direita" : "Borda inferior", 15, INK));
        panel.addView(second);
        first.setMax(44); second.setMax(44);
        first.setProgress(22 + Math.round(100*previous.start));
        second.setProgress(22 + Math.round(100*previous.end));
        SeekBar.OnSeekBarChangeListener change = new SeekBar.OnSeekBarChangeListener() {
            public void onStartTrackingTouch(SeekBar bar) {}
            public void onStopTrackingTouch(SeekBar bar) {}
            public void onProgressChanged(SeekBar bar, int value, boolean user) {
                crop.setCurve(new BookCurve(vertical, (first.getProgress()-22)/100f, (second.getProgress()-22)/100f));
            }
        };
        first.setOnSeekBarChangeListener(change); second.setOnSeekBarChangeListener(change);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Curvatura de livro")
                .setView(panel).setPositiveButton("Aplicar", null)
                .setNegativeButton("Cancelar", (d, which) -> crop.setCurve(previous))
                .setNeutralButton("Zerar", (d, which) -> crop.setCurve(BookCurve.FLAT)).create();
        dialog.setOnCancelListener(d -> crop.setCurve(previous));
        dialog.show();
        if (dialog.getWindow() != null) dialog.getWindow().setGravity(Gravity.BOTTOM);
    }

    private View filterStrip(PagePreparation.PageImage page, CropView crop, ScanFilters selected, EditorPreview preview,
                           AdjustmentsHost host) {
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setContentDescription("Filtros de imagem");
        LinearLayout cards = row();
        scroll.addView(cards);
        DoubleTapDetector doubleTap = new DoubleTapDetector();
        for (ScanFilters filter : Settings.orderedFilters()) {
            LinearLayout card = column();
            card.setGravity(Gravity.CENTER);
            card.setPadding(dp(5), dp(6), dp(5), dp(6));
            card.setContentDescription(filter == ScanFilters.CLEAN ? "Papel limpo em cores" : filter.title);
            ImageView thumbnail = new ImageView(this);
            // Ajustes da página (1.53: todos os filtros; 1.52: só o Realce
            // avançado): a sobrecarga com ajustes devolve uma cópia nova
            // quando os valores diferem de 50/50/50 — o chamador é dono
            // dela e a recicla quando o cartão sai da tela; as prévias
            // cacheadas pertencem ao PageImage e não são tocadas. Nos
            // filtros de matriz com ajustes, a matriz vem assada na
            // cópia (ver PagePreparation.adaptivePreview) — por isso o
            // setColorFilter só roda quando não há prévia própria, para
            // a matriz não ser aplicada duas vezes.
            Bitmap cached = page.adaptivePreview(filter);
            Bitmap adaptive = host != null
                    ? page.adaptivePreview(filter, preview.adjustmentBrightness(),
                            preview.adjustmentContrast(), preview.adjustmentDetail())
                    : cached;
            thumbnail.setImageBitmap(adaptive == null ? page.preview : adaptive);
            if (adaptive == null) thumbnail.setColorFilter(filter.colorFilter());
            if (adaptive != null && adaptive != cached) {
                Bitmap owned = adaptive;
                thumbnail.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
                    public void onViewAttachedToWindow(View view) {}
                    public void onViewDetachedFromWindow(View view) { owned.recycle(); }
                });
            }
            thumbnail.setScaleType(ImageView.ScaleType.CENTER_CROP);
            card.addView(thumbnail, new LinearLayout.LayoutParams(-1, dp(46)));
            TextView caption = label(filter.title, 12, INK);
            caption.setGravity(Gravity.CENTER);
            caption.setMaxLines(2);
            caption.setMinHeight(dp(34));
            card.addView(caption, new LinearLayout.LayoutParams(-1, -2));
            LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(dp(84), -2);
            size.setMargins(0, dp(6), dp(7), 0);
            cards.addView(card, size);
            card.setOnClickListener(view -> {
                if (busy) return;
                if (doubleTap.tapped(filter)) {
                    // Segundo toque em ~500 ms no MESMO filtro: não
                    // re-seleciona; abre o painel de ajuste desse filtro
                    // (1.53: todos os filtros; 1.54: também na foto única
                    // e na importada, com applier no-op — o host existe
                    // sempre que há applier).
                    if (host != null) {
                        showAdjustmentsPanel(host, filter, doubleTap);
                    }
                    return;
                }
                crop.filter(filter);
                for (int index = 0; index < cards.getChildCount(); index++) {
                    indicateFilter(cards.getChildAt(index), cards.getChildAt(index) == card);
                }
                preview.show(false);
            });
            indicateFilter(card, filter == selected);
        }
        crop.filter(selected);
        return scroll;
    }

    private void indicateFilter(View card, boolean selected) {
        android.graphics.drawable.GradientDrawable background = new android.graphics.drawable.GradientDrawable();
        background.setColor(selected ? MINT : SURFACE);
        background.setCornerRadius(dp(12));
        background.setStroke(dp(selected ? 2 : 1), selected ? ACCENT : LINE);
        card.setBackground(background);
        card.setSelected(selected);
    }

    @Override public void onBackPressed() {
        if (busy) return;
        if (backToHome != null) backToHome.run(); else super.onBackPressed();
    }

    private void shareOpenPdf() {
        File source = openDocument;
        if (source == null) return;
        String title = isBatchPdfOpen() && activeBatch != null ? activeBatch.title : openPdfName;
        shareExisting(source, title);
    }

    private void shareExisting(File source) { shareExisting(source, null); }

    private void shareExisting(File source, String title) {
        String name = "Folha-documento-" + UUID.randomUUID() + ".pdf";
        File copy = ScanFiles.temporary(this, name);
        Uri uri = title == null ? ScanFiles.uri(name) : ScanFiles.namedPdf(name, pdfFilename(title));
        process(() -> Files.copy(source.toPath(), copy.toPath()), result -> sendPdf(uri),
                "Não foi possível preparar o PDF para compartilhar.");
    }

    private void sharePdf(File[] snapshot, String kind) {
        String filename = "Folha-" + kind + "-" + UUID.randomUUID() + ".pdf";
        export(ScanFiles.uri(filename), ScanFiles.temporary(this, filename), snapshot);
    }

    /**
     * Gera o PDF pesquisável (OCR) a partir das imagens de origem.
     * Verifica o espaço ANTES de começar, como as outras exportações:
     * o PDF intermediário e o resultado são escritos no cache, e a
     * estimativa é o teto conservador da soma das imagens de origem
     * (a camada de texto do OCR acrescenta pouquíssimo a esse total).
     * O pico é o intermediário + o resultado (1.55, E8): antes, a
     * checagem contava só um PDF e o pico real era ~2× o intermediário
     * — o disco podia encher no meio da geração. Sem espaço para os
     * dois, mostra "Espaço insuficiente…" e não inicia nada.
     */
    private void createSearchable(int count, ScanPdf.PageSource source, long estimatedBytes) {
        if (count == 0) return;
        long needed = estimatedBytes > Long.MAX_VALUE / 2 ? Long.MAX_VALUE : estimatedBytes * 2;
        if (!checkSpace(getCacheDir(), needed)) return;
        ScanPdf.Options options = new ScanPdf.Options();
        createToolPdf("Lago-pesquisavel.pdf", output -> {
            File scan = File.createTempFile("ocr-source-", ".pdf", getCacheDir());
            try {
                try (OutputStream stream = new FileOutputStream(scan)) {
                    ScanPdf.write(stream, getCacheDir(), options, count, source);
                }
                searchableMissingPages = PdfTools.addSearchableText(this, scan, output);
            } finally { scan.delete(); }
        });
    }

    private void exportBatch(Uri destination) {
        BatchStore.Batch batch = activeBatch;
        if (batch == null || batch.selectedPages().isEmpty()) return;
        File viewedPdf = isBatchPdfOpen() ? openDocument : null;
        if (destination == null && viewedPdf != null) {
            shareExisting(viewedPdf, batch.title);
            return;
        }
        // O PDF do lote é gerado em batch.directory; verifica o espaço
        // antes de começar (a cópia de um PDF já existente não gera nada).
        if (!checkSpace(batch.directory, estimatePdfBytes(batch.selectedPages()))) return;
        ScanPdf.Options options = new ScanPdf.Options();
        process(() -> {
            // 1.55 (E1): ao salvar, sempre (re)gera com as opções atuais —
            // antes, quando o PDF do lote estava aberto no leitor, o save
            // usava o arquivo aberto, com o modo antigo, mesmo depois de
            // trocar o modo na prévia. O cacheName inclui o modo, então o
            // getOrCreateBatchPdf só regenera quando o modo mudou; o
            // atalho do PDF aberto continua valendo só para compartilhar
            // (destination == null, acima), onde não há modo novo.
            File pdf = getOrCreateBatchPdf(batch, options);
            if (destination != null) {
                try (OutputStream stream = getContentResolver().openOutputStream(destination, "wt")) {
                    if (stream == null) throw new IOException("Destino indisponível");
                    Files.copy(pdf.toPath(), stream);
                }
                return null;
            }
            String name = "Folha-lote-" + UUID.randomUUID() + ".pdf";
            Files.copy(pdf.toPath(), ScanFiles.temporary(this, name).toPath());
            return ScanFiles.namedPdf(name, pdfFilename(batch.title));
        }, uri -> {
            if (uri == null) message("PDF salvo."); else sendPdf(uri);
        }, "Não foi possível salvar ou compartilhar o PDF.");
    }

    private Bitmap readBatchPage(BatchStore.Page page) throws IOException {
        return readBatchPage(page, Settings.exportLimitPixels());
    }

    private Bitmap readBatchPage(BatchStore.Page page, int limit) throws IOException {
        return readBatchPage(page, limit, Settings.defaultFilter());
    }

    private Bitmap readBatchPage(BatchStore.Page page, int limit, ScanFilters defaultFilter) throws IOException {
        // Fonte única dos ajustes da página (1.54): o triple vem de
        // BatchStore.renderAdjustments(page) — {brightness, contrast,
        // detail} da Page — e o Edit reconstruído abaixo NÃO contribui
        // com ajustes: o renderEdit recebe estes valores como parâmetros
        // (o Edit nem é lido para ajustes), então nada é somado duas vezes.
        int[] adjustments = BatchStore.renderAdjustments(page);
        return readBatchPage(page, limit, defaultFilter, adjustments[0], adjustments[1], adjustments[2]);
    }

    private Bitmap readBatchPage(BatchStore.Page page, int limit, ScanFilters defaultFilter,
                                 int brightness, int contrast, int detail) throws IOException {
        Bitmap image = PagePreparation.decodeForCrop(ImageDecoder.createSource(page.source), limit);
        try {
            // Lotes antigos (edit == null): o recorte automático preguiçoso.
            // Cantos detectados valem mesmo quando pouco confiáveis; foto
            // inteira só quando não há contorno nenhum — a mesma regra da
            // entrada do lote. O filtro da página prevalece: quando há edit,
            // ele é renderizado com o filtro da página, não com o filtro
            // guardado no edit — trocar o filtro não exige remarcar os cantos.
            ScanFilters filter = page.filter != null ? page.filter : defaultFilter;
            // Um único processamento por renderização (1.53): o filtro da
            // página renderiza direto — matriz de cor no desenho +
            // adaptativo — e a etapa de ajuste roda uma só vez sobre o
            // resultado, com os valores da página (ver
            // CropView.renderEdit). Sem o swap para ORIGINAL da 1.52 e
            // sem segundo processamento: com 50/50/50 o resultado é
            // idêntico ao da 1.52, para todos os filtros. Pré-visualização,
            // revisão, editor e exportação passam por aqui, então todos
            // usam o MESMO processamento.
            BatchStore.Edit edit = page.edit == null
                    // P10c: o recorte automático é detectado uma vez por foto e
                    // guardado no cache de PagePreparation — a revisão, as
                    // miniaturas e o PDF reaproveitam os cantos sem re-detectar.
                    ? CropView.automaticEdit(PagePreparation.inspectCropCached(page.source, image).corners, filter)
                    : new BatchStore.Edit(page.edit.corners, page.edit.turns, filter,
                            page.edit.curve, page.edit.format, page.edit.edgeBends);
            Bitmap rendered = CropView.renderEdit(image, edit, limit, brightness, contrast, detail);
            return rendered;
        } finally { image.recycle(); }
    }

    /**
     * Estimativa do tamanho do PDF a gerar, em bytes: a soma dos arquivos
     * de origem. É um teto conservador — o PDF sai menor, porque as páginas
     * são recomprimidas em JPEG e limitadas ao Detalhe na exportação —, mas
     * estimar por cima evita abortar o trabalho no meio por falta de espaço.
     * O {@link StorageSpace} soma ainda 16 MB de margem a esse valor.
     */
    private static long estimatePdfBytes(File[] files) {
        long total = 0;
        if (files == null) return 0;
        for (File file : files) if (file != null) total += Math.max(0, file.length());
        return total;
    }

    private static long estimatePdfBytes(List<BatchStore.Page> pages) {
        long total = 0;
        for (BatchStore.Page page : pages) {
            if (page != null && page.source != null) total += Math.max(0, page.source.length());
        }
        return total;
    }

    /**
     * Verifica o espaço ANTES de iniciar o trabalho. Quando não há espaço,
     * mostra "Espaço insuficiente: são necessários X livres." e retorna
     * falso para o chamador abortar sem gerar nada.
     */
    private boolean checkSpace(File directory, long neededBytes) {
        try {
            StorageSpace.requireSpace(directory, neededBytes);
            return true;
        } catch (IOException shortage) {
            message(shortage.getMessage());
            return false;
        }
    }

    private void export(Uri uri, File shareFile, File[] snapshot) {
        long estimated = estimatePdfBytes(snapshot);
        if (!checkSpace(getCacheDir(), estimated)) return;
        // Antes: BitmapFactory.decodeFile sem amostragem — uma foto de 48 MP
        // estourava a memória antes mesmo de entrar no PDF. Agora usa o
        // mesmo decodeForCrop do caminho de lote, com teto de 4800 px no
        // lado maior e orçamento de pixels (maxMemory/12).
        export(uri, shareFile, snapshot.length,
                index -> PagePreparation.decodeForCrop(ImageDecoder.createSource(snapshot[index]),
                        Settings.exportLimitPixels()), estimated);
    }

    private void archiveExport(File target, int count, ScanPdf.PageSource source, long estimatedBytes) {
        if (!checkSpace(library, estimatedBytes)) return;
        ScanPdf.Options options = new ScanPdf.Options();
        process(() -> {
            File temporary = File.createTempFile("archive-", ".tmp", library);
            try {
                try (OutputStream stream = new FileOutputStream(temporary)) {
                    ScanPdf.write(stream, getCacheDir(), options, count, source);
                }
                Files.move(temporary.toPath(), target.toPath());
                return true;
            } finally { temporary.delete(); }
        }, result -> message("Cópia PDF guardada em Documentos."), "Não foi possível guardar o PDF.");
    }

    private void export(Uri uri, File shareFile, int count, ScanPdf.PageSource source, long estimatedBytes) {
        if (count == 0) return;
        if (!checkSpace(getCacheDir(), estimatedBytes)) return;
        ScanPdf.Options options = new ScanPdf.Options();
        process(() -> {
            File temporary = File.createTempFile("export-", ".pdf", getCacheDir());
            try {
                try (OutputStream stream = new FileOutputStream(temporary)) {
                    ScanPdf.write(stream, getCacheDir(), options, count, source);
                }
                if (shareFile != null) Files.move(temporary.toPath(), shareFile.toPath());
                else try (OutputStream stream = getContentResolver().openOutputStream(uri, "wt")) {
                    if (stream == null) throw new IOException("Destino indisponível");
                    Files.copy(temporary.toPath(), stream);
                }
                return true;
            } finally { temporary.delete(); }
        }, saved -> {
            if (shareFile == null) message("PDF salvo."); else sendPdf(uri);
        }, "Não foi possível gerar o PDF.");
    }

    private void sendPdf(Uri uri) {
        Intent intent = new Intent(Intent.ACTION_SEND).setType("application/pdf");
        intent.putExtra(Intent.EXTRA_STREAM, uri);
        intent.setClipData(ClipData.newRawUri("PDF do Lago Scanner", uri));
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        launch(Intent.createChooser(intent, "Compartilhar PDF"), 4, "Nenhum app de compartilhamento encontrado.");
    }

    private void cleanOrphanCache() {
        long cutoff = System.currentTimeMillis() - 24L * 60 * 60 * 1000;
        sweepOldFiles(getCacheDir(), "(capture-.*\\.jpg|(Folha|pdf-preview|edited-reader)-.*\\.pdf|export-tool-.*)", cutoff,
                openDocument, pendingTool);
        // 1.55 (P10): os compartilhados (capturas e Folha-*.pdf) vivem em
        // filesDir/shared — o sistema nunca varre lá; a limpeza de 24 h
        // continua valendo para eles, no diretório deles.
        sweepOldFiles(new File(getFilesDir(), "shared"), "(capture-.*\\.jpg|Folha-.*\\.pdf)", cutoff);
    }

    /** Apaga do diretório os arquivos do padrão com mais de cutoff (1.55, E13). */
    private static void sweepOldFiles(File directory, String pattern, long cutoff, File... keep) {
        File[] files = directory.listFiles();
        if (files == null) return;
        for (File file : files) {
            if (!file.isFile() || file.lastModified() >= cutoff) continue;
            boolean kept = false;
            for (File keptFile : keep) if (file.equals(keptFile)) { kept = true; break; }
            if (kept) continue;
            if (file.getName().matches(pattern)) file.delete();
        }
    }

    private void message(String text) { Toast.makeText(this, text, Toast.LENGTH_LONG).show(); }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putStringArrayList(LiveScanActivity.CAPTURES, new ArrayList<>(captured));
        if (activeBatch != null) state.putString("activeBatch", activeBatch.id());
        state.putBoolean("appendToBatch", appendToBatch);
        state.putBoolean("showingFinished", showingFinished);
        state.putBoolean("viewingBatchPdf", isBatchPdfOpen());
        state.putBoolean("pdfFromDocuments", pdfFromDocuments);
        state.putInt("currentPdfPage", currentPdfPage);
        state.putInt("batchPhotoIndex", batchPhotoIndex);
        if (pendingTool != null) state.putString("pendingPdf", pendingTool.getName());
        if (openDocument != null && !isBatchPdfOpen()) {
            retainOpenDocument = true;
            state.putString("workingPdf", openDocument.getName());
            state.putString("workingName", openPdfName);
            state.putBoolean("editedPdf", editedPdf);
            if (openLibraryFile != null) state.putString("workingLibraryName", openLibraryFile.getName());
        }
        super.onSaveInstanceState(state);
    }

    @Override protected void onDestroy() {
        if (waiting != null) waiting.dismiss();
        final File file = openDocument;
        if (file != null && !isBatchPdfOpen() && (!retainOpenDocument || isFinishing())) worker.execute(file::delete);
        if (cancellableJob != null) cancellableJob.cancel(true);
        pdfPages.evictAll(); // 1.55 (E7): recicla as páginas em cache ao sair.
        worker.shutdown();
        pdfImages.shutdownNow();
        images.shutdownNow();
        super.onDestroy();
    }
}
