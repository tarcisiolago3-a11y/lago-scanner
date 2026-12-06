package br.folha.scanner;

/**
 * Duplo toque no filtro (1.53): a janela é de 500 ms (era 300 ms na 1.52)
 * e continua exigindo o MESMO filtro. O relógio é falso e controlado pelo
 * teste (DoubleTapDetector aceita um LongSupplier).
 */
public final class DoubleTapDetectorTest {
    public static void main(String[] args) {
        int failures = 0;
        failures += run(DoubleTapDetectorTest::singleTapDoesNotOpen);
        failures += run(DoubleTapDetectorTest::sameFilterWithinWindowOpens);
        failures += run(DoubleTapDetectorTest::fourHundredMillisecondsOpens);
        failures += run(DoubleTapDetectorTest::fiveHundredMillisecondsIsTheBoundary);
        failures += run(DoubleTapDetectorTest::aboveWindowDoesNotOpen);
        failures += run(DoubleTapDetectorTest::differentFiltersDoNotOpen);
        failures += run(DoubleTapDetectorTest::windowIsFiveHundredMilliseconds);
        failures += run(DoubleTapDetectorTest::resetAfterPanelCloses);
        if (failures > 0) throw new AssertionError(failures + " cenário(s) do duplo toque falharam.");
        System.out.println("Duplo toque: 8 cenários passaram.");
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

    /** Relógio falso: o teste avança o tempo à mão. */
    private static final class FakeClock implements java.util.function.LongSupplier {
        private long now;
        FakeClock(long start) { now = start; }
        void advance(long millis) { now += millis; }
        @Override public long getAsLong() { return now; }
    }

    private static void singleTapDoesNotOpen() {
        FakeClock clock = new FakeClock(1000);
        DoubleTapDetector detector = new DoubleTapDetector(clock);
        check(!detector.tapped(ScanFilters.CLEAN), "Um toque só não abre o painel.");
        System.out.println("  um toque: não abre.");
    }

    private static void sameFilterWithinWindowOpens() {
        FakeClock clock = new FakeClock(1000);
        DoubleTapDetector detector = new DoubleTapDetector(clock);
        detector.tapped(ScanFilters.CLEAN);
        clock.advance(100);
        check(detector.tapped(ScanFilters.CLEAN), "Dois toques no mesmo filtro em 100 ms abrem.");
        System.out.println("  mesmo filtro em 100 ms: abre.");
    }

    private static void fourHundredMillisecondsOpens() {
        FakeClock clock = new FakeClock(1000);
        DoubleTapDetector detector = new DoubleTapDetector(clock);
        detector.tapped(ScanFilters.PB_DOCUMENT);
        clock.advance(400);
        check(detector.tapped(ScanFilters.PB_DOCUMENT),
                "Dois toques no mesmo filtro em 400 ms abrem (janela de 500 ms).");
        System.out.println("  mesmo filtro em 400 ms: abre (a janela de 300 ms da 1.52 não abriria).");
    }

    private static void fiveHundredMillisecondsIsTheBoundary() {
        FakeClock clock = new FakeClock(1000);
        DoubleTapDetector detector = new DoubleTapDetector(clock);
        detector.tapped(ScanFilters.COLORIDO);
        clock.advance(500);
        check(detector.tapped(ScanFilters.COLORIDO),
                "Dois toques no mesmo filtro em exatamente 500 ms abrem (limite inclusivo).");
        System.out.println("  mesmo filtro em 500 ms: abre (limite da janela).");
    }

    private static void aboveWindowDoesNotOpen() {
        FakeClock clock = new FakeClock(1000);
        DoubleTapDetector detector = new DoubleTapDetector(clock);
        detector.tapped(ScanFilters.CLEAN);
        clock.advance(501);
        check(!detector.tapped(ScanFilters.CLEAN), "Dois toques com 501 ms não abrem.");
        clock.advance(1000);
        check(!detector.tapped(ScanFilters.CLEAN),
                "Um toque isolado depois de uma pausa longa não abre.");
        System.out.println("  mesmo filtro em 501 ms: não abre; toque isolado depois: não abre.");
    }

    private static void differentFiltersDoNotOpen() {
        FakeClock clock = new FakeClock(1000);
        DoubleTapDetector detector = new DoubleTapDetector(clock);
        detector.tapped(ScanFilters.CLEAN);
        clock.advance(100);
        check(!detector.tapped(ScanFilters.BLACK_WHITE),
                "Dois toques em filtros diferentes não abrem, mesmo dentro da janela.");
        clock.advance(100);
        check(!detector.tapped(ScanFilters.CLEAN),
                "Voltar ao primeiro filtro depois de tocar noutro não abre (o último toque vale).");
        System.out.println("  filtros diferentes em 100 ms: não abre; voltar ao primeiro: não abre.");
    }

    private static void windowIsFiveHundredMilliseconds() {
        check(DoubleTapDetector.WINDOW_MS == 500,
                "A janela do duplo toque é 500 ms (saiu " + DoubleTapDetector.WINDOW_MS + ").");
        System.out.println("  janela: " + DoubleTapDetector.WINDOW_MS + " ms.");
    }

    /** F7 (1.55): ao abrir/fechar o painel, o detector é resetado — um
     * toque único logo depois (dentro da janela do toque que abriu o
     * painel) não pode ser lido como novo duplo toque e reabrir o painel. */
    private static void resetAfterPanelCloses() {
        FakeClock clock = new FakeClock(1000);
        DoubleTapDetector detector = new DoubleTapDetector(clock);
        detector.tapped(ScanFilters.CLEAN);
        clock.advance(100);
        check(detector.tapped(ScanFilters.CLEAN), "Dois toques em 100 ms abrem o painel.");
        detector.reset();
        clock.advance(100);
        check(!detector.tapped(ScanFilters.CLEAN),
                "Depois do reset, um toque único não reabre o painel.");
        System.out.println("  reset ao fechar o painel: toque único depois não reabre.");
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
