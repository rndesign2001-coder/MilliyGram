/*
 * MilliyGram — norasmiy Telegram klienti.
 * GNU GPL v2 yoki keyingi versiya asosida tarqatiladi.
 */

package org.telegram.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MgConfig;
import org.telegram.messenger.MgLang;
import org.telegram.ui.ActionBar.Theme;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.Random;

/**
 * Chat looks of MilliyGram: the shape of message bubbles ("Varaq ko'rinishi"), the sent / read marks
 * ("Belgilar uslubi") and an effect over the chat ("Orqa fon effekti"). Each is chosen on a preview screen
 * ({@link MgStylePickerActivity}).
 */
public final class MgChatStyle {

    private MgChatStyle() {
    }

    private static float dp(float v) {
        return AndroidUtilities.dpf2(v);
    }

    // =================================================================== bubble shape

    public static final int SHAPE_TELEGRAM = 0;
    public static final int SHAPE_PILL = 1;
    public static final int SHAPE_SQUARE = 2;
    public static final int SHAPE_NO_TAIL = 3;
    public static final int SHAPE_CLASSIC = 4;
    public static final int SHAPE_NOTEPAD = 5;
    public static final int SHAPE_DOUBLE_LINE = 6;
    public static final int SHAPE_EDGE = 7;
    public static final int SHAPE_FRAME = 8;
    public static final int SHAPE_SIDE_LINE = 9;
    public static final int SHAPE_LEAF = 10;
    public static final int SHAPE_THOUGHT = 11;
    public static final int SHAPE_HEART = 12;
    public static final int SHAPE_CRYSTAL = 13;
    public static final int SHAPE_WAVE = 14;
    public static final int SHAPE_GLASS = 15;
    public static final int SHAPE_COUNT = 16;

    /** Read on every bubble draw, so kept in a field. */
    public static volatile int shape = clamp(MgConfig.getInt("mg_bubble_shape", SHAPE_TELEGRAM), SHAPE_COUNT);

    private static int clamp(int v, int count) {
        return v < 0 || v >= count ? 0 : v;
    }

    public static String[] shapeNames() {
        return new String[]{
                MgLang.t("Telegram"), MgLang.t("Kapsula"), MgLang.t("Burchakli"), MgLang.t("Dumsiz"),
                MgLang.t("Klassik"), MgLang.t("Bloknot"), MgLang.t("Ikki chiziq"), MgLang.t("Nurli hoshiya"),
                MgLang.t("Ramka"), MgLang.t("Yon chiziq"), MgLang.t("Barg"), MgLang.t("O'y pufagi"),
                MgLang.t("Yurakcha"), MgLang.t("Olmos"), MgLang.t("To'lqin"), MgLang.t("Shisha")
        };
    }

    public static String shapeName() {
        return shapeNames()[shape];
    }

    public static void setShape(int value) {
        value = clamp(value, SHAPE_COUNT);
        MgConfig.setInt("mg_bubble_shape", value);
        shape = value;
    }

    private static final float[] radii = new float[8];

    /** Rounded rectangle with its own radius at each corner (top-left, top-right, bottom-right, bottom-left). */
    private static void roundRect(Path path, RectF r, float tl, float tr, float br, float bl) {
        float max = Math.min(r.width(), r.height()) / 2f;
        radii[0] = radii[1] = Math.min(tl, max);
        radii[2] = radii[3] = Math.min(tr, max);
        radii[4] = radii[5] = Math.min(br, max);
        radii[6] = radii[7] = Math.min(bl, max);
        path.addRoundRect(r, radii, Path.Direction.CW);
    }

    /** Corners named by side: "side" is where the tail is (right for outgoing, left for incoming). */
    private static void sideRoundRect(Path path, RectF r, boolean out, float sideTop, float sideBottom, float farTop, float farBottom) {
        if (out) {
            roundRect(path, r, farTop, sideTop, sideBottom, farBottom);
        } else {
            roundRect(path, r, sideTop, farTop, farBottom, sideBottom);
        }
    }

    private static void chamfer(Path path, RectF r, float c) {
        c = Math.min(c, Math.min(r.width(), r.height()) / 3f);
        path.moveTo(r.left + c, r.top);
        path.lineTo(r.right - c, r.top);
        path.lineTo(r.right, r.top + c);
        path.lineTo(r.right, r.bottom - c);
        path.lineTo(r.right - c, r.bottom);
        path.lineTo(r.left + c, r.bottom);
        path.lineTo(r.left, r.bottom - c);
        path.lineTo(r.left, r.top + c);
        path.close();
    }

