package br.folha.scanner;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Detects and verifies the four sides of a page on a small luminance image. */
final class DocumentEdges {
    private DocumentEdges() {}

    static float[] detect(int[] pixels, int width, int height) {
        return detect(pixels, width, height, false, null);
    }

    /**
     * Variante relaxada para a segunda passada ao vivo (P5): área mínima do
     * componente/página 8%→3%, borda no limite 64%→80% do perímetro e lado
     * mínimo 14%→10% da menor dimensão. Os portões do caminho normal não mudam.
     */
    static float[] detect(int[] pixels, int width, int height, boolean relaxed) {
        return detect(pixels, width, height, relaxed, null);
    }

    /**
     * Variante com pista de cor (1.60): {@code hint} null = sem pista
     * (comportamento atual). A pista só reordena candidatos dentro de cada
     * passada, pelo fator de {@code ColorHint}; nunca cria nem rejeita.
     */
    static float[] detect(int[] pixels, int width, int height, boolean relaxed, ColorHint hint) {
        if (width < 16 || height < 16) return null;
        return detectSignal(pixels, width, height, false, relaxed, hint);
    }

    static final class PhotoContour {
        final float[] points;
        final boolean chromatic;

        PhotoContour(float[] points, boolean chromatic) {
            this.points = points;
            this.chromatic = chromatic;
        }
    }

    static PhotoContour detectPhoto(int[] pixels, int width, int height) {
        return detectPhoto(pixels, width, height, null);
    }

    /** Variante com pista de cor (1.60): {@code hint} null = sem pista. */
    static PhotoContour detectPhoto(int[] pixels, int width, int height, ColorHint hint) {
        if (width < 16 || height < 16) return null;
        float[] outline = detectSignal(pixels, width, height, false, false, hint);
        if (PageGeometry.validCrop(outline)) return new PhotoContour(outline, false);
        // A white page and a colored desk can have almost the same brightness.
        outline = detectSignal(pixels, width, height, true, false, hint);
        if (PageGeometry.validCrop(outline)) return new PhotoContour(outline, true);
        // 1.55 (D7): segunda passada relaxada, como ao vivo (P5) — um documento
        // pequeno detectado ao vivo sumia no recorte final, que só tentava os
        // portões normais (área mínima 8%, lado mínimo 14%). A passada relaxada
        // (área 3%, lado 10%) vale para luma e para croma, nesta ordem.
        outline = detectSignal(pixels, width, height, false, true, hint);
        if (PageGeometry.validCrop(outline)) return new PhotoContour(outline, false);
        outline = detectSignal(pixels, width, height, true, true, hint);
        return PageGeometry.validCrop(outline) ? new PhotoContour(outline, true) : null;
    }

    static boolean supportedCrop(int[] pixels, int width, int height, PhotoContour contour) {
        float[] points = contour.points;
        int radius = Math.max(2, Math.round(Math.min(width, height) * .015f));
        for (int edge = 0; edge < 4; edge++) {
            int a = 2 * edge, b = (a + 2) % 8;
            double ax = points[a] * (width - 1), ay = points[a + 1] * (height - 1);
            double dx = points[b] * (width - 1) - ax, dy = points[b + 1] * (height - 1) - ay;
            double length = Math.hypot(dx, dy);
            if (length < 1) return false;
            double nx = -dy * radius / length, ny = dx * radius / length;
            int lighter = 0, darker = 0;
            for (int i = 0; i < 13; i++) {
                double t = .12 + .76 * i / 12;
                double x = ax + dx * t, y = ay + dy * t;
                int ix = (int)Math.round(x + nx), iy = (int)Math.round(y + ny);
                int ox = (int)Math.round(x - nx), oy = (int)Math.round(y - ny);
                if (ix < 0 || ix >= width || iy < 0 || iy >= height
                        || ox < 0 || ox >= width || oy < 0 || oy >= height) continue;
                int difference = edgeSignal(pixels[iy * width + ix], contour.chromatic)
                        - edgeSignal(pixels[oy * width + ox], contour.chromatic);
                if (difference >= 12) lighter++;
                if (difference <= -12) darker++;
            }
            if (Math.max(lighter, darker) < 7) return false;
        }
        return true;
    }

    static int edgeSignal(int pixel, boolean chromatic) {
        int red = (pixel >> 16) & 255, green = (pixel >> 8) & 255, blue = pixel & 255;
        if (chromatic) {
            return Math.max(red, Math.max(green, blue)) - Math.min(red, Math.min(green, blue));
        }
        return (77 * red + 150 * green + 29 * blue) >> 8;
    }

