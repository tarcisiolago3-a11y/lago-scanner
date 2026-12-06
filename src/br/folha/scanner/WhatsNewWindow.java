package br.folha.scanner;

import android.view.Window;
import android.view.WindowManager;

/**
 * Janela do diálogo "O que há de novo" (1.55): o diálogo NÃO escurece a
 * tela atrás — a tela inicial continua totalmente visível atrás dele.
 *
 * A lição é a da 1.53 (ver {@link AdjustmentsPanelWindow}): o diálogo nasce
 * com FLAG_DIM_BEHIND e dimAmount 0,6 por padrão, e sobre o fundo grafite
 * do app o resultado seria a tela inicial coberta de preto enquanto o
 * diálogo está aberto. Aqui só o escurecimento é limpo — ao contrário do
 * painel de ajuste, o diálogo continua centralizado, com o tamanho padrão:
 * nada de gravidade inferior nem largura total.
 *
 * Os valores vivem em constantes para o teste em JVM
 * (WhatsNewWindowTest): Window é um stub no android.jar e não roda em
 * JVM — o teste verifica as constantes que configure() aplica.
 */
final class WhatsNewWindow {
    private WhatsNewWindow() {}

    /** Sem escurecimento atrás do diálogo: a tela inicial fica totalmente visível. */
    static final float DIM_AMOUNT = 0f;
    /** Flags retiradas da janela: sem FLAG_DIM_BEHIND não há véu escuro sobre a tela inicial. */
    static final int FLAGS_TO_CLEAR = WindowManager.LayoutParams.FLAG_DIM_BEHIND;

    /** Aplica a apresentação sem escurecimento à janela do diálogo. */
    static void configure(Window window) {
        if (window == null) return;
        window.clearFlags(FLAGS_TO_CLEAR);
        window.setDimAmount(DIM_AMOUNT);
        WindowManager.LayoutParams params = window.getAttributes();
        params.dimAmount = DIM_AMOUNT;
        params.flags &= ~WindowManager.LayoutParams.FLAG_DIM_BEHIND;
        window.setAttributes(params);
    }
}