    private static void heart(Path path, float cx, float cy, float s) {
        path.moveTo(cx, cy + s);
        path.cubicTo(cx - s * 1.6f, cy - s * 0.1f, cx - s * 0.7f, cy - s * 1.3f, cx, cy - s * 0.45f);
        path.cubicTo(cx + s * 0.7f, cy - s * 1.3f, cx + s * 1.6f, cy - s * 0.1f, cx, cy + s);
        path.close();
    }

    /**
     * The outline of a bubble. [body] is the bubble without its tail; the tail (if any) goes in the 8dp strip
     * outside [body] on the side of the sender. [rad] is Telegram's own corner radius setting.
     */
    public static void buildPath(Path path, RectF body, boolean out, boolean topNear, boolean bottomNear, boolean tail, int style, float rad) {
        path.rewind();
        path.setFillType(Path.FillType.WINDING);
        final float near = Math.min(dp(6), rad);
        final float side = out ? body.right : body.left;
        final float dir = out ? 1 : -1;
        final float h = body.height();
        switch (style) {
            case SHAPE_PILL: {
                float r = Math.min(h / 2f, dp(22));
                sideRoundRect(path, body, out, topNear ? dp(6) : r, bottomNear ? dp(6) : r, r, r);
                break;
            }
            case SHAPE_SQUARE: {
                float r = dp(4);
                sideRoundRect(path, body, out, topNear ? dp(2) : r, tail ? 0 : bottomNear ? dp(2) : r, r, r);
                if (tail) {
                    path.moveTo(side, body.bottom - dp(9));
                    path.lineTo(side + dir * dp(7), body.bottom);
                    path.lineTo(side, body.bottom);
                    path.close();
                }
                break;
            }
            case SHAPE_NO_TAIL:
                sideRoundRect(path, body, out, topNear ? near : rad, bottomNear ? near : rad, rad, rad);
                break;
            case SHAPE_CLASSIC: {
                float r = dp(7);
                sideRoundRect(path, body, out, topNear ? dp(3) : r, bottomNear ? dp(3) : r, r, r);
                if (tail) {
                    float y = body.bottom - Math.min(dp(11), h / 2f);
                    path.moveTo(side, y - dp(5));
                    path.lineTo(side + dir * dp(6), y);
                    path.lineTo(side, y + dp(5));
                    path.close();
                }
                break;
            }
            case SHAPE_NOTEPAD: {
                float c = Math.min(dp(9), h / 3f);
                if (out) {
                    path.moveTo(body.left, body.top);
                    path.lineTo(body.right, body.top);
                    path.lineTo(body.right, body.bottom);
                    path.lineTo(body.left + c, body.bottom);
                    path.lineTo(body.left, body.bottom - c);
                } else {
                    path.moveTo(body.right, body.top);
                    path.lineTo(body.left, body.top);
                    path.lineTo(body.left, body.bottom);
                    path.lineTo(body.right - c, body.bottom);
                    path.lineTo(body.right, body.bottom - c);
                }
                path.close();
                // punched holes along the binding edge
                path.setFillType(Path.FillType.EVEN_ODD);
                float x = side - dir * dp(5.5f);
                for (float y = body.top + dp(8); y < body.bottom - dp(5); y += dp(10)) {
                    path.addCircle(x, y, dp(2), Path.Direction.CW);
                }
                break;
            }
            case SHAPE_DOUBLE_LINE: {
                float r = Math.min(h / 2f, dp(20));
                sideRoundRect(path, body, out, topNear ? dp(8) : r, bottomNear ? dp(8) : r, r, r);
                break;
            }
            case SHAPE_EDGE:
                sideRoundRect(path, body, out, topNear ? near : rad, bottomNear ? near : rad, rad, rad);
                break;
            case SHAPE_FRAME:
                chamfer(path, body, dp(6));
                break;
            case SHAPE_SIDE_LINE:
                sideRoundRect(path, body, out, dp(2), dp(2), dp(8), dp(8));
                break;
            case SHAPE_LEAF: {
                float big = Math.min(h / 2f, dp(20)), small = dp(3);
                if (out) {
                    roundRect(path, body, big, small, big, small);
                } else {
                    roundRect(path, body, small, big, small, big);
                }
                break;
            }
            case SHAPE_THOUGHT: {
                float r = Math.min(h / 2f, dp(20));
                sideRoundRect(path, body, out, topNear ? dp(8) : r, bottomNear ? dp(8) : r, r, r);
                if (tail) {
                    path.addCircle(side + dir * dp(2.6f), body.bottom - dp(2.8f), dp(2.6f), Path.Direction.CW);
                    path.addCircle(side + dir * dp(6.2f), body.bottom + dp(0.2f), dp(1.5f), Path.Direction.CW);
                }
                break;
            }
            case SHAPE_HEART: {
                float r = Math.min(rad, dp(16));
                sideRoundRect(path, body, out, topNear ? near : r, bottomNear ? near : tail ? dp(5) : r, r, r);
                if (tail) {
                    heart(path, side + dir * dp(4.2f), body.bottom - dp(3.6f), dp(3.4f));
                }
                break;
            }
            case SHAPE_CRYSTAL:
                chamfer(path, body, dp(9));
                break;
            case SHAPE_WAVE: {
                float r = Math.min(dp(12), h / 3f);
                float amp = dp(2.2f);
                float bottom = body.bottom - amp;
                path.moveTo(body.left, bottom);
                path.lineTo(body.left, body.top + r);
                path.quadTo(body.left, body.top, body.left + r, body.top);
                path.lineTo(body.right - r, body.top);
                path.quadTo(body.right, body.top, body.right, body.top + r);
                path.lineTo(body.right, bottom);
                int waves = Math.max(2, Math.round(body.width() / dp(14)));
                float step = body.width() / waves;
                for (int i = 0; i < waves; i++) {
                    float x0 = body.right - step * i;
                    path.quadTo(x0 - step / 2f, (i % 2 == 0) ? body.bottom + amp * 0.6f : bottom - amp * 1.4f, x0 - step, bottom);
                }
                path.close();
                break;
            }
            case SHAPE_GLASS: {
                float r = Math.min(h / 2f, dp(18));
                sideRoundRect(path, body, out, topNear ? dp(7) : r, bottomNear ? dp(7) : r, r, r);
                break;
            }
            default:
                sideRoundRect(path, body, out, topNear ? near : rad, bottomNear ? near : rad, rad, rad);
        }
    }

