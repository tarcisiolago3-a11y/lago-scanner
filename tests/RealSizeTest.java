package br.folha.scanner;

import com.tom_roush.pdfbox.pdmodel.common.PDRectangle;

/**
 * Testa o modo "Tamanho real" (1.57, com a correção do papel na 1.58):
 * conversão mm → pt, tipos de documento com as medidas oficiais,
 * centralização, layout de 2 páginas na mesma folha e o fallback de
 * documento maior que a folha.
 */
public final class RealSizeTest {
    private static final float A4_W = PDRectangle.A4.getWidth();   // 595,28 pt
    private static final float A4_H = PDRectangle.A4.getHeight();  // 841,89 pt
    private static final float A6_W = PDRectangle.A6.getWidth();   // 297,64 pt
    private static final float A6_H = PDRectangle.A6.getHeight();  // 419,53 pt

    public static void main(String[] args) {
        // Conversão mm → pt: 1 polegada = 25,4 mm = 72 pt.
        checkClose(RealSizeDoc.mmToPt(25.4), 72, "25,4 mm = 72 pt.");
        checkClose(RealSizeDoc.mmToPt(85.6), 242.65, "CIN cartão: 85,6 mm = 242,65 pt.");
        checkClose(RealSizeDoc.mmToPt(53.98), 153.02, "CIN cartão: 53,98 mm = 153,02 pt.");
        checkClose(RealSizeDoc.mmToPt(10), 28.35, "Espaço do par: 10 mm = 28,35 pt.");
        checkClose(RealSizeDoc.mmToPt(0), 0, "0 mm = 0 pt.");

        // Tipos de documento com as medidas oficiais (não inventadas).
        checkSize(RealSizeDoc.sizeMm(RealSizeDoc.CIN_CARTAO, 0, 0), 85.6, 53.98,
                "CIN Nacional — cartão (Decreto 10.977/2022, Anexo II).");
        checkSize(RealSizeDoc.sizeMm(RealSizeDoc.CIN_PAPEL_FECHADO, 0, 0), 85, 60,
                "CIN Nacional — papel fechado (Anexo I).");
        checkSize(RealSizeDoc.sizeMm(RealSizeDoc.CIN_PAPEL_ABERTO, 0, 0), 170, 60,
                "CIN Nacional — papel aberto (Anexo I).");
        checkSize(RealSizeDoc.sizeMm(RealSizeDoc.CNH_CARTAO, 0, 0), 86.6, 53.98,
                "CNH — cartão: 86,6 mm, não 85,6.");
        check(RealSizeDoc.sizeMm(RealSizeDoc.CNH_CARTAO, 0, 0)[0]
                        != RealSizeDoc.sizeMm(RealSizeDoc.CIN_CARTAO, 0, 0)[0],
                "CNH cartão e CIN cartão têm larguras diferentes.");
        checkSize(RealSizeDoc.sizeMm(RealSizeDoc.CNH_PAPEL_DOBRADA, 0, 0), 85, 60,
                "CNH — papel dobrada.");
        checkSize(RealSizeDoc.sizeMm(RealSizeDoc.CNH_PAPEL_ABERTA, 0, 0), 85, 120,
                "CNH — papel aberta.");
        checkSize(RealSizeDoc.sizeMm(RealSizeDoc.CARTAO, 0, 0), 85.6, 53.98,
                "Cartão (ISO/IEC 7810 ID-1).");
        checkSize(RealSizeDoc.sizeMm(RealSizeDoc.PASSAPORTE, 0, 0), 125, 88,
                "Passaporte (ISO/IEC 7810 ID-3).");

        // Manual: vale a medida digitada; inválida volta para a CIN cartão.
        checkSize(RealSizeDoc.sizeMm(RealSizeDoc.MANUAL, 100, 50), 100, 50,
                "Manual 100 × 50 mm vale a medida digitada.");
        checkSize(RealSizeDoc.sizeMm(RealSizeDoc.MANUAL, 0, 0), 85.6, 53.98,
                "Manual sem medidas volta para a CIN cartão.");
        checkSize(RealSizeDoc.sizeMm(RealSizeDoc.MANUAL, 5, 600), 85.6, 53.98,
                "Manual fora de 10–500 mm volta para a CIN cartão.");
        checkSize(RealSizeDoc.sizeMm(null, 0, 0), 85.6, 53.98,
                "Documento nulo volta para a CIN cartão.");
        check(RealSizeDoc.forIndex(-1) == RealSizeDoc.CIN_CARTAO
                        && RealSizeDoc.forIndex(99) == RealSizeDoc.CIN_CARTAO,
                "Índice fora do intervalo volta para a CIN cartão (o padrão).");
        check(RealSizeDoc.forIndex(0) == RealSizeDoc.CIN_CARTAO,
                "Índice 0 é a CIN Nacional — cartão, pré-selecionada.");
        check(RealSizeDoc.labels().length == 9, "São 9 tipos de documento no seletor.");
        check(RealSizeDoc.CIN_CARTAO.label().contains("85,6")
                        && RealSizeDoc.CIN_CARTAO.label().contains("53,98"),
                "Rótulo da CIN mostra as medidas com vírgula.");
        check(RealSizeDoc.PASSAPORTE.label().contains("125"),
                "Rótulo do passaporte mostra 125 mm.");

        // Leitura das medidas digitadas ("85,6" ou "85.6"; inválida volta o reserva).
        checkClose(RealSizeDoc.parseMm("85,6", 0), 85.6, "parseMm aceita vírgula.");
        checkClose(RealSizeDoc.parseMm("85.6", 0), 85.6, "parseMm aceita ponto.");
        checkClose(RealSizeDoc.parseMm(" 100 ", 0), 100, "parseMm ignora espaços.");
        checkClose(RealSizeDoc.parseMm("abc", 42), 42, "parseMm inválido volta o reserva.");
        checkClose(RealSizeDoc.parseMm("5", 42), 42, "parseMm fora da faixa volta o reserva.");
        checkClose(RealSizeDoc.parseMm(null, 42), 42, "parseMm nulo volta o reserva.");

        // Tamanho real no A4: foto em paisagem, CIN cartão, centralizado.
        float[] card = ScanPdf.realSizeRect(3000, 2000, 85.6, 53.98, A4_W, A4_H);
        checkClose(card[2], 242.65f, "CIN cartão no A4: largura em pt.");
        checkClose(card[3], 153.02f, "CIN cartão no A4: altura em pt.");
        checkClose(card[0], 176.32f, "CIN cartão no A4: centralizado na horizontal.");
        checkClose(card[1], 344.43f, "CIN cartão no A4: centralizado na vertical.");
        checkClose(card[2] / card[3], 85.6f / 53.98f, "CIN cartão no A4: proporção do documento.");
        checkInside(card, A4_W, A4_H, "CIN cartão no A4: dentro da folha.");

        // Foto em retrato coloca o documento em pé (lados trocados).
        float[] portrait = ScanPdf.realSizeRect(2000, 3000, 85.6, 53.98, A4_W, A4_H);
        checkClose(portrait[2], 153.02f, "Foto em retrato: largura é o lado menor do cartão.");
        checkClose(portrait[3], 242.65f, "Foto em retrato: altura é o lado maior do cartão.");
        checkClose(portrait[0], 221.13f, "Foto em retrato: centralizado na horizontal.");
        checkClose(portrait[1], 299.62f, "Foto em retrato: centralizado na vertical.");

        // Documento maior que a folha: encolhe proporcionalmente até caber, nunca corta.
        float[] big = ScanPdf.realSizeRect(3000, 2000, 170, 60, A6_W, A6_H);
        checkClose(big[2], A6_W, "CIN papel aberto no A6: largura limitada pela folha.");
        checkClose(big[3], 105.05f, "CIN papel aberto no A6: altura segue a proporção.");
        checkClose(big[0], 0f, "CIN papel aberto no A6: sem faixa nas laterais.");
        checkClose(big[1], 157.24f, "CIN papel aberto no A6: centralizado na vertical.");
        checkClose(big[2] / big[3], 170f / 60f, "CIN papel aberto no A6: proporção do documento.");
        checkInside(big, A6_W, A6_H, "CIN papel aberto no A6: dentro da folha.");

        // Altura como limitante: folha curta, documento largo.
        float[] short1 = ScanPdf.realSizeRect(3000, 2000, 85.6, 53.98, 200, 100);
        checkClose(short1[3], 100f, "Folha curta: altura limitada pela folha.");
        checkClose(short1[2], 158.58f, "Folha curta: largura segue a proporção.");
        checkClose(short1[1], 0f, "Folha curta: sem faixa em cima/embaixo.");
        checkClose(short1[0], 20.71f, "Folha curta: centralizado na horizontal.");
        checkInside(short1, 200, 100, "Folha curta: dentro da folha.");

        // Frente e verso na mesma folha A4: empilhados, centralizados, 10 mm entre eles.
        float[][] pair = ScanPdf.realSizePairRects(3000, 2000, 3000, 2000, 85.6, 53.98, A4_W, A4_H);
        check(pair != null, "Frente e verso da CIN cabem na mesma folha A4.");
        checkClose(pair[0][2], 242.65f, "Par: primeira página com a largura do cartão.");
        checkClose(pair[0][3], 153.02f, "Par: primeira página com a altura do cartão.");
        checkClose(pair[1][2], 242.65f, "Par: segunda página com a largura do cartão.");
        checkClose(pair[0][0], 176.32f, "Par: primeira página centralizada na horizontal.");
        checkClose(pair[1][0], 176.32f, "Par: segunda página centralizada na horizontal.");
        checkClose(pair[1][1] - (pair[0][1] + pair[0][3]), 28.35f, "Par: 10 mm entre as páginas.");
        checkClose(pair[0][1], 253.75f, "Par: bloco centralizado na vertical (primeira página).");
        checkClose(pair[1][1], 435.12f, "Par: segunda página abaixo da primeira, com o espaço.");
        checkInside(pair[0], A4_W, A4_H, "Par: primeira página dentro da folha.");
        checkInside(pair[1], A4_W, A4_H, "Par: segunda página dentro da folha.");

        // Par que não cabe junto: folha curta demais volta null (uma por folha).
        check(ScanPdf.realSizePairRects(3000, 2000, 3000, 2000, 85.6, 53.98, A4_W, 300) == null,
                "Par não cabe na folha curta: volta null (uma página por folha).");

        // Par com documento mais largo que a folha: cada um encolhe até caber.
        float[][] narrowPair = ScanPdf.realSizePairRects(3000, 2000, 3000, 2000, 85.6, 53.98, 200, 842);
        check(narrowPair != null, "Par cabe na folha estreita depois de encolher.");
        checkClose(narrowPair[0][2], 200f, "Par estreito: largura limitada pela folha.");
        checkClose(narrowPair[0][3], 126.14f, "Par estreito: altura segue a proporção.");
        checkClose(narrowPair[1][1] - (narrowPair[0][1] + narrowPair[0][3]), 28.35f,
                "Par estreito: 10 mm entre as páginas.");

        // Folha escolhida (1.58): a orientação da folha segue a foto, em
        // retrato ou paisagem, para qualquer papel — não só para o A4.
        float[] a5Landscape = ScanPdf.sheetSize(3000, 2000,
                DocumentFormat.A5.sheetWidthPt(), DocumentFormat.A5.sheetHeightPt());
        checkClose(a5Landscape[0], 595.28f, "A5 com foto em paisagem: folha deitada (largura).");
        checkClose(a5Landscape[1], 419.53f, "A5 com foto em paisagem: folha deitada (altura).");
        float[] a5Portrait = ScanPdf.sheetSize(2000, 3000,
                DocumentFormat.A5.sheetWidthPt(), DocumentFormat.A5.sheetHeightPt());
        checkClose(a5Portrait[0], 419.53f, "A5 com foto em retrato: folha em pé (largura).");
        checkClose(a5Portrait[1], 595.28f, "A5 com foto em retrato: folha em pé (altura).");

        // CIN cartão na A5 deitada: tamanho real, centralizado na folha escolhida.
        float[] cardA5 = ScanPdf.realSizeRect(3000, 2000, 85.6, 53.98, 595.28f, 419.53f);
        checkClose(cardA5[2], 242.65f, "CIN cartão na A5: largura em pt.");
        checkClose(cardA5[3], 153.02f, "CIN cartão na A5: altura em pt.");
        checkClose(cardA5[0], 176.32f, "CIN cartão na A5: centralizado na horizontal.");
        checkClose(cardA5[1], 133.25f, "CIN cartão na A5: centralizado na vertical.");
        checkInside(cardA5, 595.28f, 419.53f, "CIN cartão na A5: dentro da folha.");

        // Documento maior que a folha escolhida: CNH papel aberta na A6 em
        // pé encolhe até caber, sem cortar (largura como limitante).
        float[] cnhA6 = ScanPdf.realSizeRect(2000, 3000, 85, 120, A6_W, A6_H);
        checkClose(cnhA6[2], A6_W, "CNH papel aberta na A6: largura limitada pela folha.");
        checkClose(cnhA6[3], 210.83f, "CNH papel aberta na A6: altura segue a proporção.");
        checkClose(cnhA6[0], 0f, "CNH papel aberta na A6: sem faixa nas laterais.");
        checkClose(cnhA6[1], 104.35f, "CNH papel aberta na A6: centralizada na vertical.");
        checkClose(cnhA6[2] / cnhA6[3], 120f / 85f, "CNH papel aberta na A6: proporção do documento.");
        checkInside(cnhA6, A6_W, A6_H, "CNH papel aberta na A6: dentro da folha.");

        // Frente e verso na folha escolhida (1.58): o par cabe na A5 deitada.
        float[][] pairA5 = ScanPdf.realSizePairRects(3000, 2000, 3000, 2000, 85.6, 53.98,
                595.28f, 419.53f);
        check(pairA5 != null, "Frente e verso da CIN cabem na mesma folha A5.");
        checkClose(pairA5[0][2], 242.65f, "Par na A5: primeira página com a largura do cartão.");
        checkClose(pairA5[0][0], 176.32f, "Par na A5: primeira página centralizada na horizontal.");
        checkClose(pairA5[1][0], 176.32f, "Par na A5: segunda página centralizada na horizontal.");
        checkClose(pairA5[0][1], 42.57f, "Par na A5: bloco centralizado na vertical (primeira página).");
        checkClose(pairA5[1][1], 223.94f, "Par na A5: segunda página abaixo da primeira, com o espaço.");
        checkClose(pairA5[1][1] - (pairA5[0][1] + pairA5[0][3]), 28.35f, "Par na A5: 10 mm entre as páginas.");
        checkInside(pairA5[0], 595.28f, 419.53f, "Par na A5: primeira página dentro da folha.");
        checkInside(pairA5[1], 595.28f, 419.53f, "Par na A5: segunda página dentro da folha.");

        // O mesmo par não cabe na A6 deitada: volta null (uma página por folha).
        check(ScanPdf.realSizePairRects(3000, 2000, 3000, 2000, 85.6, 53.98, 419.53f, 297.64f) == null,
                "Par da CIN não cabe na A6 deitada: volta null (uma página por folha).");

        // Rótulo do formato (1.58): documento E papel.
        check(Settings.pageFormatLabel(true, RealSizeDoc.CIN_CARTAO, 0, 0, 3)
                        .equals("CIN Nacional — cartão · 85,6 × 53,98 mm · em A5"),
                "Rótulo com documento mostra o documento e o papel: "
                        + Settings.pageFormatLabel(true, RealSizeDoc.CIN_CARTAO, 0, 0, 3));
        check(Settings.pageFormatLabel(false, RealSizeDoc.CIN_CARTAO, 0, 0, 3).equals("A5"),
                "Rótulo sem documento mostra só o papel.");
        check(Settings.pageFormatLabel(true, RealSizeDoc.PASSAPORTE, 0, 0, 1)
                        .equals("Passaporte · 125 × 88 mm · em Carta"),
                "Rótulo do passaporte mostra o documento e o papel: "
                        + Settings.pageFormatLabel(true, RealSizeDoc.PASSAPORTE, 0, 0, 1));
        check(Settings.pageFormatShortLabel(true, RealSizeDoc.CIN_CARTAO, 3)
                        .equals("CIN Nacional — cartão · em A5"),
                "Rótulo curto com documento mostra o documento e o papel.");
        check(Settings.pageFormatShortLabel(false, RealSizeDoc.CIN_CARTAO, 1).equals("Carta"),
                "Rótulo curto sem documento mostra só o papel.");

        // Options: normalização do ajuste e nome do cache no modo real.
        check(new ScanPdf.Options(DocumentFormat.A4, 99).imageFit == ScanPdf.FIT_FILL,
                "Ajuste inválido volta para Preencher folha.");
        ScanPdf.Options real = new ScanPdf.Options(DocumentFormat.A4, ScanPdf.FIT_REAL_SIZE);
        check(real.imageFit == ScanPdf.FIT_REAL_SIZE, "Options guarda o Tamanho real.");
        check(real.realSizeDoc == RealSizeDoc.CIN_CARTAO,
                "Options padrão do Tamanho real usa a CIN Nacional — cartão.");
        check(real.cacheName(7).equals("scan-v4-7-a4-3600-98-CLEAN-real-cin-cartao.pdf"),
                "Nome do cache inclui o documento do Tamanho real: " + real.cacheName(7));
        ScanPdf.Options manual = new ScanPdf.Options(DocumentFormat.A4, ScanPdf.FIT_REAL_SIZE,
                RealSizeDoc.MANUAL, 100, 50);
        check(manual.cacheName(7).contains("-real-manual-100x50.pdf"),
                "Nome do cache inclui as medidas próprias: " + manual.cacheName(7));
        check(!real.cacheName(7).equals(new ScanPdf.Options(DocumentFormat.A4, ScanPdf.FIT_FILL).cacheName(7)),
                "Nome do cache do Tamanho real difere do Preencher folha.");

        // Resolução efetiva (1.58): com um documento selecionado, a folha é
        // o papel escolhido (A4, A5, Carta, Ofício, A6...); A4 só quando não
        // há papel. Antes (1.57) a folha era sempre A4 com documento.
        check(ScanPdf.Options.effectiveSheet(true, DocumentFormat.A4) == DocumentFormat.A4,
                "Documento selecionado: A4 continua A4.");
        check(ScanPdf.Options.effectiveSheet(true, DocumentFormat.CARTA) == DocumentFormat.CARTA,
                "Documento selecionado: Carta continua Carta (era A4 na 1.57).");
        check(ScanPdf.Options.effectiveSheet(true, DocumentFormat.OFICIO) == DocumentFormat.OFICIO,
                "Documento selecionado: Ofício continua Ofício.");
        check(ScanPdf.Options.effectiveSheet(true, DocumentFormat.A5) == DocumentFormat.A5,
                "Documento selecionado: A5 continua A5.");
        check(ScanPdf.Options.effectiveSheet(true, DocumentFormat.A6) == DocumentFormat.A6,
                "Documento selecionado: A6 continua A6.");
        check(ScanPdf.Options.effectiveSheet(true, null) == DocumentFormat.A4,
                "Documento selecionado sem papel: volta para A4.");
        check(ScanPdf.Options.effectiveSheet(false, null) == DocumentFormat.A4,
                "Sem documento e sem papel: volta para A4.");
        check(ScanPdf.Options.effectiveSheet(false, DocumentFormat.CARTA) == DocumentFormat.CARTA,
                "Sem documento: folha é o papel escolhido.");
        check(ScanPdf.Options.effectiveSheet(false, DocumentFormat.A5) == DocumentFormat.A5,
                "Sem documento: A5 continua A5.");
        check(ScanPdf.Options.effectiveFit(true, ScanPdf.FIT_FILL) == ScanPdf.FIT_REAL_SIZE,
                "Documento selecionado: ajuste é o tamanho real, mesmo com Preencher escolhido.");
        check(ScanPdf.Options.effectiveFit(true, ScanPdf.FIT_CONTAIN) == ScanPdf.FIT_REAL_SIZE,
                "Documento selecionado: ajuste é o tamanho real, mesmo com Manter escolhido.");
        check(ScanPdf.Options.effectiveFit(false, ScanPdf.FIT_FILL) == ScanPdf.FIT_FILL,
                "Sem documento: Preencher folha continua valendo.");
        check(ScanPdf.Options.effectiveFit(false, ScanPdf.FIT_CONTAIN) == ScanPdf.FIT_CONTAIN,
                "Sem documento: Manter imagem inteira continua valendo.");
        check(ScanPdf.Options.effectiveFit(false, 99) == ScanPdf.FIT_FILL,
                "Sem documento: ajuste inválido volta para Preencher folha.");

        // Caixas da aba "Tamanhos" (1.59): o tamanho é a caixa do conteúdo
        // na folha — igual ao papel, preenche a folha; menor, fica
        // centralizado naquele tamanho; maior, encolhe até caber, sem
        // cortar. O par frente e verso do documento não muda (coberto
        // acima, na A4 e na A5).

        // Tamanho igual ao papel: a caixa é a folha inteira.
        float[] boxSame = ScanPdf.contentBoxRect(3000, 2000, DocumentFormat.A4, DocumentFormat.A4,
                841.89f, 595.28f);
        checkRect(boxSame, 0, 0, 841.89f, 595.28f,
                "Tamanho A4 em papel A4: a caixa é a folha inteira.");
        float[] boxSameA5 = ScanPdf.contentBoxRect(3000, 2000, DocumentFormat.A5, DocumentFormat.A5,
                595.28f, 419.53f);
        checkRect(boxSameA5, 0, 0, 595.28f, 419.53f,
                "Tamanho A5 em papel A5: a caixa é a folha inteira.");
        float[] boxNull = ScanPdf.contentBoxRect(3000, 2000, null, DocumentFormat.A4, 841.89f, 595.28f);
        checkRect(boxNull, 0, 0, 841.89f, 595.28f,
                "Tamanho nulo volta para A4: a caixa é a folha.");

        // Tamanho menor que o papel: A5 numa folha A4, foto em paisagem.
        float[] boxA5 = ScanPdf.contentBoxRect(3000, 2000, DocumentFormat.A5, DocumentFormat.A4,
                841.89f, 595.28f);
        checkRect(boxA5, 123.31f, 87.88f, 595.28f, 419.53f,
                "Tamanho A5 em papel A4: caixa deitada, centralizada.");
        checkInside(boxA5, 841.89f, 595.28f, "Caixa A5 na A4: dentro da folha.");
        // Foto em retrato: A5 em pé na A4 em pé.
        float[] boxA5Portrait = ScanPdf.contentBoxRect(2000, 3000, DocumentFormat.A5, DocumentFormat.A4,
                A4_W, A4_H);
        checkRect(boxA5Portrait, 87.88f, 123.31f, 419.53f, 595.28f,
                "Tamanho A5 em papel A4, foto em retrato: caixa em pé, centralizada.");
        checkInside(boxA5Portrait, A4_W, A4_H, "Caixa A5 em pé na A4: dentro da folha.");

        // Tamanho da caixa direto: A5 em paisagem e em retrato.
        float[] sizeA5 = ScanPdf.contentBoxSize(3000, 2000, 148, 210, 841.89f, 595.28f);
        checkClose(sizeA5[0], 595.28f, "Caixa A5 em paisagem: largura.");
        checkClose(sizeA5[1], 419.53f, "Caixa A5 em paisagem: altura.");
        float[] sizeA5Portrait = ScanPdf.contentBoxSize(2000, 3000, 148, 210, A4_W, A4_H);
        checkClose(sizeA5Portrait[0], 419.53f, "Caixa A5 em retrato: largura.");
        checkClose(sizeA5Portrait[1], 595.28f, "Caixa A5 em retrato: altura.");

        // Tamanho maior que a folha: A4 numa folha de 200 × 100 pt encolhe
        // até caber, sem cortar, mantendo a proporção do A4.
        float[] boxBig = ScanPdf.contentBoxRect(3000, 2000, DocumentFormat.A4, DocumentFormat.A6, 200, 100);
        checkRect(boxBig, 29.29f, 0, 141.42f, 100,
                "Tamanho A4 numa folha de 200 × 100: encolhe até caber.");
        checkClose(boxBig[2] / boxBig[3], 297f / 210f, "Caixa reduzida: proporção do A4.");
        checkInside(boxBig, 200, 100, "Caixa reduzida: dentro da folha.");
        float[] sizeShrunk = ScanPdf.contentBoxSize(3000, 2000, 210, 297, 200, 100);
        checkClose(sizeShrunk[0], 141.42f, "Caixa A4 reduzida: largura.");
        checkClose(sizeShrunk[1], 100f, "Caixa A4 reduzida: altura.");

        // RG/CNH e Foto 3×4 como tamanhos (formatos que já existiam).
        float[] boxRg = ScanPdf.contentBoxRect(3000, 2000, DocumentFormat.RG_CNH, DocumentFormat.A4,
                841.89f, 595.28f);
        checkRect(boxRg, 299.06f, 221.10f, 243.78f, 153.07f,
                "RG/CNH em papel A4: caixa de 86 × 54 mm, centralizada.");
        checkInside(boxRg, 841.89f, 595.28f, "Caixa RG/CNH na A4: dentro da folha.");
        float[] boxFoto = ScanPdf.contentBoxRect(2000, 3000, DocumentFormat.FOTO_3X4, DocumentFormat.A4,
                A4_W, A4_H);
        checkRect(boxFoto, 255.12f, 364.25f, 85.04f, 113.39f,
                "Foto 3×4 em papel A4, foto em retrato: caixa de 30 × 40 mm, centralizada.");
        checkInside(boxFoto, A4_W, A4_H, "Caixa Foto 3×4 na A4: dentro da folha.");

        // Options com tamanho: o tamanho entra no nome do cache (sem ele,
        // trocar o tamanho reaproveitaria o PDF em cache com o tamanho
        // antigo); o documento continua com o nome do Tamanho real.
        ScanPdf.Options sizeA5Options = new ScanPdf.Options(DocumentFormat.A4, ScanPdf.FIT_FILL,
                RealSizeDoc.CIN_CARTAO, 0, 0, DocumentFormat.A5);
        check(sizeA5Options.sizePaper == DocumentFormat.A5, "Options guarda o tamanho A5.");
        check(sizeA5Options.cacheName(7).equals("scan-v4-7-a4-3600-98-CLEAN-fill-size-a5.pdf"),
                "Nome do cache inclui o tamanho: " + sizeA5Options.cacheName(7));
        ScanPdf.Options sizeSameOptions = new ScanPdf.Options(DocumentFormat.A5, ScanPdf.FIT_FILL,
                RealSizeDoc.CIN_CARTAO, 0, 0, DocumentFormat.A5);
        check(sizeSameOptions.cacheName(7).equals("scan-v4-7-a5-3600-98-CLEAN-fill-size-a5.pdf"),
                "Nome do cache com tamanho igual ao papel: " + sizeSameOptions.cacheName(7));
        check(!sizeA5Options.cacheName(7).equals(sizeSameOptions.cacheName(7)),
                "Nome do cache muda com o tamanho: o PDF do outro tamanho não é reaproveitado.");
        ScanPdf.Options sizeNullOptions = new ScanPdf.Options(DocumentFormat.A4, ScanPdf.FIT_FILL,
                RealSizeDoc.CIN_CARTAO, 0, 0, null);
        check(sizeNullOptions.sizePaper == DocumentFormat.A4, "Tamanho nulo nas Options volta para A4.");
        ScanPdf.Options docA5Options = new ScanPdf.Options(DocumentFormat.A5, ScanPdf.FIT_REAL_SIZE,
                RealSizeDoc.CIN_CARTAO, 0, 0, DocumentFormat.A5);
        check(docA5Options.imageFit == ScanPdf.FIT_REAL_SIZE,
                "Documento no papel escolhido: ajuste é o tamanho real.");
        check(docA5Options.sheetFormat == DocumentFormat.A5,
                "Documento no papel escolhido: folha é a A5.");
        check(docA5Options.cacheName(7).equals("scan-v4-7-a5-3600-98-CLEAN-real-cin-cartao.pdf"),
                "Nome do cache do documento na A5 não leva o tamanho: " + docA5Options.cacheName(7));

        // Rótulos com papel + tamanho (1.59).
        check(Settings.pageFormatLabel(false, RealSizeDoc.CIN_CARTAO, 0, 0, 0, 3)
                        .equals("A4 · tamanho A5"),
                "Rótulo com tamanho A5 em papel A4: "
                        + Settings.pageFormatLabel(false, RealSizeDoc.CIN_CARTAO, 0, 0, 0, 3));
        check(Settings.pageFormatLabel(false, RealSizeDoc.CIN_CARTAO, 0, 0, 0, 0).equals("A4"),
                "Rótulo com tamanho igual ao papel mostra só o papel.");
        check(Settings.pageFormatLabel(false, RealSizeDoc.CIN_CARTAO, 0, 0, 3, 5)
                        .equals("A5 · tamanho RG/CNH"),
                "Rótulo com tamanho RG/CNH em papel A5: "
                        + Settings.pageFormatLabel(false, RealSizeDoc.CIN_CARTAO, 0, 0, 3, 5));
        check(Settings.pageFormatLabel(false, RealSizeDoc.CIN_CARTAO, 0, 0, 1, 6)
                        .equals("Carta · tamanho Foto 3×4"),
                "Rótulo com tamanho Foto 3×4 em papel Carta: "
                        + Settings.pageFormatLabel(false, RealSizeDoc.CIN_CARTAO, 0, 0, 1, 6));
        check(Settings.pageFormatShortLabel(false, RealSizeDoc.CIN_CARTAO, 0, 3)
                        .equals("A4 · tamanho A5"),
                "Rótulo curto com tamanho A5 em papel A4.");
        check(Settings.pageFormatShortLabel(false, RealSizeDoc.CIN_CARTAO, 3).equals("A5"),
                "Rótulo curto com tamanho igual ao papel mostra só o papel.");
        check(Settings.pageFormatLabel(true, RealSizeDoc.CIN_CARTAO, 0, 0, 0, 3)
                        .equals("CIN Nacional — cartão · 85,6 × 53,98 mm · em A4"),
                "Rótulo com documento ignora o tamanho de papel: "
                        + Settings.pageFormatLabel(true, RealSizeDoc.CIN_CARTAO, 0, 0, 0, 3));

        System.out.println("Todos os testes do Tamanho real passaram.");
    }

