# Lago Scanner

O Lago Scanner transforma o celular em um scanner de bolso. Aponte a câmera, o app recorta as bordas do documento sozinho e limpa o papel. O resultado é um PDF nítido, pesquisável e pronto para compartilhar — tudo no aparelho, sem internet e sem conta. Requer Android 9 ou superior.

- Recorte automático das bordas, com captura manual ou automática
- 18 filtros, incluindo Preto e branco Documento, Colorido, Papel limpo e Nitidez
- PDF pesquisável com OCR em português e inglês
- Documentos em tamanho real: RG, CNH, CIN, passaporte e cartão, com frente e verso na mesma folha
- Formatos de papel A4, Carta, Ofício, A5, A6 e Quadrado
- Leitor de PDF com busca, zoom e renomear
- Importe fotos da galeria ou abra PDFs prontos
- Backup dos seus documentos
- Funciona 100% offline: seus documentos nunca saem do aparelho

Use **Foto única** para revisar uma imagem logo após capturá-la. Em **Lote**, fotografe várias folhas e toque em **Revisar** para ver uma foto por vez. Deslize na horizontal para mudar de foto. Use **Editar página** ou **Opções da foto** para alterar somente a foto visível. **Salvar PDF** e **Compartilhar PDF** criam um único documento com as páginas do lote na ordem exibida. **PDF pesquisável** faz OCR em todas as páginas para gerar um único PDF com texto selecionável. O app aplica recorte automático e Papel limpo às páginas que não foram editadas, preservando os ajustes feitos manualmente. Use **Importar fotos** para abrir a galeria e selecionar uma ou várias imagens. Uma foto vai direto ao editor. Uma seleção múltipla entra na revisão em lote. Na câmera do Lago Scanner, o contorno aparece conforme as bordas da folha são detectadas. Toque em **Fotografar** para revisar e ajustar o recorte. O Lago Scanner sugere os quatro cantos quando detecta as bordas. Ajuste o recorte, gire a página e escolha cor, cinza ou contraste. Ao adicionar a página, o app corrige a perspectiva. Adicione outras páginas e salve ou compartilhe o PDF. As páginas ficam disponíveis no rascunho local até serem removidas. O ícone de compartilhamento de uma página envia um PDF com aquela página; **Compartilhar PDF** envia o documento inteiro. Se as bordas não forem detectadas, marque os quatro cantos manualmente.

Em **Abrir PDF**, escolha um arquivo e navegue pelas páginas. **Editar esta página** cria uma versão em imagem para incluir no rascunho. O visualizador também permite compartilhar o PDF aberto sem editar seu conteúdo. O editor tem miniaturas de seis filtros. **Papel limpo** é selecionado inicialmente e corrige variações locais de iluminação para realçar o texto. Os outros modos são Original, Realçar, Clarear, Cinza e Preto e branco.

O pacote Android não declara permissão de internet. A captura solicita acesso à câmera traseira. A importação e a gravação usam os seletores do Android.

## Compilação

Use um JDK 17, o Android SDK Platform 35 e o Android SDK Build Tools 35 no Linux.

```bash
export JAVA_HOME=/caminho/do/jdk
export ANDROID_JAR="$ANDROID_HOME/platforms/android-35/android.jar"
export ANDROID_BUILD_TOOLS="$ANDROID_HOME/build-tools/35.0.0"
./build.sh
```

O APK com assinatura de desenvolvimento é gravado em `build/LagoScanner.apk`.

Atenção: o `dependencies/tesseract4android-4.9.0.aar` é um AAR customizado — as bibliotecas nativas de 32 bits foram reconstruídas com alinhamento de 16 KB (ver `TESSERACT-16KB.md`). O `dependencies/fetch.sh` não baixa esse AAR; ele só verifica se o arquivo presente confere com o hash esperado.

## Documentos e ferramentas

A tela inicial reúne digitalizações e PDFs guardados em **Documentos**, por atualização. Cada lote abre como um documento com suas páginas. Uma foto única, ao ser confirmada, vira um documento de uma página. Os PDFs guardados em versões anteriores aparecem nessa mesma lista. Use o menu de cada item para renomear ou excluir e o leitor ou seletor de páginas para compartilhar.

