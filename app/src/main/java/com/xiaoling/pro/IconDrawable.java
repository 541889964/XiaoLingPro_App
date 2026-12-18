package com.xiaoling.pro;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * 全部图标用 Canvas 现画，不依赖任何图片资源，也不使用 emoji。
 * 统一 24x24 网格、圆头线条，风格是细线 HUD。
 */
public class IconDrawable extends Drawable {

    private final String name;
    private int color;
    private float stroke = 1.7f;
    private float strokeScale = 1f;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint f = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rf = new RectF();

    public IconDrawable(String name, int color) {
        this.name = name == null ? "dot" : name;
        this.color = color;
    }

    public IconDrawable stroke(float s) {
        this.strokeScale = s;
        return this;
    }

    public IconDrawable color(int c) {
        this.color = c;
        return this;
    }

    @Override
    public void draw(Canvas c) {
        Rect b = getBounds();
        float unit = Math.min(b.width(), b.height()) / 24f;
        int save = c.save();
        c.translate(b.left + (b.width() - 24 * unit) / 2f, b.top + (b.height() - 24 * unit) / 2f);
        c.scale(unit, unit);

        p.setColor(color);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(stroke * strokeScale);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setShader(null);

        f.setColor(color);
        f.setStyle(Paint.Style.FILL);
        f.setShader(null);

        drawIcon(c);
        c.restoreToCount(save);
    }

