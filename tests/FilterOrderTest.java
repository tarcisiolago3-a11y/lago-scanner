package br.folha.scanner;

import java.util.Arrays;
import java.util.List;

/**
 * Ordem de exibição dos filtros (1.56): PB Documento em 1º, PB Adaptativo
 * em 2º, Cinza em 3º, Colorido em 4º, Colorido Adaptativo em 5º, Realce
 * avançado em 6º, Nitidez em 7º, o restante na ordem do enum — e a tela
 * "Ordem dos filtros" em Ajustes, com mover para cima/baixo e restaurar
 * padrão.
 *
 * Uma ordem guardada sem os filtros novos ganha cada um junto do grupo
 * dele (PB Adaptativo depois de PB Documento, Cinza depois de PB
 * Adaptativo, Colorido Adaptativo depois de Colorido, Realce avançado
 * depois de Colorido Adaptativo e Nitidez depois de Realce avançado); uma
 * ordem que já os tem em outra posição é respeitada (não são forçados
 * para o lugar padrão).
 *
 * Tudo aqui é lógica pura sobre nomes (Settings.parseFilterOrder,
 * serializeFilterOrder, movedFilterOrder, defaultFilterOrder): a
 * persistência em SharedPreferences (Settings.setFilterOrder /
 * resetFilterOrder / load) usa as mesmas funções e não roda em JVM,
 * então o save/load da preferência é verificado aqui como ida-e-volta
 * serializar -> interpretar, que é exatamente o que o load faz com a
 * string guardada. A tela em si (toque nas setas, voltar a Ajustes)
 * fica para o teste no aparelho.
 */
public final class FilterOrderTest {
    public static void main(String[] args) {
        int failures = 0;
        failures += run(FilterOrderTest::defaultOrder);
        failures += run(FilterOrderTest::customOrderRoundTrip);
        failures += run(FilterOrderTest::moveUpAndDown);
        failures += run(FilterOrderTest::restoreDefault);
        failures += run(FilterOrderTest::unknownAndMissingNames);
        failures += run(FilterOrderTest::missingNewFiltersInsertedInGroups);
        failures += run(FilterOrderTest::advancedElsewhereIsRespected);
        if (failures > 0) throw new AssertionError(failures + " cenário(s) da ordem dos filtros falharam.");
        System.out.println("Ordem dos filtros: 7 cenários passaram.");
    }

    private static int run(ThrowingRunnable scenario) {
        try {
            scenario.run();
            return 0;
        } catch (AssertionError e) {
            System.out.println("  FALHOU: " + e.getMessage());
            return 1;
        }
    }

    private interface ThrowingRunnable { void run(); }

    /** Ordem padrão: os 7 primeiros são os filtros em destaque, o restante na ordem do enum, sem faltar nem repetir. */
    private static void defaultOrder() {
        ScanFilters[] order = Settings.defaultFilterOrder();
        ScanFilters[] values = ScanFilters.values();
        check(order.length == values.length, "A ordem padrão deve ter os " + values.length + " filtros.");
        check(order[0] == ScanFilters.PB_DOCUMENT, "PB Documento deve ser o 1º da ordem padrão.");
        check(order[1] == ScanFilters.PB_ADAPTATIVO, "PB Adaptativo deve ser o 2º da ordem padrão.");
        check(order[2] == ScanFilters.CINZA, "Cinza deve ser o 3º da ordem padrão.");
        check(order[3] == ScanFilters.COLORIDO, "Colorido deve ser o 4º da ordem padrão.");
        check(order[4] == ScanFilters.COLORIDO_ADAPTATIVO, "Colorido Adaptativo deve ser o 5º da ordem padrão.");
        check(order[5] == ScanFilters.REALCE_AVANCADO, "Realce avançado deve ser o 6º da ordem padrão.");
        check(order[6] == ScanFilters.NITIDEZ, "Nitidez deve ser o 7º da ordem padrão.");
        String[] rest = {"CLEAN", "BLACK_WHITE", "ORIGINAL", "ENHANCE", "HIGH_CONTRAST",
                "LIGHTEN", "WARM", "INK_BLUE", "GRAY", "INVERT", "SHADOW"};
        for (int i = 0; i < rest.length; i++) {
            check(order[i + 7].name().equals(rest[i]),
                    "O restante deve seguir a ordem do enum: posição " + (i + 7) + " é "
                            + order[i + 7].name() + ", não " + rest[i] + ".");
        }
        check(Settings.orderedFilters()[0] == ScanFilters.PB_DOCUMENT,
                "Sem preferência salva, orderedFilters() vale a padrão (PB Documento em 1º).");
        System.out.println("  padrão: PB Documento, PB Adaptativo, Cinza (luma), Colorido, Colorido Adaptativo, "
                + "Realce avançado, Nitidez, Papel limpo, Preto e branco, Original, Realçar, "
                + "Alto contraste, Clarear, Papel quente, Tinta azul, Cinza, Invertido, Sombras suaves.");
    }

