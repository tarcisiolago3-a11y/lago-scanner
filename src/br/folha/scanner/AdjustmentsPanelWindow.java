package br.folha.scanner;

import android.view.Gravity;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;

/**
 * Janela do painel de ajuste (1.53, Mudança 4): o painel NÃO escurece nem
 * cobre a foto — fica só na parte inferior, com a foto/prévia totalmente
 * visível acima dele enquanto o slider se move, na revisão e no editor.
 *
 * Causa raiz (1.52): o painel é um AlertDialog com o tema FolhaDialog
 * (Theme.Material.Light.Dialog.Alert), que não define
 * {@code backgroundDimAmount} — a janela do diálogo nasce com
 * FLAG_DIM_BEHIND e dimAmount 0,6 (o padrão), então tudo atrás do
 * diálogo escurece; sobre o fundo grafite do app, o resultado é a foto
 * coberta por uma tela preta enquanto o painel está aberto — o oposto do
 * print do CamScanner, onde a foto fica visível acima do painel. O
 * conteúdo do painel não tinha nada de errado (o column() não tem fundo
 * próprio; o fundo do diálogo é o drawable claro dialog_background) —
 * o problema estava só no escurecimento da janela e na apresentação.
 *
 * Correção: limpar FLAG_DIM_BEHIND e zerar o dimAmount na janela do
 * diálogo depois do show(), com gravidade inferior e largura total
 * (folha inferior). O tema FolhaDialog não muda — os outros diálogos
 * continuam escurecendo o fundo, como devem. O diálogo continua modal
 * (tocar fora cancela, como documentado no painel), só sem o véu escuro.
 *
 * Os valores vivem em constantes para o teste em JVM
 * (AdjustmentsPanelWindowTest): Window é um stub no android.jar e não
 * roda em JVM — o teste verifica as constantes que configure() aplica.
 */
final class AdjustmentsPanelWindow {
    private AdjustmentsPanelWindow() {}

    /** Sem escurecimento atrás do painel: a foto fica totalmente visível enquanto se ajusta. */
    static final float DIM_AMOUNT = 0f;
    /** Painel ancorado na parte inferior, sem cobrir a foto. */
    static final int GRAVITY = Gravity.BOTTOM;
    /** O painel ocupa toda a largura inferior (folha inferior, como no CamScanner). */
    static final int WIDTH = ViewGroup.LayoutParams.MATCH_PARENT;
    /** Flags retiradas da janela: sem FLAG_DIM_BEHIND não há véu escuro sobre a foto. */
    static final int FLAGS_TO_CLEAR = WindowManager.LayoutParams.FLAG_DIM_BEHIND;

    /** Aplica a apresentação sem escurecimento à janela do diálogo do painel. */
    static void configure(Window window) {
        if (window == null) return;
        window.clearFlags(FLAGS_TO_CLEAR);
        window.setDimAmount(DIM_AMOUNT);
        WindowManager.LayoutParams params = window.getAttributes();
        params.gravity = GRAVITY;
        params.width = WIDTH;
        params.dimAmount = DIM_AMOUNT;
        params.flags &= ~WindowManager.LayoutParams.FLAG_DIM_BEHIND;
        window.setAttributes(params);
    }
}
