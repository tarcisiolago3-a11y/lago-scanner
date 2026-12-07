package br.folha.scanner;

import java.util.List;

/**
 * "O que há de novo" (1.55): as regras de exibição sobre o mapa de versões.
 * Instalação nova não mostra; atualização mostra o intervalo (última vista,
 * atual], da mais nova para a mais antiga; mesma versão não mostra; intervalo
 * sem entradas não mostra tela vazia. A marcação de "visto" (gravar a versão
 * atual ao exibir) vive na MainActivity; aqui se decide O QUE mostrar.
 */
public final class WhatsNewTest {
    public static void main(String[] args) {
        // Instalação nova (última vista 0): nada — a MainActivity só grava.
        check(WhatsNew.entriesSince(0, 55).isEmpty(), "Instalação nova não mostra nada.");

        // Atualização 54 → 55: só a entrada da 1.55.
        List<WhatsNew.Entry> one = WhatsNew.entriesSince(54, 55);
        check(one.size() == 1 && one.get(0).versionCode == 55,
                "54 → 55 mostra só a 1.55.");
        check(one.get(0).versionName.equals("1.55"), "A entrada da 55 é a 1.55.");
        check(one.get(0).bullets.length >= 2,
                "A 1.55 lista a tela de novidades e a escolha de identidade.");

        // Atualização 51 → 55: 1.55, 1.54, 1.53, 1.52 — e NÃO 1.51 nem 1.50.
        List<WhatsNew.Entry> four = WhatsNew.entriesSince(51, 55);
        check(four.size() == 4, "51 → 55 mostra 4 entradas, saiu " + four.size());
        check(four.get(0).versionCode == 55 && four.get(1).versionCode == 54
                        && four.get(2).versionCode == 53 && four.get(3).versionCode == 52,
                "51 → 55 mostra 1.55, 1.54, 1.53, 1.52 nesta ordem.");
        check(four.stream().noneMatch(entry -> entry.versionCode == 51 || entry.versionCode == 50),
                "1.51 e 1.50 não entram no intervalo (51, 55].");
        check(!WhatsNew.entriesFor(51).isEmpty() && !WhatsNew.entriesFor(50).isEmpty(),
                "1.51 e 1.50 existem no mapa, só não entram neste intervalo.");

        // Atualização 55 → 56: só a entrada da 1.56.
        List<WhatsNew.Entry> one56 = WhatsNew.entriesSince(55, 56);
        check(one56.size() == 1 && one56.get(0).versionCode == 56,
                "55 → 56 mostra só a 1.56.");
        check(one56.get(0).versionName.equals("1.56"), "A entrada da 56 é a 1.56.");
        check(one56.get(0).bullets.length == 4,
                "A 1.56 lista os 4 filtros novos (são " + one56.get(0).bullets.length + ").");
        check(one56.get(0).bullets[0].contains("Nitidez")
                        && one56.get(0).bullets[1].contains("PB Adaptativo")
                        && one56.get(0).bullets[2].contains("Colorido Adaptativo")
                        && one56.get(0).bullets[3].contains("Cinza"),
                "A 1.56 fala de Nitidez, PB Adaptativo, Colorido Adaptativo e Cinza.");

        // Atualização 54 → 56: 1.56 e 1.55, nesta ordem.
        List<WhatsNew.Entry> two = WhatsNew.entriesSince(54, 56);
        check(two.size() == 2 && two.get(0).versionCode == 56 && two.get(1).versionCode == 55,
                "54 → 56 mostra 1.56 e 1.55 nesta ordem.");

        // Atualização 56 → 57: só a entrada da 1.57.
        List<WhatsNew.Entry> one57 = WhatsNew.entriesSince(56, 57);
        check(one57.size() == 1 && one57.get(0).versionCode == 57,
                "56 → 57 mostra só a 1.57.");
        check(one57.get(0).versionName.equals("1.57"), "A entrada da 57 é a 1.57.");
        check(one57.get(0).bullets.length == 3,
                "A 1.57 lista o Tamanho real, o frente e verso e os tipos de documento (são "
                        + one57.get(0).bullets.length + ").");
        check(one57.get(0).bullets[0].contains("Tamanho real")
                        && one57.get(0).bullets[1].contains("Frente e verso")
                        && one57.get(0).bullets[2].contains("CIN Nacional"),
                "A 1.57 fala de Tamanho real, frente e verso e CIN Nacional.");

        // Atualização 55 → 57: 1.57 e 1.56, nesta ordem.
        List<WhatsNew.Entry> two57 = WhatsNew.entriesSince(55, 57);
        check(two57.size() == 2 && two57.get(0).versionCode == 57 && two57.get(1).versionCode == 56,
                "55 → 57 mostra 1.57 e 1.56 nesta ordem.");

        // Atualização 57 → 58: só a entrada da 1.58.
        List<WhatsNew.Entry> one58 = WhatsNew.entriesSince(57, 58);
        check(one58.size() == 1 && one58.get(0).versionCode == 58,
                "57 → 58 mostra só a 1.58.");
        check(one58.get(0).versionName.equals("1.58"), "A entrada da 58 é a 1.58.");
        check(one58.get(0).bullets.length == 2,
                "A 1.58 lista a correção do papel e o rótulo (são "
                        + one58.get(0).bullets.length + ").");
        check(one58.get(0).bullets[0].contains("Tamanho real")
                        && one58.get(0).bullets[0].contains("A4"),
                "A 1.58 fala do Tamanho real respeitando o papel em vez da A4.");

        // Atualização 59 → 60: só a entrada da 1.60.
        List<WhatsNew.Entry> one60 = WhatsNew.entriesSince(59, 60);
        check(one60.size() == 1 && one60.get(0).versionCode == 60,
                "59 → 60 mostra só a 1.60.");
        check(one60.get(0).versionName.equals("1.60"), "A entrada da 60 é a 1.60.");
        check(one60.get(0).bullets.length == 2,
                "A 1.60 lista a detecção por cor e o cartão vencendo o papel ao lado (são "
                        + one60.get(0).bullets.length + ").");
        check(one60.get(0).bullets[0].contains("Detecção por cor")
                        && one60.get(0).bullets[0].contains("CIN Nacional")
                        && one60.get(0).bullets[1].contains("papel branco maior"),
                "A 1.60 fala da detecção por cor para CIN/CNH/passaporte e do cartão vencendo o papel ao lado.");

        // Atualização 58 → 59: só a entrada da 1.59.
        List<WhatsNew.Entry> one59 = WhatsNew.entriesSince(58, 59);
        check(one59.size() == 1 && one59.get(0).versionCode == 59,
                "58 → 59 mostra só a 1.59.");
        check(one59.get(0).versionName.equals("1.59"), "A entrada da 59 é a 1.59.");
        check(one59.get(0).bullets.length == 3,
                "A 1.59 lista as duas abas, o tamanho igual ao papel e os formatos que mudaram de lugar (são "
                        + one59.get(0).bullets.length + ").");
        check(one59.get(0).bullets[0].contains("duas abas")
                        && one59.get(0).bullets[1].contains("igual ao papel")
                        && one59.get(0).bullets[2].contains("RG/CNH"),
                "A 1.59 fala das duas abas, do tamanho igual ao papel e de RG/CNH na aba Tamanhos.");

        // Mesma versão: nada.
        check(WhatsNew.entriesSince(56, 56).isEmpty(), "56 → 56 não mostra nada.");
        check(WhatsNew.entriesSince(57, 57).isEmpty(), "57 → 57 não mostra nada.");
        check(WhatsNew.entriesSince(58, 58).isEmpty(), "58 → 58 não mostra nada.");
        check(WhatsNew.entriesSince(59, 59).isEmpty(), "59 → 59 não mostra nada.");
        check(WhatsNew.entriesSince(60, 60).isEmpty(), "60 → 60 não mostra nada.");
        check(WhatsNew.entriesSince(57, 56).isEmpty(), "Versão atual menor que a vista não mostra nada.");

        // Intervalo sem entradas: nada (a MainActivity só grava, sem tela vazia).
        check(WhatsNew.entriesSince(49, 49).isEmpty(), "Intervalo vazio não mostra nada.");

        // O mapa tem as versões 50–60 com os textos do briefing.
        check(WhatsNew.versionName(60).equals("1.60"), "versionName(60) é 1.60.");
        check(WhatsNew.versionName(59).equals("1.59"), "versionName(59) é 1.59.");
        check(WhatsNew.versionName(58).equals("1.58"), "versionName(58) é 1.58.");
        check(WhatsNew.versionName(57).equals("1.57"), "versionName(57) é 1.57.");
        check(WhatsNew.versionName(56).equals("1.56"), "versionName(56) é 1.56.");
        check(WhatsNew.versionName(54).equals("1.54"), "versionName(54) é 1.54.");
        check(WhatsNew.versionName(50).equals("1.50"), "versionName(50) é 1.50.");
        check(WhatsNew.entriesFor(54).get(0).bullets[0].contains("foto única"),
                "A 1.54 fala dos ajustes na foto única.");
        check(WhatsNew.entriesFor(50).get(0).bullets[0].contains("PB Documento"),
                "A 1.50 fala do filtro PB Documento.");

        System.out.println("WhatsNew: instalação nova, 58→59, 57→58, 56→57, 55→56, 54→55, 51→55, mesma versão e intervalo vazio passaram.");
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
