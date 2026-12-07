#!/usr/bin/env bash
# Testes de unidade em JVM: lógica pura + BatchStore, ScanPdf e PdfTools.
#
# O android.jar só traz stubs que lançam "Stub!" para org.json e android.util.Log.
# Por isso o run.sh usa um org.json de verdade (baixado e verificado por SHA-256, como
# o fetch.sh faz com as dependências do app) e um stub de Log gerado em build/tests,
# que existe só para os testes: no aparelho, o Log real funciona e o org.json é o do
# framework. A ordem do classpath importa: stub e org.json vêm antes do android.jar.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${JAVA_HOME:?Defina JAVA_HOME para o JDK}"
if [ -n "${ANDROID_JAR:-}" ]; then
    android_jar="$ANDROID_JAR"
elif [ -n "${ANDROID_HOME:-}" ]; then
    android_jar="$ANDROID_HOME/platforms/android-35/android.jar"
else
    echo "Defina ANDROID_JAR ou ANDROID_HOME (android.jar da API 35)." >&2
    exit 1
fi
[ -f "$android_jar" ] || { echo "android.jar não encontrado: $android_jar" >&2; exit 1; }

rm -rf build/tests && mkdir -p build/tests/stub-src/android/util build/tests/stub-src/android/graphics build/tests/pdfbox build/tests/ocr

json_jar=build/tests/json-20240303.jar
if [ ! -f "$json_jar" ]; then
    curl -fsSL -o "$json_jar" \
        https://repo.maven.apache.org/maven2/org/json/json/20240303/json-20240303.jar
fi
echo "3cf6cd6892e32e2b4c1c39e0f52f5248a2f5b37646fdfbb79a66b46b618414ed  $json_jar" | sha256sum -c -

cat > build/tests/stub-src/android/util/Log.java <<'EOF'
package android.util;
/** Stub só para os testes em JVM: no aparelho, o Log real escreve no logcat. */
public final class Log {
    public static final int VERBOSE = 2, DEBUG = 3, INFO = 4, WARN = 5, ERROR = 6;
    private Log() {}
    public static int v(String tag, String msg) { return 0; }
    public static int v(String tag, String msg, Throwable tr) { return 0; }
    public static int d(String tag, String msg) { return 0; }
    public static int d(String tag, String msg, Throwable tr) { return 0; }
    public static int i(String tag, String msg) { return 0; }
    public static int i(String tag, String msg, Throwable tr) { return 0; }
    public static int w(String tag, String msg) { return 0; }
    public static int w(String tag, String msg, Throwable tr) { return 0; }
    public static int e(String tag, String msg) { return 0; }
    public static int e(String tag, String msg, Throwable tr) { return 0; }
    public static int println(int priority, String tag, String msg) { return 0; }
    public static boolean isLoggable(String tag, int level) { return false; }
}
EOF
"$JAVA_HOME/bin/javac" -encoding UTF-8 -d build/tests/stubclasses build/tests/stub-src/android/util/Log.java

# Stub de android.graphics.Path com geometria de verdade (só limites e vértices):
# o android.jar traz um Path que lança "Stub!" em tudo, e o PDFTextStripper
# precisa dele — PDRectangle.toGeneralPath() constrói o retângulo da página e
# o PDGraphicsState usa o clip. Sem este stub, getText() não roda em JVM e o
# E6 (PdfTools.addSearchableText) não seria testável. O stub guarda os limites
# do caminho, o bastante para o texto ser extraído; renderização (PageDrawer,
# que usa transform/isRect/cubicTo) NÃO roda em JVM. Os enums Op/FillType/
# Direction espelham os do Android (mesmos nomes de constantes).
cat > build/tests/stub-src/android/graphics/Path.java <<'EOF'
package android.graphics;

