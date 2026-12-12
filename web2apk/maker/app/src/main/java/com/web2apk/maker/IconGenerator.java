package com.web2apk.maker;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

import java.io.ByteArrayOutputStream;
import java.util.LinkedHashMap;
import java.util.Map;

/** 把用户选择的图片裁切成各密度启动图标，并生成 APK 内的资源替换表。 */
final class IconGenerator {

    private static final String[] DENSITIES = {"mdpi", "hdpi", "xhdpi", "xxhdpi", "xxxhdpi"};
    private static final int[] LEGACY_SIZES = {48, 72, 96, 144, 192};
    private static final int[] FOREGROUND_SIZES = {108, 162, 216, 324, 432};

    private IconGenerator() {
    }

    static Map<String, byte[]> generate(Bitmap source) {
        Map<String, byte[]> result = new LinkedHashMap<>();
        for (int i = 0; i < DENSITIES.length; i++) {
            result.put("res/mipmap-" + DENSITIES[i] + "-v4/ic_launcher.png",
                    png(draw(source, LEGACY_SIZES[i], false)));
            result.put("res/mipmap-" + DENSITIES[i] + "-v4/ic_launcher_foreground.png",
                    png(draw(source, FOREGROUND_SIZES[i], true)));
        }
        result.put("res/drawable-nodpi-v4/splash_logo.png", png(draw(source, 288, false)));
        return result;
    }

    private static Bitmap draw(Bitmap source, int size, boolean inset) {
        Bitmap output = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(output);
        int inner = inset ? Math.round(size * 0.74f) : size;
        Bitmap scaled = centerCrop(source, inner);
        float left = (size - inner) / 2f;
        RectF bounds = new RectF(left, left, left + inner, left + inner);
        float radius = inner * 0.23f;

        Path path = new Path();
        path.addRoundRect(bounds, radius, radius, Path.Direction.CW);
        canvas.save();
        canvas.clipPath(path);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        canvas.drawBitmap(scaled, null, bounds, paint);
        canvas.restore();
        return output;
    }

    private static Bitmap centerCrop(Bitmap source, int target) {
        int width = source.getWidth();
        int height = source.getHeight();
        int side = Math.min(width, height);
        int left = (width - side) / 2;
        int top = (height - side) / 2;
        Bitmap cropped = Bitmap.createBitmap(source, left, top, side, side);
        return Bitmap.createScaledBitmap(cropped, target, target, true);
    }

    private static byte[] png(Bitmap bitmap) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, out);
        return out.toByteArray();
    }
}
