/*
 * MilliyGram — norasmiy Telegram klienti.
 * GNU GPL v2 yoki keyingi versiya asosida tarqatiladi.
 */

package org.telegram.ui;

import android.annotation.SuppressLint;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.biometric.BiometricManager;
import androidx.biometric.BiometricPrompt;
import androidx.core.content.ContextCompat;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.MgConfig;
import org.telegram.messenger.R;
import org.telegram.messenger.Utilities;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.utils.wallpaper.drawable.MotionBackgroundDrawable;
import org.telegram.ui.Components.RLottieImageView;

import java.util.ArrayList;

/**
 * MilliyGram qulf ekrani: PIN klaviatura yoki grafik kalit, barmoq izi, o'rdak stikeri.
 */
public class MgLockScreen extends Dialog {

    public static final int MODE_VERIFY = 0;
    public static final int MODE_CREATE = 1;

    private static final int PIN_LENGTH = 4;

    private final int mode;
    private final String scope;
    private final boolean mgAnim = MgConfig.getBool("lock_animated_bg", true);
    private MotionBackgroundDrawable mgBg;
    private final String lockType;
    private final Utilities.Callback<Boolean> callback;
    private boolean resultSent;

    private final FrameLayout windowView;
    private final RLottieImageView duckView;
    private final TextView titleView;
    private final TextView subtitleView;
    private LinearLayout dotsLayout;
    private PatternView patternView;

    private final StringBuilder input = new StringBuilder();
    private final boolean shuffled = MgConfig.getBool("lock_shuffle", false);
    private final Runnable bgTicker = new Runnable() {
        @Override
        public void run() {
            if (mgBg != null && isShowing()) {
                mgBg.switchToNextPosition(false);
                AndroidUtilities.runOnUIThread(this, 2600);
            }
        }
    };
    private String firstEntry;

    /** Tekshirish (mavjud kod bilan) */
    public static void verify(Context context, String scope, String title, Utilities.Callback<Boolean> callback) {
        if (context == null) {
            callback.run(false);
            return;
        }
        new MgLockScreen(context, MODE_VERIFY, scope, MgConfig.getLockType(scope), title, callback).show();
    }

    /** Yangi kod yaratish */
    public static void create(Context context, String scope, String type, Utilities.Callback<Boolean> callback) {
        if (context == null) {
            callback.run(false);
            return;
        }
        new MgLockScreen(context, MODE_CREATE, scope, type, null, callback).show();
    }

