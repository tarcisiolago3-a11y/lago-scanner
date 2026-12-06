package br.folha.scanner;

/**
 * Estado puro do aviso de contagem do modo lote (1.47): depois que uma foto
 * entra no lote, a câmera mostra o total de páginas num círculo vermelho
 * com "Página capturada" e some sozinha após {@link #VISIBLE_MS} ms, com
 * fade-out. A View vive em LiveScanActivity; aqui fica só a decisão, para
 * testar em JVM sem classes Android:
 *
 * <ul>
 *   <li>o número exibido é o total do lote APÓS a adição (1, 2, 3...);</li>
 *   <li>falha de captura nunca chama {@link #onCaptured}, então o aviso não
 *       aparece e a contagem não muda;</li>
 *   <li>nova foto com o aviso ainda visível mostra o novo total e recomeça
 *       o temporizador (o aviso nunca empilha);</li>
 *   <li>o aviso é só overlay: não toca no JPEG, no lote nem no PDF.</li>
 * </ul>
 */
final class CaptureToastState {
    /** Tempo visível antes do fade-out começar, em milissegundos (~0,8 s). */
    static final long VISIBLE_MS = 800;

    private int number;
    private boolean visible;

    /** Uma foto entrou no lote: mostra o novo total e (re)começa o temporizador. */
    void onCaptured(int totalAfterAdd) {
        number = totalAfterAdd;
        visible = true;
    }

    /** O temporizador expirou: o aviso começa o fade-out. */
    void onTimerElapsed() {
        visible = false;
    }

    boolean visible() { return visible; }

    /** Número a exibir no círculo: o total de páginas no lote. */
    int number() { return number; }
}
