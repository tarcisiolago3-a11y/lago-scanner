package br.folha.scanner;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Intent;
import android.graphics.Canvas;
import android.graphics.ImageFormat;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.SurfaceTexture;
import android.hardware.camera2.CameraAccessException;
import android.hardware.camera2.CameraCaptureSession;
import android.hardware.camera2.CameraCharacteristics;
import android.hardware.camera2.CameraDevice;
import android.hardware.camera2.CameraManager;
import android.hardware.camera2.CaptureFailure;
import android.hardware.camera2.CaptureRequest;
import android.hardware.camera2.params.OutputConfiguration;
import android.hardware.camera2.params.SessionConfiguration;
import android.hardware.camera2.params.StreamConfigurationMap;
import android.media.Image;
import android.media.ImageReader;
import android.os.Bundle;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.text.InputType;
import android.util.Size;
import android.view.Gravity;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.graphics.BitmapFactory;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public final class LiveScanActivity extends Activity implements TextureView.SurfaceTextureListener {
    private final ExecutorService detector = Executors.newSingleThreadExecutor();
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private TextureView preview;
    private FrameLayout viewport;
    private Outline outline;
    private TextView hint;
    static final String BATCH = "batch";
    static final String CAPTURES = "captures";
    private android.widget.ImageView lastPhoto;
    private final ArrayList<String> captures = new ArrayList<>();
    private Button lamp, resolutionButton, formatButton;
    // 1.44: o botão "Revisar N páginas" foi removido da câmera; a única saída
    // do lote é a miniatura, que abre a revisão na última foto (REVIEW_INDEX),
    // sem abrir o editor.
    private TextView manualHalf, autoHalf, badge;
    /** Ponto verde-menta à esquerda do hint, quando há folha detectada no automático. */
    private android.graphics.drawable.Drawable mintDot;
    private ShutterView shutter;
    private boolean automatic, choosingFlash;
    /** Aviso de contagem do modo lote (1.47): círculo vermelho com o total
     * de páginas e "Página capturada", sobre a prévia escurecida. */
    private FrameLayout captureToast;
    private TextView captureToastNumber;
    private final CaptureToastState captureToastState = new CaptureToastState();
    private final Runnable hideCaptureToast = () -> {
        captureToastState.onTimerElapsed();
        if (captureToast == null) return;
        captureToast.animate().alpha(0f).setDuration(250).withEndAction(() -> {
            captureToast.setVisibility(View.GONE);
            captureToast.setAlpha(1f);
        }).start();
    };
    private static final String[] FLASH_LABELS = {"Desligado", "Auto", "Ligado", "Tocha"};
    private CaptureMotion motion;
    private final StableCapture stability = new StableCapture();
    private boolean batch, delivered;
    private CameraDevice camera;
    private CameraCaptureSession session;
    private Surface previewSurface;
    private HandlerThread cameraThread;
    private Handler cameraHandler;
    private ImageReader yuvReader, jpegReader;
    private String cameraId;
    /** Verdadeiro quando a sessão ativa inclui o YUV de detecção (falso na sessão reduzida). */
    private boolean sessionHasYuv;
    private boolean cameraOpening;
    private Size frameSize, previewSize;
    private int[] pictureSize;
    private List<int[]> supportedPictures, selectablePictures;
    private boolean flashAvailable;
    private int flashMode;
    /** Modo AF realmente suportado pela câmera escolhida (1.35: nunca fixar um modo inexistente). */
    private int afMode;
    private byte[] nv21Buffer;
    private int rotation;
    /** Geração da câmera: stopCamera() incrementa; callbacks de aberturas/sessões antigas
     * são descartados quando a geração mudou. Volátil porque é lida na thread da câmera
     * (onOpened, onConfigureFailed) e escrita na main thread (1.55, C3). */
    private volatile int generation;
    private long lastFrame;
    // 1.55 (C8): voláteis — frame() roda na thread da câmera e lê estes
    // campos, que a main thread escreve (capture/restartPreview/stopCamera
    // e o runOnUiThread do detector). Sem volatile, a thread da câmera
    // podia ver valores velhos para sempre.
    private volatile boolean active, analyzing, takingPhoto;
    /** Tempo sem JPEG até o watchdog da captura destravar a câmera (1.55, C2): a foto
     * normalmente chega em 1–2 s; 10 s só dispara quando algo se perdeu em silêncio. */
    private static final long CAPTURE_TIMEOUT_MS = 10_000;
    /** Watchdog da captura (1.55, C2): sem JPEG e sem onCaptureFailed, takingPhoto
     * ficava true para sempre — obturador desabilitado, frame() parado, só reabrir
     * resolvia. O watchdog mostra o aviso e chama restartPreview(), que devolve a
     * câmera ao estado pronto. Armado em capture(), desarmado quando o JPEG chega,
     * quando a captura falha e em restartPreview()/stopCamera(). */
    private final Runnable captureWatchdog = () -> {
        if (!takingPhoto || !active || isFinishing() || isDestroyed()) return;
        android.util.Log.w("Folha", "Captura sem JPEG por 10 s; destravando a câmera");
        Toast.makeText(this, "A foto não chegou. Tente de novo.", Toast.LENGTH_LONG).show();
        restartPreview();
    };

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        Settings.load(this);
        motion = new CaptureMotion(this);
        batch = getIntent().getBooleanExtra(BATCH, false);
        if (saved != null) {
            ArrayList<String> previous = saved.getStringArrayList(CAPTURES);
            if (previous != null) captures.addAll(previous);
        }
        android.view.Window window = getWindow();
        window.setStatusBarColor(android.graphics.Color.TRANSPARENT);
        window.setNavigationBarColor(android.graphics.Color.TRANSPARENT);
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
        } else {
            window.getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setBackgroundColor(0xff141518);
        layout.setOnApplyWindowInsetsListener((view, insets) -> {
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(
                        android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            } else {
                view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
        // Cabeçalho próprio do app: título à esquerda, Ajustes à direita.
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setBackgroundColor(0xff141518);
        header.setPadding(dp(16), 0, dp(8), 0);
        TextView title = new TextView(this);
        title.setText("Lago Scanner");
        title.setTextSize(20);
        title.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        title.setTextColor(0xfff3f6f2);
        header.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        header.addView(roundIcon(ActionIcon.Kind.GEAR, "Ajustes", view -> openSettings()),
                new LinearLayout.LayoutParams(dp(52), dp(52)));
        layout.addView(header, new LinearLayout.LayoutParams(-1, dp(56)));
        hint = new TextView(this);
        hint.setTextColor(0xfff3f6f2);
        hint.setGravity(Gravity.CENTER);
        hint.setTextSize(14);
        hint.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        hint.setPadding(dp(18), dp(8), dp(18), dp(8));
        hint.setBackground(pill(0x44000000, 999));
        hint.setText("Aponte para o documento");
        hint.setCompoundDrawablePadding(dp(8));
        android.graphics.drawable.GradientDrawable dot = new android.graphics.drawable.GradientDrawable();
        dot.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        dot.setColor(0xff7CF2C0);
        dot.setBounds(0, 0, dp(8), dp(8));
        mintDot = dot;
        viewport = new FrameLayout(this);
        preview = new TextureView(this);
        preview.setSurfaceTextureListener(this);
        outline = new Outline();
        viewport.addView(preview, centered(-1, -1));
        viewport.addView(outline, centered(-1, -1));
        // A pílula de orientação flutua sobre o fim da prévia, junto ao painel.
        FrameLayout.LayoutParams hintPlace = new FrameLayout.LayoutParams(-2, -2,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        hintPlace.setMargins(dp(8), 0, dp(8), dp(16));
        viewport.addView(hint, hintPlace);
        // Aviso de contagem do modo lote (1.47): cobre só a prévia, por cima
        // do outline e da pílula, e fica GONE até a próxima foto entrar no
        // lote. O véu escurece a prévia; os controles do painel ficam fora.
        captureToast = new FrameLayout(this);
        captureToast.setVisibility(View.GONE);
        View veil = new View(this);
        veil.setBackgroundColor(0x66000000);
        captureToast.addView(veil, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout toastContent = new LinearLayout(this);
        toastContent.setOrientation(LinearLayout.VERTICAL);
        toastContent.setGravity(Gravity.CENTER_HORIZONTAL);
        captureToastNumber = new TextView(this);
        captureToastNumber.setTextColor(0xffffffff);
        captureToastNumber.setTextSize(64);
        captureToastNumber.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD));
        captureToastNumber.setGravity(Gravity.CENTER);
        android.graphics.drawable.GradientDrawable circle = new android.graphics.drawable.GradientDrawable();
        circle.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        circle.setColor(0xffD72F38);
        captureToastNumber.setBackground(circle);
        captureToastNumber.setContentDescription("Página capturada");
        toastContent.addView(captureToastNumber, new LinearLayout.LayoutParams(dp(148), dp(148)));
        TextView toastLabel = new TextView(this);
        toastLabel.setText("Página capturada");
        toastLabel.setTextColor(0xffffffff);
        toastLabel.setTextSize(22);
        toastLabel.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        toastLabel.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams labelSize = new LinearLayout.LayoutParams(-2, -2);
        labelSize.setMargins(0, dp(20), 0, 0);
        toastContent.addView(toastLabel, labelSize);
        captureToast.addView(toastContent, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        viewport.addView(captureToast, centered(-1, -1));
        viewport.addOnLayoutChangeListener((view, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) fitPreview();
        });
        layout.addView(viewport, new LinearLayout.LayoutParams(-1, 0, 1));
        // Painel inferior único, translúcido, com os cantos superiores
        // arredondados: atalhos, seletor de modo e captura.
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        android.graphics.drawable.GradientDrawable panelBackground = new android.graphics.drawable.GradientDrawable();
        panelBackground.setColor(0xE6202126);
        panelBackground.setCornerRadii(new float[] {dp(24), dp(24), dp(24), dp(24), 0, 0, 0, 0});
        panel.setBackground(panelBackground);
        panel.setPadding(dp(16), dp(12), dp(16), dp(12));

        LinearLayout shortcuts = new LinearLayout(this);
        shortcuts.setOrientation(LinearLayout.HORIZONTAL);
        lamp = new Button(this);
        shortcutButton(lamp, ActionIcon.Kind.FLASH);
        setFlashLabel();
        lamp.setEnabled(false);
        lamp.setOnClickListener(view -> showFlashModes());
        shortcuts.addView(lamp, shortcutSize());
        resolutionButton = new Button(this);
        shortcutButton(resolutionButton, ActionIcon.Kind.RESOLUTION);
        setResolutionLabel("Auto");
        resolutionButton.setEnabled(false);
        resolutionButton.setOnClickListener(view -> showResolutions());
        shortcuts.addView(resolutionButton, shortcutSize());
        // Atalho de formato: mostra o formato atual e abre o mesmo seletor
        // de Ajustes (mesma chave, Settings.pageIndex()). Sem ícone: com
        // três atalhos na linha, o nome ("Foto 3×4", "Quadrado") precisa
        // do espaço para continuar legível.
        formatButton = new Button(this);
        shortcutLabelButton(formatButton);
        setFormatLabel();
        formatButton.setOnClickListener(view -> showFormatSheet());
        shortcuts.addView(formatButton, shortcutSize());
        panel.addView(shortcuts, panelRow());

        LinearLayout modes = new LinearLayout(this);
        modes.setOrientation(LinearLayout.HORIZONTAL);
        modes.setBackground(pill(0x26ffffff, 999));
        automatic = Settings.autoCapture();
        manualHalf = modeHalf("Manual", "Modo manual");
        manualHalf.setOnClickListener(view -> setAutomatic(false));
        modes.addView(manualHalf, modeHalfSize());
        autoHalf = modeHalf("Automático", "Modo automático");
        autoHalf.setOnClickListener(view -> setAutomatic(true));
        modes.addView(autoHalf, modeHalfSize());
        updateModeSelector();
        panel.addView(modes, panelRow());

        FrameLayout captureRow = new FrameLayout(this);
        captureRow.addView(roundIcon(ActionIcon.Kind.CLOSE, "Voltar", view -> onBackPressed()),
                new FrameLayout.LayoutParams(dp(52), dp(52), Gravity.LEFT | Gravity.CENTER_VERTICAL));
        shutter = new ShutterView(this);
        shutter.setAccentColor(shutterColor());
        shutter.setContentDescription(batch ? "Capturar página" : "Fotografar");
        shutter.setEnabled(false);
        shutter.setOnClickListener(view -> capture());
        captureRow.addView(shutter, new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER));
        if (batch) {
            // Miniatura da última página com o selo de contagem do lote.
            // Tocar abre a revisão do lote naquela foto (REVIEW_INDEX),
            // sem abrir o editor: lá o usuário escolhe "Editar" ou "Salvar PDF".
            FrameLayout thumbBox = new FrameLayout(this);
            lastPhoto = new android.widget.ImageView(this);
            lastPhoto.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            lastPhoto.setBackground(pill(0x26ffffff, 12));
            lastPhoto.setClipToOutline(true);
            lastPhoto.setOutlineProvider(new android.view.ViewOutlineProvider() {
                @Override public void getOutline(View view, android.graphics.Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(12));
                }
            });
            lastPhoto.setContentDescription("Última foto do lote");
            lastPhoto.setOnClickListener(view -> { if (!takingPhoto) deliverReview(captures.size() - 1); });
            FrameLayout.LayoutParams picture = new FrameLayout.LayoutParams(dp(56), dp(72),
                    Gravity.LEFT | Gravity.TOP);
            picture.setMargins(dp(6), dp(6), 0, 0);
            thumbBox.addView(lastPhoto, picture);
            badge = new TextView(this);
            badge.setTextColor(0xffffffff);
            badge.setTextSize(12);
            badge.setTypeface(android.graphics.Typeface.create("sans-serif", android.graphics.Typeface.BOLD));
            badge.setGravity(Gravity.CENTER);
            android.graphics.drawable.GradientDrawable seal = new android.graphics.drawable.GradientDrawable();
            seal.setShape(android.graphics.drawable.GradientDrawable.OVAL);
            seal.setColor(0xffD72F38);
            badge.setBackground(seal);
            badge.setVisibility(View.GONE);
            thumbBox.addView(badge, new FrameLayout.LayoutParams(dp(22), dp(22),
                    Gravity.TOP | Gravity.RIGHT));
            captureRow.addView(thumbBox, new FrameLayout.LayoutParams(-2, -2,
                    Gravity.RIGHT | Gravity.CENTER_VERTICAL));
            if (!captures.isEmpty()) showLastPhoto(captures.get(captures.size() - 1));
            updateCount();
        }
        panel.addView(captureRow, new LinearLayout.LayoutParams(-1, dp(96)));
        layout.addView(panel, new LinearLayout.LayoutParams(-1, -2));
        setContentView(layout);
    }

    /** Atalho do painel inferior: ícone à esquerda do texto, em uma linha. */
    private void shortcutButton(Button button, ActionIcon.Kind icon) {
        style(button, false);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(10), 0, dp(10), 0);
        button.setTextSize(14);
        button.setMaxLines(1);
        button.setEllipsize(android.text.TextUtils.TruncateAt.END);
        button.setCompoundDrawablePadding(dp(6));
        button.setCompoundDrawables(new ActionIcon(icon, 0xfff3f6f2, dp(18)), null, null, null);
    }

    /** Atalho só com texto (o de formato): o nome é o conteúdo inteiro. */
    private void shortcutLabelButton(Button button) {
        style(button, false);
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(8), 0, dp(8), 0);
        button.setTextSize(14);
        button.setMaxLines(1);
        button.setEllipsize(android.text.TextUtils.TruncateAt.END);
    }

    private LinearLayout.LayoutParams shortcutSize() {
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, dp(48), 1);
        size.setMargins(dp(4), 0, dp(4), 0);
        return size;
    }

    /** Linha do painel inferior, com respiro até a próxima linha. */
    private LinearLayout.LayoutParams panelRow() {
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(-1, -2);
        size.setMargins(0, 0, 0, dp(12));
        return size;
    }

    /** Metade do seletor Manual | Automático. */
    private TextView modeHalf(String text, String description) {
        TextView half = new TextView(this);
        half.setText(text);
        half.setGravity(Gravity.CENTER);
        half.setTextSize(15);
        half.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        half.setContentDescription(description);
        half.setClickable(true);
        half.setFocusable(true);
        return half;
    }

    private LinearLayout.LayoutParams modeHalfSize() {
        LinearLayout.LayoutParams size = new LinearLayout.LayoutParams(0, dp(48), 1);
        size.setMargins(dp(2), dp(2), dp(2), dp(2));
        return size;
    }

    /** Pinta o segmento ativo do seletor de modo (o padrão Manual é restaurado ao reabrir). */
    private void updateModeSelector() {
        int active = modeActiveColor();
        manualHalf.setBackground(automatic ? null : pill(active, 999));
        autoHalf.setBackground(automatic ? pill(active, 999) : null);
        manualHalf.setTextColor(automatic ? 0xCCF3F6F2 : 0xfff3f6f2);
        autoHalf.setTextColor(automatic ? 0xfff3f6f2 : 0xCCF3F6F2);
        manualHalf.setContentDescription("Modo manual" + (automatic ? "" : " (ativo)"));
        autoHalf.setContentDescription("Modo automático" + (automatic ? " (ativo)" : ""));
    }

    /** Cor do segmento ativo: vermelho escuro no tema vermelho, cor do app escurecida nos demais. */
    private int modeActiveColor() {
        if (Settings.themeColorIndex() == Settings.THEME_RED) return 0xff8E1F26;
        return darken(cameraAccent());
    }

    private static int darken(int color) {
        int r = Math.round(((color >> 16) & 0xff) * 0.55f);
        int g = Math.round(((color >> 8) & 0xff) * 0.55f);
        int b = Math.round((color & 0xff) * 0.55f);
        return 0xff000000 | (r << 16) | (g << 8) | b;
    }

    private void setAutomatic(boolean value) {
        if (automatic == value) return;
        automatic = value;
        updateModeSelector();
        stability.clear();
        motion.setEnabled(automatic && camera != null);
        Settings.setAutoCapture(this, automatic);
        shutter.setProgress(0f);
    }

    /** Engrenagem do topo: abre os Ajustes por cima da câmera, sem fechá-la —
     * a câmera continua na pilha com o lote parcial, e voltar fecha os Ajustes. */
    private void openSettings() {
        if (takingPhoto) return;
        startActivity(new Intent(this, MainActivity.class)
                .setAction("br.folha.scanner.OPEN_SETTINGS"));
    }

    /** Ponto verde-menta à esquerda do hint; só com folha detectada no automático. */
    private void setHintDot(boolean show) {
        hint.setCompoundDrawables(show ? mintDot : null, null, null, null);
    }

    /** Rótulo do atalho de flash: só "Flash" quando desligado; com o estado quando ativo. */
    private void setFlashLabel() {
        String state = flashMode == 0 ? "" : " · " + FLASH_LABELS[flashMode];
        lamp.setText("Flash" + state);
        lamp.setContentDescription("Flash: " + FLASH_LABELS[flashMode]);
    }

    private void setResolutionLabel(String value) {
        resolutionButton.setText(value);
        resolutionButton.setContentDescription("Resolução da foto: " + value);
    }

    /** Rótulo do atalho de formato: o papel ou o documento escolhido. */
    private void setFormatLabel() {
        formatButton.setText(Settings.pageFormatShortLabel());
        formatButton.setContentDescription("Formato da página: " + Settings.pageFormatLabel());
    }

    /**
     * Seletor de formato da página em painel inferior, igual ao de Ajustes
     * (MainActivity.showPageFormatSheet), com duas abas (1.59): "Papel" (a
     * folha) e "Tamanhos" (o tamanho do conteúdo na folha — um papel
     * repetido ou um documento no tamanho real), com rádio por linha em
     * cada aba. A escolha só é confirmada em Aplicar, nas mesmas chaves
     * (Settings.setPage / setSizePaper / setRealSizeDoc); Cancelar ou
     * fechar mantém o formato anterior. O formato vale para o recorte das
     * fotos tiradas a partir daí e para a folha do PDF — e aparece marcado
     * no seletor de Ajustes, e vice-versa.
     */
    /**
     * Uma linha do seletor de formato (papel ou documento): ícone, nome,
     * medidas e rádio (só visual; o clique é na linha). Devolve o rádio,
     * para o chamador atualizar o marcado quando a escolha mudar.
     */
    private RadioButton addFormatSheetRow(LinearLayout list, String name, String dims, String description,
                                          boolean checked, Runnable onPick) {
        LinearLayout line = new LinearLayout(this);
        line.setOrientation(LinearLayout.HORIZONTAL);
        line.setGravity(Gravity.CENTER_VERTICAL);
        line.setPadding(dp(12), dp(10), dp(12), dp(10));
        android.graphics.drawable.StateListDrawable rowBackground = new android.graphics.drawable.StateListDrawable();
        rowBackground.addState(new int[] {android.R.attr.state_pressed}, pill(0x33ffffff, 16));
        rowBackground.addState(new int[] {}, pill(0x26ffffff, 16));
        line.setBackground(rowBackground);
        line.setFocusable(true);
        line.setContentDescription(description);
        android.widget.ImageView icon = new android.widget.ImageView(this);
        icon.setImageDrawable(new ActionIcon(ActionIcon.Kind.PAGE, cameraAccent(), dp(22)));
        icon.setPadding(dp(9), dp(9), dp(9), dp(9));
        icon.setBackground(pill(0x26ffffff, 12));
        line.addView(icon, new LinearLayout.LayoutParams(dp(40), dp(40)));
        LinearLayout descriptionView = new LinearLayout(this);
        descriptionView.setOrientation(LinearLayout.VERTICAL);
        descriptionView.setPadding(dp(12), 0, dp(8), 0);
        TextView nameView = new TextView(this);
        nameView.setText(name);
        nameView.setTextSize(16);
        nameView.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        nameView.setTextColor(0xfff3f6f2);
        descriptionView.addView(nameView);
        TextView size = new TextView(this);
        size.setText(dims);
        size.setTextSize(13);
        size.setTextColor(0xCCF3F6F2);
        descriptionView.addView(size);
        line.addView(descriptionView, new LinearLayout.LayoutParams(0, -2, 1));
        RadioButton radio = new RadioButton(this);
        radio.setChecked(checked);
        radio.setButtonTintList(android.content.res.ColorStateList.valueOf(cameraAccent()));
        radio.setClickable(false);
        radio.setFocusable(false);
        line.addView(radio, new LinearLayout.LayoutParams(-2, -2));
        line.setOnClickListener(view -> onPick.run());
        LinearLayout.LayoutParams lineSize = new LinearLayout.LayoutParams(-1, -2);
        lineSize.setMargins(dp(4), dp(3), dp(4), dp(3));
        list.addView(line, lineSize);
        return radio;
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
                    setFormatLabel();
                }).show();
    }

    private void showFormatSheet() {
        if (takingPhoto) return;
        // Duas abas, duas seleções separadas (1.59): "Papel" é a folha do
        // PDF (e o recorte das próximas fotos); "Tamanhos" é o tamanho do
        // conteúdo na folha — um papel (igual ao papel, preenche a folha)
        // ou um documento no tamanho real (usa o papel escolhido como
        // folha). As duas só são confirmadas em Aplicar.
        final int[] selectedPaper = {Settings.pageIndex()};
        final int[] selectedSizePaper = {Settings.sizePaperIndex()};
        final int[] selectedDoc = {Settings.realSizeSelected() ? Settings.realSizeDocIndex() : -1};
        final int[] selectedTab = {0};
        Dialog dialog = new Dialog(this);
        dialog.requestWindowFeature(android.view.Window.FEATURE_NO_TITLE);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        android.graphics.drawable.GradientDrawable panelBackground = new android.graphics.drawable.GradientDrawable();
        panelBackground.setColor(0xff202126);
        panelBackground.setCornerRadii(new float[] {dp(24), dp(24), dp(24), dp(24), 0, 0, 0, 0});
        panel.setBackground(panelBackground);
        View handle = new View(this);
        handle.setBackground(pill(0x66f3f6f2, 4));
        LinearLayout.LayoutParams handleSize = new LinearLayout.LayoutParams(dp(36), dp(4));
        handleSize.gravity = Gravity.CENTER_HORIZONTAL;
        handleSize.setMargins(0, dp(10), 0, dp(4));
        panel.addView(handle, handleSize);
        TextView title = new TextView(this);
        title.setText("Formato da página");
        title.setTextSize(18);
        title.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        title.setTextColor(0xfff3f6f2);
        title.setPadding(dp(20), dp(6), dp(20), dp(2));
        panel.addView(title);
        TextView note = new TextView(this);
        note.setText("Papel: a folha do PDF e o recorte das próximas fotos. Tamanhos: o tamanho do conteúdo na folha — igual ao papel, preenche a folha; um documento vai no tamanho real.");
        note.setTextSize(13);
        note.setTextColor(0xCCF3F6F2);
        note.setPadding(dp(20), 0, dp(20), dp(8));
        panel.addView(note);
        LinearLayout tabs = new LinearLayout(this);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        tabs.setPadding(dp(16), dp(2), dp(16), dp(6));
        Button paperTab = new Button(this);
        paperTab.setText("Papel");
        paperTab.setMinHeight(dp(44));
        Button sizesTab = new Button(this);
        sizesTab.setText("Tamanhos");
        sizesTab.setMinHeight(dp(44));
        LinearLayout.LayoutParams tabSize = new LinearLayout.LayoutParams(0, -2, 1);
        tabSize.setMargins(dp(4), 0, dp(4), 0);
        tabs.addView(paperTab, tabSize);
        tabs.addView(sizesTab, tabSize);
        panel.addView(tabs);
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout lists = new LinearLayout(this);
        lists.setOrientation(LinearLayout.VERTICAL);
        LinearLayout paperList = new LinearLayout(this);
        paperList.setOrientation(LinearLayout.VERTICAL);
        paperList.setPadding(dp(8), dp(4), dp(8), dp(8));
        LinearLayout sizeList = new LinearLayout(this);
        sizeList.setOrientation(LinearLayout.VERTICAL);
        sizeList.setPadding(dp(8), dp(4), dp(8), dp(8));
        lists.addView(paperList);
        lists.addView(sizeList);
        scroll.addView(lists);
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        final Runnable refreshTabs = () -> {
            if (selectedTab[0] == 0) {
                style(paperTab, true);
                style(sizesTab, false);
                paperList.setVisibility(View.VISIBLE);
                sizeList.setVisibility(View.GONE);
            } else {
                style(paperTab, false);
                style(sizesTab, true);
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
            radios.add(addFormatSheetRow(paperList, format.name,
                    format.widthMm() + " × " + format.heightMm() + " mm",
                    format.name + ", " + format.widthMm() + " por " + format.heightMm() + " milímetros",
                    choice == selectedPaper[0], () -> {
                        selectedPaper[0] = choice;
                        refreshRadios.run();
                    }));
        }
        TextView sizePapers = new TextView(this);
        sizePapers.setText("Papéis");
        sizePapers.setTextSize(13);
        sizePapers.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        sizePapers.setTextColor(0xCCF3F6F2);
        sizePapers.setPadding(dp(12), dp(10), dp(12), dp(4));
        sizeList.addView(sizePapers);
        for (int index : paperFormats) {
            DocumentFormat format = DocumentFormat.forPageIndex(index);
            final int choice = index;
            checks.add(() -> selectedDoc[0] < 0 && choice == selectedSizePaper[0]);
            radios.add(addFormatSheetRow(sizeList, format.name,
                    format.widthMm() + " × " + format.heightMm() + " mm",
                    format.name + ", " + format.widthMm() + " por " + format.heightMm() + " milímetros",
                    choice == selectedSizePaper[0] && selectedDoc[0] < 0, () -> {
                        selectedSizePaper[0] = choice;
                        selectedDoc[0] = -1;
                        refreshRadios.run();
                    }));
        }
        TextView sizeDocs = new TextView(this);
        sizeDocs.setText("Documentos");
        sizeDocs.setTextSize(13);
        sizeDocs.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        sizeDocs.setTextColor(0xCCF3F6F2);
        sizeDocs.setPadding(dp(12), dp(10), dp(12), dp(4));
        sizeList.addView(sizeDocs);
        for (RealSizeDoc doc : RealSizeDoc.values()) {
            final int docIndex = doc.ordinal();
            checks.add(() -> docIndex == selectedDoc[0]);
            radios.add(addFormatSheetRow(sizeList, doc.name, doc.dimsLabel(),
                    doc.labelWithSize(Settings.realSizeManualWidthMm(),
                            Settings.realSizeManualHeightMm()),
                    docIndex == selectedDoc[0], () -> {
                        selectedDoc[0] = docIndex;
                        refreshRadios.run();
                    }));
        }
        for (int index : new int[] {5, 6}) {
            DocumentFormat format = DocumentFormat.forPageIndex(index);
            final int choice = index;
            checks.add(() -> selectedDoc[0] < 0 && choice == selectedSizePaper[0]);
            radios.add(addFormatSheetRow(sizeList, format.name,
                    format.widthMm() + " × " + format.heightMm() + " mm",
                    format.name + ", " + format.widthMm() + " por " + format.heightMm() + " milímetros",
                    choice == selectedSizePaper[0] && selectedDoc[0] < 0, () -> {
                        selectedSizePaper[0] = choice;
                        selectedDoc[0] = -1;
                        refreshRadios.run();
                    }));
        }
        refreshTabs.run();
        View divider = new View(this);
        divider.setBackgroundColor(0x1effffff);
        panel.addView(divider, new LinearLayout.LayoutParams(-1, dp(1)));
        LinearLayout footer = new LinearLayout(this);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setPadding(dp(12), dp(8), dp(12), dp(10));
        Button cancel = new Button(this);
        style(cancel, false);
        cancel.setText("Cancelar");
        cancel.setMinHeight(dp(48));
        cancel.setOnClickListener(view -> dialog.dismiss());
        LinearLayout.LayoutParams cancelSize = new LinearLayout.LayoutParams(0, -2, 1);
        cancelSize.setMargins(dp(4), 0, dp(4), 0);
        footer.addView(cancel, cancelSize);
        Button apply = new Button(this);
        style(apply, true);
        apply.setText("Aplicar");
        apply.setMinHeight(dp(48));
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
            setFormatLabel();
            dialog.dismiss();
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
            window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
            window.setGravity(Gravity.BOTTOM);
            window.setLayout(android.view.WindowManager.LayoutParams.MATCH_PARENT,
                    (int) (getResources().getDisplayMetrics().heightPixels * 0.9f));
        }
        // Como nos diálogos de flash e resolução: o automático não dispara
        // com o painel na frente, e a estabilidade recomeça ao fechar.
        choosingFlash = true;
        dialog.setOnDismissListener(closed -> {
            choosingFlash = false;
            stability.clear();
        });
        dialog.show();
    }

    private void showLastPhoto(String filename) {
        if (lastPhoto == null) return;
        BitmapFactory.Options sample = new BitmapFactory.Options();
        sample.inSampleSize = 24;
        lastPhoto.setImageBitmap(BitmapFactory.decodeFile(ScanFiles.temporary(this, filename).getPath(), sample));
    }

    private int dp(int size) { return Math.round(size * getResources().getDisplayMetrics().density); }

    private android.widget.ImageView roundIcon(ActionIcon.Kind kind, String description, View.OnClickListener click) {
        android.widget.ImageView icon = new android.widget.ImageView(this);
        icon.setImageDrawable(new ActionIcon(kind, 0xfff3f6f2, dp(24)));
        icon.setPadding(dp(14), dp(14), dp(14), dp(14));
        android.graphics.drawable.GradientDrawable oval = new android.graphics.drawable.GradientDrawable();
        oval.setShape(android.graphics.drawable.GradientDrawable.OVAL);
        oval.setColor(0x26ffffff);
        icon.setBackground(new android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x33ffffff), oval, null));
        icon.setContentDescription(description);
        icon.setOnClickListener(click);
        return icon;
    }

    /** Botões arredondados no padrão do app; o principal usa a cor de destaque do tema. */
    private void style(Button button, boolean primary) {
        button.setAllCaps(false);
        button.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
        android.graphics.drawable.StateListDrawable states = new android.graphics.drawable.StateListDrawable();
        int radius = primary ? 999 : 22;
        states.addState(new int[] {-android.R.attr.state_enabled}, pill(0x14ffffff, radius));
        states.addState(new int[] {}, pill(primary ? cameraAccent() : 0x26ffffff, radius));
        button.setBackground(states);
        button.setTextColor(new android.content.res.ColorStateList(
                new int[][] {{-android.R.attr.state_enabled}, {}},
                new int[] {0x88f3f6f2, primary ? 0xff0d1b16 : 0xfff3f6f2}));
    }

    private int cameraAccent() {
        int theme = Settings.themeColorIndex();
        if (theme == Settings.THEME_GREEN) return 0xff70e8c8;
        if (theme == Settings.THEME_BLUE || theme == Settings.THEME_DYNAMIC) return 0xff8ec5ff;
        return 0xffff897d;
    }

    /** Cor do obturador e do contorno estável: vermelho forte no tema vermelho, destaque nos demais. */
    private int shutterColor() {
        return Settings.themeColorIndex() == Settings.THEME_RED ? 0xffD72F38 : cameraAccent();
    }

    private android.graphics.drawable.GradientDrawable pill(int color, int radius) {
        android.graphics.drawable.GradientDrawable shape = new android.graphics.drawable.GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(dp(radius));
        if ((color >>> 24) < 0xff) shape.setStroke(dp(1), 0x1effffff);
        return shape;
    }

    private FrameLayout.LayoutParams centered(int width, int height) {
        return new FrameLayout.LayoutParams(width, height, Gravity.CENTER);
    }

    @Override protected void onResume() {
        super.onResume();
        active = true;
        // O formato pode ter mudado nos Ajustes (engrenagem) enquanto a
        // câmera estava em segundo plano; o atalho mostra o atual.
        setFormatLabel();
        if (preview.isAvailable()) startCamera(preview.getSurfaceTexture());
    }

    @Override protected void onPause() {
        active = false;
        stopCamera();
        super.onPause();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putStringArrayList(CAPTURES, new ArrayList<>(captures));
        super.onSaveInstanceState(state);
    }

    @Override public void onBackPressed() {
        if (takingPhoto) return;
        if (captures.isEmpty()) { finish(); return; }
        new AlertDialog.Builder(this).setMessage("Descartar as fotos deste lote?")
                .setNegativeButton("Continuar", null)
                .setPositiveButton("Descartar", (dialog, which) -> finish()).show();
    }

    @Override protected void onDestroy() {
        if (isFinishing() && !delivered) {
            for (String name : captures) ScanFiles.temporary(this, name).delete();
        }
        if (captureToast != null) {
            captureToast.removeCallbacks(hideCaptureToast);
            captureToast.animate().cancel();
        }
        detector.shutdownNow();
        io.shutdownNow();
        super.onDestroy();
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture texture, int width, int height) {
        if (active) startCamera(texture);
    }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture texture, int width, int height) {}
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture texture) {
        stopCamera();
        return true;
    }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture texture) {}

    private void startCamera(SurfaceTexture texture) {
        if (camera != null || cameraOpening || isFinishing() || texture == null) return;
        try {
            CameraManager manager = (CameraManager) getSystemService(CAMERA_SERVICE);
            if (manager == null) throw new IOException("Câmera indisponível");
            // 1.35: escolhe a traseira física que suporte os tamanhos e o AF pretendidos
            // (lógicas só entram como último recurso); registra a escolha no log.
            String rear = null;
            int sensorOrientation = 0;
            int chosenAf = CaptureRequest.CONTROL_AF_MODE_OFF;
            boolean chosenFlash = false;
            int bestScore = -1;
            String logicalFallback = null;
            int logicalSensorOrientation = 0;
            int logicalAf = CaptureRequest.CONTROL_AF_MODE_OFF;
            boolean logicalFlash = false;
            for (String id : manager.getCameraIdList()) {
                CameraCharacteristics info = manager.getCameraCharacteristics(id);
                Integer facing = info.get(CameraCharacteristics.LENS_FACING);
                if (facing == null || facing != CameraCharacteristics.LENS_FACING_BACK) continue;
                StreamConfigurationMap map = info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
                if (map == null || !hasSizes(map, SurfaceTexture.class)
                        || !hasSizes(map, ImageFormat.YUV_420_888) || !hasSizes(map, ImageFormat.JPEG)) continue;
                int af = bestAfMode(info.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES));
                Boolean flash = info.get(CameraCharacteristics.FLASH_INFO_AVAILABLE);
                boolean hasFlash = flash != null && flash;
                Integer orientation = info.get(CameraCharacteristics.SENSOR_ORIENTATION);
                int sensor = orientation == null ? 0 : orientation;
                if (isLogical(info)) {
                    if (logicalFallback == null) {
                        logicalFallback = id;
                        logicalSensorOrientation = sensor;
                        logicalAf = af;
                        logicalFlash = hasFlash;
                    }
                    continue;
                }
                int score = (af == CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE ? 2
                        : af == CaptureRequest.CONTROL_AF_MODE_AUTO ? 1 : 0)
                        + (hasFlash ? 1 : 0);
                if (score > bestScore) {
                    rear = id;
                    sensorOrientation = sensor;
                    chosenAf = af;
                    chosenFlash = hasFlash;
                    bestScore = score;
                }
            }
            if (rear == null && logicalFallback != null) {
                rear = logicalFallback;
                sensorOrientation = logicalSensorOrientation;
                chosenAf = logicalAf;
                chosenFlash = logicalFlash;
            }
            if (rear == null) throw new IOException("Câmera traseira indisponível");
            cameraId = rear;
            afMode = chosenAf;
            flashAvailable = chosenFlash;
            android.util.Log.i("Folha", "Câmera traseira escolhida: " + rear
                    + " AF=" + afMode + " flash=" + flashAvailable);
            CameraCharacteristics info = manager.getCameraCharacteristics(rear);
            StreamConfigurationMap map = info.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP);
            if (map == null) throw new IOException("Câmera traseira indisponível");
            int orientation = getWindowManager().getDefaultDisplay().getRotation();
            int display = orientation == Surface.ROTATION_90 ? 90 : orientation == Surface.ROTATION_180 ? 180
                    : orientation == Surface.ROTATION_270 ? 270 : 0;
            rotation = (sensorOrientation - display + 360) % 360;
            supportedPictures = pictureList(map.getOutputSizes(ImageFormat.JPEG));
            selectablePictures = ResolutionOptions.usable(supportedPictures);
            String saved = Settings.pictureSize();
            int[] chosen = ResolutionOptions.find(saved, supportedPictures, selectablePictures);
            if (chosen == null && !saved.isEmpty()) {
                Settings.setPictureSize(this, ResolutionOptions.AUTO);
                Toast.makeText(this, "A resolução salva não está disponível. Usando Automática.", Toast.LENGTH_LONG).show();
            } else if (chosen != null) {
                String current = ResolutionOptions.key(chosen[0], chosen[1]);
                if (!current.equals(saved)) Settings.setPictureSize(this, current);
            }
            Size[] textureSizes = map.getOutputSizes(SurfaceTexture.class);
            int[] provisional = chooseSize(toList(textureSizes), new int[] {960, 720}, 960, 4f / 3);
            pictureSize = chosen == null ? automaticPicture(map.getOutputSizes(ImageFormat.JPEG), provisional)
                    : new int[] {chosen[0], chosen[1]};
            // 1.35: o tamanho escolhido precisa existir no mapa da câmera; senão, volta ao
            // automático (com teto de 4032×3024). Sem isso a sessão pode ser rejeitada.
            if (!isSupportedSize(map, ImageFormat.JPEG, pictureSize[0], pictureSize[1])) {
                pictureSize = automaticPicture(map.getOutputSizes(ImageFormat.JPEG), provisional);
            }
            float pictureRatio = pictureSize[0] / (float) pictureSize[1];
            int[] frame = chooseSize(toList(map.getOutputSizes(ImageFormat.YUV_420_888)),
                    new int[] {960, 720}, 960, pictureRatio);
            frameSize = new Size(frame[0], frame[1]);
            // 1.55 (C4): a prévia segue o aspecto REAL do quadro de detecção, não o da
            // foto. As duas escolhas eram independentes (duas listas, mesmo ratio
            // alvo) e podiam divergir — os cantos detectados (espaço do quadro YUV)
            // seriam desenhados esticados sobre a prévia. Encadeadas, o aspecto é
            // o mesmo sempre que as duas listas o contêm; senão, o chooseSize
            // pega o aspecto mais próximo do quadro, com peso 3.
            int[] preview = chooseSize(toList(textureSizes), new int[] {960, 720}, 960,
                    frame[0] / (float) frame[1]);
            previewSize = new Size(preview[0], preview[1]);
            if (!isSupportedSize(map, ImageFormat.YUV_420_888, frameSize.getWidth(), frameSize.getHeight())) {
                Size[] yuvSizes = map.getOutputSizes(ImageFormat.YUV_420_888);
                frameSize = yuvSizes[0];
            }
            if (!isSupportedSize(map, SurfaceTexture.class, previewSize.getWidth(), previewSize.getHeight())) {
                previewSize = textureSizes[0];
            }
            nv21Buffer = new byte[frameSize.getWidth() * frameSize.getHeight() * 3 / 2];
            // flashAvailable já foi definido na seleção da câmera (mesma CameraCharacteristics).
            flashMode = 0;
            setFlashLabel();
            lamp.setEnabled(flashAvailable);
            setResolutionLabel(chosen == null ? "Auto" : ResolutionOptions.megapixels(chosen[0], chosen[1]));
            resolutionButton.setEnabled(!selectablePictures.isEmpty());
            texture.setDefaultBufferSize(previewSize.getWidth(), previewSize.getHeight());
            cameraThread = new HandlerThread("camera");
            cameraThread.start();
            cameraHandler = new Handler(cameraThread.getLooper());
            yuvReader = ImageReader.newInstance(frameSize.getWidth(), frameSize.getHeight(),
                    ImageFormat.YUV_420_888, 2);
            yuvReader.setOnImageAvailableListener(reader -> {
                // 1.35: um quadro com problema é descartado; nunca pode derrubar o app.
                Image image = null;
                try {
                    image = reader.acquireLatestImage();
                    if (image != null && toNv21(image, nv21Buffer)) frame(nv21Buffer);
                } catch (RuntimeException exception) {
                    android.util.Log.w("Folha", "Quadro YUV descartado", exception);
                } finally {
                    if (image != null) image.close();
                }
            }, cameraHandler);
            jpegReader = ImageReader.newInstance(pictureSize[0], pictureSize[1], ImageFormat.JPEG, 2);
            jpegReader.setOnImageAvailableListener(reader -> {
                Image image = reader.acquireLatestImage();
                if (image == null) return;
                // 1.55 (C2): o JPEG chegou — a captura está em curso, desarma o watchdog.
                shutter.removeCallbacks(captureWatchdog);
                try {
                    if (!takingPhoto) return;
                    ByteBuffer buffer = image.getPlanes()[0].getBuffer();
                    byte[] jpeg = new byte[buffer.remaining()];
                    buffer.get(jpeg);
                    saveCapture(jpeg);
                } finally {
                    image.close();
                }
            }, cameraHandler);
            cameraOpening = true;
            // 1.35: a geração descarta o callback se stopCamera() rodou no meio da abertura.
            final int openedGeneration = generation;
            manager.openCamera(rear, new CameraDevice.StateCallback() {
                @Override public void onOpened(CameraDevice device) {
                    cameraOpening = false;
                    if (openedGeneration != generation) { device.close(); return; }
                    if (camera != null || !active || isFinishing()) { device.close(); return; }
                    camera = device;
                    openSession(texture);
                }
                @Override public void onDisconnected(CameraDevice device) {
                    cameraOpening = false;
                    if (camera == device) { camera = null; unavailable(); }
                    else device.close();
                }
                @Override public void onError(CameraDevice device, int error) {
                    cameraOpening = false;
                    if (camera == device) { camera = null; unavailable(); }
                    else device.close();
                }
            }, cameraHandler);
            motion.setEnabled(automatic);
            fitPreview();
        } catch (CameraAccessException | RuntimeException | IOException exception) {
            android.util.Log.w("Folha", "Falha ao abrir a câmera", exception);
            cameraOpening = false;
            unavailable();
        }
    }

    /** Abre a sessão de captura com a prévia, os quadros de detecção e a foto JPEG. */
    private void openSession(SurfaceTexture texture) {
        if (camera == null || yuvReader == null || jpegReader == null) return;
        // 1.35: sem o handler da câmera a sessão não pode ser montada; aborta em silêncio.
        if (cameraHandler == null) return;
        openSessionWithOutputs(texture, true, generation);
    }

    /**
     * Monta a sessão; com withYuv, inclui o YUV de detecção. Se a câmera rejeitar a
     * combinação (prévia + YUV + JPEG), tenta de novo só com prévia + JPEG antes de desistir.
     */
    private void openSessionWithOutputs(SurfaceTexture texture, boolean withYuv, int attemptGeneration) {
        if (camera == null || cameraHandler == null) return;
        try {
            if (previewSurface != null) {
                previewSurface.release();
                previewSurface = null;
            }
            previewSurface = new Surface(texture);
            ArrayList<OutputConfiguration> outputs = new ArrayList<>();
            outputs.add(new OutputConfiguration(previewSurface));
            if (withYuv && yuvReader != null) outputs.add(new OutputConfiguration(yuvReader.getSurface()));
            outputs.add(new OutputConfiguration(jpegReader.getSurface()));
            SessionConfiguration configuration = new SessionConfiguration(SessionConfiguration.SESSION_REGULAR,
                    outputs, cameraHandler::post, new CameraCaptureSession.StateCallback() {
                        @Override public void onConfigured(CameraCaptureSession created) {
                            // 1.36: este callback roda na thread da câmera (cameraHandler),
                            // não na main thread. Todo toque de UI (prévia e obturador) precisa
                            // ir para a main thread, senão o Android mata o app com
                            // CalledFromWrongThreadException em shutter.setEnabled().
                            runOnUiThread(() -> {
                                // 1.35: sessão de uma abertura antiga (stopCamera no meio) é descartada.
                                if (attemptGeneration != generation || camera == null) { created.close(); return; }
                                session = created;
                                sessionHasYuv = withYuv;
                                applyPreviewRequest();
                                shutter.setEnabled(true);
                            });
                        }
                        @Override public void onConfigureFailed(CameraCaptureSession created) {
                            // 1.55 (C3): sem a guarda de geração, o retry de uma sessão antiga
                            // montava uma sessão sobre a câmera NOVA com attemptGeneration
                            // obsoleto — o onConfigured a fechava e a câmera nova ficava sem
                            // sessão e sem repeating request (prévia preta). Sessão obsoleta
                            // não tenta nada e não fecha a câmera nova.
                            if (attemptGeneration != generation || camera == null) return;
                            if (withYuv) {
                                android.util.Log.w("Folha", "Sessão com YUV rejeitada; tentando só prévia + JPEG");
                                openSessionWithOutputs(texture, false, attemptGeneration);
                            } else {
                                unavailable();
                            }
                        }
                    });
            camera.createCaptureSession(configuration);
        } catch (CameraAccessException | IllegalArgumentException | IllegalStateException exception) {
            android.util.Log.w("Folha", "Falha ao abrir a sessão de captura", exception);
            // 1.55 (C3): a mesma guarda do onConfigureFailed — uma falha de uma
            // tentativa obsoleta não pode retentar nem fechar a câmera nova.
            if (attemptGeneration != generation || camera == null) return;
            if (withYuv) {
                android.util.Log.w("Folha", "Sessão com YUV rejeitada; tentando só prévia + JPEG");
                openSessionWithOutputs(texture, false, attemptGeneration);
            } else {
                unavailable();
            }
        }
    }

    /** (Re)envia a requisição repetida da prévia, com o foco suportado e o flash atual. */
    private void applyPreviewRequest() {
        if (camera == null || session == null || previewSurface == null) return;
        if (sessionHasYuv && yuvReader == null) return;
        try {
            CaptureRequest.Builder builder = camera.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW);
            builder.addTarget(previewSurface);
            if (sessionHasYuv) builder.addTarget(yuvReader.getSurface());
            // 1.35: usa o modo AF declarado pela câmera (nunca o contínuo se não existir).
            builder.set(CaptureRequest.CONTROL_AF_MODE, afMode);
            applyFlash(builder, false);
            session.setRepeatingRequest(builder.build(), null, cameraHandler);
        } catch (CameraAccessException | IllegalArgumentException | IllegalStateException exception) {
            android.util.Log.w("Folha", "Falha ao iniciar a prévia", exception);
            unavailable();
        }
    }

    /** Mapeia o modo de flash escolhido para a requisição; still indica a foto, não a prévia. */
    private void applyFlash(CaptureRequest.Builder builder, boolean still) {
        if (!flashAvailable) {
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
            builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF);
            return;
        }
        switch (flashMode) {
            case 1: // Automático
                builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON_AUTO_FLASH);
                builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF);
                break;
            case 2: // Ao fotografar
                builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
                builder.set(CaptureRequest.FLASH_MODE,
                        still ? CaptureRequest.FLASH_MODE_SINGLE : CaptureRequest.FLASH_MODE_OFF);
                break;
            case 3: // Lanterna contínua
                builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
                builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_TORCH);
                break;
            default: // Desligado
                builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON);
                builder.set(CaptureRequest.FLASH_MODE, CaptureRequest.FLASH_MODE_OFF);
                break;
        }
    }

    private List<int[]> pictureList(Size[] sizes) {
        ArrayList<int[]> list = new ArrayList<>();
        if (sizes != null) for (Size size : sizes) list.add(new int[] {size.getWidth(), size.getHeight()});
        return list;
    }

    private List<int[]> toList(Size[] sizes) {
        return pictureList(sizes);
    }

    /** Prioriza tamanhos acima de 8 MP sem impedir o uso de câmeras de menor resolução. */
    private int[] automaticPicture(Size[] supported, int[] preview) {
        ArrayList<int[]> all = new ArrayList<>();
        ArrayList<int[]> large = new ArrayList<>();
        if (supported != null) {
            for (Size size : supported) {
                int[] entry = new int[] {size.getWidth(), size.getHeight()};
                // 1.35: o JPEG automático não passa de 4032×3024 — acima disso a sessão
                // é rejeitada em vários aparelhos e o custo de memória dispara.
                if (size.getWidth() > 4032 || size.getHeight() > 3024) continue;
                all.add(entry);
                if (ResolutionOptions.aboveMinimum(size.getWidth(), size.getHeight())) large.add(entry);
            }
        }
        if (all.isEmpty() && supported != null) {
            for (Size size : supported) all.add(new int[] {size.getWidth(), size.getHeight()});
        }
        return chooseSize(large.isEmpty() ? all : large,
                all.isEmpty() ? new int[] {4032, 3024} : all.get(0), 3800, preview[0] / (float) preview[1]);
    }

    /** Melhor modo AF declarado pela câmera: contínuo, automático ou desligado. */
    private static int bestAfMode(int[] modes) {
        if (modes == null) return CaptureRequest.CONTROL_AF_MODE_OFF;
        boolean auto = false;
        for (int mode : modes) {
            if (mode == CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE) {
                return CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE;
            }
            if (mode == CaptureRequest.CONTROL_AF_MODE_AUTO) auto = true;
        }
        return auto ? CaptureRequest.CONTROL_AF_MODE_AUTO : CaptureRequest.CONTROL_AF_MODE_OFF;
    }

    /** Verdadeiro quando a câmera declara a capability de multi-câmera lógica. */
    private static boolean isLogical(CameraCharacteristics info) {
        int[] capabilities = info.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES);
        if (capabilities == null) return false;
        for (int capability : capabilities) {
            if (capability == CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA) return true;
        }
        return false;
    }

    private static boolean hasSizes(StreamConfigurationMap map, Class<?> format) {
        Size[] sizes = map.getOutputSizes(format);
        return sizes != null && sizes.length > 0;
    }

    private static boolean hasSizes(StreamConfigurationMap map, int format) {
        Size[] sizes = map.getOutputSizes(format);
        return sizes != null && sizes.length > 0;
    }

    /** Confere se um tamanho existe na lista de saída do mapa para aquele formato. */
    private static boolean isSupportedSize(StreamConfigurationMap map, Class<?> format, int width, int height) {
        Size[] sizes = map.getOutputSizes(format);
        if (sizes == null) return false;
        for (Size size : sizes) {
            if (size.getWidth() == width && size.getHeight() == height) return true;
        }
        return false;
    }

    private static boolean isSupportedSize(StreamConfigurationMap map, int format, int width, int height) {
        Size[] sizes = map.getOutputSizes(format);
        if (sizes == null) return false;
        for (Size size : sizes) {
            if (size.getWidth() == width && size.getHeight() == height) return true;
        }
        return false;
    }

    private void showResolutions() {
        if (camera == null || takingPhoto || supportedPictures == null || selectablePictures == null) return;
        ArrayList<int[]> available = ResolutionOptions.usable(supportedPictures);
        if (available.isEmpty()) return;
        int limit = Settings.exportLimitPixels();
        String[] titles = new String[available.size() + 1];
        titles[0] = "Auto";
        String saved = Settings.pictureSize();
        int selected = 0;
        for (int i = 0; i < available.size(); i++) {
            int[] size = available.get(i);
            String note = ResolutionOptions.exportNote(size[0], size[1], limit);
            titles[i + 1] = ResolutionOptions.label(size[0], size[1]) + (note == null ? "" : "\n" + note);
            if (ResolutionOptions.key(size[0], size[1]).equals(saved)) selected = i + 1;
        }
        choosingFlash = true;
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle("Resolução da foto")
                .setSingleChoiceItems(titles, selected, (picker, choice) -> {
                    picker.dismiss();
                    if (camera == null || takingPhoto) return;
                    Settings.setPictureSize(this, choice == 0 ? ResolutionOptions.AUTO
                            : ResolutionOptions.key(available.get(choice - 1)[0], available.get(choice - 1)[1]));
                    // Mostra o estado novo na hora; o restart confirma o mesmo valor ao reabrir.
                    setResolutionLabel(choice == 0 ? "Auto"
                            : ResolutionOptions.megapixels(available.get(choice - 1)[0], available.get(choice - 1)[1]));
                    restartCamera();
                }).setNegativeButton("Cancelar", null)
                .setNeutralButton("Sobre a exportação", (picker, which) -> new AlertDialog.Builder(this)
                        .setTitle("Resolução e exportação")
                        .setMessage("A foto é salva na resolução escolhida. Após o recorte, o PDF e o JPEG usam até "
                                + limit + " px no lado maior. Para exportar com mais detalhe, "
                                + "mude \"Detalhe na exportação\" em Ajustes. Resoluções altas usam mais memória.")
                        .setPositiveButton("Entendi", null).show())
                .create();
        dialog.setOnDismissListener(closed -> {
            choosingFlash = false;
            stability.clear();
        });
        dialog.show();
    }

    /** Reabre a câmera com a resolução salva; as páginas já fotografadas continuam na lista. */
    private void restartCamera() {
        SurfaceTexture texture = preview.getSurfaceTexture();
        if (texture == null) return;
        stopCamera();
        startCamera(texture);
        if ((camera != null || cameraOpening) && !captures.isEmpty()) {
            Toast.makeText(this, "Resolução alterada. As " + captures.size() + " páginas já fotografadas foram mantidas.",
                    Toast.LENGTH_SHORT).show();
        }
    }

    /** Registra o tamanho real do JPEG gravado, para conferir se a resolução escolhida foi aplicada. */
    private void reportCaptureDimensions(int width, int height, int bytes) {
        if (width <= 0) return;
        String report = ResolutionOptions.label(width, height)
                + " · " + String.format(Locale.getDefault(), "%.1f MB", bytes / 1048576f);
        android.util.Log.i("Folha", "Foto capturada: " + report + pictureSize(width, height));
        if (batch) Toast.makeText(this, "Página " + captures.size() + " · " + report, Toast.LENGTH_SHORT).show();
    }

    private String pictureSize(int width, int height) {
        String chosen = Settings.pictureSize();
        return chosen.isEmpty() ? " (automática)" : " (escolhida " + chosen + ")";
    }

    private void showFlashModes() {
        if (camera == null || takingPhoto || !flashAvailable) return;
        ArrayList<Integer> options = new ArrayList<>();
        ArrayList<String> titles = new ArrayList<>();
        int selected = -1;
        for (int i = 0; i < FLASH_LABELS.length; i++) {
            if (i == flashMode) selected = options.size();
            options.add(i);
            titles.add(FLASH_LABELS[i]);
        }
        choosingFlash = true;
        AlertDialog flashDialog = new AlertDialog.Builder(this).setTitle("Flash da câmera")
                .setSingleChoiceItems(titles.toArray(new String[0]), selected, (dialog, choice) -> {
                    dialog.dismiss();
                    if (camera == null || takingPhoto) return;
                    int mode = options.get(choice);
                    flashMode = mode;
                    setFlashLabel();
                    applyPreviewRequest();
                    stability.clear();
                }).setNegativeButton("Cancelar", null).create();
        flashDialog.setOnDismissListener(dialog -> {
            choosingFlash = false;
            stability.clear();
        });
        flashDialog.show();
    }

    private int[] chooseSize(List<int[]> sizes, int[] fallback, int ideal, float ratio) {
        if (sizes == null || sizes.isEmpty()) return fallback;
        int[] best = sizes.get(0);
        double bestScore = Double.POSITIVE_INFINITY;
        for (int[] size : sizes) {
            double score = Math.abs(Math.log(size[0] / (double) ideal))
                    + 3 * Math.abs(size[0] / (double) size[1] - ratio);
            if (score < bestScore) { best = size; bestScore = score; }
        }
        return best;
    }

    private void fitPreview() {
        if (previewSize == null || viewport.getWidth() == 0 || viewport.getHeight() == 0) return;
        boolean sideways = rotation == 90 || rotation == 270;
        int width = sideways ? previewSize.getHeight() : previewSize.getWidth();
        int height = sideways ? previewSize.getWidth() : previewSize.getHeight();
        float scale = Math.min(viewport.getWidth() / (float) width, viewport.getHeight() / (float) height);
        int fittedWidth = Math.round(width * scale), fittedHeight = Math.round(height * scale);
        preview.setLayoutParams(centered(fittedWidth, fittedHeight));
        outline.setLayoutParams(centered(fittedWidth, fittedHeight));
    }

    /**
     * Copia um quadro YUV_420_888 para o formato NV21 esperado por PreviewLuma.
     * 1.35: valida o tamanho da imagem contra o buffer de destino, limita o cropRect
     * aos limites da imagem e confere cada índice antes de ler; qualquer inconsistência
     * descarta o quadro (false) em vez de lançar.
     * 1.49 (P10b, decidido): a cópia do croma é MANTIDA, mesmo sendo ~1/3 do
     * trabalho do toNv21 — o fallback cromático ao vivo (P2) lê o plano UV
     * deste buffer, e pular a cópia quebraria o fallback. Custo estimado:
     * ~w*h/2 bytes por quadro entregue (~460 KB a 960x720), cópia simples
     * de bytes; a detecção em si (flood fill a 360 px) domina o custo.
     */
    private static boolean toNv21(Image image, byte[] out) {
        if (image.getFormat() != ImageFormat.YUV_420_888) return false;
        Image.Plane[] planes = image.getPlanes();
        if (planes == null || planes.length < 3) return false;
        int width = image.getWidth(), height = image.getHeight();
        if (width <= 0 || height <= 0 || out == null || out.length != width * height * 3 / 2) return false;
        android.graphics.Rect crop = image.getCropRect();
        if (crop == null) return false;
        // Clamp do cropRect parcial aos limites da imagem.
        int cl = Math.max(0, Math.min(crop.left, width - 1));
        int ct = Math.max(0, Math.min(crop.top, height - 1));
        int cw = Math.max(0, Math.min(crop.width(), width - cl));
        int ch = Math.max(0, Math.min(crop.height(), height - ct));
        if (cw <= 0 || ch <= 0) return false;
        Image.Plane y = planes[0];
        if (y == null) return false;
        ByteBuffer yBuffer = y.getBuffer();
        if (yBuffer == null) return false;
        int yRowStride = y.getRowStride();
        if (cl == 0 && ct == 0 && cw == width && ch == height && yRowStride == width
                && yBuffer.remaining() >= width * height) {
            yBuffer.get(out, 0, width * height);
        } else {
            for (int row = 0; row < ch; row++) {
                int pos = (ct + row) * yRowStride + cl;
                if (pos < 0 || pos >= yBuffer.limit()) continue;
                int readable = Math.min(cw, yBuffer.limit() - pos);
                if (readable <= 0) continue;
                yBuffer.position(pos);
                yBuffer.get(out, row * width, readable);
            }
        }
        Image.Plane u = planes[1], v = planes[2];
        if (u == null || v == null) return false;
        int chromaWidth = width / 2, chromaHeight = height / 2;
        int uvOffset = width * height;
        ByteBuffer uBuffer = u.getBuffer(), vBuffer = v.getBuffer();
        if (uBuffer == null || vBuffer == null) return false;
        int uRowStride = u.getRowStride(), vRowStride = v.getRowStride();
        int uPixelStride = u.getPixelStride(), vPixelStride = v.getPixelStride();
        if (uPixelStride <= 0 || vPixelStride <= 0) return false;
        for (int row = 0; row < chromaHeight; row++) {
            int uRow = (ct / 2 + row) * uRowStride + (cl / 2) * uPixelStride;
            int vRow = (ct / 2 + row) * vRowStride + (cl / 2) * vPixelStride;
            if (uRow < 0 || vRow < 0 || uRow >= uBuffer.limit() || vRow >= vBuffer.limit()) continue;
            // Limita as colunas ao que cabe em cada buffer antes de ler.
            int cols = chromaWidth;
            while (cols > 0 && uRow + (cols - 1) * uPixelStride >= uBuffer.limit()) cols--;
            while (cols > 0 && vRow + (cols - 1) * vPixelStride >= vBuffer.limit()) cols--;
            for (int col = 0; col < cols; col++) {
                int uvIndex = uvOffset + (row * chromaWidth + col) * 2;
                out[uvIndex] = vBuffer.get(vRow + col * vPixelStride);
                out[uvIndex + 1] = uBuffer.get(uRow + col * uPixelStride);
            }
        }
        return true;
    }

    private void frame(byte[] bytes) {
        long now = SystemClock.elapsedRealtime();
        if (takingPhoto || analyzing || now - lastFrame < 190
                || bytes == null || bytes.length < frameSize.getWidth() * frameSize.getHeight()) return;
        lastFrame = now;
        PreviewLuma sample = PreviewLuma.read(bytes, frameSize.getWidth(), frameSize.getHeight(), rotation);
        if (sample == null) return;
        // 1.49 (P2): o sinal cromático é amostrado junto, no mesmo quadro, para o
        // fallback — ler depois, na thread do detector, correria o risco de o
        // buffer NV21 já ter sido reescrito pelo próximo quadro da câmera.
        // Custa uma amostragem a mais por quadro analisado (~5 fps); só é usado
        // se a luma não achar contorno.
        PreviewLuma chroma = PreviewLuma.readChroma(bytes, frameSize.getWidth(), frameSize.getHeight(), rotation);
        // 1.60: pista de cor quando um documento com cor conhecida está
        // selecionado no seletor de formato (CIN verde, CNH/passaporte
        // azul). A amostra RGB é lida aqui, na thread da câmera, pelo
        // mesmo motivo do croma: o buffer NV21 pode ser reescrito pelo
        // próximo quadro antes da thread do detector ler. O final é
        // exigido pelo lambda do detector, que captura a pista.
        ColorHint.HueRange colorRange = ColorHint.rangeFor(Settings.realSizeSelected(), Settings.realSizeDoc());
        ColorHint builtHint = null;
        if (colorRange != null) {
            PreviewHue hue = PreviewHue.read(bytes, frameSize.getWidth(), frameSize.getHeight(), rotation);
            if (hue != null) builtHint = ColorHint.fromRgb(hue.pixels, hue.width, hue.height, colorRange);
        }
        final ColorHint colorHint = builtHint;
        // 1.49 (P7): cantos do quadro anterior, clonados aqui (thread da
        // câmera) para o rastreador usar na thread do detector sem tocar na
        // View. O corners() já devolve uma cópia defensiva (1.55, C8).
        float[] previous = outline.corners();
        int session = generation;
        analyzing = true;
        detector.execute(() -> {
            // 1.55 (C1): a cadeia vive em FrameDetector.detect(), que nunca
            // lança — uma exceção na detecção vira null e é registrada, em
            // vez de matar a thread do detector com analyzing=true.
            final float[] detected = FrameDetector.detect(sample, chroma, previous, colorHint);
            runOnUiThread(() -> {
                // 1.55 (C1): analyzing volta a false SEMPRE, antes de qualquer
                // retorno — antes, o early return de geração obsoleta também
                // o deixava true para sempre, travando a detecção.
                analyzing = false;
                if (session != generation) return;
                if (!takingPhoto && active) {
                    long checkedAt = SystemClock.elapsedRealtime();
                    boolean phoneSteady = motion.isSteady(checkedAt);
                    outline.update(detected);
                    // 1.49 (P3): estabilidade e disparo leem o contorno FILTRADO
                    // (outline.corners()), não o resultado cru. Na primeira
                    // detecção o filtro ainda está em "pending" e corners() é
                    // null: a âncora só começa no quadro seguinte (~190 ms).
                    float[] filtered = outline.corners();
                    // Estado estável só para o desenho (leitura, sem travar nada):
                    // o contorno continua verde-menta; o vermelho vive no anel
                    // de progresso do disparador, alimentado logo abaixo.
                    outline.setStable(automatic && stability.isSettled(filtered, checkedAt, phoneSteady));
                    shutter.setProgress(automatic
                            ? stability.progress(filtered, checkedAt, phoneSteady) : 0f);
                    if (filtered == null) {
                        hint.setText("Aponte para o documento");
                        setHintDot(false);
                    } else if (automatic) {
                        hint.setText("Mantenha firme");
                        setHintDot(true);
                    } else {
                        hint.setText("Bordas encontradas");
                        setHintDot(false);
                    }
                    if (automatic && !choosingFlash && stability.ready(filtered, checkedAt, phoneSteady)) capture();
                }
            });
        });
    }

    /** Estimativa do JPEG de uma foto (1.55, P5): 8 MB cobre a foto cheia do aparelho. */
    private static final long CAPTURE_ESTIMATE_BYTES = 8L * 1024 * 1024;

    private void capture() {
        if (camera == null || session == null || takingPhoto) return;
        // 1.55 (P5): sem espaço, não dispara — antes, a foto falhava no
        // saveCapture sem avisar o motivo. O aviso usa o mesmo texto das
        // exportações ("Espaço insuficiente: são necessários X livres.").
        if (!StorageSpace.hasSpace(getCacheDir(), CAPTURE_ESTIMATE_BYTES)) {
            Toast.makeText(this, "Espaço insuficiente: são necessários "
                    + StorageSpace.formatSize(CAPTURE_ESTIMATE_BYTES) + " livres.", Toast.LENGTH_LONG).show();
            return;
        }
        stability.photographed(outline.corners());
        takingPhoto = true;
        shutter.setEnabled(false);
        shutter.setProgress(0f);
        updateCount();
        try {
            CaptureRequest.Builder builder = camera.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE);
            builder.addTarget(jpegReader.getSurface());
            // 1.35: usa o modo AF declarado pela câmera (nunca o contínuo se não existir).
            builder.set(CaptureRequest.CONTROL_AF_MODE, afMode);
            builder.set(CaptureRequest.JPEG_ORIENTATION, rotation);
            applyFlash(builder, true);
            session.capture(builder.build(), new CameraCaptureSession.CaptureCallback() {
                @Override public void onCaptureFailed(CameraCaptureSession failedSession, CaptureRequest request,
                        CaptureFailure failure) {
                    runOnUiThread(() -> {
                        if (takingPhoto) {
                            Toast.makeText(LiveScanActivity.this, "Não foi possível salvar a foto.",
                                    Toast.LENGTH_LONG).show();
                            restartPreview();
                        }
                    });
                }
            }, cameraHandler);
            // 1.55 (C2): arma o watchdog — se o JPEG não chegar e ninguém falhar a
            // captura, ele destrava a câmera em CAPTURE_TIMEOUT_MS.
            shutter.postDelayed(captureWatchdog, CAPTURE_TIMEOUT_MS);
        } catch (CameraAccessException | IllegalArgumentException | IllegalStateException exception) {
            unavailable();
        }
    }

    /** Salva o JPEG da foto em ScanFiles.temporary(), como a captura antiga fazia. */
    private void saveCapture(byte[] jpeg) {
        if (jpeg == null || jpeg.length == 0) {
            runOnUiThread(() -> {
                Toast.makeText(this, "Não foi possível salvar a foto.", Toast.LENGTH_LONG).show();
                restartPreview();
            });
            return;
        }
        String filename = "capture-" + UUID.randomUUID() + ".jpg";
        java.io.File target = ScanFiles.temporary(this, filename);
        boolean isBatch = batch;
        io.execute(() -> {
            android.graphics.Bitmap thumb = null;
            int width = 0, height = 0;
            try (FileOutputStream output = new FileOutputStream(target)) {
                output.write(jpeg);
                BitmapFactory.Options bounds = new BitmapFactory.Options();
                bounds.inJustDecodeBounds = true;
                BitmapFactory.decodeFile(target.getPath(), bounds);
                width = bounds.outWidth;
                height = bounds.outHeight;
                if (isBatch) {
                    BitmapFactory.Options sample = new BitmapFactory.Options();
                    sample.inSampleSize = 24;
                    thumb = BitmapFactory.decodeFile(target.getPath(), sample);
                }
            } catch (IOException exception) {
                target.delete();
                if (thumb != null) thumb.recycle();
                runOnUiThread(() -> {
                    if (isFinishing() || isDestroyed() || !active) return;
                    Toast.makeText(this, "Não foi possível salvar a foto.", Toast.LENGTH_LONG).show();
                    restartPreview();
                });
                return;
            }
            final android.graphics.Bitmap readyThumb = thumb;
            final int capturedWidth = width, capturedHeight = height;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) {
                    // 1.55 (C7): a foto foi escrita mas a Activity está
                    // saindo — o arquivo nunca entraria em captures: apaga
                    // para não ficar órfão no cache.
                    target.delete();
                    if (readyThumb != null) readyThumb.recycle();
                    return;
                }
                captures.add(filename);
                if (isBatch) showCaptureToast(captures.size());
                if (lastPhoto != null && readyThumb != null) lastPhoto.setImageBitmap(readyThumb);
                else if (readyThumb != null) readyThumb.recycle();
                reportCaptureDimensions(capturedWidth, capturedHeight, jpeg.length);
                if (!active) return;
                if (isBatch) restartPreview(); else deliver();
            });
        });
    }

    /** Na Camera2 a prévia continua rodando durante a foto; só restaura o estado da tela. */
    private void restartPreview() {
        takingPhoto = false;
        shutter.removeCallbacks(captureWatchdog);
        outline.clear();
        hint.setText("Aponte para o próximo documento");
        setHintDot(false);
        shutter.setEnabled(true);
        updateCount();
    }

    /**
     * Aviso de contagem do modo lote (1.47): mostra o total de páginas no
     * círculo vermelho, com a prévia escurecida pelo véu, e some sozinho
     * após {@link CaptureToastState#VISIBLE_MS} ms com fade-out. Só é chamado
     * depois que a foto ENTROU no lote (captures.add); falha de captura não
     * passa por aqui, então o aviso nunca aparece sem a foto no lote. Não
     * trava nem atrasa a próxima captura: takingPhoto já volta a false em
     * restartPreview(), independente do aviso. Se outra foto entrar enquanto
     * o aviso ainda está visível, o temporizador recomeça com o novo total.
     */
    private void showCaptureToast(int total) {
        if (captureToast == null || captureToastNumber == null) return;
        captureToastState.onCaptured(total);
        captureToast.removeCallbacks(hideCaptureToast);
        captureToast.animate().cancel();
        captureToastNumber.setText(String.valueOf(captureToastState.number()));
        captureToast.setAlpha(1f);
        captureToast.setVisibility(View.VISIBLE);
        captureToast.postDelayed(hideCaptureToast, CaptureToastState.VISIBLE_MS);
    }

    /** Contagem do lote: selo sobre a miniatura; a miniatura só existe em modo lote. */
    private void updateCount() {
        int count = captures.size();
        if (badge != null) {
            badge.setText(String.valueOf(count));
            badge.setVisibility(count > 0 ? View.VISIBLE : View.GONE);
            badge.setContentDescription(count + (count == 1 ? " página no lote" : " páginas no lote"));
        }
        if (lastPhoto != null) lastPhoto.setEnabled(count > 0 && !takingPhoto);
    }

    /** Índice da página a editar ao voltar, devolvido no resultado (-1 = só entregar o lote). */
    static final String EDIT_INDEX = "edit_index";

    /** Índice em {@code captures} da foto em que a revisão deve abrir (-1 = manter a foto atual).
     * Usado pelo toque na miniatura: a revisão abre na última foto, sem abrir o editor. */
    static final String REVIEW_INDEX = "review_index";

    private void deliver() { deliver(-1, -1); }

    /** Toque na miniatura: entrega o lote e pede a revisão naquela foto, sem editor. */
    private void deliverReview(int reviewIndex) { deliver(-1, reviewIndex); }

    private void deliver(int editIndex, int reviewIndex) {
        if (captures.isEmpty()) return;
        delivered = true;
        Intent result = new Intent().putStringArrayListExtra(CAPTURES, new ArrayList<>(captures));
        if (editIndex >= 0) result.putExtra(EDIT_INDEX, editIndex);
        if (reviewIndex >= 0) result.putExtra(REVIEW_INDEX, reviewIndex);
        setResult(RESULT_OK, result);
        finish();
    }

    /**
     * Mostra "Câmera indisponível" e fecha a tela. 1.36: pode ser chamado a partir
     * dos callbacks da câmera (onDisconnected, onError, onConfigureFailed e os
     * catch de openSession/applyPreviewRequest), que rodam na thread "camera".
     * Toast, finish() e os toques de UI de stopCamera() precisam rodar na
     * main thread, então todo o corpo é postado para ela.
     */
    private void unavailable() {
        runOnUiThread(() -> {
            stopCamera();
            Toast.makeText(this, "Câmera indisponível. Você pode importar uma foto.", Toast.LENGTH_LONG).show();
            if (captures.isEmpty()) finish(); else deliver();
        });
    }

    private void stopCamera() {
        // 1.36: stopCamera() toca Views (outline, shutter, contagem). Se vier de um
        // callback da câmera, volta para a main thread antes de mexer nelas.
        if (android.os.Looper.myLooper() != android.os.Looper.getMainLooper()) {
            runOnUiThread(this::stopCamera);
            return;
        }
        motion.setEnabled(false);
        stability.clear();
        generation++;
        analyzing = false;
        takingPhoto = false;
        shutter.removeCallbacks(captureWatchdog);
        cameraOpening = false;
        if (session != null) {
            session.close();
            session = null;
        }
        sessionHasYuv = false;
        if (camera != null) {
            camera.close();
            camera = null;
        }
        if (yuvReader != null) {
            yuvReader.close();
            yuvReader = null;
        }
        if (jpegReader != null) {
            jpegReader.close();
            jpegReader = null;
        }
        if (previewSurface != null) {
            previewSurface.release();
            previewSurface = null;
        }
        if (cameraThread != null) {
            cameraThread.quitSafely();
            cameraThread = null;
            cameraHandler = null;
        }
        outline.clear();
        shutter.setEnabled(false);
        shutter.setProgress(0f);
        updateCount();
    }

    private final class Outline extends View {
        /** Verde-menta fixo da detecção (independente do tema), como na referência. */
        private static final int MINT = 0xff7CF2C0;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        /** 1.49 (P3): o estado temporal vive no filtro puro; esta View só desenha. */
        private final OutlineFilter filter = new OutlineFilter();
        /** Verdadeiro quando a folha está parada sobre a âncora há tempo suficiente (só visual). */
        private boolean stable;

        Outline() { super(LiveScanActivity.this); }

        /** Contorno filtrado, ou null quando não há contorno (cópia defensiva, 1.55, C8). */
        float[] corners() { return filter.snapshot(); }

        void clear() {
            filter.clear();
            stable = false;
            invalidate();
        }

        void setStable(boolean settled) {
            if (stable != settled) {
                stable = settled;
                invalidate();
            }
        }

        void update(float[] detected) {
            filter.update(detected);
            invalidate();
        }

        /** Um braço da cantoneira: do vértice, ao longo da aresta, até o canto vizinho. */
        private void drawArm(Canvas canvas, float x, float y, float targetX, float targetY, float arm) {
            float dx = targetX - x, dy = targetY - y;
            float length = (float) Math.hypot(dx, dy);
            if (length <= 0) return;
            canvas.drawLine(x, y, x + dx / length * arm, y + dy / length * arm, paint);
        }

        @Override protected void onDraw(Canvas canvas) {
            float[] corners = filter.corners;
            if (corners == null) {
                // Procura: quatro cantos claros no limite do viewport, sem cor de tema.
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(3));
                paint.setColor(0xccf3f6f2);
                float inset = dp(24), arm = dp(26);
                float w = getWidth(), h = getHeight();
                canvas.drawLines(new float[] {
                        inset, inset + arm, inset, inset, inset, inset, inset + arm, inset,
                        w - inset - arm, inset, w - inset, inset, w - inset, inset, w - inset, inset + arm,
                        w - inset, h - inset - arm, w - inset, h - inset,
                        w - inset, h - inset, w - inset - arm, h - inset,
                        inset + arm, h - inset, inset, h - inset, inset, h - inset, inset, h - inset - arm,
                }, paint);
            } else {
                // Detectado: contorno fino verde-menta ligando os quatro cantos
                // reais da folha, mais cantoneiras sobre cada vértice, com os
                // braços ao longo das arestas (não alinhados à tela). A cor é
                // fixa, independente do tema; estável só engrossa o traço — o
                // vermelho vive no anel de progresso do disparador.
                float w = getWidth(), h = getHeight();
                Path path = new Path();
                path.moveTo(corners[0] * w, corners[1] * h);
                for (int i = 2; i < 8; i += 2) path.lineTo(corners[i] * w, corners[i + 1] * h);
                path.close();
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(stable ? 3 : 2));
                paint.setColor(MINT);
                canvas.drawPath(path, paint);
                paint.setStrokeWidth(dp(3));
                float arm = dp(26);
                for (int i = 0; i < 4; i++) {
                    float x = corners[i * 2] * w, y = corners[i * 2 + 1] * h;
                    int next = (i + 1) % 4, prev = (i + 3) % 4;
                    drawArm(canvas, x, y, corners[next * 2] * w, corners[next * 2 + 1] * h, arm);
                    drawArm(canvas, x, y, corners[prev * 2] * w, corners[prev * 2 + 1] * h, arm);
                }
            }
        }
    }
}