    @SuppressLint("ClickableViewAccessibility")
    private MgLockScreen(Context context, int mode, String scope, String lockType, String title, Utilities.Callback<Boolean> callback) {
        super(context, R.style.TransparentDialog);
        this.mode = mode;
        this.scope = scope;
        this.lockType = lockType;
        this.callback = callback;

        setCancelable(false);
        windowView = new FrameLayout(context);
        if (mgAnim) {
            // Telegram parol ekrani uslubi: harakatlanuvchi gradient + milliy naqsh
            // MilliyGram ranglari: tun ko'k, moviy, binafsha, firuza
            // chuqur tun ko'k, qirollik binafsha, safir, siyohrang — to'q va yumshoq o'tishlar
            int c1 = 0xFF070B2E, c2 = 0xFF3B1E8C, c3 = 0xFF1442A8, c4 = 0xFF6A1F86;
            mgBg = new MotionBackgroundDrawable(c1, c2, c3, c4, false);
            try {
                android.graphics.Bitmap pattern = org.telegram.messenger.SvgHelper.getBitmap(R.raw.mg_pattern, AndroidUtilities.displaySize.x, AndroidUtilities.displaySize.y, android.graphics.Color.BLACK, 1f, org.telegram.messenger.SvgHelper.ScaleMode.ByWidth);
                if (pattern != null) {
                    mgBg.setPatternBitmap(18, pattern);
                    mgBg.setPatternColorFilter(mgBg.getPatternColor());
                }
            } catch (Throwable ignore) {
            }
            mgBg.setParentView(windowView);
            windowView.setBackground(mgBg);
            // suzib yuruvchi nur dog'lari va miltillovchi yulduzchalar
            windowView.addView(new GlowView(context), LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        } else {
            windowView.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        }
        windowView.setClickable(true);

        LinearLayout content = new LinearLayout(context);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER_HORIZONTAL);
        windowView.addView(content, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT, Gravity.CENTER, 0, 36, 0, 16));
        // MilliyGram: fon status bar va navigatsiya paneli ostiga ham chiziladi, tugmalar esa ular ustiga tushmaydi
        final int baseTop = AndroidUtilities.dp(36), baseBottom = AndroidUtilities.dp(16);
        windowView.setOnApplyWindowInsetsListener((v, insets) -> {
            ViewGroup.MarginLayoutParams lp = (ViewGroup.MarginLayoutParams) content.getLayoutParams();
            int top = insets.getSystemWindowInsetTop(), bottom = insets.getSystemWindowInsetBottom();
            int left = insets.getSystemWindowInsetLeft(), right = insets.getSystemWindowInsetRight();
            if (Build.VERSION.SDK_INT >= 28 && insets.getDisplayCutout() != null) {
                // kamera kesimi (notch) — telefon yotqizilganda ham tugmalar uning ostiga tushmaydi
                android.view.DisplayCutout cut = insets.getDisplayCutout();
                top = Math.max(top, cut.getSafeInsetTop());
                bottom = Math.max(bottom, cut.getSafeInsetBottom());
                left = Math.max(left, cut.getSafeInsetLeft());
                right = Math.max(right, cut.getSafeInsetRight());
            }
            lp.topMargin = baseTop + top;
            lp.bottomMargin = baseBottom + bottom;
            lp.leftMargin = left;
            lp.rightMargin = right;
            content.setLayoutParams(lp);
            return insets;
        });

        View topSpace = new View(context);
        content.addView(topSpace, LayoutHelper.createLinear(1, 0, 1f));

        duckView = new RLottieImageView(context);
        duckView.setAnimation(R.raw.utyan_passcode, 130, 130);
        duckView.setScaleType(ImageView.ScaleType.CENTER);
        duckView.setOnClickListener(v -> duckView.playAnimation());
        content.addView(duckView, LayoutHelper.createLinear(130, 130, Gravity.CENTER_HORIZONTAL));

