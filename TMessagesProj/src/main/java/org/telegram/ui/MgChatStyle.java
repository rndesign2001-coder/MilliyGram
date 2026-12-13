/*
 * MilliyGram — norasmiy Telegram klienti.
 * GNU GPL v2 yoki keyingi versiya asosida tarqatiladi.
 */

package org.telegram.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.drawable.Drawable;
import android.view.View;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MgConfig;
import org.telegram.messenger.MgLang;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.SnowflakesEffect;

import java.util.HashMap;

/**
 * Chat looks of MilliyGram (Settings → MilliyGram → Mavzular): the shape of message bubbles, the style of the
 * sent / read marks, and an effect over the chat background.
 */
public final class MgChatStyle {

    private MgChatStyle() {
    }

    // ---------------------------------------------------------------- bubble shape

    public static final int SHAPE_TELEGRAM = 0;
    public static final int SHAPE_ROUND = 1;
    public static final int SHAPE_SQUARE = 2;
    public static final int SHAPE_NO_TAIL = 3;

    /** Read on every bubble draw, so kept in a field; MessageDrawable regenerates its cached paths when it changes. */
    public static volatile int shape = MgConfig.getInt("mg_bubble_shape", SHAPE_TELEGRAM);
    public static volatile int shapeVersion;

    public static String[] shapeNames() {
        return new String[]{MgLang.t("Telegram"), MgLang.t("Yumaloq"), MgLang.t("Burchakli"), MgLang.t("Dumsiz")};
    }

    public static void setShape(int value) {
        MgConfig.setInt("mg_bubble_shape", value);
        shape = value;
        shapeVersion++;
    }

    /** Whether a bubble draws without its tail (pill-shaped and tailless styles). */
    public static boolean noTail() {
        int s = shape;
        return s == SHAPE_ROUND || s == SHAPE_NO_TAIL;
    }

    /**
     * The corner radii of a bubble in the current shape: [0] the normal corner, [1] the corner next to another bubble.
     * [rad] and [nearRad] are Telegram's own values for the bubble [bounds].
     */
    public static void radii(int rad, int nearRad, Rect bounds, int[] out) {
        switch (shape) {
            case SHAPE_ROUND: {
                int r = Math.max(rad, Math.min(bounds.width(), bounds.height()) / 2);
                out[0] = r;
                out[1] = r;
                return;
            }
            case SHAPE_SQUARE:
                out[0] = AndroidUtilities.dp(4);
                out[1] = AndroidUtilities.dp(2);
                return;
            case SHAPE_NO_TAIL:
                out[0] = rad;
                out[1] = rad;
                return;
            default:
                out[0] = rad;
                out[1] = nearRad;
        }
    }

    // ---------------------------------------------------------------- sent / read marks

    public static final int CHECK_TELEGRAM = 0;
    public static final int CHECK_DOTS = 1;
    public static final int CHECK_SQUARES = 2;
    public static final int CHECK_LINES = 3;
    public static final int CHECK_HEARTS = 4;
    public static final int CHECK_STARS = 5;

    public static int checkStyle() {
        return MgConfig.getInt("mg_check_style", CHECK_TELEGRAM);
    }

    public static String[] checkNames() {
        return new String[]{MgLang.t("Telegram (✓✓)"), MgLang.t("Nuqtalar (••)"), MgLang.t("Kvadratlar (■■)"),
                MgLang.t("Chiziqlar (//)"), MgLang.t("Yuraklar (♥♥)"), MgLang.t("Yulduzlar (★★)")};
    }

    public static void setCheckStyle(int value) {
        MgConfig.setInt("mg_check_style", value);
        applyChecks();
    }

    private static final HashMap<String, Drawable> originals = new HashMap<>();

    /**
     * Puts the chosen marks into Theme's chat drawables (called when Theme creates them and when the style changes).
     * Telegram draws one mark for "sent" and two (the second shifted) for "read", so each style is a single glyph.
     */
    public static void applyChecks() {
        try {
            final int style = checkStyle();
            Theme.chat_msgOutCheckDrawable = swap("out", Theme.chat_msgOutCheckDrawable, style);
            Theme.chat_msgOutCheckSelectedDrawable = swap("outSel", Theme.chat_msgOutCheckSelectedDrawable, style);
            Theme.chat_msgOutCheckReadDrawable = swap("outRead", Theme.chat_msgOutCheckReadDrawable, style);
            Theme.chat_msgOutCheckReadSelectedDrawable = swap("outReadSel", Theme.chat_msgOutCheckReadSelectedDrawable, style);
            Theme.chat_msgMediaCheckDrawable = swap("media", Theme.chat_msgMediaCheckDrawable, style);
            Theme.chat_msgStickerCheckDrawable = swap("sticker", Theme.chat_msgStickerCheckDrawable, style);
            Theme.chat_msgOutHalfCheckDrawable = swap("outHalf", Theme.chat_msgOutHalfCheckDrawable, style);
            Theme.chat_msgOutHalfCheckSelectedDrawable = swap("outHalfSel", Theme.chat_msgOutHalfCheckSelectedDrawable, style);
            Theme.chat_msgMediaHalfCheckDrawable = swap("mediaHalf", Theme.chat_msgMediaHalfCheckDrawable, style);
            Theme.chat_msgStickerHalfCheckDrawable = swap("stickerHalf", Theme.chat_msgStickerHalfCheckDrawable, style);
        } catch (Throwable e) {
            org.telegram.messenger.FileLog.e(e);
        }
    }

