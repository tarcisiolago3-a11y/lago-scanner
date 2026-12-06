package br.folha.scanner;

import android.graphics.Bitmap;
import com.google.zxing.*;
import com.google.zxing.common.*;
import com.google.zxing.qrcode.QRCodeWriter;
import java.io.IOException;
import java.util.Collections;

final class Codes {
    static String read(Bitmap image) throws IOException {
        int w = image.getWidth(), h = image.getHeight();
        int[] pixels = new int[w*h];
        image.getPixels(pixels, 0, w, 0, 0, w, h);
        LuminanceSource source = new RGBLuminanceSource(w, h, pixels);
        MultiFormatReader reader = new MultiFormatReader();
        for (LuminanceSource variant : new LuminanceSource[]{source, source.invert()}) {
            try {
                return reader.decode(new BinaryBitmap(new HybridBinarizer(variant)),
                        Collections.singletonMap(DecodeHintType.TRY_HARDER, true)).getText();
            } catch (NotFoundException ignored) {
                reader.reset();
            }
        }
        throw new IOException("Código ilegível");
    }

    static Bitmap make(String text) throws IOException {
        try {
            BitMatrix matrix = new QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 800, 800,
                    Collections.singletonMap(EncodeHintType.CHARACTER_SET, "UTF-8"));
            int width = matrix.getWidth();
            int[] pixels = new int[width * matrix.getHeight()];
            for (int i = 0; i < pixels.length; i++) pixels[i] = matrix.get(i%width, i/width) ? 0xff000000 : 0xffffffff;
            return Bitmap.createBitmap(pixels, width, matrix.getHeight(), Bitmap.Config.ARGB_8888);
        } catch (WriterException e) { throw new IOException("Texto longo demais para QR", e); }
    }
}
