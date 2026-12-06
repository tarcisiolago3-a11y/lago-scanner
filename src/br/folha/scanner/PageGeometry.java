package br.folha.scanner;

final class PageGeometry {
    static int[] outputSize(float[] corners, int width, int height, int format, int limit) {
        double measuredWidth = Math.max(side(corners, 0, 2), side(corners, 6, 4));
        double measuredHeight = Math.max(side(corners, 0, 6), side(corners, 2, 4));
        double ratio = aspect(corners, width, height, format);
        double longest = Math.min(Math.min(limit, Math.max(width, height)),
                Math.max(measuredWidth, measuredHeight));
        return new int[] {
            Math.max(1, (int) Math.round(longest * Math.min(1, ratio))),
            Math.max(1, (int) Math.round(longest * Math.min(1, 1 / ratio)))
        };
    }

    // Use the projected rectangle's orthogonal axes to estimate its original aspect ratio.
    static double aspect(float[] p, int width, int height, int format) {
        double w = Math.max(side(p,0,2), side(p,6,4)), h = Math.max(side(p,0,6), side(p,2,4));
        double measured = w / Math.max(1, h);
        double fixed = DocumentFormat.aspectForCropFormat(format);
        if (!Double.isNaN(fixed)) return fixed;
        double ax = p[2]-p[4], ay = p[3]-p[5], bx = p[6]-p[4], by = p[7]-p[5];
        double dx = p[0]-p[2]+p[4]-p[6], dy = p[1]-p[3]+p[5]-p[7];
        double det = ax*by-bx*ay;
        if (Math.abs(det) < 1) return measured;
        double g = (dx*by-bx*dy)/det, j = (ax*dy-dx*ay)/det;
        if (Math.max(Math.abs(g), Math.abs(j)) < .006) return measured;
        // An observed corner must stay on the same side of the camera's horizon.
        if (Math.min(Math.min(1 + g, 1 + j), 1 + g + j) < .025) return measured;

        // Columns of the homography, expressed relative to the camera's optical center.
        double ux = p[2]-p[0]+g*(p[2]-width/2d), uy = p[3]-p[1]+g*(p[3]-height/2d);
        double vx = p[6]-p[0]+j*(p[6]-width/2d), vy = p[7]-p[1]+j*(p[7]-height/2d);
        double scale = Math.max(width, height);
        double focalSquared = .81 * scale * scale;
        double product = g * j;
        // The page axes are perpendicular in 3D. A nearly parallel vanishing
        // direction makes focal length unstable, so use the nominal focal length.
        if (Math.abs(product) >= .002) {
            double inferred = -(ux*vx + uy*vy) / product;
            if (inferred >= .25*scale*scale && inferred <= 5.76*scale*scale) focalSquared = inferred;
        }
        double u = Math.sqrt(ux*ux + uy*uy + focalSquared*g*g);
        double v = Math.sqrt(vx*vx + vy*vy + focalSquared*j*j);
        double ratio = u / v;
        double skew = Math.abs(ux*vx + uy*vy + focalSquared*product) / (u*v);
        return skew <= .22 && ratio >= .15 && ratio <= 1 / .15 ? ratio : measured;
    }

    static boolean validCrop(float[] points) {
        if (points == null || points.length != 8) return false;
        for (float coordinate : points) {
            if (!Float.isFinite(coordinate) || coordinate < 0 || coordinate > 1) return false;
        }
        for (int a = 0; a < 8; a += 2) {
            int b = (a + 2) % 8, c = (a + 4) % 8;
            float dx = points[b] - points[a], dy = points[b + 1] - points[a + 1];
            float cross = dx * (points[c + 1] - points[b + 1]) - dy * (points[c] - points[b]);
            if (dx * dx + dy * dy < .0001f || cross < .0001f) return false;
        }
        return true;
    }

    static double side(float[] corners, int a, int b) {
        return Math.hypot(corners[a] - corners[b], corners[a+1] - corners[b+1]);
    }

    // --- Dobra do meio da borda (1.45, corrigida na 1.46) --------------------
    // Um deslocamento (dx, dy) por lado, em coordenadas do quadrado UNITÁRIO
    // da página já endireitada, 0 = borda reta. Lados: 0 superior (canto 0→1),
    // 1 direito (1→2), 2 inferior (2→3), 3 esquerdo (3→0). É o mesmo espaço
    // de deformPoint e do pipeline da 1.44: desenho, arraste, validação,
    // prévia e PDF usam o espaço unitário e projetam UMA só vez no fim.
    // Na 1.45 o deslocamento vivia no espaço dos cantos e o desenho ainda
    // projetava o ponto (projeção dupla): com dobras zeradas e um
    // quadrilátero inclinado, o contorno desenhado nem passava pelos cantos
    // e vergava para dentro — o bug corrigido na 1.46.

