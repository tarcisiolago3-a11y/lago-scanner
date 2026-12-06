package br.folha.scanner;

/**
 * Janela do "O que há de novo" (1.55): como o painel de ajustes da 1.53, o
 * diálogo NÃO pode escurecer a tela atrás — dimAmount 0 e sem
 * FLAG_DIM_BEHIND; a tela inicial continua visível atrás. Só constantes
 * aqui (a janela real é do Android); o configure(null) seguro é o teste.
 */
public final class WhatsNewWindowTest {
    public static void main(String[] args) {
        check(WhatsNewWindow.DIM_AMOUNT == 0f, "O diálogo não escurece a tela atrás (dimAmount 0).");
        check((WhatsNewWindow.FLAGS_TO_CLEAR
                & android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0,
                "O diálogo limpa FLAG_DIM_BEHIND.");
        WhatsNewWindow.configure(null);
        System.out.println("WhatsNewWindow: dim 0, sem FLAG_DIM_BEHIND, configure(null) seguro.");
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
