/*
 * MilliyGram — norasmiy Telegram klienti.
 * GNU GPL v2 yoki keyingi versiya asosida tarqatiladi.
 */

package org.telegram.messenger;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.security.MessageDigest;
import java.util.Calendar;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Map;
import java.util.Set;

/**
 * MilliyGram sozlamalari va yordamchi funksiyalari.
 */
public class MgConfig {
    /** Second bottom tab: 0 as Telegram decides (News or Contacts), 1 always Contacts. */
    public static final String KEY_NEWS_TAB = "mg_news_tab";


    public static final String PREFS = "milliygram";

    public static final int SIMPLE_MODE_FONT_SIZE = 21;
    public static final int NORMAL_FONT_SIZE = 16;

    private static volatile SharedPreferences prefs;

    /**
     * Kept once found: Context.getSharedPreferences takes a process-wide lock on every call, and these settings are
     * read per chat while the chat list is sorted on the main thread (a 2 s freeze on accounts with many chats).
     */
    private static SharedPreferences prefs() {
        SharedPreferences p = prefs;
        if (p == null) {
            p = prefs = ApplicationLoader.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        }
        return p;
    }

    // ---------- Umumiy ----------

    public static boolean getBool(String key, boolean def) {
        try {
            return prefs().getBoolean(key, def);
        } catch (Throwable e) {
            return def;
        }
    }

    public static void setBool(String key, boolean value) {
        prefs().edit().putBoolean(key, value).apply();
    }

    public static String getString(String key, String def) {
        try {
            return prefs().getString(key, def);
        } catch (Throwable e) {
            return def;
        }
    }

    /** Akkaunt bo'yicha bildirishnomalar */
    public static boolean isAccountNotifyEnabled(int account) {
        return getBool("acc_notify_" + account, true);
    }

    public static void setAccountNotifyEnabled(int account, boolean on) {
        setBool("acc_notify_" + account, on);
        try {
            if (!on) {
                NotificationsController.getInstance(account).showNotifications();
            }
        } catch (Throwable ignore) {
        }
    }

    /** Arxiv qatori barcha jild tablarida ko'rinadimi */
    public static boolean isArchiveInAllTabs() {
        return getBool("archive_all_tabs", true);
    }

    public static void setString(String key, String value) {
        prefs().edit().putString(key, value).apply();
    }

    public static int getInt(String key, int def) {
        try {
            return prefs().getInt(key, def);
        } catch (Throwable e) {
            return def;
        }
    }

    public static void setInt(String key, int value) {
        prefs().edit().putInt(key, value).apply();
    }

    public static long getLong(String key, long def) {
        try {
            return prefs().getLong(key, def);
        } catch (Throwable e) {
            return def;
        }
    }

    public static void setLong(String key, long value) {
        prefs().edit().putLong(key, value).apply();
    }

    // ---------- Oddiy rejim (katta shrift) ----------

    public static boolean isSimpleMode() {
        return getBool("simple_mode", false);
    }

    public static void setSimpleMode(boolean enabled) {
        setBool("simple_mode", enabled);
        MgSimple.applyFont();
    }

    // ---------- Trafik tejash ----------

    public static boolean isTrafficSaver() {
        return getBool("traffic_saver", false);
    }