    /** Deslocamentos zerados: borda reta em todos os lados. */
    static float[] zeroEdgeBends() { return new float[8]; }

    static boolean hasEdgeBends(float[] bends) {
        if (bends == null) return false;
        for (float bend : bends) if (bend != 0) return true;
        return false;
    }

    // --- Mover a borda inteira (1.47) ---------------------------------------
    // O quadrado do meio de cada borda no editor (CropView) não dobra mais a
    // borda: ele move a borda INTEIRA, reta — os dois cantos vizinhos andam
    // juntos pelo mesmo deslocamento, em espaço dos cantos. A borda oposta e
    // os outros dois cantos não se movem. A dobra daquele lado é zerada ao
    // começar o arraste (clearEdgeBend); as dobras salvas dos outros lados
    // continuam valendo para edições antigas (a maquinaria de dobra — render,
    // carga, edgeBendsV2 — continua existindo, só não se cria dobra nova).

    /** Zera a dobra de um lado, mantendo as dos outros lados. Devolve true se havia dobra. */
    static boolean clearEdgeBend(float[] bends, int side) {
        if (bends == null) return false;
        boolean had = bends[side * 2] != 0 || bends[side * 2 + 1] != 0;
        bends[side * 2] = 0;
        bends[side * 2 + 1] = 0;
        return had;
    }

    /**
     * Move a borda {@code side} inteira, reta, pelo deslocamento
     * {@code (dx, dy)} em espaço dos cantos: os dois cantos vizinhos andam
     * juntos; a borda oposta e os outros dois cantos não se movem. Cada canto
     * movido é limitado para dentro da foto e o resultado é validado com
     * {@link #validCrop}: movimento inválido devolve null e o chamador não
     * move nada. Não toca nas dobras — quem chama zera a do lado com
     * {@link #clearEdgeBend} ao começar o arraste.
     */
    static float[] moveEdge(float[] corners, int side, float dx, float dy) {
        int a = side * 2, b = ((side + 1) % 4) * 2;
        // 1.55 (D10): o deslocamento é limitado como um TODO — antes, cada
        // canto era limitado sozinho a [0,1] e, com um canto na borda do
        // quadro, só o outro andava: a borda entortava em vez de mover reta.
        // O permitido é o menor espaço livre dos dois cantos na direção do
        // movimento, aplicado igual aos dois — a borda anda o máximo que dá,
        // sempre reta.
        float allowedX = dx;
        if (dx > 0) allowedX = Math.min(dx, Math.min(1 - corners[a], 1 - corners[b]));
        else if (dx < 0) allowedX = Math.max(dx, Math.max(-corners[a], -corners[b]));
        float allowedY = dy;
        if (dy > 0) allowedY = Math.min(dy, Math.min(1 - corners[a + 1], 1 - corners[b + 1]));
        else if (dy < 0) allowedY = Math.max(dy, Math.max(-corners[a + 1], -corners[b + 1]));
        float[] next = corners.clone();
        next[a] = corners[a] + allowedX;
        next[a + 1] = corners[a + 1] + allowedY;
        next[b] = corners[b] + allowedX;
        next[b + 1] = corners[b + 1] + allowedY;
        return validCrop(next) ? next : null;
    }

    /** Cantos do quadrado unitário, na mesma ordem dos cantos da foto. */
    private static final float[] UNIT_CORNERS = {0, 0, 1, 0, 1, 1, 0, 1};

    /** Meio reto de cada lado, no quadrado unitário. */
    static float[] straightUnitMidpoint(int side) {
        switch (side) {
            case 0: return new float[] {0.5f, 0};
            case 1: return new float[] {1, 0.5f};
            case 2: return new float[] {0.5f, 1};
            default: return new float[] {0, 0.5f};
        }
    }

