package br.folha.scanner;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.IOException;

/**
 * Prévia do ajuste da imagem na folha antes de salvar o PDF.
 *
 * Mostra a primeira página na folha (só quando a folha é A4 — exceto com
 * um documento selecionado, 1.58: o Tamanho real mostra o documento no
 * tamanho exato sobre a folha escolhida, A5, Carta, Ofício, A6...) usando o MESMO
 * cálculo que o PDF final usa ({@link ScanPdf#placeImage(int, int, float, float, int)}
 * ou {@link ScanPdf#realSizeRect(int, int, double, double, float, float)}):
 * em "Preencher folha" a imagem cobre a folha inteira e a parte que sai da folha
 * aparece escurecida — é o que será recortado, sem deformar a imagem; em
 * "Manter imagem inteira" a imagem aparece inteira, centralizada com as margens
 * que o PDF vai ter. Com um tamanho menor que a folha (1.59, aba "Tamanhos"),
 * a imagem vai para dentro da caixa daquele tamanho, centralizada na folha —
 * a prévia desenha a caixa tracejada e escurece o que sai dela, com o mesmo
 * cálculo do PDF ({@link ScanPdf#contentBoxRect(int, int, DocumentFormat, DocumentFormat, float, float)}).
 * Com um documento selecionado no seletor de formato
 * (1.57), o ajuste efetivo é o tamanho real: a prévia mostra o documento no
 * tamanho exato dele sobre a folha, em escala — e com 2 páginas no lote, a
 * segunda aparece como contorno tracejado na mesma folha — sem oferecer os
 * modos de papel (o documento é escolhido no seletor de formato, não aqui).
 * O usuário confirma com "Salvar PDF"; o modo escolhido é gravado em
 * {@link Settings} e vale para a exportação que segue. Cancelar aborta a
 * exportação sem salvar nada.
 *
 * Se a primeira página não puder ser carregada, a exportação segue sem a
 * prévia, para um erro de prévia nunca bloquear o salvamento.
 */
final class ImageFitPreview {
    private ImageFitPreview() {}

    /** Carrega a primeira página como ela vai para o PDF (já recortada e filtrada). */
    interface FirstPage {
        Bitmap load() throws IOException;

        /** Folha da primeira página (o modelo do recorte dela, ou a folha global). */
        default DocumentFormat sheetFormat() {
            return DocumentFormat.forPageIndex(Settings.pageIndex());
        }

        /** Quantas páginas vão para o PDF (1.57: 2 páginas mostram o par na prévia). */
        default int pageCount() { return 1; }
    }

    /**
     * Mostra a prévia e chama {@code onConfirm} quando o usuário confirma.
     * Quando a folha da primeira página não é A4, chama {@code onConfirm}
     * direto, sem prévia — o ajuste com prévia só existe para o A4, exceto
     * com um documento selecionado (1.58): o Tamanho real mostra o
     * documento no tamanho exato sobre a folha escolhida.
     */
    static void show(Activity activity, FirstPage firstPage, Runnable onConfirm) {
        if (firstPage.sheetFormat() != DocumentFormat.A4 && !Settings.realSizeSelected()) {
            onConfirm.run();
            return;
        }
        new Thread(() -> {
            Bitmap bitmap;
            try {
                bitmap = firstPage.load();
            } catch (Exception failed) {
                bitmap = null;
            }
            Bitmap page = bitmap;
            int count = firstPage.pageCount();
            activity.runOnUiThread(() -> {
                if (activity.isFinishing() || activity.isDestroyed()) {
                    if (page != null) page.recycle();
                    return;
                }
                if (page == null) {
                    onConfirm.run();
                    return;
                }
                showDialog(activity, firstPage.sheetFormat(), page, onConfirm, count);
            });
        }, "image-fit-preview").start();
    }