**Juntar PDFs** combina os documentos na ordem apresentada. No visualizador, **Extrair páginas** salva uma página ou intervalo, **Ler texto** copia o texto da página. Em **Mais ferramentas**, é possível girar a página em uma cópia, adicionar marca d’água, proteger uma cópia com senha ou abrir a impressão do Android. Quando a página não tem uma camada de texto, o Lago Scanner usa OCR offline em português e inglês. **Ler texto** no editor também reconhece o conteúdo da foto recortada.

Para reproduzir a compilação em um checkout novo, execute `./dependencies/fetch.sh` antes de `./build.sh`. O script confere os hashes do PDFBox Android, do Bouncy Castle, do Tesseract4Android e dos modelos de OCR. A compilação usa essas dependências locais.

As licenças das dependências estão na pasta `licenses/` e no APK.


## Reabertura e revisão

O Lago Scanner guarda os lotes no dispositivo. Em **Documentos**, reabra uma digitalização para incluir ou excluir fotos da seleção, mudar a ordem, adicionar outras imagens ou gerar um PDF atualizado. Os ajustes de recorte, rotação e filtro ficam separados da foto original. Na revisão, **Mais opções** permite aplicar um filtro apenas às fotos selecionadas ou reconhecer o texto do lote.

No editor, use **Recorte** para recalcular os cantos ou voltar à foto inteira. Toque em um filtro para ver a folha recortada no próprio editor, e use **Ver original** para comparar. **Prévia** alterna entre a visualização e os cantos editáveis. O recorte corrige a perspectiva de folhas planas fotografadas em ângulo. Para livros, **Ajustar curvatura de livro** permite corrigir manualmente o arco das bordas.

O resultado de **Ler texto** pode ser corrigido no editor de texto. Copie ou compartilhe o trecho selecionado. Sem seleção, o Lago Scanner usa o texto inteiro.


## Concluir a digitalização

Na revisão de uma foto ou um lote, toque em **Concluir**. O documento fica salvo no Lago Scanner e abre na tela de conclusão. Dali você pode visualizar, salvar ou compartilhar o PDF, editar as páginas ou continuar adicionando fotos. No lote, o botão fica disponível quando pelo menos uma foto está selecionada.


## Lago Scanner 1.34

## Mais modelos de documentos

Além de A4 e Carta, o editor e o PDF aceitam Ofício (216×330 mm), A5 (148×210 mm), A6 (105×148 mm), RG/CNH (86×54 mm), Foto 3×4 (30×40 mm) e Quadrado (1:1). No editor, use **Recorte → Formato do papel** para fixar a proporção do recorte daquela página: o diálogo lista cada modelo com a proporção (por exemplo, "A5 · Retrato — 1:1,42" ou "RG/CNH · Paisagem — 1,59:1") e mantém a opção **Automático**, que usa a proporção medida da foto. Girar a página troca retrato por paisagem no modelo escolhido; o Quadrado não tem orientação. Em **Ajustes → Tamanho da página do PDF**, escolha a folha do PDF gerado entre os mesmos modelos. Quando uma página tem um modelo de recorte, o PDF usa o tamanho daquele modelo naquela página; as páginas sem modelo usam a folha escolhida nos ajustes. Só o A4 preenche a folha inteira; nos outros formatos, a imagem fica centralizada com 16 pt de margem e sem distorção. Os lotes guardados antes continuam iguais: os formatos Automático, A4 e Carta mantêm os mesmos códigos de antes.

## Ferramentas do Lago Scanner 1.11

- Na câmera, ative **Captura automática** e mantenha a folha parada até fotografar. A lanterna fica disponível em câmeras compatíveis.
- Em **Documentos**, pesquise pelo nome. Também é possível enviar fotos ou PDFs ao Lago Scanner pelo menu **Compartilhar** do Android.
- No menu de cada página do lote, compartilhe um PDF individual, salve um JPEG, remova uma página ou divida uma foto de livro em duas.
- Na tela **Concluir**, use **Mais opções** para montar uma imagem vertical, colocar frente e verso em uma folha A4 ou exportar JPEGs, texto ou uma apresentação.
- No leitor de PDF, use **Mais ferramentas** para desenhar uma assinatura sobre a página, compactar imagens, reorganizar páginas ou exportar.

## Câmera e perspectiva no Lago Scanner 1.12

Na câmera traseira, toque em **Flash** para escolher entre os modos compatíveis com o aparelho. O flash automático decide se dispara ao tirar a foto. A lanterna contínua ilumina também durante o enquadramento. A câmera seleciona uma resolução maior quando disponível, e a exportação de digitalizações preserva mais detalhes.