    public static void setTrafficSaver(boolean enabled) {
        setBool("traffic_saver", enabled);
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (!UserConfig.getInstance(a).isClientActivated()) {
                continue;
            }
            try {
                DownloadController dc = DownloadController.getInstance(a);
                // 0 = kam (low), 1 = o'rtacha (medium)
                int preset = enabled ? 0 : 1;
                dc.currentMobilePreset = preset;
                SharedPreferences.Editor editor = MessagesController.getMainSettings(a).edit();
                editor.putInt("currentMobilePreset", preset);
                editor.commit();
                dc.checkAutodownloadSettings();
            } catch (Throwable e) {
                FileLog.e(e);
            }
        }
    }

    // ---------- Fokus rejimi ----------

    public static boolean isFocusEnabled() {
        return getBool("focus_enabled", false);
    }

    /** Daqiqalarda, 00:00 dan boshlab. Standart: 22:00 - 07:00 */
    public static int getFocusStart() {
        return getInt("focus_start", 22 * 60);
    }

    public static int getFocusEnd() {
        return getInt("focus_end", 7 * 60);
    }

    public static boolean isFocusActiveNow() {
        if (!isFocusEnabled()) {
            return false;
        }
        Calendar c = Calendar.getInstance();
        int now = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
        int start = getFocusStart();
        int end = getFocusEnd();
        if (start == end) {
            return true;
        }
        if (start < end) {
            return now >= start && now < end;
        }
        return now >= start || now < end;
    }

    public static String formatMinutes(int minutes) {
        return String.format(java.util.Locale.US, "%02d:%02d", minutes / 60, minutes % 60);
    }

    // ---------- Bayramlar ----------

    public static boolean isHolidayDecorEnabled() {
        return getBool("holiday_decor", true);
    }

    /** Bugun bayram bo'lsa tabrik matni, aks holda null */
    public static String getHolidayGreeting() {
        Calendar c = Calendar.getInstance();
        int month = c.get(Calendar.MONTH) + 1;
        int day = c.get(Calendar.DAY_OF_MONTH);
        if (month == 1 && day == 1) {
            return org.telegram.messenger.MgLang.t("Yangi yil muborak! 🎄");
        } else if (month == 1 && day == 14) {
            return org.telegram.messenger.MgLang.t("Vatan himoyachilari kuni 🎖");
        } else if (month == 3 && day == 8) {
            return org.telegram.messenger.MgLang.t("8-mart muborak! 🌷");
        } else if (month == 3 && (day >= 20 && day <= 22)) {
            return org.telegram.messenger.MgLang.t("Navro'z muborak! 🌱");
        } else if (month == 5 && day == 9) {
            return org.telegram.messenger.MgLang.t("Xotira va qadrlash kuni 🕊");
        } else if (month == 9 && day == 1) {
            return org.telegram.messenger.MgLang.t("Mustaqillik kuni muborak! 🇺🇿");
        } else if (month == 10 && day == 1) {
            return org.telegram.messenger.MgLang.t("Ustoz va murabbiylar kuni 📚");
        } else if (month == 10 && day == 21) {
            return org.telegram.messenger.MgLang.t("O'zbek tili bayrami 📖");
        } else if (month == 12 && day == 8) {
            return org.telegram.messenger.MgLang.t("Konstitutsiya kuni 📜");
        } else if (month == 12 && day == 31) {
            return org.telegram.messenger.MgLang.t("Yangi yil arafasi 🎆");
        }
        return null;
    }

    public static CharSequence getMainTitle() {
        String title = "MilliyGram";
        if (isHolidayDecorEnabled()) {
            String greeting = getHolidayGreeting();
            if (greeting != null) {
                return title + " · " + greeting;
            }
        }
        return title;
    }

    // ---------- Jildlar ----------

    public static boolean isFolderIconTabs() {
        return getBool("folder_icon_tabs", true);
    }

    // ---------- Chatlarni PIN bilan qulflash ----------

    private static String lockedKey(int account) {
        return "locked_dialogs_" + account;
    }

    // Qulf "doira"lari: chat qulfi va yashirin bo'lim alohida kodga ega
    public static final String SCOPE_CHAT = "chat";
    public static final String SCOPE_HIDDEN = "hidden";

    private static String k(String scope, String chatKey, String hiddenKey) {
        if (SCOPE_HIDDEN.equals(scope)) {
            return hiddenKey;
        }
        if (scope != null && scope.startsWith("dlg_")) {
            return scope + "_" + chatKey; // chatning alohida paroli
        }
        return chatKey;
    }

    /** Bitta chatning alohida qulf "doirasi" */
    public static String dialogScope(int account, long dialogId) {
        return "dlg_" + account + "_" + dialogId;
    }

    public static boolean hasOwnLock(int account, long dialogId) {
        return hasLock(dialogScope(account, dialogId));
    }

    /** Chatni ochish uchun qaysi kod so'raladi */
    public static String lockScopeFor(int account, long dialogId) {
        return hasOwnLock(account, dialogId) ? dialogScope(account, dialogId) : SCOPE_CHAT;
    }

    public static boolean hasLock(String scope) {
        return prefs().contains(k(scope, "chat_pin_hash", "hidden_pin_hash"));
    }

    public static boolean checkLock(String scope, String secret) {
        String key = k(scope, "chat_pin_hash", "hidden_pin_hash");
        String h = prefs().getString(key, null);
        if (h == null) {
            return false;
        }
        if (h.startsWith(HASH_V2)) {
            return verifyV2(h, secret);
        }
        // eski (tuzsiz SHA-256) format: to'g'ri bo'lsa, yangi formatga ko'chiramiz
        if (h.equals(legacyHash(secret))) {
            prefs().edit().putString(key, hash(secret)).apply();
            return true;
        }
        return false;
    }

    public static void removeLock(String scope) {
        SharedPreferences.Editor editor = prefs().edit();
        editor.remove(k(scope, "chat_pin_hash", "hidden_pin_hash"));
        editor.remove(k(scope, "lock_type", "hidden_lock_type"));
        editor.remove(k(scope, "chat_pin_len", "hidden_pin_len"));
        editor.apply();
    }

    // eski API — chat qulfi uchun
    public static boolean hasPin() {
        return hasLock(SCOPE_CHAT);
    }

    public static void setPin(String pin) {
        prefs().edit().putString("chat_pin_hash", hash(pin)).apply();
    }

    public static boolean checkPin(String pin) {
        return checkLock(SCOPE_CHAT, pin);
    }

    public static void removePinAndLocks() {
        SharedPreferences.Editor editor = prefs().edit();
        editor.remove("chat_pin_hash");
        editor.remove("lock_type");
        editor.remove("chat_pin_len");
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            editor.remove(lockedKey(a));
        }
        editor.apply();
    }

    public static Set<String> getLockedDialogs(int account) {
        try {
            return new HashSet<>(prefs().getStringSet(lockedKey(account), new HashSet<>()));
        } catch (Throwable e) {
            return new HashSet<>();
        }
    }

    public static int getLockedCount() {
        int count = 0;
        for (int a = 0; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            count += getLockedDialogs(a).size();
        }
        return count;
    }

    public static boolean isDialogLocked(int account, long dialogId) {
        if (dialogId == 0 || !hasPin() && !hasOwnLock(account, dialogId)) {
            return false;
        }
        return getLockedDialogs(account).contains(String.valueOf(dialogId));
    }

    public static void setDialogLocked(int account, long dialogId, boolean locked) {
        Set<String> set = getLockedDialogs(account);
        if (locked) {
            set.add(String.valueOf(dialogId));
        } else {
            set.remove(String.valueOf(dialogId));
        }
        prefs().edit().putStringSet(lockedKey(account), set).apply();
    }

    // PIN xeshi: har bir kod uchun tasodifiy tuz + PBKDF2 (ko'p marta takrorlanadi — tanlab topish qiyin)
    private static final String HASH_V2 = "v2$";
    private static final int PBKDF2_ITERATIONS = 20000;

    private static String hex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format("%02x", b));
        }
        return sb.toString();
    }

    private static byte[] unhex(String s) {
        byte[] out = new byte[s.length() / 2];
        for (int i = 0; i < out.length; i++) {
            out[i] = (byte) Integer.parseInt(s.substring(i * 2, i * 2 + 2), 16);
        }
        return out;
    }

    private static byte[] pbkdf2(String secret, byte[] salt, int iterations) throws Exception {
        javax.crypto.spec.PBEKeySpec spec = new javax.crypto.spec.PBEKeySpec(secret.toCharArray(), salt, iterations, 256);
        try {
            return javax.crypto.SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).getEncoded();
        } finally {
            spec.clearPassword();
        }
    }

    /** v2$<takror>$<tuz>$<xesh> */
    private static String hash(String pin) {
        try {
            byte[] salt = new byte[16];
            new java.security.SecureRandom().nextBytes(salt);
            return HASH_V2 + PBKDF2_ITERATIONS + "$" + hex(salt) + "$" + hex(pbkdf2(pin, salt, PBKDF2_ITERATIONS));
        } catch (Throwable e) {
            FileLog.e(e);
            return legacyHash(pin);
        }
    }

    private static boolean verifyV2(String stored, String secret) {
        try {
            String[] parts = stored.substring(HASH_V2.length()).split("\\$");
            if (parts.length != 3) {
                return false;
            }
            byte[] expected = unhex(parts[2]);
            byte[] actual = pbkdf2(secret, unhex(parts[1]), Integer.parseInt(parts[0]));
            return MessageDigest.isEqual(expected, actual);
        } catch (Throwable e) {
            FileLog.e(e);
            return false;
        }
    }

    private static String legacyHash(String pin) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] bytes = md.digest(("milliygram:" + pin).getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : bytes) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Throwable e) {
            return pin;
        }
    }

    // ---------- Noto'g'ri urinishlar cheklovi ----------

    private static final int FREE_ATTEMPTS = 5;

    /** Qulf vaqtincha bloklangan bo'lsa, qolgan vaqt (ms), aks holda 0 */
    public static long getLockoutRemaining(String scope) {
        long until = 0;
        try {
            until = prefs().getLong("lock_until_" + scope, 0);
        } catch (Throwable ignore) {
        }
        long left = until - System.currentTimeMillis();
        // soat orqaga surilgan bo'lsa ham 10 daqiqadan ortiq kuttirmaydi
        return left > 0 ? Math.min(left, 10 * 60 * 1000L) : 0;
    }

    /** Noto'g'ri urinishni hisobga oladi: 5 tadan keyin 30 s, keyin har safar ikki barobar (10 daqiqagacha) */
    public static void onLockFailed(String scope) {
        int fails = getInt("lock_fail_" + scope, 0) + 1;
        SharedPreferences.Editor editor = prefs().edit().putInt("lock_fail_" + scope, fails);
        if (fails >= FREE_ATTEMPTS) {
            long delay = Math.min(30_000L << Math.min(fails - FREE_ATTEMPTS, 5), 10 * 60 * 1000L);
            editor.putLong("lock_until_" + scope, System.currentTimeMillis() + delay);
        }
        editor.apply();
    }

    public static void onLockSuccess(String scope) {
        prefs().edit().remove("lock_fail_" + scope).remove("lock_until_" + scope).apply();
    }

    // ---------- Qulf turi (PIN / grafik kalit) ----------

    public static final String LOCK_PIN = "pin";
    public static final String LOCK_PATTERN = "pattern";
    public static final String PATTERN_PREFIX = "pat:";

    public static String getLockType() {
        return getLockType(SCOPE_CHAT);
    }

    public static String getLockType(String scope) {
        try {
            String t = prefs().getString(k(scope, "lock_type", "hidden_lock_type"), LOCK_PIN);
            return LOCK_PATTERN.equals(t) ? LOCK_PATTERN : LOCK_PIN;
        } catch (Throwable e) {
            return LOCK_PIN;
        }
    }

    /** Yangi qulf kodini saqlaydi (PIN yoki grafik kalit ketma-ketligi) */
    public static void setLock(String type, String secret) {
        setLock(SCOPE_CHAT, type, secret);
    }

    public static void setLock(String scope, String type, String secret) {
        boolean pattern = LOCK_PATTERN.equals(type);
        prefs().edit()
                .putString(k(scope, "chat_pin_hash", "hidden_pin_hash"), hash(pattern ? PATTERN_PREFIX + secret : secret))
                .putString(k(scope, "lock_type", "hidden_lock_type"), pattern ? LOCK_PATTERN : LOCK_PIN)
                .putInt(k(scope, "chat_pin_len", "hidden_pin_len"), pattern ? 0 : secret.length())
                .apply();
    }

    public static int getPinLength() {
        return getPinLength(SCOPE_CHAT);
    }

    public static int getPinLength(String scope) {
        return getInt(k(scope, "chat_pin_len", "hidden_pin_len"), 0);
    }

    public static void setPinLength(int len) {
        setPinLength(SCOPE_CHAT, len);
    }

    public static void setPinLength(String scope, int len) {
        setInt(k(scope, "chat_pin_len", "hidden_pin_len"), len);
    }

    public static boolean isFingerprintEnabled() {
        return isFingerprintEnabled(SCOPE_CHAT);
    }

    public static boolean isFingerprintEnabled(String scope) {
        return getBool(k(scope, "lock_fingerprint", "hidden_lock_fingerprint"), true);
    }

    public static String fingerprintKey(String scope) {
        return k(scope, "lock_fingerprint", "hidden_lock_fingerprint");
    }

    public static boolean isLockVibrate() {
        return getBool("lock_vibrate", true);
    }

    public static boolean isPatternInvisible() {
        return isPatternInvisible(SCOPE_CHAT);
    }

    public static boolean isPatternInvisible(String scope) {
        return getBool(k(scope, "pattern_invisible", "hidden_pattern_invisible"), false);
    }

    public static String patternInvisibleKey(String scope) {
        return k(scope, "pattern_invisible", "hidden_pattern_invisible");
    }

    /** Yashirin bo'limga parolsiz kirish */
    public static boolean isHiddenNoPin() {
        return getBool("hidden_no_pin", false);
    }

    public static boolean isHiddenInSettings() {
        return getBool("hidden_in_settings", true);
    }

    // ---------- Akkauntlarni yashirish ----------

    public static boolean isAccountHidden(int account) {
        return getBool("hidden_account_" + account, false);
    }

    public static void setAccountHidden(int account, boolean hidden) {
        setBool("hidden_account_" + account, hidden);
    }

    public static boolean isHiddenAccountNotify() {
        return getBool("hidden_account_notify", false);
    }

    // ---------- Akkaunt: taxallus, asosiy akkaunt ----------

    public static String getAccountAlias(int account) {
        String v = getString("account_alias_" + account, "");
        return v == null ? "" : v.trim();
    }

    public static void setAccountAlias(int account, String alias) {
        setString("account_alias_" + account, alias == null ? "" : alias.trim());
    }

    /** Ilova ochilganda tanlanadigan asosiy akkaunt (-1 — oxirgi ochilgan) */
    public static int getMainAccount() {
        return getInt("main_account", -1);
    }

    public static void setMainAccount(int account) {
        setInt("main_account", account);
    }

    // ---------- Silkitib yashirish ----------

    public static boolean isShakeToHide() {
        return getBool("shake_to_hide", true);
    }

    // ---------- Yolg'on ism ----------

    /** O'z profilingiz uchun faqat shu qurilmada ko'rinadigan boshqa ism (bo'sh bo'lsa o'chirilgan) */
    private static volatile String fakeNameCache;

    public static String getFakeName() {
        String cached = fakeNameCache;
        if (cached != null) {
            return cached;
        }
        String n = "";
        try {
            if (ApplicationLoader.applicationContext != null) {
                n = prefs().getString("fake_name", "");
                n = n == null ? "" : n.trim();
                fakeNameCache = n;
            }
        } catch (Throwable ignore) {
        }
        return n;
    }

    public static void setFakeName(String name) {
        String n = name == null ? "" : name.trim();
        prefs().edit().putString("fake_name", n).apply();
        fakeNameCache = n;
    }

    // ---------- Yashirin bo'lim ----------

    private static final Object hiddenSync = new Object();
    private static final java.util.HashMap<Integer, HashSet<Long>> hiddenCache = new java.util.HashMap<>();

    private static String hiddenKey(int account) {
        return "hidden_dialogs_" + account;
    }

    private static String hiddenEncKey(int account) {
        return "hidden_enc_" + account;
    }

    /** Yashirin ro'yxatni shifrlab saqlaydi; Keystore ishlamasa — eski usulda */
    private static void saveHidden(int account, java.util.Collection<Long> set) {
        String enc = MgSecure.encrypt(android.text.TextUtils.join(",", set));
        SharedPreferences.Editor editor = prefs().edit();
        if (enc != null) {
            editor.putString(hiddenEncKey(account), enc).remove(hiddenKey(account));
        } else {
            HashSet<String> strings = new HashSet<>();
            for (Long id : set) {
                strings.add(String.valueOf(id));
            }
            editor.putStringSet(hiddenKey(account), strings).remove(hiddenEncKey(account));
        }
        editor.apply();
    }

    /** Barcha yashirin chatlar: PIN bo'limi + iborali yashirin chatlar (hamma joyda yashirish uchun) */
    public static HashSet<Long> getHiddenDialogs(int account) {
        HashSet<Long> spaces = MgHiddenSpaces.all(account);
        if (spaces.isEmpty()) {
            return getLegacyHidden(account);
        }
        HashSet<Long> out = new HashSet<>(getLegacyHidden(account));
        out.addAll(spaces);
        return out;
    }

    /** Faqat PIN bilan ochiladigan yashirin bo'lim chatlari */
    public static HashSet<Long> getLegacyHidden(int account) {
        synchronized (hiddenSync) {
            HashSet<Long> cached = hiddenCache.get(account);
            if (cached != null) {
                return cached;
            }
            HashSet<Long> result = new HashSet<>();
            try {
                String enc = prefs().getString(hiddenEncKey(account), null);
                if (enc != null) {
                    String plain = MgSecure.decrypt(enc);
                    if (plain == null) {
                        return result; // Keystore vaqtincha ishlamadi — keshlamaymiz, keyin qayta urinamiz
                    }
                    if (!plain.isEmpty()) {
                        for (String s : plain.split(",")) {
                            try {
                                result.add(Long.parseLong(s));
                            } catch (NumberFormatException ignore) {
                            }
                        }
                    }
                } else {
                    // eski ochiq ro'yxat — o'qib, shifrlangan ko'rinishga ko'chiramiz
                    for (String s : prefs().getStringSet(hiddenKey(account), new HashSet<>())) {
                        try {
                            result.add(Long.parseLong(s));
                        } catch (NumberFormatException ignore) {
                        }
                    }
                    if (!result.isEmpty()) {
                        saveHidden(account, result);
                    }
                }
            } catch (Throwable e) {
                FileLog.e(e);
            }
            hiddenCache.put(account, result);
            return result;
        }
    }

    public static boolean isDialogHidden(int account, long dialogId) {
        if (dialogId == 0) {
            return false;
        }
        HashSet<Long> set = getLegacyHidden(account);
        return !set.isEmpty() && set.contains(dialogId) || MgHiddenSpaces.contains(account, dialogId);
    }

    public static void setDialogHidden(int account, long dialogId, boolean hidden) {
        synchronized (hiddenSync) {
            if (hiddenCache.get(account) == null && prefs().contains(hiddenEncKey(account)) && getLegacyHidden(account).isEmpty()
                    && hiddenCache.get(account) == null) {
                FileLog.e("MgConfig: hidden list unavailable, not overwriting");
                return;
            }
            HashSet<Long> set = new HashSet<>(getLegacyHidden(account));
            if (hidden) {
                set.add(dialogId);
            } else {
                set.remove(dialogId);
            }
            saveHidden(account, set);
            hiddenCache.put(account, set);
        }
    }

    public static boolean isHiddenNotifyEnabled() {
        return getBool("hidden_notify", false);
    }

    /** Yashirin rejim: ro'yxatda faqat yashirin chatlar qoladi */
    public static java.util.ArrayList<org.telegram.tgnet.TLRPC.Dialog> onlyHidden(int account, java.util.ArrayList<org.telegram.tgnet.TLRPC.Dialog> dialogs) {
        return onlyHidden(account, dialogs, null);
    }

    /** space == null — PIN bo'limi; aks holda shu iboraning chatlari */
    public static java.util.ArrayList<org.telegram.tgnet.TLRPC.Dialog> onlyHidden(int account, java.util.ArrayList<org.telegram.tgnet.TLRPC.Dialog> dialogs, String space) {
        java.util.ArrayList<org.telegram.tgnet.TLRPC.Dialog> result = new java.util.ArrayList<>();
        if (dialogs == null) {
            return result;
        }
        HashSet<Long> hidden = space == null ? getLegacyHidden(account) : MgHiddenSpaces.dialogs(account, space);
        if (hidden.isEmpty()) {
            return result;
        }
        for (int i = 0, n = dialogs.size(); i < n; i++) {
            org.telegram.tgnet.TLRPC.Dialog d = dialogs.get(i);
            if (d != null && hidden.contains(d.id)) {
                result.add(d);
            }
        }
        return result;
    }

    /** Ro'yxatdan yashirin chatlarni olib tashlaydi (asl ro'yxat o'zgarmaydi) */
    public static java.util.ArrayList<org.telegram.tgnet.TLRPC.Dialog> filterHidden(int account, java.util.ArrayList<org.telegram.tgnet.TLRPC.Dialog> dialogs) {
        if (dialogs == null) {
            return null;
        }
        HashSet<Long> hidden = getHiddenDialogs(account);
        if (hidden.isEmpty()) {
            return dialogs;
        }
        boolean found = false;
        for (int i = 0, n = dialogs.size(); i < n; i++) {
            org.telegram.tgnet.TLRPC.Dialog d = dialogs.get(i);
            if (d != null && hidden.contains(d.id)) {
                found = true;
                break;
            }
        }
        if (!found) {
            return dialogs;
        }
        java.util.ArrayList<org.telegram.tgnet.TLRPC.Dialog> result = new java.util.ArrayList<>(dialogs.size());
        for (int i = 0, n = dialogs.size(); i < n; i++) {
            org.telegram.tgnet.TLRPC.Dialog d = dialogs.get(i);
            if (d == null || !hidden.contains(d.id)) {
                result.add(d);
            }
        }
        return result;
    }

    // ---------- Sozlamalar zaxirasi ----------

    /** Sozlamalarni JSON matn ko'rinishida (PIN va qulflangan chatlarsiz) */
    public static String exportSettings() {
        try {
            JSONObject json = new JSONObject();
            json.put("app", "MilliyGram");
            json.put("version", 1);
            JSONObject values = new JSONObject();
            for (Map.Entry<String, ?> e : prefs().getAll().entrySet()) {
                String key = e.getKey();
                if (key.startsWith("chat_pin") || key.equals("mg_ad_recs") || key.startsWith("ad_mode_") || key.startsWith("fwd_sets") || key.startsWith("fwd_last_") || key.equals("qibla_gps") || key.startsWith("upd_") || key.startsWith("gbt_") || key.startsWith("lock_fail_") || key.startsWith("lock_until_") || key.startsWith("dlg_") || key.startsWith("hidden_pin") || key.startsWith("hidden_lock") || key.startsWith("locked_dialogs_") || key.startsWith("hidden_dialogs_") || key.startsWith("hidden_enc_") || key.startsWith("hs_") || key.startsWith("ghr_") || key.startsWith("hidden_account_") || key.startsWith("ghost_") || key.startsWith("account_alias_") || key.startsWith("mg_local_folders_") || key.equals("main_account") || key.equals("lock_type") || key.equals("fake_name")) {
                    continue;
                }
                Object v = e.getValue();
                if (v instanceof Boolean || v instanceof Integer || v instanceof String || v instanceof Long || v instanceof Float) {
                    JSONObject item = new JSONObject();
                    item.put("t", v.getClass().getSimpleName());
                    item.put("v", v);
                    values.put(key, item);
                }
            }
            json.put("values", values);
            return json.toString();
        } catch (Throwable e) {
            FileLog.e(e);
            return null;
        }
    }

    /** @return import qilingan sozlamalar soni, xato bo'lsa -1 */
    public static int importSettings(String text) {
        try {
            JSONObject json = new JSONObject(text.trim());
            if (!"MilliyGram".equals(json.optString("app"))) {
                return -1;
            }
            JSONObject values = json.getJSONObject("values");
            SharedPreferences.Editor editor = prefs().edit();
            int count = 0;
            Iterator<String> keys = values.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                if (key.startsWith("chat_pin") || key.equals("mg_ad_recs") || key.startsWith("ad_mode_") || key.startsWith("fwd_sets") || key.startsWith("fwd_last_") || key.equals("qibla_gps") || key.startsWith("upd_") || key.startsWith("gbt_") || key.startsWith("lock_fail_") || key.startsWith("lock_until_") || key.startsWith("dlg_") || key.startsWith("hidden_pin") || key.startsWith("hidden_lock") || key.startsWith("locked_dialogs_") || key.startsWith("hidden_dialogs_") || key.startsWith("hidden_enc_") || key.startsWith("hs_") || key.startsWith("ghr_") || key.startsWith("hidden_account_") || key.startsWith("ghost_") || key.startsWith("account_alias_") || key.startsWith("mg_local_folders_") || key.equals("main_account") || key.equals("lock_type") || key.equals("fake_name")) {
                    continue;
                }
                JSONObject item = values.getJSONObject(key);
                String t = item.optString("t");
                switch (t) {
                    case "Boolean":
                        editor.putBoolean(key, item.getBoolean("v"));
                        break;
                    case "Integer":
                        editor.putInt(key, item.getInt("v"));
                        break;
                    case "Long":
                        editor.putLong(key, item.getLong("v"));
                        break;
                    case "Float":
                        editor.putFloat(key, (float) item.getDouble("v"));
                        break;
                    case "String":
                        editor.putString(key, item.getString("v"));
                        break;
                    default:
                        continue;
                }
                count++;
            }
            editor.commit();
            // bog'liq sozlamalarni qo'llash
            setSimpleMode(isSimpleMode());
            setTrafficSaver(isTrafficSaver());
            return count;
        } catch (Throwable e) {
            FileLog.e(e);
            return -1;
        }
    }
}