    private static final Paint decoPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final Paint shadowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private static final RectF tmpRect = new RectF();
    private static final Path tmpPath = new Path();
    private static final Matrix glossMatrix = new Matrix();
    private static LinearGradient glossShader;

    /** A line color that stands out on a bubble of [base] color. */
    private static int contrast(int base, int darkAlpha, int lightAlpha) {
        return AndroidUtilities.computePerceivedBrightness(base) > 0.6f ? (darkAlpha << 24) : ((lightAlpha << 24) | 0xffffff);
    }

    /** A stronger shade of the bubble color for rings and bars: lighter on dark bubbles, darker on light ones. */
    private static int accent(int base) {
        boolean light = AndroidUtilities.computePerceivedBrightness(base) > 0.6f;
        return androidx.core.graphics.ColorUtils.blendARGB(base | 0xff000000, light ? 0xff000000 : 0xffffffff, light ? 0.35f : 0.55f);
    }

    public static void drawShadow(Canvas canvas, Path path, int shadowColor) {
        shadowPaint.setColor(shadowColor);
        canvas.save();
        canvas.translate(0, dp(1));
        canvas.drawPath(path, shadowPaint);
        canvas.restore();
    }

    /** Fills the bubble [path] with [p] (its color or gradient) and adds the style's decoration. */
    public static void drawBubble(Canvas canvas, Path path, RectF body, Paint p, int base, boolean out, boolean tail, int style) {
        final int alpha = p.getAlpha();
        final float side = out ? body.right : body.left;
        final float dir = out ? 1 : -1;
        switch (style) {
            case SHAPE_NOTEPAD: {
                canvas.drawPath(path, p);
                // the folded corner
                float c = Math.min(dp(9), body.height() / 3f);
                float x = out ? body.left : body.right;
                float d = out ? c : -c;
                tmpPath.rewind();
                tmpPath.moveTo(x, body.bottom - c);
                tmpPath.lineTo(x + d, body.bottom - c);
                tmpPath.lineTo(x + d, body.bottom);
                tmpPath.close();
                decoPaint.setStyle(Paint.Style.FILL);
                decoPaint.setColor(0x33000000);
                decoPaint.setAlpha(0x33 * alpha / 255);
                canvas.drawPath(tmpPath, decoPaint);
                // the margin line
                decoPaint.setColor(contrast(base, 0x30, 0x55));
                decoPaint.setAlpha(decoPaint.getAlpha() * alpha / 255);
                float mx = side - dir * dp(10);
                canvas.drawRect(Math.min(mx, mx + dp(1)), body.top, Math.max(mx, mx + dp(1)), body.bottom, decoPaint);
                break;
            }
            case SHAPE_DOUBLE_LINE: {
                canvas.drawPath(path, p);
                decoPaint.setStyle(Paint.Style.STROKE);
                decoPaint.setStrokeWidth(dp(1));
                decoPaint.setColor(contrast(base, 0x40, 0x88));
                decoPaint.setAlpha(decoPaint.getAlpha() * alpha / 255);
                float inset = dp(3);
                tmpRect.set(body.left + inset, body.top + inset, body.right - inset, body.bottom - inset);
                float r = Math.max(0, Math.min(body.height() / 2f, dp(20)) - inset);
                canvas.drawRoundRect(tmpRect, r, r, decoPaint);
                decoPaint.setStyle(Paint.Style.FILL);
                break;
            }
            case SHAPE_EDGE: {
                // Solid bubble (the text colors are made for it) with a bright ring and a soft glow around it.
                canvas.drawPath(path, p);
                int ring = accent(base);
                decoPaint.setStyle(Paint.Style.STROKE);
                decoPaint.setStrokeWidth(dp(4));
                decoPaint.setColor(ring);
                decoPaint.setAlpha(60 * alpha / 255);
                canvas.drawPath(path, decoPaint);
                decoPaint.setStrokeWidth(dp(1.6f));
                decoPaint.setColor(ring);
                decoPaint.setAlpha(alpha);
                canvas.drawPath(path, decoPaint);
                decoPaint.setStyle(Paint.Style.FILL);
                break;
            }
            case SHAPE_FRAME: {
                canvas.drawPath(path, p);
                decoPaint.setStyle(Paint.Style.STROKE);
                decoPaint.setStrokeWidth(dp(1.2f));
                decoPaint.setColor(contrast(base, 0x48, 0x99));
                decoPaint.setAlpha(decoPaint.getAlpha() * alpha / 255);
                float inset = dp(3);
                tmpRect.set(body.left + inset, body.top + inset, body.right - inset, body.bottom - inset);
                tmpPath.rewind();
                chamfer(tmpPath, tmpRect, dp(4));
                canvas.drawPath(tmpPath, decoPaint);
                decoPaint.setStyle(Paint.Style.FILL);
                break;
            }
            case SHAPE_SIDE_LINE: {
                canvas.drawPath(path, p);
                float w = dp(3.5f), in = dp(4), v = Math.min(dp(5), body.height() / 4f);
                tmpRect.set(out ? body.right - in - w : body.left + in, body.top + v, out ? body.right - in : body.left + in + w, body.bottom - v);
                decoPaint.setStyle(Paint.Style.FILL);
                decoPaint.setColor(accent(base));
                decoPaint.setAlpha(alpha);
                canvas.drawRoundRect(tmpRect, w / 2f, w / 2f, decoPaint);
                break;
            }
            case SHAPE_GLASS: {
                canvas.drawPath(path, p);
                if (glossShader == null) {
                    glossShader = new LinearGradient(0, 0, 0, 1, 0x66ffffff, 0x00ffffff, Shader.TileMode.CLAMP);
                }
                // The shine is a band along the top, the same on one line and on ten.
                float band = Math.min(body.height() * 0.5f, dp(20));
                glossMatrix.reset();
                glossMatrix.setScale(1, band);
                glossMatrix.postTranslate(0, body.top);
                glossShader.setLocalMatrix(glossMatrix);
                decoPaint.setStyle(Paint.Style.FILL);
                decoPaint.setColor(0xffffffff);
                decoPaint.setAlpha(alpha);
                decoPaint.setShader(glossShader);
                canvas.save();
                canvas.clipPath(path);
                tmpRect.set(body.left, body.top, body.right, body.top + band);
                canvas.drawRect(tmpRect, decoPaint);
                // a thin bright rim
                decoPaint.setShader(null);
                decoPaint.setStyle(Paint.Style.STROKE);
                decoPaint.setStrokeWidth(dp(1));
                decoPaint.setColor(0x40ffffff);
                decoPaint.setAlpha(0x40 * alpha / 255);
                canvas.drawPath(path, decoPaint);
                decoPaint.setStyle(Paint.Style.FILL);
                canvas.restore();
                decoPaint.setShader(null);
                break;
            }
            default:
                canvas.drawPath(path, p);
        }
    }

