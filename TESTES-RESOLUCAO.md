# Seletor de resolução: testes

## Feitos no ambiente de desenvolvimento (sem aparelho)
- Lógica de resoluções (`tests/run.sh`): rótulo no formato `4000 × 3000 · 12 MP`, ordem decrescente sem repetidos, filtro de tamanhos muito pequenos, escolha salva indisponível volta ao automático, aviso de exportação. 15 verificações, todas passaram.
- Sintaxe de todos os arquivos Java e dos XMLs.

## Testes de unidade em JVM: BatchStore, ScanPdf e PdfTools (`tests/run.sh`)
Roda com `./tests/run.sh` (precisa de `JAVA_HOME` e de `ANDROID_JAR` ou `ANDROID_HOME`).
São 8 baterias; todas passaram (saída 0), incluindo as 5 antigas:

- **BatchStore** (`tests/BatchStoreTest.java`, 41 verificações): salva um lote com 2 páginas
  (uma com edit de cantos/turns/filtro, outra com edit com curva e formato) e carrega de
  volta conferindo título, páginas, edits, `updated` e `complete`; `rename` vazio e
  `complete` sem seleção falham com `IOException`; `load` de `batch.json` corrompido
  (JSON inválido, JSON válido sem `pages`, página sem `source`, nome de foto fora do
  padrão, id inválido e lote inexistente) sempre falha com `IOException`, sem crash;
  `recent()` ignora o lote corrompido e lista os válidos do mais recente ao mais antigo;
  o save não deixa `.tmp` no lote; `delete()` remove o diretório.
- **ScanPdf** (`tests/ScanPdfTest.java`, 47 verificações): testa os helpers puros extraídos
  para `ScanPdf.java` (`sheetSize` e `placeImage`) — orientação da folha (retrato,
  paisagem, quadrado) em A4 e Carta, preenchimento total do A4, centralização com margem
  de 16 pt e preservação da proporção na Carta, e retângulo sempre dentro da folha;
  também o nome do cache das `Options` e os caminhos de `write()` sem Bitmap: 0 páginas
  gera um PDF vazio válido e bitmap nulo falha com `IOException` de página inválida.
  O `write()` não mudou de comportamento: só passou a chamar os helpers.
- **PdfTools** (`tests/PdfToolsTest.java`, 19 verificações): `merge()` de 2 + 1 páginas,
  `extract()` por intervalo 1-based, `extractSelected()` por índices 0-based, validação
  de intervalo (`first < 1`, `last < first`, índice fora do fim) com `IOException`,
  `rotatePage()` (90° e depois 180°), `protect()` (sem senha falha com
  `InvalidPasswordException`; com a senha abre com as 3 páginas) e `readText()` de
  página em branco. Os PDFs de teste são gerados no próprio teste com PDFBox.

### Por que o run.sh precisa de dois artifícios (só nos testes, nada muda no app)
- O `android.jar` só traz *stubs*: `org.json` e `android.util.Log` lançam
  `RuntimeException: Stub!` em JVM. O `run.sh` baixa um `org.json` real (verificado por
  SHA-256, como o `fetch.sh` faz) e gera um stub de `android.util.Log` em `build/tests`,
  ambos antes do `android.jar` no classpath. Sem o stub de Log, o `recent()` do
  BatchStore e o `merge()` do PdfTools quebrariam em JVM — no aparelho o Log real
  funciona e o comportamento testado é o de verdade.
- Os recursos do PDFBox (`glyphlist.txt`, fontes) vivem em `assets/` no AAR; o `run.sh`
  os coloca no classpath para o `readText()` funcionar em JVM, como o `build.sh` os
  coloca no APK.

## Versão 1.33 — busca por palavras no leitor de PDF e espaço no PDF pesquisável

- **Busca** (`tests/PdfSearchTest.java`, 16 verificações, roda no `run.sh`):
  normalização sem maiúsculas nem acentos e sem mudar o tamanho da string,
  contagem de ocorrências (inclui não sobrepor e busca vazia não casa),
  retângulo aproximado da linha de OCR e limitação dos retângulos a 0..1.
- **Espaço no PDF pesquisável**: `createSearchable()` agora verifica o espaço
  com o mesmo `checkSpace()` das outras exportações, antes de gerar qualquer
  arquivo; a estimativa é a soma das imagens de origem
  (`estimatePdfBytes(snapshot)`). Sem cobertura de teste em JVM — o método
  vive na Activity e depende de `Toast`/`getCacheDir()`; a lógica de espaço
  em si já é coberta indiretamente pelas outras exportações.

