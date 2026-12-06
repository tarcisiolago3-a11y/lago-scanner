package br.folha.scanner;

/**
 * Identidade do app (1.55): duas identidades, Lago Scanner (a atual,
 * vermelha) e Loch Scanner (a nova, verde). Lógica pura, sem nada de
 * Android — o nome, o verde e o azul-marinho, o componente do launcher e
 * o recurso do ícone vivem aqui para os testes cobrirem as regras sem
 * emulador ({@code IdentityTest}). A escolha em si é guardada em
 * {@link Settings} ("identity": "lago"/"loch", ausente = nunca escolheu)
 * e aplicada em MainActivity (launcher via activity-alias, cor via tema).
 *
 * <p>Cores do Loch, extraídas do logo enviado
 * ({@code ~/workspace/user/files/1049722_0_w0fk.png}):
 * <ul>
 *   <li>verde principal {@link #LOCH_GREEN} #00E3C8 — o verde-água/menta
 *       do "L", a cor mais comum entre os verdes saturados do logo
 *       (36.894 px; vizinhos #00E2CA, #02E2C8, #01E4C9);</li>
 *   <li>azul-marinho {@link #LOCH_NAVY} #030C37 — o fundo do logo, a cor
 *       mais comum da imagem (571.841 px).</li>
 * </ul>
 * O verde exato do logo vale como destaque à noite (contraste 11,15:1
 * sobre o grafite #141518). De dia, o mesmo matiz (173°) escurecido
 * (#007A6C, 5,22:1 sobre branco) — ver o ramo THEME_LOCH de
 * MainActivity.applyPalette: #00E3C8 como texto sobre fundo claro seria
 * ilegível (1,64:1), então o dia usa o mesmo verde, mais escuro.
 */
final class Identity {
    static final String LAGO = "lago";
    static final String LOCH = "loch";

    /** Verde-água/menta do "L" do logo Loch (amostra do arquivo enviado). */
    static final int LOCH_GREEN = 0xff00E3C8;
    /** Azul-marinho do fundo do logo Loch (amostra do arquivo enviado). */
    static final int LOCH_NAVY = 0xff030C37;
    /** Vermelho principal do Lago (o mesmo da 1.38). */
    static final int LAGO_RED = 0xffD20415;

    private Identity() {}

    /** Normaliza qualquer valor guardado: só "loch" vale Loch; o resto é Lago. */
    static String normalize(String identity) {
        return LOCH.equals(identity) ? LOCH : LAGO;
    }

    /** Nome de exibição da identidade ("Lago Scanner" / "Loch Scanner"). */
    static String label(String identity) {
        return LOCH.equals(identity) ? "Loch Scanner" : "Lago Scanner";
    }

    /** Nome de classe do activity-alias do launcher desta identidade. */
    static String launcherAlias(String identity) {
        return LOCH.equals(identity) ? ".LochLauncher" : ".LagoLauncher";
    }

    /** Recurso mipmap do foreground do ícone desta identidade (sem R, por nome). */
    static String foregroundResource(String identity) {
        return LOCH.equals(identity) ? "ic_launcher_loch_foreground" : "ic_launcher_foreground";
    }

    /** Tema de cor desta identidade (Settings.THEME_*). */
    static int themeColor(String identity) {
        return LOCH.equals(identity) ? Settings.THEME_LOCH : Settings.THEME_RED;
    }
}
