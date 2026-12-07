package br.folha.scanner;

import java.util.ArrayList;
import java.util.List;

/**
 * "O que há de novo" (1.55): mapa versão → novidades, em português, sem
 * nenhuma dependência de Android — a lógica pura (quais entradas mostrar
 * para um intervalo de versões) vive aqui para os testes cobrirem as
 * regras sem emulador ({@code WhatsNewTest}). O texto vive dentro do app,
 * sem internet e sem permissão nova.
 *
 * <p>Regras de exibição (implementadas em {@code MainActivity} sobre este mapa):
 * <ul>
 *   <li>Instalação nova (última vista 0): não mostra nada; só grava a versão atual.</li>
 *   <li>Atualização (atual &gt; última vista): mostra as entradas do intervalo
 *       (última vista, atual], da mais nova para a mais antiga, uma vez por versão.</li>
 *   <li>Mesma versão: não mostra nada.</li>
 *   <li>Intervalo sem entradas: não mostra tela vazia; só grava a versão atual.</li>
 *   <li>A marcação de "visto" acontece quando a tela é exibida, sem depender do
 *       botão "Entendi".</li>
 * </ul>
 */
final class WhatsNew {
    /** Uma versão e as suas novidades, em frases curtas. */
    static final class Entry {
        final int versionCode;
        final String versionName;
        final String[] bullets;

        Entry(int versionCode, String versionName, String[] bullets) {
            this.versionCode = versionCode;
            this.versionName = versionName;
            this.bullets = bullets.clone();
        }
    }