Em **Recorte → Formato do papel**, use **Automático** para estimar a proporção da folha pela perspectiva ou selecione A4 ou Carta, em retrato ou paisagem. Ajuste os quatro cantos quando necessário e confira a folha em **Prévia**.

## Estabilidade na captura automática

O Lago Scanner 1.13 espera os cantos da folha estabilizarem e verifica se o celular está firme. Usa a aceleração linear ou o acelerômetro e, quando disponível, o giroscópio. Sem sensores de movimento, usa apenas o contorno da folha. O botão de captura manual continua disponível.

## Visual e desempenho no Lago Scanner 1.14

A câmera usa a mesma paleta verde do restante do app, com botões arredondados e o botão de captura em destaque. As telas internas têm cabeçalho compacto, o que dá mais espaço ao recorte. Os botões antes no estilo padrão do Android seguem o tema do app. Na tela inicial, as opções de cópia e PDF pesquisável ficam em **Mais opções do PDF**. Miniaturas e capas carregam em segundo plano, sem travar a rolagem. Na extração de texto, **Cancelar** interrompe a leitura entre páginas. Em tarefas de gravação, **Fechar aviso** oculta o diálogo enquanto a operação termina.

A tela inicial tem um cartão principal **Digitalizar** com **Foto única** e **Lote**, estado vazio com orientação e rascunho em cartões. As telas internas ganharam botão de voltar no cabeçalho. A ação principal de cada tela fica em destaque, e os diálogos têm cantos arredondados no verde do app. Na câmera, a dica de enquadramento aparece em uma pílula.

## Configurações no Lago Scanner 1.15

Em **Ajustes**, na tela inicial, escolha o nome padrão dos documentos, o filtro padrão, a qualidade das imagens salvas e exportadas em JPEG, o tamanho da página do PDF (A4 ou Carta), o idioma do OCR e se a captura automática já abre ligada. O Lago Scanner também pode ser bloqueado com o PIN, a senha ou a biometria do aparelho, quando o app é aberto do zero. Pressione o ícone do Lago Scanner na tela inicial do Android para atalhos diretos para **Foto única** e **Lote**.

## Perspectiva mais precisa no Lago Scanner 1.16

Depois de achar a página em baixa resolução, o Lago Scanner refina os quatro cantos em cerca de 1400 px: mede cada lado com precisão de subpixel, ajusta uma reta robusta (ignorando texto e sombras) e recalcula os cantos pela interseção das retas. Se o resultado parecer inconsistente, mantém a detecção original. Em testes com imagens sintéticas, o erro médio dos cantos caiu de cerca de 3,5 px para 0,2 px. No ajuste manual, uma lupa mostra o canto ampliado acima do dedo, e o canto não salta mais para baixo do dedo ao tocar. A detecção do lote também passou a usar fotos de 1400 px, em vez de 480 px.

## Visual refinado no Lago Scanner 1.17

O editor reúne **Girar**, **Recorte**, **Texto** e **Prévia** na barra de ferramentas, com a comparação do original no rodapé. A câmera tem botão de captura circular e botões redondos com ícones. A tela inicial usa atalhos com ícones, e as Configurações são agrupadas por assunto. Há tema escuro, que acompanha o do Android, e as trocas de tela têm uma transição suave.

## Lago Scanner 1.18

O app agora se chama **Lago Scanner** e usa o novo ícone: um ícone adaptativo do Android, desenhado em vetor a partir da logo (moldura, documento e linha de leitura sobre o gradiente vermelho). A logo completa, com o nome, aparece na tela de bloqueio. O identificador interno do pacote (`br.folha.scanner`) continua o mesmo, para que as atualizações mantenham os documentos já salvos. Os arquivos sugeridos ao salvar agora começam com `Lago-`.

## Resolução da câmera e exportação

Na câmera, em **Foto única** e em **Lote**, o botão **Resolução** lista tamanhos acima de 8 MP informados pela câmera traseira, como `4000 × 3000 · 12 MP`. Os MP aparecem como inteiros, com uma opção por valor. **Automática** continua disponível e prioriza tamanhos acima de 8 MP quando o aparelho os oferece. A escolha fica salva; se deixar de estar disponível, o app volta à Automática e avisa. A resolução vale para a foto original, e a prévia segue leve (~960 px), então o contorno da folha e a captura automática continuam iguais. Trocar a resolução no meio de um lote mantém as páginas já fotografadas.