    /** Ponto sobre o lado {@code side} na posição {@code t} (0..1), no
     * quadrado unitário, com a dobra aplicada: desvio máximo no meio, zero
     * nos cantos. */
    static float[] bentEdgePoint(float[] bends, int side, float t) {
        int a = side * 2, b = ((side + 1) % 4) * 2;
        float weight = (float) Math.sin(Math.PI * t);
        float bx = bends == null ? 0 : bends[side * 2];
        float by = bends == null ? 0 : bends[side * 2 + 1];
        return new float[] {
            UNIT_CORNERS[a] * (1 - t) + UNIT_CORNERS[b] * t + bx * weight,
            UNIT_CORNERS[a + 1] * (1 - t) + UNIT_CORNERS[b + 1] * t + by * weight
        };
    }

    /** O ponto do meio da borda, com a dobra aplicada, no quadrado unitário. */
    static float[] edgeMidpoint(float[] bends, int side) {
        return bentEdgePoint(bends, side, 0.5f);
    }

    /**
     * Homografia que leva o quadrado unitário nos cantos — a mesma de
     * Matrix.setPolyToPoly(unidade, cantos) — resolvida em Java puro para
     * validar o contorno projetado e para os testes em JVM. Null se o
     * quadrilátero for degenerado.
     */
    static double[] unitToCornersHomography(float[] corners) {
        double[][] a = new double[8][9];
        double[][] src = {{0, 0}, {1, 0}, {1, 1}, {0, 1}};
        for (int i = 0; i < 4; i++) {
            double x = src[i][0], y = src[i][1], X = corners[i * 2], Y = corners[i * 2 + 1];
            a[2 * i] = new double[] {x, y, 1, 0, 0, 0, -X * x, -X * y, X};
            a[2 * i + 1] = new double[] {0, 0, 0, x, y, 1, -Y * x, -Y * y, Y};
        }
        for (int col = 0, row = 0; col < 8 && row < 8; col++, row++) {
            int pivot = row;
            for (int r = row + 1; r < 8; r++) if (Math.abs(a[r][col]) > Math.abs(a[pivot][col])) pivot = r;
            if (Math.abs(a[pivot][col]) < 1e-12) return null;
            double[] swap = a[row]; a[row] = a[pivot]; a[pivot] = swap;
            double divisor = a[row][col];
            for (int k = col; k < 9; k++) a[row][k] /= divisor;
            for (int r = 0; r < 8; r++) {
                if (r != row && a[r][col] != 0) {
                    double factor = a[r][col];
                    for (int k = col; k < 9; k++) a[r][k] -= factor * a[row][k];
                }
            }
        }
        double[] h = new double[9];
        for (int i = 0; i < 8; i++) h[i] = a[i][8];
        h[8] = 1;
        return h;
    }

    /** Aplica a homografia a um ponto; null se o denominador zerar. */
    static float[] mapHomography(double[] h, float[] point) {
        double w = h[6] * point[0] + h[7] * point[1] + h[8];
        if (w == 0 || !Double.isFinite(w)) return null;
        return new float[] {
            (float) ((h[0] * point[0] + h[1] * point[1] + h[2]) / w),
            (float) ((h[3] * point[0] + h[4] * point[1] + h[5]) / w)
        };
    }

    /**
     * Converte dobras gravadas pela 1.45 (espaço misturado) para o espaço
     * unitário da 1.46. O arraste da 1.45 gravou
     * b_gravada = p_unitário − meioRetoCantos; o valor correto é
     * b_correta = p_unitário − meioRetoUnitário, logo
     * b_correta = b_gravada + meioRetoCantos − meioRetoUnitário, por lado,
     * com clamp ±0.5. A conversão é exata salvo quando a 1.45 bateu no clamp
     * (aí a informação se perdeu); quem chama valida o resultado com
     * {@link #validBentOutline} e zera se o contorno convertido for inválido.
     */
    static float[] convertEdgeBendsV1(float[] corners, float[] saved) {
        float[] converted = new float[8];
        if (saved == null) return converted;
        for (int side = 0; side < 4; side++) {
            int a = side * 2, b = ((side + 1) % 4) * 2;
            float midX = (corners[a] + corners[b]) / 2, midY = (corners[a + 1] + corners[b + 1]) / 2;
            float[] midUnit = straightUnitMidpoint(side);
            converted[side * 2] = clampBend(saved[side * 2] + midX - midUnit[0]);
            converted[side * 2 + 1] = clampBend(saved[side * 2 + 1] + midY - midUnit[1]);
        }
        return converted;
    }