    private static float[] detectSignal(int[] pixels, int width, int height, boolean chromatic,
                                        boolean relaxed, ColorHint hint) {
        int[] luma = new int[pixels.length];
        for (int i = 0; i < pixels.length; i++) luma[i] = edgeSignal(pixels[i], chromatic);
        int[] smooth = luma.clone();
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int i = y * width + x;
                if (x > 0 && x < width - 1 && y > 0 && y < height - 1) {
                    smooth[i] = (4 * luma[i] + luma[i - 1] + luma[i + 1]
                            + luma[i - width] + luma[i + width]) / 8;
                }
            }
        }

        Candidate best = bestCandidate(smooth, width, height, relaxed, hint);
        int horizontal = borderMedian(smooth, width, height, true, width - 2)
                - borderMedian(smooth, width, height, true, 1);
        int vertical = borderMedian(smooth, width, height, false, height - 2)
                - borderMedian(smooth, width, height, false, 1);
        if (Math.abs(horizontal) + Math.abs(vertical) >= 14) {
            // Grade 4x4 de medianas de fundo, interpolada bilinearmente: remove
            // sombra e gradiente que o plano linear não alcança. O plano linear
            // continua como fallback e só vale se a grade não melhorar o escore;
            // fica o melhor escore dos três (original, grade, plano).
            int[] gridBalanced = balanceByGrid(smooth, width, height);
            Candidate grid = bestCandidate(gridBalanced, width, height, relaxed, hint);
            if (grid != null && (best == null || grid.score > best.score)) best = grid;
            int[] balanced = new int[smooth.length];
            for (int y = 0; y < height; y++) {
                int rowCorrection = vertical * (2 * y - height) / (2 * height);
                for (int x = 0; x < width; x++) {
                    int correction = rowCorrection + horizontal * (2 * x - width) / (2 * width);
                    int index = y * width + x;
                    balanced[index] = Math.max(0, Math.min(255, smooth[index] - correction));
                }
            }
            Candidate corrected = bestCandidate(balanced, width, height, relaxed, hint);
            if (corrected != null && (best == null || corrected.score > best.score)) best = corrected;
        }
        if (best == null) return null;

        // Start at the upper-left corner, then follow the page perimeter clockwise.
        int first = 0;
        for (int i = 1; i < 4; i++) {
            Point a = best.corners.get(i), b = best.corners.get(first);
            if (a.x / (float) width + a.y / (float) height < b.x / (float) width + b.y / (float) height) {
                first = i;
            }
        }
        float[] result = new float[8];
        for (int i = 0; i < 4; i++) {
            Point point = best.corners.get((first + i) % 4);
            result[i * 2] = (point.x + .5f) / width;
            result[i * 2 + 1] = (point.y + .5f) / height;
        }
        return result;
    }

    private static int borderMedian(int[] values, int width, int height, boolean column, int position) {
        int length = column ? height : width;
        int[] histogram = new int[256];
        for (int i = 0; i < length; i++) {
            int index = column ? i * width + position : position * width + i;
            histogram[values[index]]++;
        }
        return percentile(histogram, length / 2);
    }

    /** Mediana dos valores de um trecho de uma borda (coluna ou linha). */
    private static int borderSegmentMedian(int[] values, int width, int height,
                                           boolean column, int position, int from, int to) {
        int[] histogram = new int[256];
        int count = 0;
        for (int i = from; i < to; i++) {
            int index = column ? i * width + position : position * width + i;
            histogram[values[index]]++;
            count++;
        }
        return count == 0 ? 0 : percentile(histogram, count / 2);
    }

    /**
     * Correção de iluminação por grade 4x4 (P6): medianas em 4 segmentos por
     * borda (16 amostras de fundo), interpoladas bilinearmente numa superfície
     * de correção. A superfície é zerada no centro da imagem, como o plano
     * linear, para não deslocar o brilho global.
     */
    private static int[] balanceByGrid(int[] values, int width, int height) {
        double[][] grid = new double[4][4];
        double[] top = new double[4], bottom = new double[4], left = new double[4], right = new double[4];
        for (int i = 0; i < 4; i++) {
            int x0 = i * width / 4, x1 = (i + 1) * width / 4;
            int y0 = i * height / 4, y1 = (i + 1) * height / 4;
            top[i] = borderSegmentMedian(values, width, height, false, 1, x0, x1);
            bottom[i] = borderSegmentMedian(values, width, height, false, height - 2, x0, x1);
            left[i] = borderSegmentMedian(values, width, height, true, 1, y0, y1);
            right[i] = borderSegmentMedian(values, width, height, true, width - 2, y0, y1);
        }
        for (int i = 0; i < 4; i++) {
            grid[0][i] = top[i];
            grid[3][i] = bottom[i];
            grid[i][0] = left[i];
            grid[i][3] = right[i];
        }
        // Cantos: média das duas bordas que se encontram ali.
        grid[0][0] = (top[0] + left[0]) / 2;
        grid[0][3] = (top[3] + right[0]) / 2;
        grid[3][0] = (bottom[0] + left[3]) / 2;
        grid[3][3] = (bottom[3] + right[3]) / 2;
        // Interior: média da interpolação vertical (topo↔base) e horizontal (esquerda↔direita).
        for (int j = 1; j < 3; j++) {
            for (int i = 1; i < 3; i++) {
                double vertical = grid[0][i] + (grid[3][i] - grid[0][i]) * j / 3.0;
                double horizontal = grid[j][0] + (grid[j][3] - grid[j][0]) * i / 3.0;
                grid[j][i] = (vertical + horizontal) / 2;
            }
        }
        double center = sampleGrid(grid, width, height, width / 2.0, height / 2.0);
        int[] balanced = new int[values.length];
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                int correction = (int) Math.round(sampleGrid(grid, width, height, x, y) - center);
                int index = y * width + x;
                balanced[index] = Math.max(0, Math.min(255, values[index] - correction));
            }
        }
        return balanced;
    }

    /** Interpolação bilinear da grade 4x4; fora dos nós externos vale o nó mais próximo. */
    private static double sampleGrid(double[][] grid, int width, int height, double x, double y) {
        double fx = Math.max(0, Math.min(3, x * 4.0 / width - 0.5));
        double fy = Math.max(0, Math.min(3, y * 4.0 / height - 0.5));
        int ix = Math.min(2, (int) fx), iy = Math.min(2, (int) fy);
        double tx = fx - ix, ty = fy - iy;
        double top = grid[iy][ix] * (1 - tx) + grid[iy][ix + 1] * tx;
        double bottom = grid[iy + 1][ix] * (1 - tx) + grid[iy + 1][ix + 1] * tx;
        return top * (1 - ty) + bottom * ty;
    }

    private static Candidate bestCandidate(int[] values, int width, int height, boolean relaxed,
                                           ColorHint hint) {
        int[] histogram = new int[256];
        for (int value : values) histogram[value]++;
        int threshold = otsu(histogram, values.length);
        Candidate best = null;
        int dark = percentile(histogram, values.length / 20);
        int bright = percentile(histogram, values.length * 19 / 20);
        if (bright - dark < 11) return null;
        int step = Math.max(5, (bright - dark) / 8);
        java.util.Set<Integer> thresholds = new java.util.LinkedHashSet<>();
        for (int offset : new int[] {0, -step, step, -2 * step, 2 * step}) {
            thresholds.add(Math.max(dark, Math.min(bright - 1, threshold + offset)));
        }
        // 1.60: com pista válida, o Otsu pode deixar o documento do mesmo
        // lado que o fundo — cartão verde escuro (luma ~105) sobre mesa
        // cinza (150) com um papel branco (235) por perto: o Otsu separa o
        // papel do resto e o cartão nunca vira componente, então nenhum
        // reforço de escore o alcançaria. A máscara de cor sabe onde o
        // cartão está: o limiar no meio entre a mediana do sinal dentro da
        // máscara e fora dela separa cartão de fundo e entra na lista. O
        // candidato continua passando por todos os portões normais (área,
        // preenchimento, bordas, contraste) e só depois recebe o fator de
        // cor — a cor abre a porta, as bordas decidem.
        if (hint != null && hint.valid()) {
            boolean[] mask = hint.mask();
            if (mask != null && mask.length == values.length) {
                int[] inHist = new int[256], outHist = new int[256];
                int inCount = 0, outCount = 0;
                for (int i = 0; i < values.length; i++) {
                    int v = values[i] < 0 ? 0 : values[i] > 255 ? 255 : values[i];
                    if (mask[i]) { inHist[v]++; inCount++; }
                    else { outHist[v]++; outCount++; }
                }
                if (inCount > 0 && outCount > 0) {
                    int inMedian = medianOfHistogram(inHist, inCount);
                    int outMedian = medianOfHistogram(outHist, outCount);
                    if (inMedian != outMedian) {
                        int mid = (inMedian + outMedian) / 2;
                        for (int offset : new int[] {0, -step, step}) {
                            thresholds.add(Math.max(dark, Math.min(bright - 1, mid + offset)));
                        }
                    }
                }
            }
        }
        for (int level : thresholds) {
            for (boolean light : new boolean[] {true, false}) {
                Candidate candidate = search(values, width, height, level, light, relaxed, hint);
                if (candidate != null && (best == null || candidate.score > best.score)) best = candidate;
            }
        }
        return best;
    }

    /** Mediana a partir de um histograma 0–255 (o valor cuja contagem acumulada passa da metade). */
    private static int medianOfHistogram(int[] histogram, int count) {
        int rank = count / 2;
        for (int i = 0; i < histogram.length; i++) {
            rank -= histogram[i];
            if (rank < 0) return i;
        }
        return histogram.length - 1;
    }

    private static int percentile(int[] histogram, int rank) {
        for (int i = 0; i < histogram.length; i++) {
            rank -= histogram[i];
            if (rank < 0) return i;
        }
        return histogram.length - 1;
    }

    private static int otsu(int[] histogram, int count) {
        double total = 0;
        for (int i = 0; i < histogram.length; i++) total += i * histogram[i];
        int lowerCount = 0, threshold = 127;
        double lowerSum = 0, best = 0;
        for (int i = 0; i < histogram.length - 1; i++) {
            lowerCount += histogram[i];
            lowerSum += i * histogram[i];
            int upperCount = count - lowerCount;
            if (lowerCount == 0 || upperCount == 0) continue;
            double difference = lowerSum / lowerCount - (total - lowerSum) / upperCount;
            double score = (double) lowerCount * upperCount * difference * difference;
            if (score > best) {
                best = score;
                threshold = i;
            }
        }
        return threshold;
    }

    private static Candidate search(int[] values, int width, int height, int threshold, boolean light,
                                    boolean relaxed, ColorHint hint) {
        // P10a: visited/queue/left/right são reutilizados entre chamadas; cada
        // thread tem os seus (ThreadLocal) e visited é zerado a cada busca.
        SearchBuffers buffers = buffersFor(values.length, height);
        boolean[] visited = buffers.visited;
        int[] queue = buffers.queue;
        int[] left = buffers.left, right = buffers.right;
        Arrays.fill(visited, 0, values.length, false);
        int[] offsets = {-1, 1, -width, width};
        // P5: na segunda passada os portões de área, borda no limite e lado
        // mínimo são relaxados; o caminho normal não muda.
        double minArea = values.length * (relaxed ? .03 : .08);
        double borderLimit = (width + height) * (relaxed ? .80 : .64);
        double minSide = Math.min(width, height) * (relaxed ? .10 : .14);
        Candidate best = null;
        for (int start = 0; start < values.length; start++) {
            if (visited[start] || (values[start] > threshold) != light) continue;
            int head = 0, tail = 1, borders = 0, contrastCount = 0;
            double contrast = 0;
            queue[0] = start;
            visited[start] = true;
            while (head < tail) {
                int index = queue[head++];
                int x = index % width, y = index / width;
                for (int direction = 0; direction < 4; direction++) {
                    if ((direction == 0 && x == 0) || (direction == 1 && x == width - 1)
                            || (direction == 2 && y == 0) || (direction == 3 && y == height - 1)) {
                        borders++;
                        continue;
                    }
                    int next = index + offsets[direction];
                    if ((values[next] > threshold) != light) {
                        contrast += Math.abs(values[index] - values[next]);
                        contrastCount++;
                    } else if (!visited[next]) {
                        visited[next] = true;
                        queue[tail++] = next;
                    }
                }
            }
            // Teto da área do componente (1.55, D8): 96% → 99% — uma página em
            // enquadramento fechado legítimo (margens ~1%) era rejeitada; acima
            // de 99% continua sendo "a imagem inteira", não uma página.
            if (tail < minArea || tail > values.length * .99
                    || borders > borderLimit || contrastCount == 0) continue;

            Arrays.fill(left, 0, height, width);
            Arrays.fill(right, 0, height, -1);
            for (int i = 0; i < tail; i++) {
                int x = queue[i] % width, y = queue[i] / width;
                left[y] = Math.min(left[y], x);
                right[y] = Math.max(right[y], x);
            }
            List<Point> boundary = new ArrayList<>();
            for (int y = 0; y < height; y++) {
                if (right[y] < 0) continue;
                boundary.add(new Point(left[y], y));
                if (right[y] > left[y]) boundary.add(new Point(right[y], y));
            }
            List<Point> hull = hull(boundary);
            if (hull.size() < 4) continue;
            double hullArea = area(hull);
            while (hull.size() > 4) {
                int remove = 0;
                long smallest = Long.MAX_VALUE;
                for (int i = 0, n = hull.size(); i < n; i++) {
                    long loss = cross(hull.get((i + n - 1) % n), hull.get(i), hull.get((i + 1) % n));
                    if (loss < smallest) {
                        smallest = loss;
                        remove = i;
                    }
                }
                hull.remove(remove);
            }
            double pageArea = area(hull);
            if (pageArea < minArea || pageArea / hullArea < .85 || tail / hullArea < .68) continue;
            boolean plausible = true;
            for (int i = 0; i < 4; i++) {
                Point a = hull.get(i), b = hull.get((i + 1) % 4), c = hull.get((i + 2) % 4);
                if (Math.hypot(a.x - b.x, a.y - b.y) < minSide
                        || cross(a, b, c) < values.length * .006) plausible = false;
            }
            if (!plausible || contrast / contrastCount < 5) continue;

            Edge[] edges = new Edge[4];
            double edgeQuality = 0;
            for (int i = 0; i < edges.length; i++) {
                edges[i] = measureEdge(values, width, height, hull.get(i), hull.get((i + 1) % 4), light);
                if (edges[i] == null) { plausible = false; break; }
                edgeQuality += edges[i].quality;
            }
            if (!plausible) continue;
            List<Point> refined = refine(hull, edges, width, height);

            double aspect = aspectFactor(refined, width, height);
            double interior = interiorFactor(values, width, height, refined);
            double nested = nestedEdgeFactor(values, width, height, refined);
            // 1.60: a pista de cor só reordena candidatos (0,92–1,50); sem
            // pista válida o fator é 1,0 e o escore não muda.
            double color = hint == null ? 1 : hint.factor(normalize(refined, width, height));
            double score = Math.sqrt(pageArea / values.length) * Math.min(1, tail / hullArea)
                    * (pageArea / hullArea) * edgeQuality / 4 * aspect * interior * nested * color;
if (best == null || score > best.score) best = new Candidate(refined, score);
        }
        return best;
    }

    /** Cantos em pixels para coordenadas normalizadas 0–1 (para o fator de cor, 1.60). */
    private static float[] normalize(List<Point> corners, int width, int height) {
        float[] out = new float[8];
        for (int i = 0; i < 4; i++) {
            out[i * 2] = (corners.get(i).x + .5f) / width;
            out[i * 2 + 1] = (corners.get(i).y + .5f) / height;
        }
        return out;
    }

    /** Proporções de papéis comuns (largura/altura, ≥1): Quadrado, Carta, 3:4, A4 e RG/CNH. */
    private static final double[] COMMON_ASPECTS = {1.0, 1.294, 1.333, 1.414, 1.59};

    /**
     * Prior suave de proporção (P8): favorece quadriláteros cuja proporção
     * real — desprojetada por PageGeometry.aspect, sem o formato fixo de
     * recorte — está perto de papéis comuns, e penaliza proporções absurdas.
     * Nunca zera nem rejeita: o fator fica em (0, 1].
     *
     * Os cantos chegam aqui em pixels e são passados em pixels para
     * PageGeometry.aspect (1.55, D1): o aspect() foi escrito para pixels
     * (centro óptico width/2, limiar |det| &lt; 1 em px² — ver
     * PerspectiveTest) e a versão anterior normalizava os pontos para 0–1
     * antes de chamar, o que deixava |det| sempre &lt; 1 e fazia o aspect()
     * devolver a razão medida sem nunca desprojetar — o prior operava sobre
     * a razão encurtada pela perspectiva e não penalizava o falso
     * quadrilátero folha+faixa do tecido.
     */
    private static double aspectFactor(List<Point> corners, int width, int height) {
        float[] points = new float[8];
        for (int i = 0; i < 4; i++) {
            points[i * 2] = corners.get(i).x + .5f;
            points[i * 2 + 1] = corners.get(i).y + .5f;
        }
        return aspectFactor(PageGeometry.aspect(points, width, height, DocumentFormat.AUTO));
    }

    /** Fator em (0, 1]: 1 nas proporções comuns, ~0,70 em 2:1, ~0,23 em 3:1 e ~0,09 em 5:1. */
    static double aspectFactor(double ratio) {
        if (!Double.isFinite(ratio) || ratio <= 0) return 1;
        double r = Math.max(ratio, 1 / ratio);
        double nearest = Double.MAX_VALUE;
        for (double common : COMMON_ASPECTS) {
            nearest = Math.min(nearest, Math.abs(Math.log(r / common)));
        }
        double scaled = nearest / 0.35;
        return 1 / (1 + scaled * scaled);
    }

    /**
     * Homogeneidade interior (1.55, D2): verifica se o interior do candidato
     * parece papel. Amostra o interior do quadrilátero (encolhido 15% para o
     * centroide, grade 10x8) no mesmo sinal da detecção e mede o intervalo
     * interquartil (IQR) dos valores. Papel com texto tem IQR pequeno — o
     * papel domina e o texto é minoria — enquanto tecido estampado mistura
     * papel, faixa clara, tecido e letras escuras e tem IQR grande. O fator
     * multiplica o escore: só ordena candidatos, nunca rejeita — uma página
     * sozinha continua vencendo mesmo com interior heterogêneo (foto, sombra
     * forte), e o candidato folha+faixa deixa de vencer só pelo tamanho.
     */
    static double interiorFactor(int[] values, int width, int height, List<Point> corners) {
        double cx = 0, cy = 0;
        for (Point point : corners) {
            cx += point.x;
            cy += point.y;
        }
        cx /= 4;
        cy /= 4;
        double[] qx = new double[4], qy = new double[4];
        for (int i = 0; i < 4; i++) {
            qx[i] = cx + (corners.get(i).x - cx) * 0.85;
            qy[i] = cy + (corners.get(i).y - cy) * 0.85;
        }
        int[] histogram = new int[256];
        int count = 0;
        final int gridU = 10, gridV = 8;
        for (int j = 0; j < gridV; j++) {
            double v = (j + 0.5) / gridV;
            for (int i = 0; i < gridU; i++) {
                double u = (i + 0.5) / gridU;
                double x = (qx[0] * (1 - u) + qx[1] * u) * (1 - v) + (qx[3] * (1 - u) + qx[2] * u) * v;
                double y = (qy[0] * (1 - u) + qy[1] * u) * (1 - v) + (qy[3] * (1 - u) + qy[2] * u) * v;
                int ix = (int) Math.round(x), iy = (int) Math.round(y);
                if (ix < 0 || ix >= width || iy < 0 || iy >= height) continue;
                histogram[values[iy * width + ix]]++;
                count++;
            }
        }
        if (count < 8) return 1;
        int q1 = percentile(histogram, count / 4);
        int q3 = percentile(histogram, count * 3 / 4);
        double scaled = (q3 - q1) / 28.0;
        return 1 / (1 + scaled * scaled);
    }

    /**
     * Borda aninhada (1.55, D2): o candidato folha+faixa contém a borda
     * verdadeira da folha DENTRO dele — a faixa clara do tecido se funde à
     * folha e o quadrilátero falso é maior que a página. Para cada lado,
     * procura um degrau claro-para-dentro (dentro mais claro que fora, como
     * em supportedCrop: diferença ≥ 12 em pelo menos 7 de 13 amostras) ao
     * longo de lados encolhidos (3%, 6%, 9% e 12% do tamanho — a largura da
     * faixa varia por lado) e guarda a maior força por lado. Um candidato é
     * penalizado quando há borda aninhada em pelo menos 2 lados e a soma
     * das forças é ≥ 24: na bateria, o falso quadrilátero do TEXTURIZADO
     * soma 28–33 em 2–3 lados, enquanto nenhuma página verdadeira passa de
     * 18 (o máximo é um caso de sombra/desfoque, com 2 lados fracos). O
     * fator só ordena candidatos, nunca rejeita: uma página sozinha continua
     * vencendo mesmo que dispare o sinal (ex.: documento com moldura
     * impressa perto da borda, que também é um degrau interno — o risco
     * fica no ranking contra outro candidato, não na detecção em si).
     */
    static double nestedEdgeFactor(int[] values, int width, int height, List<Point> corners) {
        double cx = 0, cy = 0;
        for (Point point : corners) {
            cx += point.x;
            cy += point.y;
        }
        cx /= 4;
        cy /= 4;
        int[] strongest = new int[4];
        int radius = Math.max(2, Math.round(Math.min(width, height) * .015f));
        for (double shrink : new double[] {0.06, 0.12, 0.18, 0.24}) {
            double[] qx = new double[4], qy = new double[4];
            for (int i = 0; i < 4; i++) {
                qx[i] = cx + (corners.get(i).x - cx) * (1 - shrink);
                qy[i] = cy + (corners.get(i).y - cy) * (1 - shrink);
            }
            for (int edge = 0; edge < 4; edge++) {
                int a = edge, b = (edge + 1) % 4;
                double ax = qx[a], ay = qy[a], dx = qx[b] - ax, dy = qy[b] - ay;
                double length = Math.hypot(dx, dy);
                if (length < 1) continue;
                double nx = -dy * radius / length, ny = dx * radius / length;
                int lighter = 0;
                for (int i = 0; i < 13; i++) {
                    double t = .12 + .76 * i / 12;
                    double x = ax + dx * t, y = ay + dy * t;
                    int ix = (int) Math.round(x + nx), iy = (int) Math.round(y + ny);
                    int ox = (int) Math.round(x - nx), oy = (int) Math.round(y - ny);
                    if (ix < 0 || ix >= width || iy < 0 || iy >= height
                            || ox < 0 || ox >= width || oy < 0 || oy >= height) continue;
                    if (values[iy * width + ix] - values[oy * width + ox] >= 12) lighter++;
                }
                strongest[edge] = Math.max(strongest[edge], lighter);
            }
        }
        int sides = 0, total = 0;
        for (int strength : strongest) {
            total += strength;
            if (strength >= 7) sides++;
        }
        return sides >= 2 && total >= 24 ? 0.6 : 1;
    }

    /** Buffers reutilizados entre chamadas de search (P10a). */
    private static final class SearchBuffers {
        boolean[] visited;
        int[] queue;
        int[] left, right;
    }

    // Cada thread tem os seus buffers (ThreadLocal): a detecção ao vivo roda
    // numa thread única e o final em workers, sem nada estático partilhado.
    private static final ThreadLocal<SearchBuffers> SEARCH_BUFFERS =
            ThreadLocal.withInitial(SearchBuffers::new);

    private static SearchBuffers buffersFor(int length, int height) {
        SearchBuffers buffers = SEARCH_BUFFERS.get();
        if (buffers.visited == null || buffers.visited.length < length) {
            buffers.visited = new boolean[length];
            buffers.queue = new int[length];
        }
        if (buffers.left == null || buffers.left.length < height) {
            buffers.left = new int[height];
            buffers.right = new int[height];
        }
        return buffers;
    }

    private static Edge measureEdge(int[] values, int width, int height, Point a, Point b, boolean light) {
        double length = Math.hypot(b.x - a.x, b.y - a.y);
        double nx = -(b.y - a.y) / length, ny = (b.x - a.x) / length;
        int radius = Math.max(2, Math.min(width, height) / 28);
        double[] shifts = new double[15];
        int[] strengths = new int[shifts.length];
        int supported = 0;
        // Resposta de cada shift, para interpolar parabolicamente o pico (P4).
        double[] responses = new double[2 * radius + 1];
        for (int sample = 0; sample < shifts.length; sample++) {
            double t = .15 + .7 * sample / (shifts.length - 1);
            double x = a.x + (b.x - a.x) * t, y = a.y + (b.y - a.y) * t;
            double strongest = 0, contrast = 0;
            int offset = 0;
            Arrays.fill(responses, Double.NEGATIVE_INFINITY);
            for (int shift = -radius; shift <= radius; shift++) {
                int inner = intensity(values, width, height, x + nx * (shift + 2), y + ny * (shift + 2));
                int outer = intensity(values, width, height, x + nx * (shift - 2), y + ny * (shift - 2));
                if (inner < 0 || outer < 0) continue;
                int delta = light ? inner - outer : outer - inner;
                double response = delta / (1 + .12 * Math.abs(shift));
                responses[shift + radius] = response;
                if (response > strongest) { strongest = response; contrast = delta; offset = shift; }
            }
            if (contrast >= 8) {
                // Deslocamento fracionário: o pico interpolado, não o shift inteiro.
                shifts[supported] = offset + parabolicOffset(responses, offset + radius);
                strengths[supported++] = (int) contrast;
            }
        }
        if (supported < 7) return null;
        double[] sorted = Arrays.copyOf(shifts, supported);
        Arrays.sort(sorted);
        double median = sorted[supported / 2];
        int agreeing = 0;
        double quality = 0;
        for (int i = 0; i < supported; i++) {
            if (Math.abs(shifts[i] - median) <= Math.max(2, radius / 3)) {
                agreeing++;
                quality += Math.min(1, strengths[i] / 32d);
            }
        }
        if (agreeing < 7) return null;
        return new Edge(nx, ny, nx * a.x + ny * a.y + median, quality / shifts.length);
    }

    /**
     * Interpolação parabólica do pico de resposta (P4): deslocamento
     * fracionário a partir dos vizinhos do pico. Sem vizinho avaliado dos
     * dois lados, ou com denominador nulo, vale 0 (o shift inteiro).
     */
    private static double parabolicOffset(double[] responses, int peak) {
        if (peak <= 0 || peak >= responses.length - 1) return 0;
        double l = responses[peak - 1], c = responses[peak], r = responses[peak + 1];
        if (!Double.isFinite(l) || !Double.isFinite(r)) return 0;
        double denominator = l - 2 * c + r;
        if (Math.abs(denominator) < 1e-9) return 0;
        return Math.max(-1, Math.min(1, 0.5 * (l - r) / denominator));
    }

    private static int intensity(int[] values, int width, int height, double x, double y) {
        int ix = (int) Math.round(x), iy = (int) Math.round(y);
        if (ix < 0 || ix >= width || iy < 0 || iy >= height) return -1;
        return values[iy * width + ix];
    }

    // Visibilidade de pacote para o teste (DocumentEdgesRefineTest, 1.55, D11).
    static List<Point> refine(List<Point> corners, Edge[] edges, int width, int height) {
        List<Point> result = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Edge a = edges[(i + 3) % 4], b = edges[i];
            double determinant = a.nx * b.ny - a.ny * b.nx;
            if (Math.abs(determinant) < .22) {
                // 1.55 (D11): só este canto fica sem refino — antes, um
                // canto falho (bordas quase paralelas) descartava o refino
                // dos outros três.
                result.add(corners.get(i));
                continue;
            }
            int x = (int) Math.round((a.distance * b.ny - a.ny * b.distance) / determinant);
            int y = (int) Math.round((a.nx * b.distance - a.distance * b.nx) / determinant);
            if (x < 0 || x >= width || y < 0 || y >= height) result.add(corners.get(i));
            else result.add(new Point(x, y));
        }
        // Convexidade canto a canto: uma virada errada volta só o vértice
        // dela para o casco (que é convexo); só quando o quadrilátero
        // continua inválido depois do reparo é que o refino inteiro cai.
        for (int i = 0; i < 4; i++) {
            if (cross(result.get(i), result.get((i + 1) % 4), result.get((i + 2) % 4)) <= 0) {
                result.set((i + 1) % 4, corners.get((i + 1) % 4));
            }
        }
        for (int i = 0; i < 4; i++) {
            if (cross(result.get(i), result.get((i + 1) % 4), result.get((i + 2) % 4)) <= 0) return corners;
        }
        return result;
    }

    // Visibilidade de pacote para o teste (DocumentEdgesRefineTest, 1.55, D11).
    static final class Edge {
        final double nx, ny, distance, quality;
        Edge(double nx, double ny, double distance, double quality) {
            this.nx = nx;
            this.ny = ny;
            this.distance = distance;
            this.quality = quality;
        }
    }

    private static List<Point> hull(List<Point> points) {
        points.sort((a, b) -> a.x == b.x ? Integer.compare(a.y, b.y) : Integer.compare(a.x, b.x));
        List<Point> outline = new ArrayList<>();
        for (Point point : points) append(outline, point, 0);
        int upperStart = outline.size() - 1;
        for (int i = points.size() - 2; i >= 0; i--) append(outline, points.get(i), upperStart);
        outline.remove(outline.size() - 1);
        return outline;
    }

    private static void append(List<Point> line, Point point, int start) {
        while (line.size() >= start + 2
                && cross(line.get(line.size() - 2), line.get(line.size() - 1), point) <= 0) {
            line.remove(line.size() - 1);
        }
        line.add(point);
    }

    private static long cross(Point a, Point b, Point c) {
        return (long) (b.x - a.x) * (c.y - a.y) - (long) (b.y - a.y) * (c.x - a.x);
    }

    private static double area(List<Point> points) {
        long twice = 0;
        for (int i = 0; i < points.size(); i++) {
            Point a = points.get(i), b = points.get((i + 1) % points.size());
            twice += (long) a.x * b.y - (long) a.y * b.x;
        }
        return twice / 2.0;
    }

    // Visibilidade de pacote para os testes (DocumentEdgesScoreTest, DocumentEdgesRefineTest, 1.55).
    static final class Point {
        final int x, y;
        Point(int x, int y) { this.x = x; this.y = y; }
        @Override public String toString() { return "(" + x + "," + y + ")"; }
    }

    private static final class Candidate {
        final List<Point> corners;
        final double score;
        Candidate(List<Point> corners, double score) { this.corners = corners; this.score = score; }
    }
}