/**
 * Stub de geometria só para os testes em JVM (ver run.sh): guarda os limites
 * do caminho e os vértices. O caminho de texto do PDFBox usa construtor,
 * moveTo/lineTo/close, op e computeBounds; o resto é no-op ou aproximação
 * pelos limites. transform() é no-op: a matriz do android.jar é stub e o
 * caminho de texto não o usa.
 */
public class Path {
    public enum Op { DIFFERENCE, INTERSECT, UNION, XOR, REVERSE_DIFFERENCE }
    public enum FillType { WINDING, EVEN_ODD, INVERSE_WINDING, INVERSE_EVEN_ODD }
    public enum Direction { CW, CCW }

    private float minX, minY, maxX, maxY;
    private boolean empty = true;
    private float lastX, lastY, startX, startY;
    private FillType fillType = FillType.WINDING;
    private final java.util.ArrayList<float[]> points = new java.util.ArrayList<>();

    public Path() {}
    public Path(Path src) { set(src); }

    public void reset() { rewind(); }
    public void rewind() {
        empty = true; points.clear(); lastX = lastY = startX = startY = 0;
        minX = minY = maxX = maxY = 0;
    }
    public void set(Path src) {
        minX = src.minX; minY = src.minY; maxX = src.maxX; maxY = src.maxY;
        empty = src.empty; lastX = src.lastX; lastY = src.lastY;
        startX = src.startX; startY = src.startY; fillType = src.fillType;
        points.clear(); for (float[] p : src.points) points.add(p.clone());
    }

    private void addPoint(float x, float y) {
        if (empty) { minX = maxX = x; minY = maxY = y; empty = false; }
        else {
            if (x < minX) minX = x; if (x > maxX) maxX = x;
            if (y < minY) minY = y; if (y > maxY) maxY = y;
        }
        points.add(new float[]{x, y});
    }

    public void moveTo(float x, float y) { lastX = startX = x; lastY = startY = y; addPoint(x, y); }
    public void rMoveTo(float dx, float dy) { moveTo(lastX + dx, lastY + dy); }
    public void lineTo(float x, float y) { addPoint(x, y); lastX = x; lastY = y; }
    public void rLineTo(float dx, float dy) { lineTo(lastX + dx, lastY + dy); }
    public void quadTo(float x1, float y1, float x2, float y2) {
        addPoint(x1, y1); addPoint(x2, y2); lastX = x2; lastY = y2;
    }
    public void rQuadTo(float dx1, float dy1, float dx2, float dy2) {
        quadTo(lastX + dx1, lastY + dy1, lastX + dx2, lastY + dy2);
    }
    public void cubicTo(float x1, float y1, float x2, float y2, float x3, float y3) {
        addPoint(x1, y1); addPoint(x2, y2); addPoint(x3, y3); lastX = x3; lastY = y3;
    }
    public void rCubicTo(float dx1, float dy1, float dx2, float dy2, float dx3, float dy3) {
        cubicTo(lastX + dx1, lastY + dy1, lastX + dx2, lastY + dy2, lastX + dx3, lastY + dy3);
    }
    public void close() { lastX = startX; lastY = startY; }
    public void setLastPoint(float x, float y) { lastX = x; lastY = y; addPoint(x, y); }