    private static void showDialog(Activity activity, DocumentFormat sheetFormat, Bitmap page,
                                   Runnable onConfirm, int pageCount) {
        // Com um documento selecionado no seletor de formato, o ajuste
        // efetivo é o tamanho real (1.57): a prévia mostra o documento no
        // tamanho exato e não oferece os modos de papel. Sem documento, os
        // dois modos de sempre.
        boolean documentSelected = Settings.realSizeSelected();
        int[] selected = {documentSelected ? ScanPdf.FIT_REAL_SIZE : Settings.imageFitIndex()};
        double[] realSize = RealSizeDoc.sizeMm(Settings.realSizeDoc(),
                Settings.realSizeManualWidthMm(), Settings.realSizeManualHeightMm());

        ScrollView scroll = new ScrollView(activity);
        LinearLayout layout = new LinearLayout(activity);
        layout.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(activity, 16);
        layout.setPadding(pad, pad, pad, pad);
        scroll.addView(layout);

        TextView caption = new TextView(activity);
        // 1.59: com um tamanho menor que a folha, a legenda diz a caixa.
        float[] box = previewBox(page, sheetFormat);
        float[] sheet = ScanPdf.sheetSize(page.getWidth(), page.getHeight(),
                sheetFormat.sheetWidthPt(), sheetFormat.sheetHeightPt());
        boolean boxSmaller = box != null
                && (box[2] < sheet[0] - 0.5f || box[3] < sheet[1] - 0.5f);
        caption.setText(boxSmaller
                ? "Prévia da primeira página: caixa " + Settings.sizePaper().name
                        + " na folha " + sheetFormat.name + "."
                : "Prévia da primeira página na folha " + sheetFormat.name + ".");
        caption.setTextSize(14);
        caption.setPadding(0, 0, 0, dp(activity, 8));
        layout.addView(caption);

        FitView view = new FitView(activity, page, sheetFormat, selected[0],
                realSize[0], realSize[1], pageCount, box);
        layout.addView(view, new LinearLayout.LayoutParams(-1, dp(activity, 380)));

        TextView note = new TextView(activity);
        note.setTextSize(13);
        note.setPadding(0, dp(activity, 8), 0, 0);

        if (!documentSelected) {
            RadioGroup modes = new RadioGroup(activity);
            modes.setOrientation(RadioGroup.VERTICAL);
            RadioButton fill = new RadioButton(activity);
            fill.setId(View.generateViewId());
            fill.setText(Settings.IMAGE_FIT[ScanPdf.FIT_FILL]);
            RadioButton contain = new RadioButton(activity);
            contain.setId(View.generateViewId());
            contain.setText(Settings.IMAGE_FIT[ScanPdf.FIT_CONTAIN]);
            modes.addView(fill);
            modes.addView(contain);
            modes.check(selected[0] == ScanPdf.FIT_CONTAIN ? contain.getId() : fill.getId());
            layout.addView(modes);
            modes.setOnCheckedChangeListener((group, checkedId) -> {
                selected[0] = checkedId == contain.getId() ? ScanPdf.FIT_CONTAIN : ScanPdf.FIT_FILL;
                view.setFit(selected[0]);
                note.setText(noteFor(selected[0], Settings.realSizeDoc(),
                        Settings.realSizeManualWidthMm(), Settings.realSizeManualHeightMm(),
                        page, sheetFormat, pageCount));
            });
        }

        note.setText(noteFor(selected[0], Settings.realSizeDoc(),
                Settings.realSizeManualWidthMm(), Settings.realSizeManualHeightMm(),
                page, sheetFormat, pageCount));
        layout.addView(note);

        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle("Ajuste da imagem")
                .setView(scroll)
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Salvar PDF", (d, which) -> {
                    if (!documentSelected) Settings.setImageFit(activity, selected[0]);
                    onConfirm.run();
                })
                .create();
        dialog.setOnDismissListener(d -> {
            if (!page.isRecycled()) page.recycle();
        });
        dialog.show();
    }

    /**
     * Caixa do conteúdo na folha para a prévia (1.59); null no Tamanho real
     * (a caixa é o próprio documento, desenhada pelo caminho real).
     */
    private static float[] previewBox(Bitmap page, DocumentFormat sheetFormat) {
        if (Settings.realSizeSelected()) return null;
        float[] sheet = ScanPdf.sheetSize(page.getWidth(), page.getHeight(),
                sheetFormat.sheetWidthPt(), sheetFormat.sheetHeightPt());
        return ScanPdf.contentBoxRect(page.getWidth(), page.getHeight(), Settings.sizePaper(),
                DocumentFormat.forPageIndex(Settings.pageIndex()), sheet[0], sheet[1]);
    }

    private static String noteFor(int fit, RealSizeDoc doc, double manualWidthMm, double manualHeightMm,
                                  Bitmap page, DocumentFormat sheetFormat, int pageCount) {
        if (fit == ScanPdf.FIT_REAL_SIZE) {
            double[] size = RealSizeDoc.sizeMm(doc, manualWidthMm, manualHeightMm);
            String sizeText = doc.labelWithSize(manualWidthMm, manualHeightMm);
            if (pageCount == 2) {
                float[] sheet = ScanPdf.sheetSize(page.getWidth(), page.getHeight(),
                        sheetFormat.sheetWidthPt(), sheetFormat.sheetHeightPt());
                boolean pair = ScanPdf.realSizePairRects(page.getWidth(), page.getHeight(),
                        page.getWidth(), page.getHeight(), size[0], size[1], sheet[0], sheet[1]) != null;
                return pair
                        ? "Frente e verso na mesma folha, cada um no tamanho real (" + sizeText + ")."
                        : "As duas páginas não cabem juntas na folha; cada uma vai numa folha, no tamanho real ("
                                + sizeText + ").";
            }
            return "O documento vai para a folha no tamanho real (" + sizeText + "), sem ampliar nem cortar.";
        }
        // 1.59: com um tamanho menor que a folha, a nota fala da caixa.
        float[] box = previewBox(page, sheetFormat);
        float[] sheet = ScanPdf.sheetSize(page.getWidth(), page.getHeight(),
                sheetFormat.sheetWidthPt(), sheetFormat.sheetHeightPt());
        boolean boxSmaller = box != null
                && (box[2] < sheet[0] - 0.5f || box[3] < sheet[1] - 0.5f);
        if (!boxSmaller) {
            return fit == ScanPdf.FIT_CONTAIN
                    ? "A imagem inteira cabe na folha, com margens brancas. Nada é recortado."
                    : "As áreas escurecidas nas bordas serão recortadas. A imagem não é deformada.";
        }
        String sizeName = Settings.sizePaper().name;
        return fit == ScanPdf.FIT_CONTAIN
                ? "A imagem inteira cabe na caixa " + sizeName + ", no meio da folha "
                        + sheetFormat.name + ". Nada é recortado."
                : "A imagem cobre a caixa " + sizeName + " no meio da folha " + sheetFormat.name
                        + "; o que sai da caixa é recortado. A imagem não é deformada.";
    }

    private static int dp(Activity activity, int size) {
        return Math.round(size * activity.getResources().getDisplayMetrics().density);
    }

    /**
     * Desenha a folha e a imagem com o mesmo cálculo do PDF: a folha em pontos
     * é mapeada para a tela e o retângulo de {@link ScanPdf#placeImage} (ou de
     * {@link ScanPdf#realSizeRect}) é convertido de coordenadas do PDF (origem
     * embaixo, à esquerda) para coordenadas da tela (origem em cima, à esquerda).
     * Em "Preencher folha" o retângulo é maior que a folha e o excedente aparece
     * escurecido, com a borda tracejada marcando a folha; em "Manter imagem
     * inteira" a borda tracejada marca a imagem, e o espaço até a folha é a
     * margem; em "Tamanho real" a borda tracejada marca o documento no tamanho
     * exato dele sobre a folha — e com 2 páginas, o contorno da segunda página
     * aparece tracejado na mesma folha.
     */
    private static final class FitView extends View {
        private final Bitmap image;
        private final float sheetWidth, sheetHeight;
        private final int pageCount;
        /** Caixa do conteúdo na folha (1.59); null no Tamanho real. */
        private final float[] box;
        private int fit;
        private double realWidthMm, realHeightMm;
        private final Paint bitmapPaint = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Paint sheetPaint = new Paint();
        private final Paint sheetBorder = new Paint();
        private final Paint dimPaint = new Paint();
        private final Paint dashedPaint = new Paint();

        FitView(Activity activity, Bitmap image, DocumentFormat sheetFormat, int fit,
                double realWidthMm, double realHeightMm, int pageCount, float[] box) {
            super(activity);
            this.image = image;
            this.fit = fit;
            this.realWidthMm = realWidthMm;
            this.realHeightMm = realHeightMm;
            this.pageCount = pageCount;
            this.box = box;
            float[] sheet = ScanPdf.sheetSize(image.getWidth(), image.getHeight(),
                    sheetFormat.sheetWidthPt(), sheetFormat.sheetHeightPt());
            sheetWidth = sheet[0];
            sheetHeight = sheet[1];
            float density = activity.getResources().getDisplayMetrics().density;
            sheetPaint.setColor(Color.WHITE);
            sheetPaint.setStyle(Paint.Style.FILL);
            sheetBorder.setColor(0xff9aa0a6);
            sheetBorder.setStyle(Paint.Style.STROKE);
            sheetBorder.setStrokeWidth(density);
            dimPaint.setColor(0xaa000000);
            dimPaint.setStyle(Paint.Style.FILL);
            dashedPaint.setColor(0xffe53935);
            dashedPaint.setStyle(Paint.Style.STROKE);
            dashedPaint.setStrokeWidth(2 * density);
            dashedPaint.setPathEffect(new DashPathEffect(new float[] {8 * density, 6 * density}, 0));
            setBackgroundColor(0xfff1f3f4);
        }

        void setFit(int fit) {
            this.fit = fit;
            invalidate();
        }

        void setRealSize(double widthMm, double heightMm) {
            this.realWidthMm = widthMm;
            this.realHeightMm = heightMm;
            invalidate();
        }

        /** Converte um retângulo do PDF [x, y, largura, altura] para a tela. */
        private RectF toScreen(float[] placed, float sheetLeft, float sheetTop, float scale) {
            return new RectF(
                    sheetLeft + placed[0] * scale,
                    sheetTop + (sheetHeight - placed[1] - placed[3]) * scale,
                    sheetLeft + (placed[0] + placed[2]) * scale,
                    sheetTop + (sheetHeight - placed[1]) * scale);
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float pad = 8 * getResources().getDisplayMetrics().density;
            float scale = Math.min((getWidth() - 2 * pad) / sheetWidth,
                    (getHeight() - 2 * pad) / sheetHeight);
            float sheetLeft = (getWidth() - sheetWidth * scale) / 2;
            float sheetTop = (getHeight() - sheetHeight * scale) / 2;
            RectF sheet = new RectF(sheetLeft, sheetTop,
                    sheetLeft + sheetWidth * scale, sheetTop + sheetHeight * scale);
            float[] placed;
            float[][] pair = null;
            // 1.59: sem documento, a imagem vai para dentro da caixa do
            // tamanho escolhido (a folha inteira quando o tamanho é o
            // próprio papel) — o mesmo cálculo do PDF.
            RectF boxRect = null;
            if (fit == ScanPdf.FIT_REAL_SIZE) {
                if (pageCount == 2) {
                    pair = ScanPdf.realSizePairRects(image.getWidth(), image.getHeight(),
                            image.getWidth(), image.getHeight(),
                            realWidthMm, realHeightMm, sheetWidth, sheetHeight);
                }
                placed = pair != null ? pair[0] : ScanPdf.realSizeRect(image.getWidth(), image.getHeight(),
                        realWidthMm, realHeightMm, sheetWidth, sheetHeight);
            } else {
                float[] inBox = ScanPdf.placeImage(image.getWidth(), image.getHeight(),
                        box[2], box[3], fit);
                placed = new float[] { inBox[0] + box[0], inBox[1] + box[1], inBox[2], inBox[3] };
                boxRect = toScreen(box, sheetLeft, sheetTop, scale);
            }
            RectF dest = toScreen(placed, sheetLeft, sheetTop, scale);
            canvas.drawRect(sheet, sheetPaint);
            canvas.drawBitmap(image, null, dest, bitmapPaint);
            if (fit == ScanPdf.FIT_FILL) {
                // Escurece só o que sai da caixa (o que o PDF vai recortar).
                // Quando a caixa é a folha inteira, é o mesmo que antes: o
                // que sai da folha. As faixas laterais ficam dentro da altura
                // da caixa e as de cima/baixo cobrem a largura toda, para os
                // cantos não terem duas camadas de escurecimento.
                RectF clip = boxRect != null ? boxRect : sheet;
                if (dest.left < clip.left) canvas.drawRect(dest.left, clip.top, clip.left, clip.bottom, dimPaint);
                if (dest.right > clip.right) canvas.drawRect(clip.right, clip.top, dest.right, clip.bottom, dimPaint);
                if (dest.top < clip.top) canvas.drawRect(dest.left, dest.top, dest.right, clip.top, dimPaint);
                if (dest.bottom > clip.bottom) canvas.drawRect(dest.left, clip.bottom, dest.right, clip.bottom, dimPaint);
                canvas.drawRect(clip, dashedPaint);
            } else {
                canvas.drawRect(dest, dashedPaint);
                if (pair != null) canvas.drawRect(toScreen(pair[1], sheetLeft, sheetTop, scale), dashedPaint);
                // Com a caixa menor que a folha, o contorno dela aparece
                // junto com o da imagem, para o tamanho ficar visível.
                if (boxRect != null && (boxRect.width() < sheet.width() - 1
                        || boxRect.height() < sheet.height() - 1)) {
                    canvas.drawRect(boxRect, dashedPaint);
                }
            }
            canvas.drawRect(sheet, sheetBorder);
        }
    }
}
