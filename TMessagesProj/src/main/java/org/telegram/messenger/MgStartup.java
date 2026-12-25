/*
 * MilliyGram — norasmiy Telegram klienti.
 * GNU GPL v2 yoki keyingi versiya asosida tarqatiladi.
 */

package org.telegram.messenger;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Looper;

import java.io.File;
import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/**
 * Does the disk reads of a cold start off the main thread.
 * <p>
 * A push wakes the process in the background; the main thread then read every account's settings one file after
 * another, which took over 5 s on slow phones: most of our ANRs. Here the same files are read first by a thread of their
 * own. Whatever can wait (a push, the keep-alive service) waits for it without holding the main thread; an opened screen
 * doesn't wait, it only finds a part of the work done already.
 * <p>
 * The thread only fills Android's own caches. It must not create accounts' controllers: postInitApplication() does.
 */
public final class MgStartup {

    /** Never written to: stands for the settings of an account slot that was never used. */
    private static final String EMPTY_PREFS = "mg_empty";
    private static final int MAX_WARM_FILE = 4 * 1024 * 1024;

    private static final CountDownLatch warm = new CountDownLatch(1);
    private static final ArrayList<Runnable> waiting = new ArrayList<>();
    private static boolean finished;

    private MgStartup() {
    }

    /** From Application.onCreate(), as early as possible. */
    static void begin(Context context) {
        final Thread thread = new Thread(() -> {
            try {
                warmUp(context);
            } catch (Throwable e) {
                android.util.Log.e("milliygram", "startup warm-up", e); // FileLog is not ready yet
            } finally {
                finish();
            }
        }, "mg-startup");
        thread.start();
    }

    private static void warmUp(Context context) {
        final ArrayList<String> names = new ArrayList<>();
        names.add("userconfing");
        names.add("mainconfig");
        names.add("Notifications");
        names.add("emoji");
        names.add(MgConfig.PREFS);
        names.add("background_activity");
        names.add(EMPTY_PREFS);
        final ArrayList<Integer> accounts = new ArrayList<>();
        accounts.add(0);
        for (int a = 1; a < UserConfig.MAX_ACCOUNT_COUNT; a++) {
            if (isSlotUsed(context, a)) {
                accounts.add(a);
                names.add("userconfig" + a);
                names.add("mainconfig" + a);
                names.add("Notifications" + a);
                names.add("emoji" + a);
            }
        }
        // Android reads each file on a thread of its own: start them all, then wait for all.
        final ArrayList<SharedPreferences> opened = new ArrayList<>(names.size());
        for (int i = 0; i < names.size(); i++) {
            opened.add(context.getSharedPreferences(names.get(i), Context.MODE_PRIVATE));
        }
        for (int i = 0; i < opened.size(); i++) {
            opened.get(i).contains("");
        }

        // These are read later by the main thread (the language file, the connections' keys): bring them to memory.
        final File files = context.getFilesDir();
        final File[] list = files == null ? null : files.listFiles();
        if (list != null) {
            for (File file : list) {
                final String name = file.getName();
                if (name.endsWith(".xml") || name.startsWith("tgnet.dat")) {
                    touch(file);
                }
            }
            for (int i = 1; i < accounts.size(); i++) {
                touch(new File(files, "account" + accounts.get(i) + "/tgnet.dat"));
            }
        }
    }

    private static void touch(File file) {
        if (!file.isFile() || file.length() > MAX_WARM_FILE) {
            return;
        }
        final byte[] buffer = new byte[64 * 1024];
        try (FileInputStream stream = new FileInputStream(file)) {
            while (stream.read(buffer) > 0) {
                // only to have it in the page cache
            }
        } catch (Throwable ignore) {
        }
    }

    private static boolean isSlotUsed(Context context, int account) {
        try {
            final File dir = new File(context.getApplicationInfo().dataDir, "shared_prefs");
            return new File(dir, "userconfig" + account + ".xml").exists()
                    || new File(dir, "userconfig" + account + ".xml.bak").exists();
        } catch (Throwable e) {
            return true;
        }
    }

    /** What loadConfig() reads. An unused slot has only default values, one shared empty file gives them all. */
    static SharedPreferences configFor(UserConfig config, int account) {
        final Context context = ApplicationLoader.applicationContext;
        if (account != 0 && !isSlotUsed(context, account)) {
            return context.getSharedPreferences(EMPTY_PREFS, Context.MODE_PRIVATE);
        }
        return config.getPreferences();
    }

    private static void finish() {
        final ArrayList<Runnable> run;
        synchronized (waiting) {
            finished = true;
            run = new ArrayList<>(waiting);
            waiting.clear();
        }
        warm.countDown();
        for (int i = 0; i < run.size(); i++) {
            AndroidUtilities.runOnUIThread(run.get(i));
        }
    }

    /** Runs it on the main thread once the settings are in memory (in a later loop turn if they already are). */
    static void whenWarm(Runnable runnable) {
        synchronized (waiting) {
            if (!finished) {
                waiting.add(runnable);
                return;
            }
        }
        AndroidUtilities.runOnUIThread(runnable);
    }

    /** For the threads a push comes on. Never blocks the main thread. */
    static void await(long timeoutMs) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            return;
        }
        try {
            warm.await(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