    /** Entradas da mais nova para a mais antiga; é esta ordem que a tela mostra. */
    private static final Entry[] ENTRIES = {
        new Entry(60, "1.60", new String[] {
            "Detecção por cor: com CIN Nacional — cartão, CNH — cartão ou Passaporte selecionado na aba Tamanhos, o app usa a cor do documento (verde ou azul) como pista para enquadrar melhor — a cor ajuda, as bordas continuam mandando",
            "O cartão certo vence mesmo com um papel branco maior ao lado na mesa",
        }),
        new Entry(59, "1.59", new String[] {
            "Seletor de formato com duas abas: Papel (a folha do PDF) e Tamanhos (o tamanho do conteúdo na folha)",
            "Na aba Tamanhos, escolha um papel para preencher a folha ou um documento no tamanho real — o tamanho pode ser igual ao papel",
            "RG/CNH e Foto 3×4 agora ficam na aba Tamanhos; Quadrado está nas duas abas",
        }),
        new Entry(58, "1.58", new String[] {
            "Correção: no modo Tamanho real, o documento agora respeita o formato de papel escolhido (A5, Carta, Ofício, A6) em vez de ir sempre para a folha A4",
            "O formato escolhido mostra o documento e o papel, ex.: CIN Nacional — cartão em A5, e a prévia mostra o documento no tamanho exato sobre a folha escolhida",
        }),
        new Entry(57, "1.57", new String[] {
            "Novo modo Tamanho real no PDF: escolha RG, CNH, cartão ou passaporte no seletor de formato e o documento vai para a folha A4 no tamanho exato dele",
            "Frente e verso do RG na mesma folha A4, cada um no tamanho real",
            "Tipos de documento com as medidas oficiais (CIN Nacional, CNH, cartão e passaporte) ou medidas próprias digitadas",
        }),
        new Entry(56, "1.56", new String[] {
            "Novo filtro Nitidez, para realçar traços e texto",
            "Novo filtro PB Adaptativo, preto e branco com limiar que se adapta à luz da página",
            "Novo filtro Colorido Adaptativo, que uniformiza a iluminação antes de realçar a cor",
            "Novo filtro Cinza (luma), em tons de cinza",
        }),
        new Entry(55, "1.55", new String[] {
            "Tela 'O que há de novo' ao atualizar o app",
            "Nova opção: escolha entre Lago Scanner e Loch Scanner na primeira abertura (nome, ícone e cor do app)",
            "Correção: ajustes de filtro não se perdem mais ao salvar sem confirmar",
            "Correção: lote não some mais se um dado estiver incompleto",
            "Melhoria na detecção de bordas sobre fundos estampados",
            "Correção: contorno da folha não trava nem some com a folha parada",
            "Correção: detecção não trava após erro interno",
            // Médios, agrupados por área (1.55: os 52 consertos da auditoria
            // entram aqui em grupos, não como 52 linhas soltas).
            "Câmera: foto que não chega destrava sozinha; prévia não fica preta ao trocar de câmera; contorno alinhado com a prévia",
            "Detecção: sem contorno fantasma após a folha sair; documento pequeno não some no recorte final; página que enche o quadro é aceita; lombada fora do centro é encontrada",
            "Filtros: ajustes confirmados não se perdem ao trocar de foto; miniaturas do editor atualizam após confirmar; mesmo Contraste em todos os filtros, incluindo o Invertido",
            "Lotes: cópia de segurança do lote; gravações não se sobrescrevem; aviso antes de fotografar sem espaço; exclusão limpa os órfãos; backup manual dos documentos",
            "Leitor e PDF: PDF salvo usa o modo da prévia; busca tenta o OCR quando o texto embutido não tem o termo; busca e leitura preservam o que já foi lido se o OCR falhar; seleção de texto avisa no Android antigo; PDF pesquisável avisa as páginas sem texto",
            // Baixos, agrupados por área.
            "Câmera: girar o aparelho não zera o flash; captura automática não dispara sem sensor; sem temporário órfão ao sair da câmera",
            "Detecção: borda do recorte move reta na borda do quadro; refino aproveita os cantos bons",
            "Filtros e editor: prévia e PDF com a mesma nitidez; cancelar o painel volta ao 'Ver original'; painel não reabre sozinho; confirmar no editor vale o mesmo na foto única e no lote",
            "Arquivos: fotos órfãs limpas na abertura; desenho salvo como rascunho; compartilhados com retenção; limpeza de órfãos inclui as exportações",
            "Leitor e PDF: páginas liberam memória ao sair; PDF pesquisável conta o espaço dos dois PDFs; busca acha 'İ' e frases com quebra de linha; organizar páginas avisa repetidas; marca d'água diz o caractere não suportado; página editada avisa a perda do texto",
        }),
        new Entry(54, "1.54", new String[] {
            "Ajustes de Brilho, Contraste e Detalhe agora também na foto única e nas fotos importadas",
        }),
        new Entry(53, "1.53", new String[] {
            "Ajustes de Brilho, Contraste e Detalhe em todos os filtros; painel sem escurecer a foto",
        }),
        new Entry(52, "1.52", new String[] {
            "Novo filtro Realce avançado, com ajustes por duplo toque",
        }),
        new Entry(51, "1.51", new String[] {
            "Novo filtro Colorido; opção 'Ordem dos filtros' nos Ajustes",
        }),
        new Entry(50, "1.50", new String[] {
            "Novo filtro PB Documento",
        }),
    };

    private WhatsNew() {}

    /**
     * Entradas das versões no intervalo (lastSeen, current], da mais nova
     * para a mais antiga. Lista vazia quando não há nenhuma entrada no
     * intervalo (o chamador não mostra tela vazia) ou quando não houve
     * atualização (current &le; lastSeen — inclui a instalação nova,
     * lastSeen 0, que nunca mostra nada).
     */
    static List<Entry> entriesSince(int lastSeenVersionCode, int currentVersionCode) {
        List<Entry> shown = new ArrayList<>();
        if (lastSeenVersionCode <= 0 || currentVersionCode <= lastSeenVersionCode) return shown;
        for (Entry entry : ENTRIES) {
            if (entry.versionCode > lastSeenVersionCode && entry.versionCode <= currentVersionCode) {
                shown.add(entry);
            }
        }
        return shown;
    }

    /** Entradas só da versão pedida (abertura manual pelos Ajustes); vazia se não houver. */
    static List<Entry> entriesFor(int versionCode) {
        return entriesSince(versionCode - 1, versionCode);
    }

    /** Nome de exibição da versão ("1.55"), ou null quando a versão não tem entrada. */
    static String versionName(int versionCode) {
        for (Entry entry : ENTRIES) {
            if (entry.versionCode == versionCode) return entry.versionName;
        }
        return null;
    }
}