    public void addRect(RectF rect, Direction dir) { addRect(rect.left, rect.top, rect.right, rect.bottom, dir); }
    public void addRect(float left, float top, float right, float bottom, Direction dir) {
        moveTo(left, top); lineTo(right, top); lineTo(right, bottom); lineTo(left, bottom); close();
    }
    public void addOval(RectF oval, Direction dir) { addRect(oval, dir); }
    public void addOval(float left, float top, float right, float bottom, Direction dir) {
        addRect(left, top, right, bottom, dir);
    }
    public void addCircle(float x, float y, float radius, Direction dir) {
        addRect(x - radius, y - radius, x + radius, y + radius, dir);
    }
    public void addArc(RectF oval, float startAngle, float sweepAngle) { addRect(oval, Direction.CW); }
    public void addArc(float left, float top, float right, float bottom, float startAngle, float sweepAngle) {
        addRect(left, top, right, bottom, Direction.CW);
    }
    public void addRoundRect(RectF rect, float rx, float ry, Direction dir) { addRect(rect, dir); }
    public void addRoundRect(float left, float top, float right, float bottom, float rx, float ry, Direction dir) {
        addRect(left, top, right, bottom, dir);
    }
    public void addRoundRect(RectF rect, float[] radii, Direction dir) { addRect(rect, dir); }
    public void addRoundRect(float left, float top, float right, float bottom, float[] radii, Direction dir) {
        addRect(left, top, right, bottom, dir);
    }
    public void arcTo(RectF oval, float startAngle, float sweepAngle, boolean forceMoveTo) { addRect(oval, Direction.CW); }
    public void arcTo(RectF oval, float startAngle, float sweepAngle) { addRect(oval, Direction.CW); }
    public void arcTo(float left, float top, float right, float bottom, float startAngle, float sweepAngle, boolean forceMoveTo) {
        addRect(left, top, right, bottom, Direction.CW);
    }
    public void addPath(Path src) { addPath(src, 0, 0); }
    public void addPath(Path src, float dx, float dy) {
        if (src.empty) return;
        for (float[] p : src.points) addPoint(p[0] + dx, p[1] + dy);
    }
    public void addPath(Path src, Matrix matrix) { addPath(src); }
    public void offset(float dx, float dy) { offset(dx, dy, this); }
    public void offset(float dx, float dy, Path dst) {
        Path result = new Path();
        for (float[] p : points) result.addPoint(p[0] + dx, p[1] + dy);
        result.fillType = fillType; result.lastX = lastX + dx; result.lastY = lastY + dy;
        result.startX = startX + dx; result.startY = startY + dy;
        dst.set(result);
    }

    public boolean isEmpty() { return empty; }
    public FillType getFillType() { return fillType; }
    public void setFillType(FillType fillType) { this.fillType = fillType; }
    public boolean isInverseFillType() {
        return fillType == FillType.INVERSE_WINDING || fillType == FillType.INVERSE_EVEN_ODD;
    }
    public void toggleInverseFillType() {
        switch (fillType) {
            case WINDING: fillType = FillType.INVERSE_WINDING; break;
            case EVEN_ODD: fillType = FillType.INVERSE_EVEN_ODD; break;
            case INVERSE_WINDING: fillType = FillType.WINDING; break;
            case INVERSE_EVEN_ODD: fillType = FillType.EVEN_ODD; break;
        }
    }
    public boolean isConvex() { return false; }
    public int getGenerationId() { return 0; }

    /** Limites do caminho (os campos de RectF são públicos; o set() do stub lança). */
    public void computeBounds(RectF bounds, boolean exact) {
        if (empty) { bounds.left = bounds.top = bounds.right = bounds.bottom = 0; return; }
        bounds.left = minX; bounds.top = minY; bounds.right = maxX; bounds.bottom = maxY;
    }

    /** Verdadeiro quando os vértices são os 4 cantos de um retângulo alinhado aos eixos. */
    public boolean isRect(RectF rect) {
        java.util.TreeSet<Float> xs = new java.util.TreeSet<>();
        java.util.TreeSet<Float> ys = new java.util.TreeSet<>();
        for (float[] p : points) { xs.add(p[0]); ys.add(p[1]); }
        if (xs.size() != 2 || ys.size() != 2 || points.size() < 4) return false;
        for (float x : xs) for (float y : ys) {
            boolean found = false;
            for (float[] p : points) if (p[0] == x && p[1] == y) { found = true; break; }
            if (!found) return false;
        }
        rect.left = minX; rect.top = minY; rect.right = maxX; rect.bottom = maxY;
        return true;
    }