    private static Drawable swap(String key, Drawable current, int style) {
        if (current == null) {
            return null;
        }
        Drawable original = current instanceof GlyphDrawable ? originals.get(key) : current;
        if (!(current instanceof GlyphDrawable)) {
            originals.put(key, current);
        }
        if (original == null) {
            return current;
        }
        if (style == CHECK_TELEGRAM) {
            if (current instanceof GlyphDrawable) {
                original.setColorFilter(current.getColorFilter());
            }
            return original;
        }
        GlyphDrawable g = new GlyphDrawable(style, original.getIntrinsicWidth(), original.getIntrinsicHeight());
        g.setColorFilter(current.getColorFilter());
        return g;
    }

    /** One mark of a style, drawn in the size of Telegram's own mark, in the color Telegram gives it. */
    private static class GlyphDrawable extends Drawable {
        private final int style;
        private final int width;
        private final int height;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path path = new Path();
        private ColorFilter filter;

        GlyphDrawable(int style, int width, int height) {
            this.style = style;
            this.width = width;
            this.height = height;
            paint.setColor(0xffffffff);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        @Override
        public void draw(@NonNull Canvas canvas) {
            Rect b = getBounds();
            // The mark sits in the right part of Telegram's area, so two of them (read) stand side by side.
            float size = Math.min(b.height(), b.width()) * 0.62f;
            float cx = b.right - size * 0.75f;
            float cy = b.exactCenterY();
            paint.setColorFilter(filter);
            switch (style) {
                case CHECK_DOTS:
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(cx, cy, size * 0.32f, paint);
                    break;
                case CHECK_SQUARES:
                    paint.setStyle(Paint.Style.FILL);
                    float h = size * 0.30f;
                    canvas.drawRect(cx - h, cy - h, cx + h, cy + h, paint);
                    break;
                case CHECK_LINES:
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(AndroidUtilities.dp(1.6f));
                    canvas.drawLine(cx - size * 0.28f, cy + size * 0.45f, cx + size * 0.28f, cy - size * 0.45f, paint);
                    break;
                case CHECK_HEARTS: {
                    paint.setStyle(Paint.Style.FILL);
                    float s = size * 0.42f;
                    path.rewind();
                    path.moveTo(cx, cy + s);
                    path.cubicTo(cx - s * 1.6f, cy - s * 0.1f, cx - s * 0.7f, cy - s * 1.3f, cx, cy - s * 0.45f);
                    path.cubicTo(cx + s * 0.7f, cy - s * 1.3f, cx + s * 1.6f, cy - s * 0.1f, cx, cy + s);
                    path.close();
                    canvas.drawPath(path, paint);
                    break;
                }
                case CHECK_STARS: {
                    paint.setStyle(Paint.Style.FILL);
                    float outer = size * 0.5f, inner = outer * 0.45f;
                    path.rewind();
                    for (int i = 0; i < 10; i++) {
                        double a = Math.PI / 2 + i * Math.PI / 5;
                        float r = i % 2 == 0 ? outer : inner;
                        float x = cx + (float) (Math.cos(a) * r);
                        float y = cy - (float) (Math.sin(a) * r);
                        if (i == 0) path.moveTo(x, y); else path.lineTo(x, y);
                    }
                    path.close();
                    canvas.drawPath(path, paint);
                    break;
                }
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

    // ---------------------------------------------------------------- background effect

    public static final int EFFECT_NONE = 0;
    public static final int EFFECT_SNOW = 1;

    public static int effect() {
        return MgConfig.getInt("mg_chat_effect", EFFECT_NONE);
    }

    public static String[] effectNames() {
        return new String[]{MgLang.t("O'chiq"), MgLang.t("Qor parchalari")};
    }

    public static void setEffect(int value) {
        MgConfig.setInt("mg_chat_effect", value);
    }

    /** A see-through layer over the chat with the chosen effect; it never takes touches. */
    public static View createEffectView(Context context) {
        return new View(context) {
            private SnowflakesEffect snow;

            @Override
            protected void onDraw(@NonNull Canvas canvas) {
                if (effect() != EFFECT_SNOW) {
                    snow = null;
                    return;
                }
                if (snow == null) {
                    snow = new SnowflakesEffect(1);
                    snow.setColorKey(Theme.key_chat_serviceText);
                }
                snow.onDraw(this, canvas);
            }

            @Override
            public boolean onTouchEvent(android.view.MotionEvent event) {
                return false;
            }
        };
    }
}