    /** Ordem personalizada: serializar e interpretar de novo devolve a mesma ordem (o save/load da preferência). */
    private static void customOrderRoundTrip() {
        List<ScanFilters> custom = Arrays.asList(
                ScanFilters.GRAY, ScanFilters.PB_DOCUMENT, ScanFilters.PB_ADAPTATIVO, ScanFilters.CLEAN,
                ScanFilters.COLORIDO, ScanFilters.COLORIDO_ADAPTATIVO, ScanFilters.REALCE_AVANCADO,
                ScanFilters.NITIDEZ, ScanFilters.CINZA, ScanFilters.ORIGINAL, ScanFilters.ENHANCE,
                ScanFilters.HIGH_CONTRAST, ScanFilters.LIGHTEN,
                ScanFilters.WARM, ScanFilters.INK_BLUE, ScanFilters.BLACK_WHITE, ScanFilters.INVERT,
                ScanFilters.SHADOW);
        String saved = Settings.serializeFilterOrder(custom);
        List<ScanFilters> loaded = Settings.parseFilterOrder(saved);
        check(loaded.equals(custom), "A ordem personalizada deve sobreviver ao save/load (guardada: "
                + saved + ").");
        check(!saved.contains(" "), "A ordem guardada não tem espaços: " + saved + ".");
        System.out.println("  personalizada: " + saved + " sobrevive ao save/load.");
    }

    /** Mover para cima/baixo troca a posição certa; nas pontas, não faz nada. */
    private static void moveUpAndDown() {
        List<ScanFilters> order = Settings.parseFilterOrder(null); // padrão
        List<ScanFilters> moved = Settings.movedFilterOrder(order, 7, -1); // Papel limpo sobe
        check(moved.get(6) == ScanFilters.CLEAN && moved.get(7) == ScanFilters.NITIDEZ,
                "Papel limpo (posição 7) deve subir para a 6, trocando com a Nitidez.");
        check(order.get(7) == ScanFilters.CLEAN,
                "Mover não pode mudar a lista recebida.");
        List<ScanFilters> down = Settings.movedFilterOrder(moved, 6, 1); // Papel limpo desce de volta
        check(down.equals(order), "Descer o mesmo filtro deve desfazer a subida.");
        List<ScanFilters> top = Settings.movedFilterOrder(order, 0, -1);
        check(top.equals(order), "Subir o 1º (PB Documento) não faz nada.");
        List<ScanFilters> bottom = Settings.movedFilterOrder(order, order.size() - 1, 1);
        check(bottom.equals(order), "Descer o último (Sombras suaves) não faz nada.");
        List<ScanFilters> outOfRange = Settings.movedFilterOrder(order, 99, 1);
        check(outOfRange.equals(order), "Mover uma posição inexistente não faz nada.");
        System.out.println("  mover: Papel limpo 7->6 e volta; pontas e posição inválida não mudam nada.");
    }