    /** Combinação de caminhos aproximada pelos limites (o clip do texto é um retângulo). */
    public boolean op(Path path, Op op) { return op(this, path, op); }
    public boolean op(Path first, Path second, Op op) {
        Path result = new Path();
        switch (op) {
            case INTERSECT:
                if (first.empty || second.empty) break;
                float left = Math.max(first.minX, second.minX), top = Math.max(first.minY, second.minY);
                float right = Math.min(first.maxX, second.maxX), bottom = Math.min(first.maxY, second.maxY);
                if (left < right && top < bottom) result.addRect(left, top, right, bottom, Direction.CW);
                break;
            case UNION:
                if (!first.empty) result.addPath(first);
                if (!second.empty) result.addPath(second);
                break;
            case DIFFERENCE:
                if (first.empty) break;
                if (!second.empty && second.minX <= first.minX && second.minY <= first.minY
                        && second.maxX >= first.maxX && second.maxY >= first.maxY) break;
                result.addPath(first);
                break;
            case XOR:
                if (!first.empty) result.addPath(first);
                if (!second.empty) result.addPath(second);
                break;
            case REVERSE_DIFFERENCE:
                if (second.empty) break;
                if (!first.empty && first.minX <= second.minX && first.minY <= second.minY
                        && first.maxX >= second.maxX && first.maxY >= second.maxY) break;
                result.addPath(second);
                break;
        }
        set(result);
        return !empty;
    }

    public void transform(Matrix matrix) { /* no-op no stub: o caminho de texto não usa. */ }
    public void transform(Matrix matrix, Path dst) { dst.set(this); }
    public float[] approximate(float acceptableError) { return new float[0]; }
}
EOF
"$JAVA_HOME/bin/javac" -encoding UTF-8 -cp "$android_jar" -d build/tests/stubclasses build/tests/stub-src/android/graphics/Path.java

# Stub de android.graphics.PointF (classe de dados; o do android.jar lança
# "Stub!" até no construtor, e Matrix.transformPoint precisa dele no caminho
# de texto — clipToRect). Semântica real, implementada de verdade.
cat > build/tests/stub-src/android/graphics/PointF.java <<'EOF'
package android.graphics;

/** Stub de dados só para os testes em JVM (ver run.sh): x/y com a semântica real. */
public class PointF {
    public float x, y;
    public PointF() {}
    public PointF(float x, float y) { this.x = x; this.y = y; }
    public PointF(PointF p) { this.x = p.x; this.y = p.y; }
    public void set(float x, float y) { this.x = x; this.y = y; }
    public void set(PointF p) { this.x = p.x; this.y = p.y; }
    public void offset(float dx, float dy) { x += dx; y += dy; }
    public void negate() { x = -x; y = -y; }
    public float length() { return (float) Math.sqrt(x * x + y * y); }
    public static float length(float x, float y) { return (float) Math.sqrt(x * x + y * y); }
    @Override public boolean equals(Object other) {
        if (this == other) return true;
        if (!(other instanceof PointF)) return false;
        PointF p = (PointF) other;
        return x == p.x && y == p.y;
    }
    @Override public int hashCode() { return Float.floatToIntBits(x) * 31 + Float.floatToIntBits(y); }
    @Override public String toString() { return "PointF(" + x + ", " + y + ")"; }
}
EOF
"$JAVA_HOME/bin/javac" -encoding UTF-8 -d build/tests/stubclasses build/tests/stub-src/android/graphics/PointF.java

unzip -q -o dependencies/pdfbox-android-2.0.27.0.aar classes.jar -d build/tests/pdfbox
# Recursos do PDFBox (glyphlist, fontes) vivem em assets/ no AAR, como no APK; em JVM
# entram no classpath para o classloader encontrá-los (ex.: PDFTextStripper).
unzip -q -o dependencies/pdfbox-android-2.0.27.0.aar 'assets/*' -d build/tests/pdfbox-assets
unzip -q -o dependencies/tesseract4android-4.9.0.aar classes.jar -d build/tests/ocr

