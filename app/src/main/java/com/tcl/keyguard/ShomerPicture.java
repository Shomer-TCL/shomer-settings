package com.tcl.keyguard;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import java.io.FileDescriptor;

/**
 * The outer screen's picture made ready for its clock: cropped square, lettering white or dark
 * (whichever reads better on it), and soft shading behind the lettering only when the picture is
 * too busy for either. Shomer Settings has the same class, so its preview is the real thing.
 */
public final class ShomerPicture {
    public static final int SIZE = 128;
    public static final int LIGHT_TEXT = 0xFFFFFFFF;
    public static final int DARK_TEXT = 0xFF14202E;
    private static final int LIGHT_VEIL = 0xF1F7FD;
    private static final double CONTRAST = 4.5;
    /** Pixels behind the lettering that may stay under the contrast. */
    private static final double ALLOWED = 0.03;

    public final Bitmap bitmap;
    public final boolean darkText;
    public final boolean shaded;

    private ShomerPicture(Bitmap bitmap, boolean darkText, boolean shaded) {
        this.bitmap = bitmap;
        this.darkText = darkText;
        this.shaded = shaded;
    }

    /** Reads a picture of any size without holding all of it; null when it isn't one. */
    public static Bitmap decode(FileDescriptor file, int side) {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeFileDescriptor(file, null, options);
        int small = Math.min(options.outWidth, options.outHeight);
        if (small <= 0) return null;
        int sample = 1;
        while (small / (sample * 2) >= side
                || (long) (options.outWidth / sample) * (options.outHeight / sample) > 4000000L) sample *= 2;
        options.inJustDecodeBounds = false;
        options.inSampleSize = sample;
        options.inPreferredConfig = Bitmap.Config.ARGB_8888;
        return BitmapFactory.decodeFileDescriptor(file, null, options);
    }

    public static ShomerPicture make(Bitmap source) {
        int side = Math.min(source.getWidth(), source.getHeight());
        int left = (source.getWidth() - side) / 2;
        int top = (source.getHeight() - side) / 2;
        Bitmap out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(out);
        canvas.drawColor(0xFF000000);
        canvas.drawBitmap(source, new Rect(left, top, left + side, top + side),
                new Rect(0, 0, SIZE, SIZE), new Paint(Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG));
        int[] pixels = new int[SIZE * SIZE];
        out.getPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE);

        double white = failing(pixels, false, 0);
        double dark = failing(pixels, true, 0);
        boolean darkText = dark < white;
        double strength = 0;
        double fail = darkText ? dark : white;
        while (fail > ALLOWED && strength < 0.9) {
            strength += 0.05;
            fail = failing(pixels, darkText, strength);
        }
        if (strength > 0) {
            for (int i = 0; i < pixels.length; i++) {
                pixels[i] = veiled(pixels[i], darkText, strength * mask(i % SIZE, i / SIZE));
            }
            out.setPixels(pixels, 0, SIZE, 0, 0, SIZE, SIZE);
        }
        return new ShomerPicture(out, darkText, strength > 0);
    }

    /** Where lettering or icons can be: the row at the top, and the clock with its date. */
    private static boolean lettering(int x, int y) {
        return (y >= 3 && y < 18 && x >= 3 && x < 125) || (y >= 30 && y < 102 && x >= 12 && x < 116);
    }

    private static double failing(int[] pixels, boolean darkText, double strength) {
        double text = luminance(darkText ? DARK_TEXT : LIGHT_TEXT);
        int all = 0;
        int bad = 0;
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                if (!lettering(x, y)) continue;
                all++;
                double under = luminance(veiled(pixels[y * SIZE + x], darkText, strength * mask(x, y)));
                double ratio = (Math.max(text, under) + 0.05) / (Math.min(text, under) + 0.05);
                if (ratio < CONTRAST) bad++;
            }
        }
        return (double) bad / all;
    }

    /** Full behind the lettering, fading to under half in the lower corners. */
    private static double mask(int x, int y) {
        if (y < 104) return 1;
        return 1 - 0.6 * (y - 104) / (SIZE - 104);
    }

    private static int veiled(int color, boolean darkText, double a) {
        if (a <= 0) return color;
        int veil = darkText ? LIGHT_VEIL : 0;
        int out = 0xFF;
        for (int shift = 16; shift >= 0; shift -= 8) {
            int c = (color >> shift) & 0xFF;
            int v = (veil >> shift) & 0xFF;
            out = (out << 8) | (int) Math.round(c + (v - c) * a);
        }
        return out;
    }

    private static final double[] LINEAR = new double[256];

    static {
        for (int i = 0; i < 256; i++) {
            double c = i / 255.0;
            LINEAR[i] = c <= 0.03928 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4);
        }
    }

    private static double luminance(int color) {
        return 0.2126 * LINEAR[(color >> 16) & 0xFF] + 0.7152 * LINEAR[(color >> 8) & 0xFF]
                + 0.0722 * LINEAR[color & 0xFF];
    }
}
