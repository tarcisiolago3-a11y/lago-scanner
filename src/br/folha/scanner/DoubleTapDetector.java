package br.folha.scanner;

/**
 * Detecção de duplo toque num chip/cartão de filtro (1.52, janela
 * ampliada na 1.53): o primeiro toque seleciona imediatamente, como hoje;
 * um segundo toque no MESMO filtro dentro da janela é um duplo toque. O
 * segundo toque não re-seleciona — o chamador retorna antes de selecionar
 * — e abre o painel de ajuste do filtro. Uma instância por tira de filtros.
 *
 * O relógio é injetável para o teste em JVM (DoubleTapDetectorTest): no
 * aparelho, vale {@link android.os.SystemClock#uptimeMillis()}.
 */
final class DoubleTapDetector {
    /**
     * Janela do duplo toque (1.53: 500 ms; era 300 ms na 1.52). Dois
     * toques deliberados no mesmo chip costumam passar de 300 ms; como o
     * duplo toque continua exigindo o MESMO filtro, a janela maior não
     * abre o painel por engano ao trocar de filtro.
     */
    static final int WINDOW_MS = 500;

    private final java.util.function.LongSupplier clock;
    private long lastTime;
    private ScanFilters lastFilter;

    DoubleTapDetector() { this(android.os.SystemClock::uptimeMillis); }

    DoubleTapDetector(java.util.function.LongSupplier clock) { this.clock = clock; }

    boolean tapped(ScanFilters filter) {
        long now = clock.getAsLong();
        boolean second = filter == lastFilter && now - lastTime <= WINDOW_MS;
        lastTime = now;
        lastFilter = filter;
        return second;
    }

    /**
     * Esquece o último toque (1.55, F7): chamado ao abrir e ao fechar o
     * painel de ajuste — sem isso, um toque único no mesmo filtro logo
     * após fechar o painel (dentro da janela de 500 ms do toque que o
     * abriu) era lido como novo duplo toque e reabria o painel.
     */
    void reset() {
        lastTime = 0;
        lastFilter = null;
    }
}
