package br.folha.scanner;

/**
 * Identidade do app (1.55): duas identidades, Lago Scanner (vermelha) e
 * Loch Scanner (verde). Padrão Lago sem escolha; só "loch" exato vale
 * Loch; nome, alias do launcher, recurso do ícone e tema de cor por
 * identidade; verde e azul-marinho do Loch são os do logo enviado.
 */
public final class IdentityTest {
    public static void main(String[] args) {
        check(Identity.normalize(null).equals(Identity.LAGO), "sem escolha, a identidade é Lago.");
        check(Identity.normalize("").equals(Identity.LAGO), "valor vazio vale Lago.");
        check(Identity.normalize("lago").equals(Identity.LAGO), "\"lago\" vale Lago.");
        check(Identity.normalize("loch").equals(Identity.LOCH), "\"loch\" vale Loch.");
        check(Identity.normalize("LOCH").equals(Identity.LAGO),
                "só \"loch\" exato vale Loch (valor estranho não vira Loch).");
        check(Identity.normalize("xyz").equals(Identity.LAGO), "valor desconhecido vale Lago.");
        check(Identity.label(Identity.LAGO).equals("Lago Scanner"), "rótulo do Lago.");
        check(Identity.label(Identity.LOCH).equals("Loch Scanner"), "rótulo do Loch.");
        check(Identity.label(null).equals("Lago Scanner"), "rótulo sem identidade é Lago.");
        check(Identity.launcherAlias(Identity.LAGO).equals(".LagoLauncher"),
                "alias do launcher do Lago.");
        check(Identity.launcherAlias(Identity.LOCH).equals(".LochLauncher"),
                "alias do launcher do Loch.");
        check(Identity.foregroundResource(Identity.LAGO).equals("ic_launcher_foreground"),
                "foreground do ícone do Lago.");
        check(Identity.foregroundResource(Identity.LOCH).equals("ic_launcher_loch_foreground"),
                "foreground do ícone do Loch.");
        check(Identity.themeColor(Identity.LAGO) == Settings.THEME_RED,
                "Lago usa o tema vermelho.");
        check(Identity.themeColor(Identity.LOCH) == Settings.THEME_LOCH,
                "Loch usa o tema verde-água.");
        check(Identity.LOCH_GREEN == 0xff00E3C8,
                "verde do Loch é o do logo (#00E3C8, o verde do \"L\").");
        check(Identity.LOCH_NAVY == 0xff030C37, "azul-marinho do Loch é o fundo do logo (#030C37).");
        check(Identity.LAGO_RED == 0xffD20415, "vermelho do Lago é o da 1.38 (#D20415).");
        check(Settings.identity().equals(Identity.LAGO),
                "sem load, a identidade em vigor é Lago.");
        check(!Settings.hasIdentityChoice(), "sem load, não há escolha guardada.");
        System.out.println("Identity: padrão Lago, Loch por \"loch\" exato, nome/alias/ícone/tema e cores do logo passaram.");
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