    static float clampBend(float value) { return Math.max(-0.5f, Math.min(0.5f, value)); }

    /**
     * Campo de deformação interior, no quadrado unitário da página já
     * endireitada: o deslocamento de cada borda some suavemente para dentro
     * e zera na borda oposta, de modo que nas quatro bordas o resultado é
     * exatamente {@link #bentEdgePoint} e nos cantos é zero. A dobra é
     * aplicada sobre o contorno já curvado (ver BookCurve): no render, este
     * campo roda antes de {@link BookCurve#bend}.
     */
    static void deformPoint(float[] bends, float[] point) {
        if (bends == null || !hasEdgeBends(bends)) return;
        float u = point[0], v = point[1];
        float su = (float) Math.sin(Math.PI * u), sv = (float) Math.sin(Math.PI * v);
        point[0] += bends[0] * su * (1 - v) + bends[4] * su * v
                + bends[2] * sv * u + bends[6] * sv * (1 - u);
        point[1] += bends[1] * su * (1 - v) + bends[5] * su * v
                + bends[3] * sv * u + bends[7] * sv * (1 - u);
    }

    /**
     * Gira os deslocamentos junto com os cantos (mesma rotação de 90° de
     * CropView.rotateCorners): o lado s vira o lado s+1 e o vetor gira
     * (dx, dy) → (-dy, dx), o mesmo giro linear aplicado aos cantos.
     */
    static float[] rotateBends(float[] bends) {
        float[] rotated = new float[8];
        if (bends == null) return rotated;
        for (int side = 0; side < 4; side++) {
            int next = (side + 1) % 4;
            rotated[next * 2] = -bends[side * 2 + 1];
            rotated[next * 2 + 1] = bends[side * 2];
        }
        return rotated;
    }

    /**
     * Guarda de validade do contorno deformado: os cantos continuam um
     * recorte válido e o contorno amostrado (4 pontos por lado), projetado
     * do quadrado unitário para a foto — exatamente o que o editor desenha
     * — fica dentro da foto e é um polígono simples, sem auto-intersecção.
     * Uma dobra que cruzaria outra borda é recusada e o arraste não a aplica.
     * Validar no espaço projetado (e não no unitário) preserva o alcance da
     * 1.45: a dobra pode empurrar o meio um pouco para fora do quadrilátero,
     * desde que continue dentro da foto.
     */
    static boolean validBentOutline(float[] corners, float[] bends) {
        if (!validCrop(corners)) return false;
        if (bends == null || !hasEdgeBends(bends)) return true;
        double[] homography = unitToCornersHomography(corners);
        if (homography == null) return false;
        final int perSide = 4, total = 4 * perSide;
        float[] points = new float[total * 2];
        for (int side = 0; side < 4; side++) {
            for (int k = 0; k < perSide; k++) {
                float[] point = mapHomography(homography,
                        bentEdgePoint(bends, side, k / (float) perSide));
                if (point == null) return false;
                points[(side * perSide + k) * 2] = point[0];
                points[(side * perSide + k) * 2 + 1] = point[1];
            }
        }
        for (float coordinate : points) {
            if (!Float.isFinite(coordinate) || coordinate < 0 || coordinate > 1) return false;
        }
        for (int i = 0; i < total; i++) {
            for (int j = i + 2; j < total; j++) {
                if (i == 0 && j == total - 1) continue; // lados vizinhos no fecho
                if (segmentsCross(points, i, j)) return false;
            }
        }
        return true;
    }

    private static boolean segmentsCross(float[] points, int i, int j) {
        int n = points.length / 2;
        float[] a = {points[i * 2], points[i * 2 + 1]},
                b = {points[((i + 1) % n) * 2], points[((i + 1) % n) * 2 + 1]},
                c = {points[j * 2], points[j * 2 + 1]},
                d = {points[((j + 1) % n) * 2], points[((j + 1) % n) * 2 + 1]};
        double d1 = cross(c, d, a), d2 = cross(c, d, b), d3 = cross(a, b, c), d4 = cross(a, b, d);
        return ((d1 > 0 && d2 < 0) || (d1 < 0 && d2 > 0))
                && ((d3 > 0 && d4 < 0) || (d3 < 0 && d4 > 0));
    }

    private static double cross(float[] a, float[] b, float[] c) {
        return (b[0] - a[0]) * (c[1] - a[1]) - (b[1] - a[1]) * (c[0] - a[0]);
    }
}
