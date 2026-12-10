package com.masilo.morabarabacollection;

import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;

import java.util.Random;

/**
 * Shared visual helpers for Rabbit chase boards (mat, stable ground decor).
 */
final class RabbitRenderHelper {

    private RabbitRenderHelper() {}

    static Random seededForLevel(String level, int width, int height) {
        long seed = 0x4D4F5241; // "MORA"
        if (level != null) {
            for (int i = 0; i < level.length(); i++) {
                seed = seed * 31 + level.charAt(i);
            }
        }
        seed ^= (long) width << 16;
        seed ^= height;
        return new Random(seed);
    }

    static void paintGroundDecor(Canvas canvas, int width, int height, Random rng, Paint p) {
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        for (int i = 0; i < 260; i++) {
            float x = rng.nextFloat() * width;
            float y = rng.nextFloat() * height;
            int typeChance = rng.nextInt(3);

            if (typeChance == 0) {
                p.setColor(0x18000000 | (0x2E7D32 & 0xFFFFFF));
                float h = rng.nextFloat() * 18 + 6;
                float skew = rng.nextFloat() * 4 - 2;
                canvas.save();
                canvas.translate(x, y);
                canvas.drawLine(0, 0, skew, -h, p);
                canvas.drawLine(0, 0, skew + 3, -h + 2, p);
                canvas.restore();
            } else if (typeChance == 1) {
                p.setColor(0x1A000000 | (0x1B5E20 & 0xFFFFFF));
                float r = rng.nextFloat() * 25 + 12;
                canvas.drawCircle(x, y, r, p);
            } else {
                p.setColor(0x12000000 | (0x7D6B5D & 0xFFFFFF));
                float rw = rng.nextFloat() * 6 + 3;
                float rh = rng.nextFloat() * 4 + 2;
                canvas.drawOval(x - rw, y - rh, x + rw, y + rh, p);
            }
        }
    }

    static void drawVignette(Canvas canvas, int width, int height, Paint p) {
        RadialGradient vignette = new RadialGradient(width / 2f, height / 2f, Math.max(width, height) * 0.95f,
                new int[]{0x00000000, 0x1E000000, 0x7A000000}, new float[]{0.0f, 0.5f, 1.0f}, Shader.TileMode.CLAMP);
        p.setShader(vignette);
        p.setStyle(Paint.Style.FILL);
        canvas.drawRect(0, 0, width, height, p);
        p.setShader(null);
    }

    /**
     * Physical play mat under junctions — carved board feel on the field.
     */
    static void drawBoardPlayMat(Canvas canvas, Circle[] circles, Paint matPaint, Paint shadowPaint) {
        if (circles == null || circles.length == 0) return;

        float minX = Float.MAX_VALUE, maxX = -Float.MAX_VALUE;
        float minY = Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        int count = 0;
        for (Circle c : circles) {
            if (c == null || c.getRadius() <= 0) continue;
            minX = Math.min(minX, c.getX()); maxX = Math.max(maxX, c.getX());
            minY = Math.min(minY, c.getY()); maxY = Math.max(maxY, c.getY());
            count++;
        }
        if (count == 0) return;

        float pad = 56f;
        RectF mat = new RectF(minX - pad, minY - pad - 24f, maxX + pad, maxY + pad + 16f);
        float cx = mat.centerX(), cy = mat.centerY();
        float radius = 38f;

        // Layered lower lip creates a visible front face, so the board reads as
        // a solid raised slab rather than a flat painted rectangle.
        shadowPaint.setStyle(Paint.Style.FILL);
        shadowPaint.setColor(0x66000000);
        canvas.drawRoundRect(mat.left + 8, mat.top + 18, mat.right + 8, mat.bottom + 18, radius, radius, shadowPaint);
        matPaint.setStyle(Paint.Style.FILL);
        matPaint.setShader(new LinearGradient(cx, mat.top, cx, mat.bottom + 18,
                new int[]{0xFF3D2924, 0xFF2E1D19, 0xFF17100E}, null, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(mat.left + 2, mat.top + 7, mat.right + 2, mat.bottom + 15, radius, radius, matPaint);

        // Warm bronze bevel catches the overhead light around the playable inset.
        RectF rim = new RectF(mat.left, mat.top, mat.right, mat.bottom + 7);
        matPaint.setShader(new LinearGradient(mat.left, mat.top, mat.right, mat.bottom,
                new int[]{0xFFD0A26C, 0xFF765039, 0xFF3A2921}, null, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(rim, radius, radius, matPaint);

        RectF inset = new RectF(mat.left + 8, mat.top + 8, mat.right - 8, mat.bottom - 2);
        matPaint.setShader(new LinearGradient(cx, inset.top, cx, inset.bottom,
                new int[]{0xFF755541, 0xFF5A4032, 0xFF463126}, null, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(inset, radius - 8, radius - 8, matPaint);

        // Fine inset keyline and top-edge specular strip sell the bevel without
        // adding distracting decoration behind the pieces and paths.
        matPaint.setShader(null);
        matPaint.setStyle(Paint.Style.STROKE);
        matPaint.setStrokeWidth(2f);
        matPaint.setColor(0x77E7C89D);
        canvas.drawRoundRect(inset, radius - 8, radius - 8, matPaint);
        matPaint.setStyle(Paint.Style.STROKE);
        matPaint.setStrokeWidth(3f);
        matPaint.setColor(0x66FFF0D8);
        canvas.drawLine(mat.left + radius, mat.top + 4, mat.right - radius, mat.top + 4, matPaint);
        matPaint.setShader(null);
        matPaint.setStyle(Paint.Style.FILL);
    }

    /** Alpha for pieces on the inactive side during turn handoff. */
    static int inactivePieceAlpha(boolean sideActive, boolean highlighted) {
        if (highlighted) return 255;
        return sideActive ? 255 : 168;
    }
}