    /** Restaurar padrão: interpretar "nada guardado" devolve a ordem padrão. */
    private static void restoreDefault() {
        List<ScanFilters> custom = Settings.parseFilterOrder(
                "GRAY,PB_DOCUMENT,PB_ADAPTATIVO,CLEAN,COLORIDO,COLORIDO_ADAPTATIVO,REALCE_AVANCADO,"
                        + "NITIDEZ,CINZA,ORIGINAL,ENHANCE,HIGH_CONTRAST,LIGHTEN,"
                        + "WARM,INK_BLUE,BLACK_WHITE,INVERT,SHADOW");
        check(custom.get(0) == ScanFilters.GRAY, "A ordem personalizada começa com Cinza.");
        List<ScanFilters> restored = Settings.parseFilterOrder(null);
        check(Arrays.equals(restored.toArray(new ScanFilters[0]), Settings.defaultFilterOrder()),
                "Sem nada guardado, a ordem volta a ser a padrão.");
        List<ScanFilters> empty = Settings.parseFilterOrder("");
        check(Arrays.equals(empty.toArray(new ScanFilters[0]), Settings.defaultFilterOrder()),
                "String vazia guardada também volta à padrão.");
        System.out.println("  restaurar: ordem personalizada -> padrão (PB Documento, PB Adaptativo, Cinza, "
                + "Colorido, Colorido Adaptativo, Realce avançado, Nitidez, ...).");
    }

    /** Lista guardada com nome desconhecido ou faltando filtro não quebra e não esconde filtro. */
    private static void unknownAndMissingNames() {
        List<ScanFilters> weird = Settings.parseFilterOrder(
                "PB_DOCUMENT,FAKE_FILTER,COLORIDO,CLEAN,,ORIGINAL");
        check(weird.size() == ScanFilters.values().length,
                "Nomes desconhecidos/vazios são ignorados e os filtros que faltam entram: "
                        + "a lista tem " + weird.size() + " filtros, não " + ScanFilters.values().length + ".");
        check(weird.get(0) == ScanFilters.PB_DOCUMENT && weird.get(1) == ScanFilters.PB_ADAPTATIVO
                        && weird.get(2) == ScanFilters.CINZA && weird.get(3) == ScanFilters.COLORIDO
                        && weird.get(4) == ScanFilters.COLORIDO_ADAPTATIVO
                        && weird.get(5) == ScanFilters.REALCE_AVANCADO
                        && weird.get(6) == ScanFilters.NITIDEZ
                        && weird.get(7) == ScanFilters.CLEAN && weird.get(8) == ScanFilters.ORIGINAL,
                "Os nomes conhecidos mantêm a ordem guardada e os filtros novos, que faltavam, "
                        + "entram junto do grupo deles.");
        for (ScanFilters filter : ScanFilters.values()) {
            check(weird.contains(filter), "O filtro " + filter.name() + " não pode sumir da lista.");
        }
        List<ScanFilters> dup = Settings.parseFilterOrder("CLEAN,CLEAN,PB_DOCUMENT");
        check(dup.size() == ScanFilters.values().length && dup.indexOf(ScanFilters.CLEAN) == 0
                        && dup.lastIndexOf(ScanFilters.CLEAN) == 0,
                "Nome repetido na lista guardada vale uma vez só.");
        System.out.println("  robustez: 'FAKE_FILTER' e vazio ignorados, faltantes junto do grupo, "
                + "repetido vale uma vez; nenhum filtro some.");
    }