    // =================================================================== sent / read marks

    public static final int CHECK_TELEGRAM = 0;
    public static final int CHECK_DOTS = 1;
    public static final int CHECK_SQUARES = 2;
    public static final int CHECK_LINES = 3;
    public static final int CHECK_HEARTS = 4;
    public static final int CHECK_STARS = 5;
    public static final int CHECK_RINGS = 6;
    public static final int CHECK_FLOWERS = 7;
    public static final int CHECK_DIAMONDS = 8;
    public static final int CHECK_SPARKLES = 9;
    public static final int CHECK_BOLD = 10;
    public static final int CHECK_PAWS = 11;
    public static final int CHECK_CROWNS = 12;
    public static final int CHECK_ARROWS = 13;
    public static final int CHECK_DROPS = 14;
    public static final int CHECK_COUNT = 15;

    public static int checkStyle() {
        return clamp(MgConfig.getInt("mg_check_style", CHECK_TELEGRAM), CHECK_COUNT);
    }

    public static String[] checkNames() {
        return new String[]{
                MgLang.t("Telegram"), MgLang.t("Nuqtalar"), MgLang.t("Kubiklar"), MgLang.t("Chiziqlar"),
                MgLang.t("Yuraklar"), MgLang.t("Yulduzlar"), MgLang.t("Halqalar"), MgLang.t("Gullar"),
                MgLang.t("Olmoslar"), MgLang.t("Uchqunlar"), MgLang.t("Qalin belgi"), MgLang.t("Panjalar"),
                MgLang.t("Tojlar"), MgLang.t("Strelkalar"), MgLang.t("Tomchilar")
        };
    }