    private static void checkSize(double[] actual, double width, double height, String description) {
        check(actual.length == 2, description + " (tamanho do retorno)");
        checkClose(actual[0], width, description + " (largura)");
        checkClose(actual[1], height, description + " (altura)");
    }

    /** O retângulo é [x, y, largura, altura] com os valores esperados. */
    private static void checkRect(float[] actual, float x, float y, float width, float height,
                                  String description) {
        check(actual.length == 4, description + " (tamanho do retorno)");
        checkClose(actual[0], x, description + " (x)");
        checkClose(actual[1], y, description + " (y)");
        checkClose(actual[2], width, description + " (largura)");
        checkClose(actual[3], height, description + " (altura)");
    }

    /** O retângulo inteiro cabe dentro da folha. */
    private static void checkInside(float[] placed, float width, float height, String description) {
        check(placed[0] >= -0.01f && placed[1] >= -0.01f, description + " (origem dentro da folha)");
        check(placed[0] + placed[2] <= width + 0.01f && placed[1] + placed[3] <= height + 0.01f,
                description + " (fim dentro da folha)");
    }

    private static void checkClose(double actual, double expected, String description) {
        if (Math.abs(actual - expected) > 0.05) {
            throw new AssertionError(description + " Esperado " + expected + ", obtido " + actual + ".");
        }
    }

    private static void check(boolean condition, String description) {
        if (!condition) throw new AssertionError(description);
    }
}
