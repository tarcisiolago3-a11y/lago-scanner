package br.folha.scanner;

/**
 * Janela do painel de ajuste (1.53, Mudança 4): sem escurecimento atrás
 * do painel, ancorado na parte inferior, com a foto visível acima dele.
 *
 * Window é um stub no android.jar e não roda em JVM — o teste verifica as
 * constantes que AdjustmentsPanelWindow.configure() aplica na janela do
 * diálogo, e que configure(null) não quebra (a MainActivity chama com
 * getWindow(), que pode ser nulo). A aplicação real na janela e a
 * confirmação visual (foto visível acima do painel enquanto o slider se
 * move, na revisão e no editor) dependem de teste no Xiaomi: o diálogo
 * continua modal (tocar fora cancela), só sem o véu escuro.
 *
 * Abrir o painel não dispara re-render que apague a prévia: é uma
 * garantia estrutural do showAdjustmentsPanel — antes do show(), só
 * host.panelOpened() roda (na revisão, vazio; no editor, só guarda se a
 * prévia estava visível), e nenhum preview/cancel é chamado na abertura.
 * Em JVM não há Activity nem diálogo para provar isso em execução; a
 * cobertura aqui é a das constantes da janela + a chamada nula segura.
 */
public final class AdjustmentsPanelWindowTest {
    public static void main(String[] args) {
        int failures = 0;
        failures += run(AdjustmentsPanelWindowTest::noDimBehindPanel);
        failures += run(AdjustmentsPanelWindowTest::panelIsAnchoredAtTheBottom);
        failures += run(AdjustmentsPanelWindowTest::configureWithNullWindowIsSafe);
        if (failures > 0) throw new AssertionError(failures + " cenário(s) da janela do painel falharam.");
        System.out.println("Janela do painel: 3 cenários passaram.");
    }

    private static int run(ThrowingRunnable scenario) {
        try {
            scenario.run();
            return 0;
        } catch (AssertionError | Exception e) {
            System.out.println("  FALHOU: " + e.getMessage());
            return 1;
        }
    }

    private interface ThrowingRunnable { void run() throws Exception; }

    /** Sem FLAG_DIM_BEHIND e dimAmount 0: nada escurece a foto atrás do painel. */
    private static void noDimBehindPanel() {
        check(AdjustmentsPanelWindow.DIM_AMOUNT == 0f,
                "dimAmount do painel é 0 (saiu " + AdjustmentsPanelWindow.DIM_AMOUNT + ").");
        check((AdjustmentsPanelWindow.FLAGS_TO_CLEAR
                        & android.view.WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0,
                "A janela do painel limpa FLAG_DIM_BEHIND.");
        System.out.println("  sem escurecimento: dimAmount 0, FLAG_DIM_BEHIND limpo "
                + "(o padrão 0,6 do diálogo é o que cobria a foto de preto na 1.52).");
    }

    /** Painel na parte inferior, ocupando toda a largura — folha inferior. */
    private static void panelIsAnchoredAtTheBottom() {
        check(AdjustmentsPanelWindow.GRAVITY == android.view.Gravity.BOTTOM,
                "A gravidade do painel é BOTTOM (saiu " + AdjustmentsPanelWindow.GRAVITY + ").");
        check(AdjustmentsPanelWindow.WIDTH == android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                "A largura do painel é MATCH_PARENT (saiu " + AdjustmentsPanelWindow.WIDTH + ").");
        System.out.println("  folha inferior: gravidade BOTTOM, largura total.");
    }

    /** configure(null) não quebra: getWindow() pode ser nulo. */
    private static void configureWithNullWindowIsSafe() {
        AdjustmentsPanelWindow.configure(null);
        System.out.println("  configure(null): seguro (sem exceção).");
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
