package br.folha.scanner;

/**
 * Testa o aviso de contagem do modo lote (1.47) em JVM: a decisão vive em
 * CaptureToastState (sem classes Android), então nada aqui precisa do
 * aparelho. A View em LiveScanActivity só espelha este estado.
 */
public final class CaptureToastTest {
    public static void main(String[] args) {
        numberIsTotalAfterAdd();
        failureDoesNotShowOrChangeCount();
        secondCaptureWhileVisibleShowsNewTotal();
        timerElapsedHides();
        hiddenStaysHiddenWithoutCapture();
        System.out.println("Aviso de contagem do lote passou.");
    }

    private static void numberIsTotalAfterAdd() {
        CaptureToastState state = new CaptureToastState();
        check(!state.visible() && state.number() == 0, "Antes da primeira foto, o aviso está escondido.");
        state.onCaptured(1);
        check(state.visible() && state.number() == 1,
                "A 1ª foto do lote mostra o número 1.");
        state.onCaptured(2);
        check(state.visible() && state.number() == 2,
                "A 2ª foto do lote mostra o número 2 (total após a adição).");
        state.onCaptured(3);
        check(state.number() == 3, "A 3ª foto do lote mostra o número 3.");
    }

    private static void failureDoesNotShowOrChangeCount() {
        // A falha nunca chama onCaptured: nem aviso, nem mudança de contagem.
        CaptureToastState fresh = new CaptureToastState();
        check(!fresh.visible() && fresh.number() == 0,
                "Falha na 1ª foto: sem aviso e sem contagem.");
        CaptureToastState state = new CaptureToastState();
        state.onCaptured(3);
        // Falha na 4ª foto: nada acontece — o estado continua o da 3ª.
        check(state.visible() && state.number() == 3,
                "Falha depois de 3 fotos: o aviso continua mostrando 3.");
    }

    private static void secondCaptureWhileVisibleShowsNewTotal() {
        CaptureToastState state = new CaptureToastState();
        state.onCaptured(1);
        check(state.visible() && state.number() == 1, "Aviso da 1ª foto visível com 1.");
        // Outra foto enquanto o aviso ainda está visível: passa a mostrar o
        // novo total (o temporizador recomeça na Activity).
        state.onCaptured(2);
        check(state.visible() && state.number() == 2,
                "Foto durante o aviso: o número passa a 2, sem empilhar aviso.");
    }

    private static void timerElapsedHides() {
        check(CaptureToastState.VISIBLE_MS == 800,
                "O aviso fica visível ~0,8 s antes do fade-out.");
        CaptureToastState state = new CaptureToastState();
        state.onCaptured(1);
        state.onTimerElapsed();
        check(!state.visible(), "Após ~0,8 s, o aviso começa a sumir.");
        check(state.number() == 1, "O número é mantido após o temporizador.");
    }

    private static void hiddenStaysHiddenWithoutCapture() {
        CaptureToastState state = new CaptureToastState();
        state.onTimerElapsed();
        check(!state.visible(), "Temporizador sem foto não mostra o aviso.");
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
        System.out.println("  ok: " + message);
    }
}