        titleView = new TextView(context);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 21);
        titleView.setTypeface(AndroidUtilities.bold());
        titleView.setTextColor(col(Theme.key_windowBackgroundWhiteBlackText));
        titleView.setGravity(Gravity.CENTER);
        content.addView(titleView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 24, 12, 24, 0));

        subtitleView = new TextView(context);
        subtitleView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        subtitleView.setTextColor(col(Theme.key_windowBackgroundWhiteGrayText));
        subtitleView.setGravity(Gravity.CENTER);
        content.addView(subtitleView, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 32, 6, 32, 0));

        if (mode == MODE_VERIFY) {
            titleView.setText(TextUtils.isEmpty(title) ? org.telegram.messenger.MgLang.t("Qulf") : title);
            subtitleView.setText(isPattern() ? org.telegram.messenger.MgLang.t("Grafik kalitni chizing") : org.telegram.messenger.MgLang.t("PIN kodni kiriting"));
        } else {
            titleView.setText(isPattern() ? org.telegram.messenger.MgLang.t("Grafik kalit yarating") : org.telegram.messenger.MgLang.t("PIN kod yarating"));
            subtitleView.setText(isPattern() ? org.telegram.messenger.MgLang.t("Kamida 4 ta nuqtani birlashtiring") : org.telegram.messenger.MgLang.t("4 xonali PIN kod o'ylab toping"));
        }

        if (isPattern()) {
            patternView = new PatternView(context);
            content.addView(patternView, LayoutHelper.createLinear(280, 280, Gravity.CENTER_HORIZONTAL, 0, 28, 0, 0));
        } else {
            dotsLayout = new LinearLayout(context);
            dotsLayout.setOrientation(LinearLayout.HORIZONTAL);
            dotsLayout.setGravity(Gravity.CENTER);
            content.addView(dotsLayout, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 24, Gravity.CENTER_HORIZONTAL, 0, 24, 0, 0));
            updateDots();
            content.addView(createKeypad(context), LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 0, 24, 0, 0));
        }

        View bottomSpace = new View(context);
        content.addView(bottomSpace, LayoutHelper.createLinear(1, 0, 1f));

        LinearLayout bottom = new LinearLayout(context);
        bottom.setOrientation(LinearLayout.HORIZONTAL);
        bottom.setGravity(Gravity.CENTER);
        TextView cancel = new TextView(context);
        cancel.setText(org.telegram.messenger.MgLang.t("Bekor qilish"));
        cancel.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        cancel.setTextColor(col(Theme.key_windowBackgroundWhiteBlueText4));
        cancel.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(10), AndroidUtilities.dp(16), AndroidUtilities.dp(10));
        cancel.setBackground(Theme.createSelectorDrawable(col(Theme.key_listSelector), Theme.RIPPLE_MASK_ROUNDRECT_6DP));
        cancel.setOnClickListener(v -> finish(false));
        bottom.addView(cancel, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        if (isPattern() && canUseFingerprint()) {
            TextView finger = new TextView(context);
            finger.setText(org.telegram.messenger.MgLang.t("Barmoq izi"));
            finger.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
            finger.setTextColor(col(Theme.key_windowBackgroundWhiteBlueText4));
            finger.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(10), AndroidUtilities.dp(16), AndroidUtilities.dp(10));
            finger.setBackground(Theme.createSelectorDrawable(col(Theme.key_listSelector), Theme.RIPPLE_MASK_ROUNDRECT_6DP));
            finger.setOnClickListener(v -> showBiometric());
            bottom.addView(finger, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, 16, 0, 0, 0));
        }
        content.addView(bottom, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 8, 0, 8));
    }

    // Animatsiyali fonda oq matn va shaffof tugmalar
    private int col(int key) {
        if (!mgAnim) {
            return Theme.getColor(key);
        }
        if (key == Theme.key_windowBackgroundWhiteBlackText || key == Theme.key_windowBackgroundWhiteBlueText4) {
            return 0xFFFFFFFF;
        }
        if (key == Theme.key_windowBackgroundWhiteGrayText) {
            return 0xD9FFFFFF;
        }
        if (key == Theme.key_windowBackgroundWhiteHintText) {
            return 0x66FFFFFF;
        }
        if (key == Theme.key_windowBackgroundGray) {
            return 0x2EFFFFFF;
        }
        if (key == Theme.key_listSelector) {
            return 0x40FFFFFF;
        }
        if (key == Theme.key_text_RedRegular) {
            return 0xFFFFC2C2;
        }
        return Theme.getColor(key);
    }

    private void mgBgNext() {
        if (mgBg != null) {
            mgBg.switchToNextPosition(true);
        }
    }

    private boolean isPattern() {
        return MgConfig.LOCK_PATTERN.equals(lockType);
    }

    private boolean canUseFingerprint() {
        if (mode != MODE_VERIFY || !MgConfig.isFingerprintEnabled(scope) || Build.VERSION.SDK_INT < 23 || LaunchActivity.instance == null) {
            return false;
        }
        try {
            return BiometricManager.from(getContext()).canAuthenticate(BiometricManager.Authenticators.BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS;
        } catch (Throwable e) {
            return false;
        }
    }

    private void showBiometric() {
        if (!canUseFingerprint()) {
            return;
        }
        try {
            BiometricPrompt prompt = new BiometricPrompt(LaunchActivity.instance, ContextCompat.getMainExecutor(getContext()), new BiometricPrompt.AuthenticationCallback() {
                @Override
                public void onAuthenticationSucceeded(@NonNull BiometricPrompt.AuthenticationResult result) {
                    MgConfig.onLockSuccess(scope);
                    finish(true);
                }
            });
            BiometricPrompt.PromptInfo info = new BiometricPrompt.PromptInfo.Builder()
                    .setTitle("MilliyGram")
                    .setSubtitle(org.telegram.messenger.MgLang.t("Barmoq izi bilan ochish"))
                    .setNegativeButtonText(isPattern() ? org.telegram.messenger.MgLang.t("Grafik kalit") : org.telegram.messenger.MgLang.t("PIN kod"))
                    .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
                    .build();
            prompt.authenticate(info);
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    // ---------- PIN klaviatura ----------

    private View createKeypad(Context context) {
        LinearLayout keypad = new LinearLayout(context);
        keypad.setOrientation(LinearLayout.VERTICAL);
        String[] letters = {"", "", "ABC", "DEF", "GHI", "JKL", "MNO", "PQRS", "TUV", "WXYZ"};
        int[][] rows = {{1, 2, 3}, {4, 5, 6}, {7, 8, 9}, {-1, 0, -2}};
        if (shuffled) {
            // MilliyGram: raqamlar har safar boshqa joyda — yonidagilar kodni ko'rib qola olmaydi
            ArrayList<Integer> digits = new ArrayList<>();
            for (int i = 0; i <= 9; i++) {
                digits.add(i);
            }
            java.util.Collections.shuffle(digits, new java.security.SecureRandom());
            int k = 0;
            for (int[] row : rows) {
                for (int j = 0; j < row.length; j++) {
                    if (row[j] >= 0) {
                        row[j] = digits.get(k++);
                    }
                }
            }
        }
        int index = 0;
        for (int[] row : rows) {
            LinearLayout rowLayout = new LinearLayout(context);
            rowLayout.setOrientation(LinearLayout.HORIZONTAL);
            for (int key : row) {
                View button;
                if (key >= 0) {
                    button = createDigitButton(context, key, letters[key]);
                } else if (key == -2) {
                    button = createIconButton(context, R.drawable.filled_clear, v -> {
                        if (input.length() > 0) {
                            input.deleteCharAt(input.length() - 1);
                            haptic(v);
                            updateDots();
                        }
                    });
                } else if (canUseFingerprint()) {
                    button = createIconButton(context, R.drawable.fingerprint, v -> showBiometric());
                } else {
                    button = new View(context);
                }
                rowLayout.addView(button, LayoutHelper.createLinear(76, 76, 10, 6, 10, 6));
                if (mgAnim) {
                    button.setAlpha(0f);
                    button.setScaleX(0.6f);
                    button.setScaleY(0.6f);
                    button.setTranslationY(AndroidUtilities.dp(24));
                    button.animate().alpha(1f).scaleX(1f).scaleY(1f).translationY(0).setStartDelay(120 + index * 35L).setDuration(420)
                            .setInterpolator(new android.view.animation.OvershootInterpolator(1.6f)).start();
                }
                index++;
            }
            keypad.addView(rowLayout, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        }
        return keypad;
    }

    private GradientDrawable circle(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        return d;
    }

    private View createDigitButton(Context context, int digit, String letters) {
        LinearLayout button = new LinearLayout(context);
        button.setOrientation(LinearLayout.VERTICAL);
        button.setGravity(Gravity.CENTER);
        if (mgAnim) {
            GradientDrawable glass = new GradientDrawable(GradientDrawable.Orientation.TL_BR, new int[]{0x33FFFFFF, 0x14FFFFFF});
            glass.setShape(GradientDrawable.OVAL);
            glass.setStroke(Math.max(1, AndroidUtilities.dp(1)), 0x40FFFFFF);
            button.setBackground(new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x55FFFFFF), glass, null));
        } else {
            button.setBackground(Theme.createSimpleSelectorCircleDrawable(AndroidUtilities.dp(76), col(Theme.key_windowBackgroundGray), col(Theme.key_listSelector)));
        }
        pressAnim(button);
        TextView d = new TextView(context);
        d.setText(String.valueOf(digit));
        d.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 30);
        d.setTextColor(col(Theme.key_windowBackgroundWhiteBlackText));
        d.setGravity(Gravity.CENTER);
        button.addView(d, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL));
        if (!TextUtils.isEmpty(letters) && !shuffled) {
            TextView l = new TextView(context);
            l.setText(letters);
            l.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 10);
            l.setTextColor(col(Theme.key_windowBackgroundWhiteGrayText));
            l.setGravity(Gravity.CENTER);
            button.addView(l, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 0, -4, 0, 0));
        }
        button.setOnClickListener(v -> {
            if (input.length() >= 8) {
                return;
            }
            haptic(v);
            mgBgNext();
            input.append(digit);
            updateDots();
            onPinChanged();
        });
        return button;
    }

    private View createIconButton(Context context, int icon, View.OnClickListener listener) {
        ImageView button = new ImageView(context);
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setImageResource(icon);
        button.setColorFilter(col(Theme.key_windowBackgroundWhiteBlackText));
        button.setBackground(Theme.createSimpleSelectorCircleDrawable(AndroidUtilities.dp(76), 0, col(Theme.key_listSelector)));
        button.setOnClickListener(listener);
        return button;
    }

    private int expectedLength() {
        if (mode == MODE_CREATE) {
            return PIN_LENGTH;
        }
        int len = MgConfig.getPinLength(scope);
        return len > 0 ? len : 0;
    }

    private void updateDots() {
        if (dotsLayout == null) {
            return;
        }
        dotsLayout.removeAllViews();
        int expected = expectedLength();
        int count = Math.max(expected > 0 ? expected : 4, input.length());
        int accent = col(Theme.key_windowBackgroundWhiteBlueText4);
        int empty = col(Theme.key_windowBackgroundWhiteHintText);
        for (int i = 0; i < count; i++) {
            View dot = new View(getContext());
            GradientDrawable g = circle(i < input.length() ? accent : 0);
            if (i >= input.length()) {
                g.setStroke(AndroidUtilities.dp(1.5f), empty);
            }
            dot.setBackground(g);
            dotsLayout.addView(dot, LayoutHelper.createLinear(14, 14, 9, 0, 9, 0));
            if (i == input.length() - 1) {
                dot.setScaleX(0.3f);
                dot.setScaleY(0.3f);
                dot.animate().scaleX(1f).scaleY(1f).setDuration(260).setInterpolator(new android.view.animation.OvershootInterpolator(3f)).start();
            }
        }
    }

    private void onPinChanged() {
        int expected = expectedLength();
        String pin = input.toString();
        if (mode == MODE_VERIFY) {
            if (expected > 0) {
                if (pin.length() == expected) {
                    submit(pin);
                }
            } else if (pin.length() >= 4) {
                // eski versiyada saqlangan PIN (uzunligi noma'lum)
                if (checkLockedOut()) {
                    return;
                }
                if (MgConfig.checkLock(scope, pin)) {
                    MgConfig.onLockSuccess(scope);
                    MgConfig.setPinLength(scope, pin.length());
                    finish(true);
                } else if (pin.length() >= 8) {
                    submit(pin);
                }
            }
        } else if (pin.length() == PIN_LENGTH) {
            submit(pin);
        }
    }

    private void submit(String secret) {
        if (mode == MODE_VERIFY) {
            if (checkLockedOut()) {
                return;
            }
            String stored = isPattern() ? MgConfig.PATTERN_PREFIX + secret : secret;
            if (MgConfig.checkLock(scope, stored)) {
                MgConfig.onLockSuccess(scope);
                finish(true);
            } else {
                MgConfig.onLockFailed(scope);
                long left = MgConfig.getLockoutRemaining(scope);
                onError(left > 0 ? lockoutText(left) : org.telegram.messenger.MgLang.t("Noto'g'ri. Qayta urinib ko'ring"));
            }
        } else {
            if (firstEntry == null) {
                firstEntry = secret;
                clearInput();
                subtitleView.setText(isPattern() ? org.telegram.messenger.MgLang.t("Grafik kalitni yana bir marta chizing") : org.telegram.messenger.MgLang.t("PIN kodni takrorlang"));
                duckView.playAnimation();
            } else if (firstEntry.equals(secret)) {
                MgConfig.setLock(scope, lockType, secret);
                finish(true);
            } else {
                firstEntry = null;
                onError(org.telegram.messenger.MgLang.t("Mos kelmadi. Qaytadan boshlang"));
            }
        }
    }

    /** Juda ko'p noto'g'ri urinishdan keyin kiritishni vaqtincha bloklaydi */
    private boolean checkLockedOut() {
        long left = MgConfig.getLockoutRemaining(scope);
        if (left <= 0) {
            return false;
        }
        onError(lockoutText(left));
        return true;
    }

    private static String lockoutText(long leftMs) {
        return String.format(org.telegram.messenger.MgLang.t("Juda ko'p noto'g'ri urinish. %d soniyadan keyin qayta urinib ko'ring"), (int) Math.ceil(leftMs / 1000.0));
    }

    private void clearInput() {
        input.setLength(0);
        updateDots();
        if (patternView != null) {
            patternView.reset();
        }
    }

    private void onError(String text) {
        subtitleView.setText(text);
        subtitleView.setTextColor(col(Theme.key_text_RedRegular));
        View target = dotsLayout != null ? dotsLayout : patternView;
        if (target != null) {
            AndroidUtilities.shakeViewSpring(target, 5, () -> {
                clearInput();
                subtitleView.setTextColor(col(Theme.key_windowBackgroundWhiteGrayText));
            });
        } else {
            clearInput();
        }
        try {
            windowView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
        } catch (Throwable ignore) {
        }
    }

    private void haptic(View v) {
        if (MgConfig.isLockVibrate()) {
            try {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP, HapticFeedbackConstants.FLAG_IGNORE_GLOBAL_SETTING);
            } catch (Throwable ignore) {
            }
        }
    }

    private void finish(boolean ok) {
        if (resultSent) {
            return;
        }
        resultSent = true;
        try {
            super.dismiss();
        } catch (Throwable ignore) {
        }
        callback.run(ok);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window window = getWindow();
        window.setWindowAnimations(R.style.DialogNoAnimation);
        setContentView(windowView, new ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        WindowManager.LayoutParams params = window.getAttributes();
        params.width = ViewGroup.LayoutParams.MATCH_PARENT;
        params.height = ViewGroup.LayoutParams.MATCH_PARENT;
        params.gravity = Gravity.FILL;
        params.dimAmount = 0;
        params.flags &= ~WindowManager.LayoutParams.FLAG_DIM_BEHIND;
        params.flags |= WindowManager.LayoutParams.FLAG_SECURE;
        // MilliyGram: to'liq ekran — status bar va navigatsiya paneli shaffof, fon butun ekranni qoplaydi
        params.flags |= WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS;
        params.flags &= ~(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS | WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION);
        if (Build.VERSION.SDK_INT >= 30) {
            // Android 15+ uchun tavsiya etilgan rejim (SHORT_EDGES eskirgan)
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        } else if (Build.VERSION.SDK_INT >= 28) {
            params.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        }
        window.setAttributes(params);
        try {
            if (Build.VERSION.SDK_INT < 35) {
                // Android 15+ da tizim panellari doim shaffof (edge-to-edge), rang berish kerak emas
                window.setStatusBarColor(0);
                window.setNavigationBarColor(0);
            }
            if (Build.VERSION.SDK_INT >= 29) {
                window.setNavigationBarContrastEnforced(false);
                window.setStatusBarContrastEnforced(false);
            }
            int ui = View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION;
            if (!mgAnim && Build.VERSION.SDK_INT >= 23 && AndroidUtilities.computePerceivedBrightness(Theme.getColor(Theme.key_windowBackgroundWhite)) > 0.721f) {
                ui |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                if (Build.VERSION.SDK_INT >= 26) {
                    ui |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
            }
            window.getDecorView().setSystemUiVisibility(ui);
        } catch (Throwable ignore) {
        }
    }

    @Override
    public void show() {
        super.show();
        windowView.setAlpha(0f);
        windowView.setScaleX(1.05f);
        windowView.setScaleY(1.05f);
        windowView.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(180).start();
        AndroidUtilities.runOnUIThread(duckView::playAnimation, 150);
        if (mgAnim) {
            AndroidUtilities.runOnUIThread(bgTicker, 1200);
        }
        if (canUseFingerprint()) {
            AndroidUtilities.runOnUIThread(this::showBiometric, 350);
        }
    }

    @Override
    public boolean dispatchKeyEvent(@NonNull KeyEvent event) {
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_UP) {
                finish(false);
            }
            return true;
        }
        return super.dispatchKeyEvent(event);
    }

    // ---------- Grafik kalit ----------

    @SuppressLint("ClickableViewAccessibility")
    private static void pressAnim(View v) {
        v.setOnTouchListener((view, e) -> {
            if (e.getAction() == MotionEvent.ACTION_DOWN) {
                view.animate().scaleX(0.88f).scaleY(0.88f).setDuration(90).setStartDelay(0).start();
            } else if (e.getAction() == MotionEvent.ACTION_UP || e.getAction() == MotionEvent.ACTION_CANCEL) {
                view.animate().scaleX(1f).scaleY(1f).setDuration(260).setStartDelay(0).setInterpolator(new android.view.animation.OvershootInterpolator(3f)).start();
            }
            return false;
        });
    }

    /** Fon ustida sekin suzuvchi nur dog'lari va miltillovchi yulduzchalar */
    private static class GlowView extends View {
        private static final int STARS = 36;
        private final android.graphics.Paint blob = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.Paint star = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final float[] sx = new float[STARS], sy = new float[STARS], sz = new float[STARS], sp = new float[STARS];
        private final long born = android.os.SystemClock.elapsedRealtime();
        private float r;

        GlowView(Context context) {
            super(context);
            java.util.Random rnd = new java.util.Random();
            for (int i = 0; i < STARS; i++) {
                sx[i] = rnd.nextFloat();
                sy[i] = rnd.nextFloat();
                sz[i] = 0.3f + rnd.nextFloat() * 0.7f;
                sp[i] = rnd.nextFloat() * 6.28f;
            }
            star.setColor(0xFFFFFFFF);
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            r = Math.max(w, h) * 0.42f;
            blob.setShader(new android.graphics.RadialGradient(0, 0, Math.max(1f, r), new int[]{0x55FFFFFF, 0x14FFFFFF, 0x00FFFFFF}, new float[]{0f, 0.5f, 1f}, android.graphics.Shader.TileMode.CLAMP));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float w = getWidth(), h = getHeight();
            float t = (android.os.SystemClock.elapsedRealtime() - born) / 1000f;
            for (int i = 0; i < 3; i++) {
                float bx = w * (0.2f + 0.6f * (0.5f + 0.5f * (float) Math.sin(t * 0.23f + i * 2.1f)));
                float by = h * (0.15f + 0.33f * i) + h * 0.07f * (float) Math.sin(t * 0.37f + i);
                float s = 0.7f + 0.3f * (float) Math.sin(t * 0.45f + i * 1.3f);
                blob.setAlpha(i == 1 ? 120 : 170);
                canvas.save();
                canvas.translate(bx, by);
                canvas.scale(s, s * 0.85f);
                canvas.drawCircle(0, 0, r, blob);
                canvas.restore();
            }
            for (int i = 0; i < STARS; i++) {
                float y = ((sy[i] - t * 0.01f * sz[i]) % 1f + 1f) % 1f * h;
                float tw = 0.5f + 0.5f * (float) Math.sin(t * 2.4f * sz[i] + sp[i]);
                star.setAlpha((int) (30 + 170 * tw * sz[i]));
                canvas.drawCircle(sx[i] * w, y, AndroidUtilities.dp(0.8f + 1.3f * sz[i]), star);
            }
            postInvalidateOnAnimation();
        }
    }

    private class PatternView extends View {

        private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint activePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final ArrayList<Integer> selected = new ArrayList<>();
        private float touchX, touchY;
        private boolean tracking;

        PatternView(Context context) {
            super(context);
            dotPaint.setColor(col(Theme.key_windowBackgroundWhiteHintText));
            activePaint.setColor(col(Theme.key_windowBackgroundWhiteBlueText4));
            linePaint.setColor(col(Theme.key_windowBackgroundWhiteBlueText4));
            linePaint.setAlpha(170);
            linePaint.setStyle(Paint.Style.STROKE);
            linePaint.setStrokeWidth(AndroidUtilities.dp(5));
            linePaint.setStrokeCap(Paint.Cap.ROUND);
            linePaint.setStrokeJoin(Paint.Join.ROUND);
        }

        void reset() {
            selected.clear();
            tracking = false;
            invalidate();
        }

        private float cx(int i) {
            float cell = getWidth() / 3f;
            return cell * (i % 3) + cell / 2f;
        }

        private float cy(int i) {
            float cell = getHeight() / 3f;
            return cell * (i / 3) + cell / 2f;
        }

        private int hit(float x, float y) {
            float r = Math.min(getWidth(), getHeight()) / 3f * 0.36f;
            for (int i = 0; i < 9; i++) {
                float dx = x - cx(i), dy = y - cy(i);
                if (dx * dx + dy * dy <= r * r) {
                    return i;
                }
            }
            return -1;
        }

        private void add(int i) {
            if (i < 0 || selected.contains(i)) {
                return;
            }
            if (!selected.isEmpty()) {
                // oraliqdagi nuqtani avtomatik qo'shish (masalan 0 -> 2 da 1)
                int last = selected.get(selected.size() - 1);
                int lr = last / 3, lc = last % 3, r = i / 3, c = i % 3;
                if ((lr + r) % 2 == 0 && (lc + c) % 2 == 0) {
                    int mid = ((lr + r) / 2) * 3 + (lc + c) / 2;
                    if (!selected.contains(mid)) {
                        selected.add(mid);
                    }
                }
            }
            selected.add(i);
            haptic(this);
        }

        @SuppressLint("ClickableViewAccessibility")
        @Override
        public boolean onTouchEvent(MotionEvent event) {
            touchX = event.getX();
            touchY = event.getY();
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    selected.clear();
                    tracking = true;
                    add(hit(touchX, touchY));
                    getParent().requestDisallowInterceptTouchEvent(true);
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (tracking) {
                        add(hit(touchX, touchY));
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    tracking = false;
                    if (selected.size() >= 4) {
                        StringBuilder sb = new StringBuilder();
                        for (int i : selected) {
                            sb.append(i);
                        }
                        submit(sb.toString());
                    } else if (!selected.isEmpty()) {
                        onError(org.telegram.messenger.MgLang.t("Kamida 4 ta nuqtani birlashtiring"));
                    }
                    break;
            }
            invalidate();
            return true;
        }

        @Override
        protected void onDraw(Canvas canvas) {
            boolean invisible = mode == MODE_VERIFY && MgConfig.isPatternInvisible(scope);
            if (!invisible && !selected.isEmpty()) {
                Path path = new Path();
                for (int k = 0; k < selected.size(); k++) {
                    int i = selected.get(k);
                    if (k == 0) {
                        path.moveTo(cx(i), cy(i));
                    } else {
                        path.lineTo(cx(i), cy(i));
                    }
                }
                if (tracking) {
                    path.lineTo(touchX, touchY);
                }
                canvas.drawPath(path, linePaint);
            }
            float r = AndroidUtilities.dp(7);
            float rActive = AndroidUtilities.dp(11);
            for (int i = 0; i < 9; i++) {
                boolean active = !invisible && selected.contains(i);
                canvas.drawCircle(cx(i), cy(i), active ? rActive : r, active ? activePaint : dotPaint);
            }
        }
    }
}