**Exportação.** Em **Configurações > Detalhe na exportação**, Padrão (3600 px), Alta (4200 px) e Máxima (4800 px) limitam o lado maior da folha recortada. Para preservar detalhes em recortes fechados, o app usa uma imagem de trabalho de até 4800 px, conforme a memória disponível. Na lista de resoluções, cada opção maior que o limite mostra `Exporta com até N px`, e o botão **Sobre a exportação** explica a diferença. O app agora pede heap grande para as resoluções altas. Os testes e o que ainda precisa ser validado em um aparelho estão em `TESTES-RESOLUCAO.md`.

Na seção **Documentos**, tocar numa digitalização abre o PDF das páginas selecionadas. A opção **Editar páginas** fica no leitor e no menu do documento. A qualidade de imagem configurada também vale para a compressão das páginas do PDF.

Na revisão do lote e no leitor de PDF, deslize para o lado para mudar de página. No leitor, abra ou feche dois dedos para controlar o zoom e arraste a página quando estiver ampliada. Use **Renomear** para mudar o nome de uma digitalização ou de um PDF guardado no app. Para um PDF aberto de outro app, esse comando guarda uma cópia com o novo nome em Documentos.

Use **Texto / OCR** para ler, copiar ou extrair o texto de um PDF. A seleção sobre a própria página está disponível em versões do Android com suporte à seleção de texto em PDFs. **Salvar PDF pesquisável com OCR** cria uma cópia com texto selecionável e mantém o visual da folha. No painel de texto, **Exportar** também gera Word ou um PDF com texto visível editável. O filtro **Papel limpo** mantém as cores da tinta.

Na revisão de um lote, **Miniaturas** abre um seletor visual de fotos, e **Selecionar** permite escolher quais entrarão no PDF. No leitor, tocar no número da página abre a grade de miniaturas. A tela inicial separa **Rascunhos** dos PDFs **Recentes**.

Ao editar um PDF importado, **Aplicar à cópia** atualiza a página em edição e volta para ela no leitor. Essa página é convertida em imagem na cópia. Use **Salvar** para exportar o PDF editado.

Na exportação de digitalizações em **A4**, o recorte ocupa a folha inteira, em retrato ou paisagem. Se a imagem tiver outra proporção, ela será ajustada às dimensões do A4 para preservar todo o conteúdo.

## Lago Scanner 1.32

**Alvo Android 15 (targetSdk 35).** O que foi verificado na subida de 34 para 35:

- **Seletor de fotos/arquivos:** o app já usa os seletores do sistema — `ACTION_PICK_IMAGES` para fotos (com `ACTION_PICK` e `ACTION_GET_CONTENT` como reserva), `ACTION_OPEN_DOCUMENT` para abrir PDFs e `ACTION_CREATE_DOCUMENT` para salvar. Não declara nem usa permissão de mídia, então nada muda no alvo 35.
- **Edge-to-edge:** o alvo 35 impõe o desenho sob as barras do sistema; o app já faz isso desde antes (`enableEdgeToEdge()` com barras transparentes e `setDecorFitsSystemWindows(false)`, e o tratamento de insets em `screen()` e na `LiveScanActivity`). Nada a mudar.
- **Ressalva — página de 16 KB:** as bibliotecas nativas do Tesseract (`libtesseract.so`, `libleptonica.so`, `libjpeg.so`, `libpngx.so`) estão alinhadas a 16 KB nas ABIs de 64 bits (`arm64-v8a`, `x86_64`), mas só a 4 KB nas de 32 bits (`armeabi-v7a`, `x86`). Em aparelhos com página de 16 KB (que são de 64 bits), o carregamento das bibliotecas de 64 bits funciona; as de 32 bits precisariam ser reconstruídas com o NDK atual — fora do escopo desta versão.

**Menos memória nas exportações.**