    public static String checkName() {
        return checkNames()[checkStyle()];
    }

    public static void setCheckStyle(int value) {
        MgConfig.setInt("mg_check_style", clamp(value, CHECK_COUNT));
        applyChecks();
    }

    private static final HashMap<String, Drawable> originals = new HashMap<>();

    /**
     * Puts the chosen marks into Theme's chat drawables (when Theme creates them and when the style changes).
     * Telegram draws one mark for "sent" and two (the first shifted left) for "read", so a style is one glyph.
     */
    public static void applyChecks() {
        try {
            final int style = checkStyle();
            Map<String, Drawable> map = Theme.getThemeDrawablesMap();
            Theme.chat_msgOutCheckDrawable = swap("out", Theme.chat_msgOutCheckDrawable, style, false, map, Theme.key_drawable_msgOutCheck);
            Theme.chat_msgOutCheckSelectedDrawable = swap("outSel", Theme.chat_msgOutCheckSelectedDrawable, style, false, map, Theme.key_drawable_msgOutCheckSelected);
            Theme.chat_msgOutCheckReadDrawable = swap("outRead", Theme.chat_msgOutCheckReadDrawable, style, true, map, Theme.key_drawable_msgOutCheckRead);
            Theme.chat_msgOutCheckReadSelectedDrawable = swap("outReadSel", Theme.chat_msgOutCheckReadSelectedDrawable, style, true, map, Theme.key_drawable_msgOutCheckReadSelected);
            Theme.chat_msgMediaCheckDrawable = swap("media", Theme.chat_msgMediaCheckDrawable, style, false, map, null);
            Theme.chat_msgStickerCheckDrawable = swap("sticker", Theme.chat_msgStickerCheckDrawable, style, false, map, Theme.key_drawable_msgStickerCheck);
            Theme.chat_msgOutHalfCheckDrawable = swap("outHalf", Theme.chat_msgOutHalfCheckDrawable, style, false, map, Theme.key_drawable_msgOutHalfCheck);
            Theme.chat_msgOutHalfCheckSelectedDrawable = swap("outHalfSel", Theme.chat_msgOutHalfCheckSelectedDrawable, style, false, map, Theme.key_drawable_msgOutHalfCheckSelected);
            Theme.chat_msgMediaHalfCheckDrawable = swap("mediaHalf", Theme.chat_msgMediaHalfCheckDrawable, style, false, map, null);
            Theme.chat_msgStickerHalfCheckDrawable = swap("stickerHalf", Theme.chat_msgStickerHalfCheckDrawable, style, false, map, Theme.key_drawable_msgStickerHalfCheck);
            // the chat list shows the same marks
            Theme.dialogs_checkDrawable = swap("dlg", Theme.dialogs_checkDrawable, style, false, null, null);
            Theme.dialogs_checkReadDrawable = swap("dlgRead", Theme.dialogs_checkReadDrawable, style, true, null, null);
            Theme.dialogs_halfCheckDrawable = swap("dlgHalf", Theme.dialogs_halfCheckDrawable, style, false, null, null);
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    private static Drawable swap(String key, Drawable current, int style, boolean first, Map<String, Drawable> map, String mapKey) {
        if (current == null) {
            return null;
        }
        Drawable original;
        if (current instanceof GlyphDrawable) {
            original = originals.get(key);
        } else {
            original = current;
            originals.put(key, current);
        }
        if (original == null) {
            return current;
        }
        Drawable result;
        if (style == CHECK_TELEGRAM) {
            if (current instanceof GlyphDrawable) {
                original.setColorFilter(current.getColorFilter());
            }
            result = original;
        } else {
            GlyphDrawable g = new GlyphDrawable(style, first, original.getIntrinsicWidth(), original.getIntrinsicHeight());
            g.setColorFilter(current.getColorFilter());
            result = g;
        }
        if (map != null && mapKey != null && map.get(mapKey) == current) {
            map.put(mapKey, result);
        }
        return result;
    }

    /** A mark of [style] for the preview screen; [first] is the left one of a "read" pair. */
    public static Drawable previewCheck(Context context, int style, boolean first) {
        if (style == CHECK_TELEGRAM) {
            Drawable d = context.getResources().getDrawable(first ? org.telegram.messenger.R.drawable.msg_check_s : org.telegram.messenger.R.drawable.msg_halfcheck).mutate();
            return d;
        }
        Drawable ref = context.getResources().getDrawable(org.telegram.messenger.R.drawable.msg_check_s);
        return new GlyphDrawable(style, first, ref.getIntrinsicWidth(), ref.getIntrinsicHeight());
    }

    /** One mark of a style, drawn in the size of Telegram's own mark, in the color Telegram gives it. */
    static class GlyphDrawable extends Drawable {
        private final int style;
        private final boolean first;
        private final int width;
        private final int height;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private final RectF rect = new RectF();
        private ColorFilter filter;

        GlyphDrawable(int style, boolean first, int width, int height) {
            this.style = style;
            this.first = first;
            this.width = width;
            this.height = height;
            paint.setColor(0xffffffff);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeJoin(Paint.Join.ROUND);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect b = getBounds();
            float s = dp(7.4f);
            // The right mark sits where Telegram's ends; the left one of a pair a little further out so they don't overlap.
            float cx = b.right - dp(4.2f) - (first ? dp(2.6f) : 0);
            float cy = b.exactCenterY();
            paint.setColorFilter(filter);
            paint.setStyle(Paint.Style.FILL);
            path.rewind();
            switch (style) {
                case CHECK_DOTS:
                    canvas.drawCircle(cx, cy, s * 0.3f, paint);
                    break;
                case CHECK_SQUARES: {
                    float h = s * 0.28f;
                    rect.set(cx - h, cy - h, cx + h, cy + h);
                    canvas.drawRoundRect(rect, dp(0.8f), dp(0.8f), paint);
                    break;
                }
                case CHECK_LINES:
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(dp(1.7f));
                    canvas.drawLine(cx - s * 0.22f, cy + s * 0.42f, cx + s * 0.22f, cy - s * 0.42f, paint);
                    break;
                case CHECK_HEARTS:
                    heart(path, cx, cy + s * 0.05f, s * 0.4f);
                    canvas.drawPath(path, paint);
                    break;
                case CHECK_STARS:
                    star(path, cx, cy, s * 0.5f, s * 0.22f, 5);
                    canvas.drawPath(path, paint);
                    break;
                case CHECK_RINGS:
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(dp(1.4f));
                    canvas.drawCircle(cx, cy, s * 0.3f, paint);
                    break;
                case CHECK_FLOWERS: {
                    float pr = s * 0.17f, d = s * 0.22f;
                    for (int i = 0; i < 5; i++) {
                        double a = -Math.PI / 2 + i * Math.PI * 2 / 5;
                        canvas.drawCircle(cx + (float) Math.cos(a) * d, cy + (float) Math.sin(a) * d, pr, paint);
                    }
                    break;
                }
                case CHECK_DIAMONDS:
                    path.moveTo(cx, cy - s * 0.46f);
                    path.lineTo(cx + s * 0.32f, cy);
                    path.lineTo(cx, cy + s * 0.46f);
                    path.lineTo(cx - s * 0.32f, cy);
                    path.close();
                    canvas.drawPath(path, paint);
                    break;
                case CHECK_SPARKLES:
                    star(path, cx, cy, s * 0.5f, s * 0.13f, 4);
                    canvas.drawPath(path, paint);
                    break;
                case CHECK_BOLD:
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(dp(2.1f));
                    path.moveTo(cx - s * 0.4f, cy + s * 0.02f);
                    path.lineTo(cx - s * 0.08f, cy + s * 0.32f);
                    path.lineTo(cx + s * 0.42f, cy - s * 0.36f);
                    canvas.drawPath(path, paint);
                    break;
                case CHECK_PAWS: {
                    rect.set(cx - s * 0.22f, cy - s * 0.02f, cx + s * 0.22f, cy + s * 0.36f);
                    canvas.drawOval(rect, paint);
                    float tr = s * 0.1f;
                    canvas.drawCircle(cx - s * 0.28f, cy - s * 0.14f, tr, paint);
                    canvas.drawCircle(cx - s * 0.1f, cy - s * 0.3f, tr, paint);
                    canvas.drawCircle(cx + s * 0.1f, cy - s * 0.3f, tr, paint);
                    canvas.drawCircle(cx + s * 0.28f, cy - s * 0.14f, tr, paint);
                    break;
                }
                case CHECK_CROWNS:
                    path.moveTo(cx - s * 0.42f, cy + s * 0.32f);
                    path.lineTo(cx - s * 0.42f, cy - s * 0.3f);
                    path.lineTo(cx - s * 0.18f, cy - s * 0.02f);
                    path.lineTo(cx, cy - s * 0.38f);
                    path.lineTo(cx + s * 0.18f, cy - s * 0.02f);
                    path.lineTo(cx + s * 0.42f, cy - s * 0.3f);
                    path.lineTo(cx + s * 0.42f, cy + s * 0.32f);
                    path.close();
                    canvas.drawPath(path, paint);
                    break;
                case CHECK_ARROWS:
                    path.moveTo(cx - s * 0.28f, cy - s * 0.38f);
                    path.lineTo(cx + s * 0.38f, cy);
                    path.lineTo(cx - s * 0.28f, cy + s * 0.38f);
                    path.close();
                    canvas.drawPath(path, paint);
                    break;
                case CHECK_DROPS:
                    path.moveTo(cx, cy - s * 0.46f);
                    path.cubicTo(cx + s * 0.1f, cy - s * 0.2f, cx + s * 0.32f, cy, cx + s * 0.3f, cy + s * 0.16f);
                    path.cubicTo(cx + s * 0.28f, cy + s * 0.44f, cx - s * 0.28f, cy + s * 0.44f, cx - s * 0.3f, cy + s * 0.16f);
                    path.cubicTo(cx - s * 0.32f, cy, cx - s * 0.1f, cy - s * 0.2f, cx, cy - s * 0.46f);
                    path.close();
                    canvas.drawPath(path, paint);
                    break;
            }
        }

        @Override
        public void setAlpha(int alpha) {
            paint.setAlpha(alpha);
        }

        @Override
        public int getAlpha() {
            return paint.getAlpha();
        }

        @Override
        public void setColorFilter(@Nullable ColorFilter colorFilter) {
            filter = colorFilter;
            invalidateSelf();
        }

        @Nullable
        @Override
        public ColorFilter getColorFilter() {
            return filter;
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }

        @Override
        public int getIntrinsicWidth() {
            return width;
        }

        @Override
        public int getIntrinsicHeight() {
            return height;
        }
    }

    private static void star(Path path, float cx, float cy, float outer, float inner, int points) {
        for (int i = 0; i < points * 2; i++) {
            double a = -Math.PI / 2 + i * Math.PI / points;
            float r = i % 2 == 0 ? outer : inner;
            float x = cx + (float) (Math.cos(a) * r);
            float y = cy + (float) (Math.sin(a) * r);
            if (i == 0) {
                path.moveTo(x, y);
            } else {
                path.lineTo(x, y);
            }
        }
        path.close();
    }

    // =================================================================== background effect

    public static final int EFFECT_NONE = 0;
    public static final int EFFECT_SNOW = 1;
    public static final int EFFECT_HEARTS = 2;
    public static final int EFFECT_STARS = 3;
    public static final int EFFECT_PETALS = 4;
    public static final int EFFECT_BUBBLES = 5;
    public static final int EFFECT_CONFETTI = 6;
    public static final int EFFECT_COUNT = 7;

    public static int effect() {
        return clamp(MgConfig.getInt("mg_chat_effect", EFFECT_NONE), EFFECT_COUNT);
    }

    public static String[] effectNames() {
        return new String[]{
                MgLang.t("O'chiq"), MgLang.t("Qor parchalari"), MgLang.t("Uchar yuraklar"), MgLang.t("Yulduzli osmon"),
                MgLang.t("Gul yaproqlari"), MgLang.t("Pufakchalar"), MgLang.t("Konfetti")
        };
    }

    public static String effectName() {
        return effectNames()[effect()];
    }

    public static void setEffect(int value) {
        MgConfig.setInt("mg_chat_effect", clamp(value, EFFECT_COUNT));
    }

    /** A see-through layer with the chosen effect over the chat; it never takes touches. */
    public static EffectView createEffectView(Context context) {
        return new EffectView(context);
    }

    public static class EffectView extends View {
        /** -1 follows the chosen effect (the chat); the preview screen sets one directly. */
        public int effectOverride = -1;
        private int lastEffect = -1;
        private final ArrayList<Particle> particles = new ArrayList<>();
        private final Random random = new Random();
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private long lastTime;

        public EffectView(Context context) {
            super(context);
            setClickable(false);
            setFocusable(false);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            return false;
        }

        private static class Particle {
            float x, y, vx, vy, size, rot, vrot, phase;
            int color;
        }

        private static final int[] CONFETTI = {0xffff5c8a, 0xffffc93c, 0xff4cd964, 0xff5ac8fa, 0xffaf7cff, 0xffff9500};

        private void spawn(Particle p, int effect, boolean anywhere) {
            int w = Math.max(1, getWidth()), h = Math.max(1, getHeight());
            Random r = random;
            p.x = r.nextFloat() * w;
            p.phase = r.nextFloat() * 6.28f;
            p.rot = r.nextFloat() * 360f;
            p.vrot = (r.nextFloat() - 0.5f) * 90f;
            switch (effect) {
                case EFFECT_BUBBLES:
                    p.y = anywhere ? r.nextFloat() * h : h + dp(10);
                    p.vy = -dp(18 + r.nextFloat() * 22);
                    p.size = dp(3 + r.nextFloat() * 6);
                    break;
                case EFFECT_STARS:
                    p.y = r.nextFloat() * h;
                    p.vy = 0;
                    p.size = dp(1.5f + r.nextFloat() * 2.5f);
                    break;
                default:
                    p.y = anywhere ? r.nextFloat() * h : -dp(12);
                    p.vy = dp(effect == EFFECT_SNOW ? 22 + r.nextFloat() * 26 : 26 + r.nextFloat() * 30);
                    p.size = dp(effect == EFFECT_SNOW ? 1.5f + r.nextFloat() * 2.5f : 3.5f + r.nextFloat() * 3.5f);
            }
            p.vx = (r.nextFloat() - 0.5f) * dp(14);
            p.color = CONFETTI[r.nextInt(CONFETTI.length)];
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            final int effect = effectOverride >= 0 ? effectOverride : effect();
            if (effect == EFFECT_NONE || getWidth() == 0) {
                particles.clear();
                lastEffect = effect;
                return;
            }
            long now = SystemClock.elapsedRealtime();
            float dt = lastTime == 0 ? 0 : Math.min(0.05f, (now - lastTime) / 1000f);
            lastTime = now;
            int want = Math.max(18, Math.min(60, getWidth() * getHeight() / (int) (dp(70) * dp(70))));
            if (effect != lastEffect) {
                particles.clear();
                lastEffect = effect;
            }
            while (particles.size() < want) {
                Particle p = new Particle();
                spawn(p, effect, true);
                particles.add(p);
            }
            final float t = now / 1000f;
            for (int i = 0; i < particles.size(); i++) {
                Particle p = particles.get(i);
                p.y += p.vy * dt;
                p.x += (p.vx + (float) Math.sin(t * 1.3f + p.phase) * dp(8)) * dt;
                p.rot += p.vrot * dt;
                if (p.y > getHeight() + dp(14) || p.y < -dp(16) && p.vy < 0) {
                    spawn(p, effect, false);
                }
                drawParticle(canvas, p, effect, t);
            }
            postInvalidateOnAnimation();
        }

        private void drawParticle(Canvas canvas, Particle p, int effect, float t) {
            paint.setStyle(Paint.Style.FILL);
            switch (effect) {
                case EFFECT_SNOW:
                    paint.setColor(0xccffffff);
                    canvas.drawCircle(p.x, p.y, p.size, paint);
                    break;
                case EFFECT_HEARTS:
                    paint.setColor(0xccff5c8a);
                    path.rewind();
                    canvas.save();
                    canvas.rotate((float) Math.sin(t + p.phase) * 18f, p.x, p.y);
                    heart(path, p.x, p.y, p.size);
                    canvas.drawPath(path, paint);
                    canvas.restore();
                    break;
                case EFFECT_STARS: {
                    float a = 0.35f + 0.65f * (0.5f + 0.5f * (float) Math.sin(t * 2.2f + p.phase));
                    paint.setColor(0xfffff3b0);
                    paint.setAlpha((int) (220 * a));
                    path.rewind();
                    star(path, p.x, p.y, p.size * 2f, p.size * 0.5f, 4);
                    canvas.drawPath(path, paint);
                    break;
                }
                case EFFECT_PETALS:
                    paint.setColor(0xd9ffa6c9);
                    canvas.save();
                    canvas.rotate(p.rot, p.x, p.y);
                    tmpRect.set(p.x - p.size, p.y - p.size * 0.55f, p.x + p.size, p.y + p.size * 0.55f);
                    canvas.drawOval(tmpRect, paint);
                    canvas.restore();
                    break;
                case EFFECT_BUBBLES:
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(dp(1.2f));
                    paint.setColor(0xaaffffff);
                    canvas.drawCircle(p.x, p.y, p.size, paint);
                    paint.setStyle(Paint.Style.FILL);
                    paint.setColor(0x55ffffff);
                    canvas.drawCircle(p.x - p.size * 0.35f, p.y - p.size * 0.35f, p.size * 0.25f, paint);
                    break;
                case EFFECT_CONFETTI:
                    paint.setColor(p.color);
                    canvas.save();
                    canvas.rotate(p.rot, p.x, p.y);
                    tmpRect.set(p.x - p.size * 0.5f, p.y - p.size * 0.25f, p.x + p.size * 0.5f, p.y + p.size * 0.25f);
                    canvas.drawRect(tmpRect, paint);
                    canvas.restore();
                    break;
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            lastTime = 0;
        }
    }
}