### O que NÃO foi possível testar em JVM (busca)
- **`PdfSearch.searchEmbedded()`** (texto embutido com retângulo exato): o
  `PDFTextStripper` com texto real passa por `android.graphics.Path`
  (`PDRectangle.toGeneralPath`, via `PDGraphicsState`), que no `android.jar`
  é um stub que lança `RuntimeException: Stub!`. No aparelho o Path real
  funciona. A orientação das coordenadas foi verificada no fonte do
  PDFBox-Android 2.0.27.0: `TextPosition.getX()/getY()` têm origem no canto
  superior esquerdo, em pontos da crop box — o mesmo sistema do bitmap
  renderizado pelo `PdfPreview`.
- **`MainActivity.searchPdf()`** (render por página + OCR): depende de
  `PdfRenderer`, `Bitmap` e Tesseract nativo — só no aparelho.
- **`PageImageView` com destaques e a barra de busca**: UI; só no aparelho.

### Validar no aparelho (busca)
1. Abra um PDF com texto (ex.: exportado pelo próprio app) e toque em
   **Buscar**: digite uma palavra e confira o contador ("2 de 5") e o
   destaque amarelo na ocorrência, com borda laranja na atual.
2. Use **‹** e **›**: a navegação deve circular pelas ocorrências e trocar
   de página quando a próxima estiver noutra página.
3. Busque com acento e sem acento ("cão" e "cao"): ambos devem achar.
4. Abra um PDF só de imagem (sem texto): a busca deve rodar o OCR em
   segundo plano (o contador mostra "Buscando na página X de N…", com
   **Cancelar** disponível) e achar palavras do OCR.
5. Feche a barra de busca: os destaques somem. Abra outro PDF: a busca
   anterior não reaparece.
6. **PDF pesquisável sem espaço**: com o armazenamento quase cheio, toque
   em **Mais opções do PDF → PDF pesquisável (OCR)**; deve aparecer
   "Espaço insuficiente: são necessários X livres." e nada deve ser gerado.

## O que NÃO foi possível testar em JVM (e por quê)
- **`ScanPdf.write()` com Bitmap real**: `android.graphics.Bitmap` no `android.jar` é
  um stub — qualquer chamada (`compress`, `createBitmap`) lança `RuntimeException:
  Stub!`. Só os helpers puros e os caminhos sem Bitmap foram testados. Validar a
  exportação com imagem de verdade exige aparelho ou emulador. O bug da distorção do
  A4 continua fora do escopo desta rodada.
- **`PdfTools.replacePage()`, `compress()`, `watermark()`, `ink()`,
  `addSearchableText()` e `writeEditableText()`**: dependem de `Bitmap` real, de
  `Context`/assets do aparelho ou de OCR (Tesseract nativo), então não rodam em JVM.
- **`BatchStore` no aparelho**: os testes em JVM usam um diretório temporário e um
  `org.json` real; no aparelho o JSON é o do framework e o Log é o logcat — o
  comportamento é o mesmo, mas a integração com o armazenamento do app só se valida
  no aparelho.

## Não feitos: exigem um aparelho Android
O código não foi compilado com o Android SDK, o APK não foi gerado aqui e nada disso foi executado em um aparelho. Para validar:

1. **Lista real da câmera**: abra Foto única, toque em **Resolução** e confira se cada linha mostra `largura × altura · MP` e se os tamanhos batem com o que o aparelho suporta.
2. **Troca de resolução**: escolha 12 MP, depois outra opção; a prévia deve reabrir sem travar e o botão deve mostrar o novo valor.
3. **Persistência**: escolha uma resolução, feche o app, abra de novo; o botão deve mostrar a mesma escolha. Teste também em **Lote**.
4. **Indisponível**: com uma resolução salva que a câmera não ofereça (por exemplo, após trocar de aparelho ou restaurar o backup), o app deve voltar para Automática e avisar.
5. **Tamanho real do JPEG**: em Lote, cada página mostra um aviso com `largura × altura · MP · tamanho em MB`. Em Foto única, procure `Foto capturada` no `adb logcat -s Folha`. As dimensões devem ser as escolhidas.
6. **Lote com troca no meio**: fotografe 2 páginas, troque a resolução, fotografe mais 1 e toque em **Revisar**; as 3 páginas devem aparecer.
7. **Fluidez**: com 12 MP ou mais, a prévia, o contorno da folha e a captura automática devem continuar fluidos.
8. **Exportação**: com **Detalhe na exportação** em Padrão, exporte um JPEG de uma foto de 12 MP e confira que o lado maior tem até 3600 px. Mude para Alta ou Máxima e repita: o lado maior deve aumentar.