- Compartilhar uma página avulsa, guardar cópia em Documentos e gerar o PDF pesquisável agora decodificam com `PagePreparation.decodeForCrop()` (teto de 4800 px no lado maior e orçamento de `maxMemory()/12` pixels), em vez de `BitmapFactory.decodeFile` sem amostragem — o mesmo caminho que o lote já usava.
- `ScanPdf.write()` não usa mais `ByteArrayOutputStream` + `toByteArray()`: o JPEG vai para um arquivo temporário e entra no PDF por streaming (`PDImageXObject` com o stream do arquivo). Antes, os bytes do JPEG ficavam até 3x na memória (buffer, cópia do `toByteArray` e o stream do PDFBox); agora ficam 0x na heap. `JPEGFactory.createFromStream` não serviria — verificado com `javap`, ele carrega o stream inteiro com `IOUtils.toByteArray`. O comportamento do A4 não mudou: `sheetSize()` e `placeImage()` continuam iguais.
- Qualquer falta de memória nos trabalhos em segundo plano agora é capturada no `process()` (`OutOfMemoryError`) e mostra "Memória insuficiente para concluir. Tente com Detalhe menor na exportação.", em vez de o trabalho morrer em silêncio.
- Em `preparePage()`, as três cópias de 480 px com filtro (limpo, preto e branco, sombra) foram mantidas de propósito: somam menos de 4 MB e são necessárias para a troca instantânea de filtro no editor. O pico real é a imagem de trabalho, já limitada pelo orçamento de pixels do `decodeForCrop()`.

**Bloqueio ao voltar ao app.** Em **Ajustes > Privacidade**, a nova opção **Pedir PIN ao voltar ao app** (ativada por padrão, pode ser desligada) pede o PIN, a senha ou a biometria do aparelho ao voltar ao Lago Scanner depois de mais de 1 minuto em segundo plano. Voltas rápidas não pedem o PIN, e o retorno da câmera do próprio app também não. O desbloqueio inicial e o de retorno nunca liberam o app sem credencial: se o Android não oferecer a tela de confirmação, o app mostra um erro e continua bloqueado.

**Ajuda em cada configuração.** Em **Ajustes**, cada opção tem um ícone ⓘ ao lado do título. Tocar nele abre uma explicação curta do que aquela configuração faz, sem acionar a opção.

**Zoom na assinatura.** Em **Assinar ou desenhar**, dá para ampliar a página com o gesto de pinça (dois dedos, de 1x a 4x) e arrastar com dois dedos para ver outra parte ampliada, ou usar os botões **Aproximar**, **Afastar** e **Tamanho normal**. Um dedo continua desenhando; os traços já feitos são preservados ao ampliar, e é possível voltar ao tamanho normal antes de tocar em **Concluir**.

**Espaço em disco antes de exportar.** Antes de gerar o PDF, o app verifica o espaço com `StorageSpace.requireSpace()` e aborta sem começar o trabalho quando não há espaço, mostrando "Espaço insuficiente: são necessários X livres." A estimativa adotada é a **soma dos tamanhos dos arquivos de origem** — um teto conservador, pois o PDF sai menor (páginas recomprimidas em JPEG e limitadas ao Detalhe na exportação); o `StorageSpace` soma ainda 16 MB de margem. Cobertura: compartilhar/salvar página avulsa e lote (PDF temporário em `getCacheDir()`), guardar cópia em Documentos (temporário em `documents/`) e gerar o PDF do lote (em `batch.directory`). A cópia de um PDF de lote já existente não gera nada e não é verificada; o destino escolhido no seletor de arquivos (`ACTION_CREATE_DOCUMENT`) não pode ser verificado pelo app.

**Manutenibilidade.** O pipeline de preparo de imagem saiu da `MainActivity` para a classe nova `PagePreparation` (`decodeForCrop`, `decodeBitmap`, `preparePage`, `inspectCrop`, `refineCorners`, `detectCorners` e a classe `PageImage`), sem mudar comportamento. A `MainActivity` continua dona do fluxo (editor, lote, exportação) e só chama a nova classe. O projeto continua sem Gradle.

**Dependências (revisadas em dez/2026, nenhuma atualizada nesta versão).** PDFBox-Android 2.0.27.0 continua sendo a versão mais recente do port para Android (o PDFBox de desktop está em 2.0.37/3.0.8, mas não é um substituto direto). Tesseract4Android 4.9.0 é a versão atual (Tesseract 5.5.1, Leptonica 1.85). ZXing 3.5.3 é a versão corrente (há indicação de 3.5.4 no Maven Central, a confirmar antes de uma atualização futura). Bouncy Castle 1.72 está desatualizado: a versão atual é a 1.87 (nov/2026), com correções de segurança nas versões intermediárias — atualização recomendada numa versão futura, com testes das ferramentas de PDF com senha, pois o `fetch.sh` fixa os hashes em `dependencies/SHA256SUMS`.

## Assinatura de lançamento

O `build.sh` assina com uma chave de desenvolvimento gerada em `build/debug.p12`; esse APK não serve para publicar. Para uma versão de lançamento, gere uma chave própria **uma única vez** e guarde o keystore e a senha fora do repositório:

```bash
keytool -genkeypair -storetype PKCS12 -keystore lago-release.p12 \
    -storepass SENHA -keypass SENHA -alias lago -dname 'CN=Lago Scanner' \
    -keyalg RSA -keysize 4096 -validity 10000
```

Depois de compilar, assine o APK alinhado com essa chave (em vez do `debug.p12` usado pelo script):

```bash
zipalign -f 4 app-unsigned.apk app-aligned.apk
apksigner sign --ks lago-release.p12 --ks-pass pass:SENHA --out LagoScanner-release.apk app-aligned.apk
apksigner verify LagoScanner-release.apk
```

Perder o keystore de lançamento impede atualizar o app na loja com o mesmo pacote — faça backup dele em local seguro e nunca o envie ao repositório.

## Modo Livro

Na câmera, toque em **Livro** para ligar o modo Livro — o botão fica destacado enquanto está ativo, e o estado sobrevive à rotação do celular. Com o modo ativo, a tela orienta: "Fotografe o livro aberto, com as duas páginas visíveis". Quando a dobra é detectada na prévia, uma linha verde marca a lombada; sem dobra detectada, uma linha-guia central tracejada indica onde ela deve ficar.

Cada foto feita no modo Livro entra no lote e abre automaticamente a divisão já existente (**Revisar → Opções da foto → Dividir página de livro**): o app sugere a dobra e, se não encontrar uma dobra clara, abre o ajuste manual da linha da lombada. Ao confirmar, as duas páginas entram no lote como páginas separadas, na ordem esquerda e depois direita, prontas para revisar — cada lado com a própria correção de curvatura estimada a partir das linhas de texto. Se você fotografar várias páginas de livro seguidas, a divisão abre uma de cada vez, na ordem fotografada. Se cancelar a divisão, a foto original permanece no lote como página única; nada é perdido.

## Lago Scanner 1.30

- Em **Revisar → Opções da foto → Dividir página de livro**, confira a linha sugerida e ajuste as duas pontas sobre a dobra. Se o app não encontrar uma dobra clara, a linha começa no meio e pode ser movida. A divisão tenta corrigir a curvatura de cada página a partir das linhas de texto.
- Em **Editar página → Recorte → Sugerir correção de curvatura**, confira a prévia. O ajuste manual continua disponível para páginas sem linhas de texto suficientes.
- Se uma borda estiver pouco visível, o editor pede revisão. Ao concluir um lote, é possível revisar o primeiro recorte duvidoso ou criar o PDF com as fotos duvidosas inteiras.
- **Sombras suaves** clareia áreas escuras com um ajuste mais leve para lápis, tinta colorida e carimbos. Compare com **Papel limpo** no editor.

## Lago Scanner 1.60

**Detecção por cor.** Quando o tipo de documento selecionado na aba **Tamanhos** tem uma cor conhecida — CIN Nacional — cartão (verde), CNH — cartão (azul) e Passaporte (azul, capa azul escura do passaporte brasileiro) — o app usa essa cor como pista auxiliar na detecção de bordas, ao vivo e no recorte final: uma máscara da faixa de matiz no quadro, fechada por morfologia (a foto, o texto e o brasão da frente do documento furam a máscara e o fechamento recompõe a região), cujo maior componente reforça os candidatos de borda que se sobrepõem a ele. A cor nunca decide sozinha: sem máscara, com máscara ambígua ou discordando muito das bordas, a detecção é a de antes, só por bordas — e sem documento com cor conhecida selecionado nada muda. Os demais tipos (CIN/CNH papel, cartão genérico, RG/CNH 54×86, Foto 3×4, Manual e todos os papéis) não usam pista de cor.

Na prática, o cartão certo passa a vencer um papel branco maior ao lado na mesa: antes, o papel ganhava pelo tamanho; com a pista, o contorno trava no cartão. Em testes com imagens sintéticas, o erro dos cantos do cartão caiu de ~56% (contorno no papel) para 0,2% no recorte final e 1,0% ao vivo. A calibração das faixas (verde 50–90, azul 100–130 na escala OpenCV 0–179, com pisos de saturação e valor) está documentada em `ColorHint.java`, e os cenários estão em `tests/ColorDetectionTest.java`. A detecção por cor com CIN e passaporte reais, sob luzes diferentes, ainda depende de teste em aparelho.