    private void drawIcon(Canvas c) {
        switch (name) {
            case "search":
                circle(c, 10.6f, 10.6f, 6.2f);
                line(c, 15.3f, 15.3f, 20f, 20f);
                break;
            case "close":
                line(c, 7f, 7f, 17f, 17f);
                line(c, 17f, 7f, 7f, 17f);
                break;
            case "play": {
                path.reset();
                path.moveTo(9f, 5.8f);
                path.lineTo(18.6f, 12f);
                path.lineTo(9f, 18.2f);
                path.close();
                c.drawPath(path, f);
                break;
            }
            case "pause":
                p.setStrokeWidth(2.6f * strokeScale);
                line(c, 9f, 6.6f, 9f, 17.4f);
                line(c, 15f, 6.6f, 15f, 17.4f);
                break;
            case "next": {
                path.reset();
                path.moveTo(6.4f, 6.2f);
                path.lineTo(14f, 12f);
                path.lineTo(6.4f, 17.8f);
                path.close();
                c.drawPath(path, f);
                p.setStrokeWidth(2.2f * strokeScale);
                line(c, 17.4f, 6.4f, 17.4f, 17.6f);
                break;
            }
            case "prev": {
                path.reset();
                path.moveTo(17.6f, 6.2f);
                path.lineTo(10f, 12f);
                path.lineTo(17.6f, 17.8f);
                path.close();
                c.drawPath(path, f);
                p.setStrokeWidth(2.2f * strokeScale);
                line(c, 6.6f, 6.4f, 6.6f, 17.6f);
                break;
            }
            case "home":
                path.reset();
                path.moveTo(4f, 11.2f);
                path.lineTo(12f, 4.2f);
                path.lineTo(20f, 11.2f);
                c.drawPath(path, p);
                rf.set(6.2f, 11f, 17.8f, 20.2f);
                c.drawRoundRect(rf, 2.2f, 2.2f, p);
                break;
            case "heart":
                path.reset();
                path.moveTo(12f, 20.4f);
                path.cubicTo(4.2f, 15.2f, 3.2f, 11.6f, 4.6f, 8.6f);
                path.cubicTo(6.2f, 5.2f, 10.4f, 5.4f, 12f, 8.6f);
                path.cubicTo(13.6f, 5.4f, 17.8f, 5.2f, 19.4f, 8.6f);
                path.cubicTo(20.8f, 11.6f, 19.8f, 15.2f, 12f, 20.4f);
                path.close();
                c.drawPath(path, p);
                break;
            case "user":
                circle(c, 12f, 8.4f, 3.6f);
                path.reset();
                path.moveTo(4.8f, 20f);
                path.cubicTo(5.6f, 15.6f, 8.4f, 13.6f, 12f, 13.6f);
                path.cubicTo(15.6f, 13.6f, 18.4f, 15.6f, 19.2f, 20f);
                c.drawPath(path, p);
                break;
            case "download":
                line(c, 12f, 4.2f, 12f, 14.8f);
                path.reset();
                path.moveTo(7.6f, 10.6f);
                path.lineTo(12f, 15f);
                path.lineTo(16.4f, 10.6f);
                c.drawPath(path, p);
                line(c, 5f, 19.4f, 19f, 19.4f);
                break;
            case "share":
                line(c, 8.2f, 11f, 15.8f, 6.6f);
                line(c, 8.2f, 13f, 15.8f, 17.4f);
                circle(c, 18f, 5.4f, 2.3f);
                circle(c, 6f, 12f, 2.3f);
                circle(c, 18f, 18.6f, 2.3f);
                break;
            case "more":
                dot(c, 12f, 5.6f, 1.3f);
                dot(c, 12f, 12f, 1.3f);
                dot(c, 12f, 18.4f, 1.3f);
                break;
            case "video":
                rf.set(2.8f, 6f, 21.2f, 18f);
                c.drawRoundRect(rf, 3.2f, 3.2f, p);
                path.reset();
                path.moveTo(10f, 9.2f);
                path.lineTo(15.4f, 12f);
                path.lineTo(10f, 14.8f);
                path.close();
                c.drawPath(path, f);
                break;
            case "music":
                circle(c, 8f, 17f, 2.5f);
                line(c, 10.5f, 17f, 10.5f, 6.2f);
                line(c, 10.5f, 6.2f, 18f, 8f);
                line(c, 18f, 8f, 18f, 15f);
                circle(c, 15.5f, 15f, 2.5f);
                break;
            case "album":
                circle(c, 12f, 12f, 8.2f);
                circle(c, 12f, 12f, 2.4f);
                break;
            case "settings":
                circle(c, 12f, 12f, 3f);
                for (int i = 0; i < 8; i++) {
                    double a = Math.PI * i / 4;
                    float x1 = (float) (12 + Math.cos(a) * 5.6);
                    float y1 = (float) (12 + Math.sin(a) * 5.6);
                    float x2 = (float) (12 + Math.cos(a) * 8f);
                    float y2 = (float) (12 + Math.sin(a) * 8f);
                    line(c, x1, y1, x2, y2);
                }
                break;
            case "loop":
                path.reset();
                rf.set(4f, 7f, 20f, 17f);
                path.addRoundRect(rf, 5f, 5f, Path.Direction.CW);
                c.drawPath(path, p);
                path.reset();
                path.moveTo(16f, 4.6f);
                path.lineTo(18.6f, 7f);
                path.lineTo(16f, 9.4f);
                c.drawPath(path, p);
                break;
            case "one":
                circle(c, 12f, 12f, 8.2f);
                line(c, 12f, 8.4f, 12f, 15.6f);
                line(c, 10.2f, 10f, 12f, 8.4f);
                break;
            case "shuffle":
                path.reset();
                path.moveTo(3.6f, 7f);
                path.cubicTo(8f, 7f, 9f, 17f, 13.4f, 17f);
                path.lineTo(18f, 17f);
                c.drawPath(path, p);
                path.reset();
                path.moveTo(3.6f, 17f);
                path.cubicTo(8f, 17f, 9f, 7f, 13.4f, 7f);
                path.lineTo(18f, 7f);
                c.drawPath(path, p);
                path.reset();
                path.moveTo(15.4f, 4.6f);
                path.lineTo(18.2f, 7f);
                path.lineTo(15.4f, 9.4f);
                c.drawPath(path, p);
                path.reset();
                path.moveTo(15.4f, 14.6f);
                path.lineTo(18.2f, 17f);
                path.lineTo(15.4f, 19.4f);
                c.drawPath(path, p);
                break;
            case "timer":
                circle(c, 12f, 13.4f, 7.2f);
                line(c, 12f, 13.4f, 12f, 9.4f);
                line(c, 9.4f, 3.2f, 14.6f, 3.2f);
                line(c, 12f, 3.2f, 12f, 6.2f);
                break;
            case "speed":
                circle(c, 12f, 12f, 7.6f);
                line(c, 12f, 12f, 16.2f, 9f);
                dot(c, 12f, 12f, 1f);
                break;
            case "trash":
                line(c, 4.4f, 7f, 19.6f, 7f);
                rf.set(6.6f, 7f, 17.4f, 20f);
                c.drawRoundRect(rf, 2.4f, 2.4f, p);
                line(c, 9.6f, 4.4f, 14.4f, 4.4f);
                line(c, 10.4f, 10.4f, 10.4f, 16.6f);
                line(c, 13.6f, 10.4f, 13.6f, 16.6f);
                break;
            case "check":
                path.reset();
                path.moveTo(4.6f, 12.6f);
                path.lineTo(9.6f, 17.4f);
                path.lineTo(19.4f, 6.6f);
                c.drawPath(path, p);
                break;
            case "minus":
                line(c, 4.8f, 12f, 19.2f, 12f);
                break;
            case "plus":
                line(c, 12f, 4.8f, 12f, 19.2f);
                line(c, 4.8f, 12f, 19.2f, 12f);
                break;
            case "star": {
                path.reset();
                for (int i = 0; i < 10; i++) {
                    double a = -Math.PI / 2 + Math.PI * i / 5;
                    float r = (i % 2 == 0) ? 8.4f : 3.9f;
                    float x = (float) (12 + Math.cos(a) * r);
                    float y = (float) (12.4 + Math.sin(a) * r);
                    if (i == 0) path.moveTo(x, y);
                    else path.lineTo(x, y);
                }
                path.close();
                c.drawPath(path, p);
                break;
            }
            case "back":
                path.reset();
                path.moveTo(14.6f, 5.4f);
                path.lineTo(8f, 12f);
                path.lineTo(14.6f, 18.6f);
                c.drawPath(path, p);
                break;
            case "bolt": {
                path.reset();
                path.moveTo(13.4f, 2.8f);
                path.lineTo(6f, 13.6f);
                path.lineTo(11.2f, 13.6f);
                path.lineTo(10.4f, 21.2f);
                path.lineTo(18f, 10.4f);
                path.lineTo(12.8f, 10.4f);
                path.close();
                c.drawPath(path, f);
                break;
            }
            case "clock":
                circle(c, 12f, 12f, 8.2f);
                line(c, 12f, 7.4f, 12f, 12.6f);
                line(c, 12f, 12.6f, 15.6f, 14.4f);
                break;
            case "moon":
                path.reset();
                path.moveTo(15.6f, 3.6f);
                path.cubicTo(8.6f, 5.2f, 7.4f, 15.4f, 14.4f, 19.4f);
                path.cubicTo(7.6f, 20.6f, 3.2f, 14.6f, 5.2f, 9.2f);
                path.cubicTo(6.6f, 5.4f, 11f, 3f, 15.6f, 3.6f);
                path.close();
                c.drawPath(path, p);
                break;
            case "spark":
                line(c, 12f, 3f, 12f, 21f);
                line(c, 3f, 12f, 21f, 12f);
                line(c, 6.2f, 6.2f, 17.8f, 17.8f);
                line(c, 17.8f, 6.2f, 6.2f, 17.8f);
                break;
            case "link":
                path.reset();
                rf.set(3.6f, 8.4f, 12.4f, 15.6f);
                path.addRoundRect(rf, 3.6f, 3.6f, Path.Direction.CW);
                rf.set(11.6f, 8.4f, 20.4f, 15.6f);
                path.addRoundRect(rf, 3.6f, 3.6f, Path.Direction.CW);
                c.drawPath(path, p);
                break;
            case "list":
                dot(c, 5.4f, 7f, 1.2f);
                dot(c, 5.4f, 12f, 1.2f);
                dot(c, 5.4f, 17f, 1.2f);
                line(c, 9.4f, 7f, 19.4f, 7f);
                line(c, 9.4f, 12f, 19.4f, 12f);
                line(c, 9.4f, 17f, 19.4f, 17f);
                break;
            case "grid":
                rf.set(4f, 4f, 10.4f, 10.4f);
                c.drawRoundRect(rf, 2f, 2f, p);
                rf.set(13.6f, 4f, 20f, 10.4f);
                c.drawRoundRect(rf, 2f, 2f, p);
                rf.set(4f, 13.6f, 10.4f, 20f);
                c.drawRoundRect(rf, 2f, 2f, p);
                rf.set(13.6f, 13.6f, 20f, 20f);
                c.drawRoundRect(rf, 2f, 2f, p);
                break;
            case "camera":
                rf.set(3f, 7.4f, 21f, 19f);
                c.drawRoundRect(rf, 3f, 3f, p);
                circle(c, 12f, 13.2f, 3.6f);
                line(c, 9f, 7.4f, 10.2f, 4.8f);
                line(c, 10.2f, 4.8f, 13.8f, 4.8f);
                line(c, 13.8f, 4.8f, 15f, 7.4f);
                break;
            case "edit":
                path.reset();
                path.moveTo(5.4f, 18.6f);
                path.lineTo(6.4f, 14.4f);
                path.lineTo(15.6f, 5.2f);
                path.lineTo(18.8f, 8.4f);
                path.lineTo(9.6f, 17.6f);
                path.close();
                c.drawPath(path, p);
                line(c, 13.4f, 7.4f, 16.6f, 10.6f);
                break;
            case "folder":
                path.reset();
                path.moveTo(3.4f, 7.4f);
                path.lineTo(9.6f, 7.4f);
                path.lineTo(11.4f, 9.6f);
                path.lineTo(20.6f, 9.6f);
                path.lineTo(20.6f, 19.2f);
                path.lineTo(3.4f, 19.2f);
                path.close();
                c.drawPath(path, p);
                break;
            case "mic":
                rf.set(9f, 3.4f, 15f, 13.4f);
                c.drawRoundRect(rf, 3f, 3f, p);
                path.reset();
                path.moveTo(5.8f, 11.4f);
                path.cubicTo(5.8f, 17.4f, 18.2f, 17.4f, 18.2f, 11.4f);
                c.drawPath(path, p);
                line(c, 12f, 17.2f, 12f, 20.4f);
                break;
            case "volume":
                path.reset();
                path.moveTo(4f, 9.6f);
                path.lineTo(7.2f, 9.6f);
                path.lineTo(11.2f, 6.2f);
                path.lineTo(11.2f, 17.8f);
                path.lineTo(7.2f, 14.4f);
                path.lineTo(4f, 14.4f);
                path.close();
                c.drawPath(path, p);
                path.reset();
                path.moveTo(14.2f, 9.4f);
                path.cubicTo(15.8f, 10.9f, 15.8f, 13.1f, 14.2f, 14.6f);
                c.drawPath(path, p);
                path.reset();
                path.moveTo(16.8f, 7.2f);
                path.cubicTo(19.7f, 10f, 19.7f, 14f, 16.8f, 16.8f);
                c.drawPath(path, p);
                break;
            case "wave":
                path.reset();
                path.moveTo(3f, 14f);
                path.cubicTo(6f, 6f, 8f, 20f, 11f, 12f);
                path.cubicTo(13f, 7f, 15f, 18f, 17.4f, 12.6f);
                path.cubicTo(19f, 9f, 20.4f, 12f, 21f, 11f);
                c.drawPath(path, p);
                break;
            case "layers":
                path.reset();
                path.moveTo(12f, 3.6f);
                path.lineTo(20.4f, 8f);
                path.lineTo(12f, 12.4f);
                path.lineTo(3.6f, 8f);
                path.close();
                c.drawPath(path, p);
                path.reset();
                path.moveTo(3.6f, 12.6f);
                path.lineTo(12f, 17f);
                path.lineTo(20.4f, 12.6f);
                c.drawPath(path, p);
                path.reset();
                path.moveTo(3.6f, 16.6f);
                path.lineTo(12f, 21f);
                path.lineTo(20.4f, 16.6f);
                c.drawPath(path, p);
                break;
            case "lock":
                rf.set(5.6f, 10.6f, 18.4f, 20.4f);
                c.drawRoundRect(rf, 3f, 3f, p);
                rf.set(8.2f, 5.4f, 15.8f, 12.6f);
                c.drawArc(rf, 180f, 180f, false, p);
                dot(c, 12f, 15.4f, 1.2f);
                break;
            case "unlock":
                rf.set(5.6f, 10.6f, 18.4f, 20.4f);
                c.drawRoundRect(rf, 3f, 3f, p);
                rf.set(8.2f, 5.4f, 15.8f, 12.6f);
                c.drawArc(rf, 180f, 110f, false, p);
                dot(c, 12f, 15.4f, 1.2f);
                break;
            case "dot":
            default:
                dot(c, 12f, 12f, 1.6f);
                break;
        }
    }

    private void line(Canvas c, float x1, float y1, float x2, float y2) {
        c.drawLine(x1, y1, x2, y2, p);
    }

    private void circle(Canvas c, float cx, float cy, float r) {
        c.drawCircle(cx, cy, r, p);
    }

    private void dot(Canvas c, float cx, float cy, float r) {
        c.drawCircle(cx, cy, r, f);
    }

    /** 渐变描边的图标（用于高亮按钮） */
    public IconDrawable gradient(int c1, int c2) {
        Shader sh = new LinearGradient(4f, 4f, 20f, 20f, c1, c2, Shader.TileMode.CLAMP);
        this.gradientShader = sh;
        return this;
    }

    private Shader gradientShader;

    @Override
    public void setAlpha(int alpha) {
        color = (color & 0x00FFFFFF) | ((alpha & 0xFF) << 24);
    }

    @Override
    public void setColorFilter(ColorFilter cf) {
        p.setColorFilter(cf);
        f.setColorFilter(cf);
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}