    /**
     * Ordem guardada na 1.51 (sem os filtros novos): cada um entra junto
     * do grupo dele — PB Adaptativo depois de PB Documento, Cinza depois
     * de PB Adaptativo, Colorido Adaptativo depois de Colorido, Realce
     * avançado depois de Colorido Adaptativo e Nitidez depois de Realce
     * avançado — e o resto da ordem não muda de lugar.
     */
    private static void missingNewFiltersInsertedInGroups() {
        List<ScanFilters> from151 = Settings.parseFilterOrder(
                "PB_DOCUMENT,COLORIDO,CLEAN,BLACK_WHITE,ORIGINAL,ENHANCE,HIGH_CONTRAST,LIGHTEN,"
                        + "WARM,INK_BLUE,GRAY,INVERT,SHADOW");
        check(from151.get(0) == ScanFilters.PB_DOCUMENT
                        && from151.get(1) == ScanFilters.PB_ADAPTATIVO
                        && from151.get(2) == ScanFilters.CINZA
                        && from151.get(3) == ScanFilters.COLORIDO
                        && from151.get(4) == ScanFilters.COLORIDO_ADAPTATIVO
                        && from151.get(5) == ScanFilters.REALCE_AVANCADO
                        && from151.get(6) == ScanFilters.NITIDEZ
                        && from151.get(7) == ScanFilters.CLEAN,
                "A ordem da 1.51 deve ganhar os filtros novos junto do grupo (ficou "
                        + from151.subList(0, 8) + ").");
        check(from151.size() == ScanFilters.values().length,
                "A lista completa com os demais filtros no fim, na ordem do enum.");
        List<ScanFilters> shortList = Settings.parseFilterOrder("GRAY");
        check(shortList.get(0) == ScanFilters.GRAY && shortList.get(1) == ScanFilters.PB_ADAPTATIVO
                        && shortList.get(4) == ScanFilters.REALCE_AVANCADO
                        && shortList.get(5) == ScanFilters.NITIDEZ,
                "Com um só filtro guardado, os novos entram na sequência depois dele (ficou "
                        + shortList.subList(0, 6) + ").");
        check(shortList.size() == ScanFilters.values().length,
                "A lista curta completa com os demais filtros no fim, na ordem do enum.");
        System.out.println("  migração 1.51: ordem antiga ganha PB Adaptativo, Cinza, Colorido Adaptativo, "
                + "Realce avançado e Nitidez junto do grupo; lista de 1 filtro ganha a mesma sequência.");
    }

    /**
     * Ordem guardada que já tem o Realce avançado em outra posição é
     * respeitada: ele não é forçado para o lugar padrão — nem em 1º, nem
     * no fim (a Nitidez entra logo depois dele, onde quer que ele esteja).
     */
    private static void advancedElsewhereIsRespected() {
        List<ScanFilters> first = Settings.parseFilterOrder(
                "REALCE_AVANCADO,GRAY,PB_DOCUMENT,CLEAN,COLORIDO,ORIGINAL,ENHANCE,HIGH_CONTRAST,"
                        + "LIGHTEN,WARM,INK_BLUE,BLACK_WHITE,INVERT,SHADOW");
        check(first.get(0) == ScanFilters.REALCE_AVANCADO,
                "Realce avançado em 1º na ordem guardada deve ficar em 1º.");
        check(first.get(1) == ScanFilters.NITIDEZ,
                "Nitidez deve entrar logo depois do Realce avançado em 1º.");
        List<ScanFilters> last = Settings.parseFilterOrder(
                "GRAY,PB_DOCUMENT,CLEAN,COLORIDO,ORIGINAL,ENHANCE,HIGH_CONTRAST,LIGHTEN,WARM,"
                        + "INK_BLUE,BLACK_WHITE,INVERT,SHADOW,REALCE_AVANCADO");
        check(last.indexOf(ScanFilters.REALCE_AVANCADO) == last.size() - 2,
                "Realce avançado no fim da ordem guardada deve ficar no fim (só a Nitidez entra depois).");
        check(last.get(last.size() - 1) == ScanFilters.NITIDEZ,
                "Nitidez deve entrar logo depois do Realce avançado no fim.");
        check(last.indexOf(ScanFilters.REALCE_AVANCADO) == 16
                        && first.indexOf(ScanFilters.REALCE_AVANCADO) == 0,
                "O Realce avançado aparece uma vez só em cada ordem.");
        System.out.println("  posição respeitada: Realce avançado em 1º fica em 1º; no fim, fica no fim "
                + "(Nitidez logo depois nos dois casos).");
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