classpath="build/tests/stubclasses:$json_jar:$android_jar:build/tests/pdfbox/classes.jar:build/tests/pdfbox-assets/assets:build/tests/ocr/classes.jar:dependencies/bcprov-jdk15to18-1.87.jar:dependencies/bcpkix-jdk15to18-1.87.jar:dependencies/bcutil-jdk15to18-1.87.jar:dependencies/zxing-core-3.5.3.jar"
"$JAVA_HOME/bin/javac" -encoding UTF-8 -cp "$classpath" -d build/tests/classes \
    src/br/folha/scanner/{ResolutionOptions,RealSizeDoc,PageGeometry,PaperCleanup,AdaptiveBinarizer,DocumentEdges,CornerRefiner,PreviewLuma,PreviewHue,ColorHint,OutlineFilter,LiveTracker,PageOrder,BookCurve,BookAnalysis,BookSplit,BatchStore,Settings,ScanFilters,ScanPdf,PdfTools,LocalOcr,PdfPreview,StorageSpace,PdfSearch,DocumentFormat,ImageFitPreview,CaptureToastState,CropView,PagePreparation,DoubleTapDetector,AdjustmentsPanelWindow,WhatsNew,WhatsNewWindow,StableCapture,FrameDetector,BatchBackup,InkDraft,Identity}.java \
    tests/{ResolutionOptionsTest,PaperCleanupTest,BlackWhiteReviewTest,PbDocumentTest,ColoridoTest,NitidezTest,PbAdaptativoTest,ColoridoAdaptativoTest,CinzaTest,AdvancedEnhanceTest,FilterOrderTest,FilterMigrationTest,PerspectiveTest,PreviewLumaTest,OutlineFilterTest,LiveTrackerTest,PageOrderTest,DocumentCorrectionTest,BookSplitTest,BatchStoreTest,ScanPdfTest,RealSizeTest,PdfToolsTest,PdfSearchTest,DocumentFormatTest,EdgeBendTest,EdgeBendProjectionTest,EdgeMoveTest,CaptureToastTest,CropCacheTest,DetectionBatteryTest,ColorDetectionTest,MultiScaleRetryTest,AdjustmentsTest,DoubleTapDetectorTest,AdjustmentsPanelWindowTest,SinglePhotoAdjustmentsTest,EditorAdjustmentsTest,WhatsNewTest,WhatsNewWindowTest,StableCaptureTest,FrameDetectionTest,BatchBackupTest,InkDraftTest,DocumentEdgesScoreTest,DocumentEdgesRefineTest,IdentityTest}.java
for test in ResolutionOptionsTest PaperCleanupTest BlackWhiteReviewTest PbDocumentTest ColoridoTest NitidezTest PbAdaptativoTest ColoridoAdaptativoTest CinzaTest AdvancedEnhanceTest FilterOrderTest FilterMigrationTest PerspectiveTest PreviewLumaTest OutlineFilterTest LiveTrackerTest PageOrderTest DocumentCorrectionTest BookSplitTest BatchStoreTest ScanPdfTest RealSizeTest PdfToolsTest PdfSearchTest DocumentFormatTest EdgeBendTest EdgeBendProjectionTest EdgeMoveTest CaptureToastTest CropCacheTest DetectionBatteryTest ColorDetectionTest MultiScaleRetryTest AdjustmentsTest DoubleTapDetectorTest AdjustmentsPanelWindowTest SinglePhotoAdjustmentsTest EditorAdjustmentsTest WhatsNewTest WhatsNewWindowTest StableCaptureTest FrameDetectionTest BatchBackupTest InkDraftTest DocumentEdgesScoreTest DocumentEdgesRefineTest IdentityTest; do
    "$JAVA_HOME/bin/java" -cp "build/tests/classes:$classpath" "br.folha.scanner.$test"
done
