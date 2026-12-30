/*
 * MilliyGram — norasmiy Telegram klienti.
 * GNU GPL v2 yoki keyingi versiya asosida tarqatiladi.
 */

package org.telegram.ui;

import android.content.Context;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MgLang;
import org.telegram.messenger.R;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.ConnectionsManager;
import org.telegram.tgnet.TLMethod;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.*;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.AlertsCreator;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;

/**
 * A'zolar ro'yxatida belgilanganlar bilan ommaviy amallar:
 *  - boshqa guruh/kanalga qo'shish (ketma-ket, Telegram cheklovlariga rioya qilib);
 *  - guruh/kanaldan chiqarish.
 * Maxfiylik sozlamasi ruxsat bermaganlar uchun oxirida Telegram'ning "taklif havolasini yuborish" oynasi chiqadi.
 */
public final class MgMemberBulk {

    private static final long ADD_DELAY_MS = 1500;
    private static final long KICK_DELAY_MS = 400;
    private static final int MAX_AUTO_WAIT_SEC = 60;

    private MgMemberBulk() {
    }

    // ======================= Boshqa guruhga qo'shish =======================

    public static void pickTargetAndAdd(BaseFragment fragment, long sourceChatId, ArrayList<Long> userIds, Runnable onDone) {
        if (fragment == null || userIds == null || userIds.isEmpty()) {
            return;
        }
        final int account = fragment.getCurrentAccount();
        Bundle args = new Bundle();
        args.putBoolean("onlySelect", true);
        args.putInt("dialogsType", DialogsActivity.DIALOGS_TYPE_ADD_USERS_TO);
        args.putBoolean("resetDelegate", false);
        args.putBoolean("closeFragment", false);
        DialogsActivity picker = new DialogsActivity(args);
        picker.setDelegate((picker1, dids, message, param, notify, scheduleDate, scheduleRepeatPeriod, topicsFragment) -> {
            if (dids == null || dids.isEmpty() || picker1.getParentActivity() == null) {
                return true;
            }
            long did = dids.get(0).dialogId;
            TLGen_Chat chat = did < 0 ? MessagesController.getInstance(account).getChat(-did) : null;
            if (chat == null) {
                BulletinFactory.of(picker1).createErrorBulletin(MgLang.t("Guruh yoki kanalni tanlang")).show();
                return true;
            }
            if (chat.id == sourceChatId) {
                BulletinFactory.of(picker1).createErrorBulletin(MgLang.t("Ular allaqachon shu guruhda")).show();
                return true;
            }
            if (!ChatObject.canAddUsers(chat)) {
                BulletinFactory.of(picker1).createErrorBulletin(MgLang.t("Bu yerga a'zo qo'shishga ruxsatingiz yo'q")).show();
                return true;
            }
            AlertDialog.Builder b = new AlertDialog.Builder(picker1.getParentActivity(), picker1.getResourceProvider());
            b.setTitle(ChatObject.isChannelAndNotMegaGroup(chat) ? MgLang.t("Kanalga qo'shish") : MgLang.t("Guruhga qo'shish"));
            b.setMessage(AndroidUtilities.replaceTags("**" + userIds.size() + " " + MgLang.t("ta a'zo") + "** → **" + chat.title + "**\n\n"
                    + MgLang.t("Telegram bir vaqtda ko'p odam qo'shishni cheklaydi: a'zolar birma-bir, oraliq bilan qo'shiladi. Kontaktingizda bo'lmaganlarni juda ko'p qo'shish akkauntni vaqtincha cheklashi mumkin.")
                    + "\n\n" + MgLang.t("Maxfiylik sozlamasi ruxsat bermaganlarga oxirida taklif havolasini yuborish taklif qilinadi.")));
            b.setPositiveButton(MgLang.t("Qo'shish"), (d, w) -> {
                picker1.finishFragment();
                AndroidUtilities.runOnUIThread(() -> new AddRun(fragment, chat, userIds, onDone).start(), 300);
            });
            b.setNegativeButton(MgLang.t("Bekor qilish"), null);
            picker1.showDialog(b.create());
            return true;
        });
        fragment.presentFragment(picker);
    }

    private static final class AddRun {
        final BaseFragment fragment;
        final int account;
        final TLGen_Chat target;
        final ArrayList<Long> ids;
        final Runnable onDone;
        final TLGen_messages_InvitedUsers restricted = new TLGen_messages_InvitedUsers();
        int index, added, privacy, failed;
        String stopReason;
        boolean cancelled;
        AlertDialog progress;
        TextView status;

        AddRun(BaseFragment fragment, TLGen_Chat target, ArrayList<Long> ids, Runnable onDone) {
            this.fragment = fragment;
            this.account = fragment.getCurrentAccount();
            this.target = target;
            this.ids = new ArrayList<>(ids);
            this.onDone = onDone;
            restricted.updates = new TLGen_Updates_updates();
        }

        void start() {
            TextView[] st = new TextView[1];
            progress = showProgress(fragment, MgLang.t("Qo'shilmoqda…"), ids.size(), () -> cancelled = true, st);
            status = st[0];
            if (progress == null) {
                return;
            }
            step();
        }

        void setStatus(String extra) {
            if (status != null) {
                status.setText(Math.min(index, ids.size()) + " / " + ids.size()
                        + "\n" + MgLang.t("Qo'shildi: ") + added + "   " + MgLang.t("Ruxsat yo'q: ") + privacy
                        + (extra == null ? "" : "\n" + extra));
            }
        }

        void step() {
            if (cancelled || stopReason != null || index >= ids.size()) {
                finish();
                return;
            }
            MessagesController mc = MessagesController.getInstance(account);
            long uid = ids.get(index);
            TLGen_User user = mc.getUser(uid);
            if (user == null || uid == UserConfig.getInstance(account).getClientUserId()) {
                failed++;
                index++;
                setStatus(null);
                AndroidUtilities.runOnUIThread(this::step);
                return;
            }
            final String[] err = new String[1];
            final boolean[] handled = new boolean[1];
            mc.addUserToChat(target.id, user, 50, null, null, true, null, error -> {
                err[0] = error == null ? "ERROR" : error.text;
                return false;
            }, invited -> {
                if (handled[0]) {
                    return;
                }
                handled[0] = true;
                // xato (onError) shu oqimga keyinroq tushadi — biroz kutib natijani o'qiymiz
                AndroidUtilities.runOnUIThread(() -> afterOne(user, invited, err[0]), 80);
            });
        }

        void afterOne(TLGen_User user, TLGen_messages_InvitedUsers invited, String error) {
            if (invited != null && !invited.missing_invitees.isEmpty()) {
                privacy++;
                restricted.missing_invitees.addAll(invited.missing_invitees);
            } else if (error == null) {
                added++;
            } else if (error.startsWith("FLOOD_WAIT_")) {
                int sec = Utilities.parseInt(error);
                if (sec > 0 && sec <= MAX_AUTO_WAIT_SEC) {
                    setStatus(MgLang.t("Telegram cheklovi: ") + sec + MgLang.t(" soniya kutilmoqda…"));
                    AndroidUtilities.runOnUIThread(this::step, (sec + 1) * 1000L);
                    return;
                }
                stopReason = MgLang.t("Telegram vaqtincha cheklov qo'ydi. Birozdan keyin qayta urinib ko'ring.");
            } else if ("PEER_FLOOD".equals(error)) {
                stopReason = MgLang.t("Telegram akkauntingizga vaqtincha cheklov qo'ydi (juda ko'p odam qo'shildi). Bir necha soat yoki kundan keyin urinib ko'ring.");
            } else if ("USERS_TOO_MUCH".equals(error) || "CHANNELS_TOO_MUCH".equals(error)) {
                stopReason = MgLang.t("Guruh/kanal a'zolar chegarasiga yetdi.");
            } else if ("CHAT_ADMIN_REQUIRED".equals(error) || "CHAT_WRITE_FORBIDDEN".equals(error) || "CHAT_INVITE_REQUIRED".equals(error)
                    || "CHANNEL_PRIVATE".equals(error) || "USER_BANNED_IN_CHANNEL".equals(error)) {
                stopReason = MgLang.t("Bu guruh/kanalga a'zo qo'shishga ruxsatingiz yo'q.");
            } else if ("USER_PRIVACY_RESTRICTED".equals(error) || "USER_NOT_MUTUAL_CONTACT".equals(error)) {
                privacy++;
                TLGen_MissingInvitee mi = new TLGen_MissingInvitee();
                mi.user_id = user.id;
                restricted.missing_invitees.add(mi);
            } else {
                failed++;
            }
            index++;
            setStatus(null);
            AndroidUtilities.runOnUIThread(this::step, ADD_DELAY_MS);
        }

        void finish() {
            dismiss(progress);
            StringBuilder sb = new StringBuilder();
            sb.append(MgLang.t("Qo'shildi: ")).append(added);
            if (privacy > 0) {
                sb.append(", ").append(MgLang.t("ruxsat yo'q: ")).append(privacy);
            }
            if (failed > 0) {
                sb.append(", ").append(MgLang.t("xato: ")).append(failed);
            }
            if (stopReason != null || cancelled) {
                showInfo(fragment, MgLang.t("To'xtatildi"),
                        sb + "\n" + MgLang.t("Qayta ishlanmadi: ") + (ids.size() - index) + (stopReason == null ? "" : "\n\n" + stopReason));
            } else if (fragment.getParentActivity() != null) {
                BulletinFactory.of(fragment).createSimpleBulletin(R.raw.contact_check, target.title + " — " + sb).show();
            }
            if (!restricted.missing_invitees.isEmpty()) {
                // Telegram'ning o'z oynasi: taklif havolasini yuborish
                AndroidUtilities.runOnUIThread(() -> AlertsCreator.checkRestrictedInviteUsers(account, target, restricted), 600);
            }
            MessagesController.getInstance(account).loadFullChat(target.id, 0, true);
            if (onDone != null) {
                onDone.run();
            }
        }
    }

    // ======================= Chiqarish =======================

    public interface OnKicked {
        void run(long userId);
    }

    public static void confirmKick(BaseFragment fragment, TLGen_Chat chat, ArrayList<Long> ids, int skippedAdmins, OnKicked onKicked, Runnable onDone) {
        Context ctx = fragment == null ? null : fragment.getParentActivity();
        if (ctx == null || chat == null) {
            return;
        }
        if (ids.isEmpty()) {
            BulletinFactory.of(fragment).createErrorBulletin(skippedAdmins > 0
                    ? MgLang.t("Adminlarni bu yerdan chiqarib bo'lmaydi") : MgLang.t("Chiqariladigan a'zo yo'q")).show();
            return;
        }
        AlertDialog.Builder b = new AlertDialog.Builder(ctx, fragment.getResourceProvider());
        b.setTitle(MgLang.t("A'zolarni chiqarish"));
        String msg = "**" + ids.size() + " " + MgLang.t("ta a'zo") + "** — **" + chat.title + "**\n" + MgLang.t("Tanlangan a'zolar guruhdan chiqariladi.");
        if (skippedAdmins > 0) {
            msg += "\n\n" + MgLang.t("Adminlar o'tkazib yuboriladi: ") + skippedAdmins;
        }
        b.setMessage(AndroidUtilities.replaceTags(msg));
        b.setPositiveButton(MgLang.t("Chiqarish"), (d, w) -> new KickRun(fragment, chat, ids, onKicked, onDone, -1).start());
        b.setNegativeButton(MgLang.t("Bekor qilish"), null);
        AlertDialog dialog = b.create();
        fragment.showDialog(dialog);
        dialog.redPositive();
    }

    private static final class KickRun {
        final BaseFragment fragment;
        final int account;
        final TLGen_Chat chat;
        final ArrayList<Long> ids;
        final OnKicked onKicked;
        final Runnable onDone;
        /** -1 — chiqarish; 0 — doimiy cheklash; >0 — shu vaqtgacha (unix) cheklash */
        final int restrictUntil;
        int index, done;
        boolean cancelled;
        AlertDialog progress;
        TextView status;

        KickRun(BaseFragment fragment, TLGen_Chat chat, ArrayList<Long> ids, OnKicked onKicked, Runnable onDone, int restrictUntil) {
            this.fragment = fragment;
            this.account = fragment.getCurrentAccount();
            this.chat = chat;
            this.ids = new ArrayList<>(ids);
            this.onKicked = onKicked;
            this.onDone = onDone;
            this.restrictUntil = restrictUntil;
        }

        boolean isRestrict() {
            return restrictUntil >= 0;
        }

        void start() {
            TextView[] st = new TextView[1];
            progress = showProgress(fragment, isRestrict() ? MgLang.t("Cheklanmoqda…") : MgLang.t("Chiqarilmoqda…"), ids.size(), () -> cancelled = true, st);
            if (progress == null) {
                return;
            }
            status = st[0];
            step();
        }

        void step() {
            if (cancelled || index >= ids.size()) {
                dismiss(progress);
                if (fragment.getParentActivity() != null) {
                    BulletinFactory.of(fragment).createSimpleBulletin(R.raw.contact_check, (isRestrict() ? MgLang.t("Cheklandi: ") : MgLang.t("Chiqarildi: ")) + done + " / " + ids.size()).show();
                }
                MessagesController.getInstance(account).loadFullChat(chat.id, 0, true);
                if (onDone != null) {
                    onDone.run();
                }
                return;
            }
            final long uid = ids.get(index);
            MessagesController mc = MessagesController.getInstance(account);
            TLMethod<?> request;
            if (isRestrict()) {
                // faqat yozishni taqiqlash: xabarlarni o'qish va reaksiya qoldirish mumkin
                TLMethod_channels_editBanned req = new TLMethod_channels_editBanned();
                req.channel = mc.getInputChannel(chat.id);
                req.participant = mc.getInputPeer(uid);
                TLRPC.TL_chatBannedRights r = new TLRPC.TL_chatBannedRights();
                r.send_messages = true;
                r.send_media = true;
                r.send_stickers = true;
                r.send_gifs = true;
                r.send_games = true;
                r.send_inline = true;
                r.embed_links = true;
                r.send_polls = true;
                r.send_photos = true;
                r.send_videos = true;
                r.send_roundvideos = true;
                r.send_audios = true;
                r.send_voices = true;
                r.send_docs = true;
                r.send_plain = true;
                r.until_date = restrictUntil;
                req.banned_rights = r;
                request = req;
            } else if (ChatObject.isChannel(chat)) {
                TLMethod_channels_editBanned req = new TLMethod_channels_editBanned();
                req.channel = mc.getInputChannel(chat.id);
                req.participant = mc.getInputPeer(uid);
                req.banned_rights = new TLRPC.TL_chatBannedRights();
                req.banned_rights.view_messages = true;
                req.banned_rights.send_messages = true;
                req.banned_rights.send_media = true;
                req.banned_rights.send_stickers = true;
                req.banned_rights.send_gifs = true;
                req.banned_rights.send_games = true;
                req.banned_rights.send_inline = true;
                req.banned_rights.embed_links = true;
                req.banned_rights.send_polls = true;
                req.banned_rights.invite_users = true;
                req.banned_rights.change_info = true;
                req.banned_rights.pin_messages = true;
                request = req;
            } else {
                TLMethod_messages_deleteChatUser req = new TLMethod_messages_deleteChatUser();
                req.chat_id = chat.id;
                req.user_id = mc.getInputUser(uid);
                request = req;
            }
            ConnectionsManager.getInstance(account).sendRequest(request, (res, err) -> AndroidUtilities.runOnUIThread(() -> {
                if (err != null && err.text != null && err.text.startsWith("FLOOD_WAIT_")) {
                    int sec = Utilities.parseInt(err.text);
                    if (status != null) {
                        status.setText(done + " / " + ids.size() + "\n" + MgLang.t("Telegram cheklovi: ") + sec + MgLang.t(" soniya kutilmoqda…"));
                    }
                    AndroidUtilities.runOnUIThread(this::step, (Math.max(1, sec) + 1) * 1000L);
                    return;
                }
                if (err == null) {
                    done++;
                    if (res instanceof TLGen_Updates) {
                        mc.processUpdates((TLGen_Updates) res, false);
                    }
                    if (onKicked != null) {
                        onKicked.run(uid);
                    }
                }
                index++;
                if (status != null) {
                    status.setText(done + " / " + ids.size());
                }
                AndroidUtilities.runOnUIThread(this::step, KICK_DELAY_MS);
            }));
        }
    }

    // ======================= Cheklash (faqat superguruh) =======================

    public static boolean canRestrict(TLGen_Chat chat) {
        return chat != null && ChatObject.isChannel(chat) && chat.megagroup && ChatObject.canBlockUsers(chat);
    }

    public static void confirmRestrict(BaseFragment fragment, TLGen_Chat chat, ArrayList<Long> ids, int skippedAdmins, Runnable onDone) {
        Context ctx = fragment == null ? null : fragment.getParentActivity();
        if (ctx == null || !canRestrict(chat)) {
            return;
        }
        if (ids.isEmpty()) {
            BulletinFactory.of(fragment).createErrorBulletin(skippedAdmins > 0
                    ? MgLang.t("Adminlarni cheklab bo'lmaydi") : MgLang.t("Cheklanadigan a'zo yo'q")).show();
            return;
        }
        final int[] seconds = {3600, 86400, 7 * 86400, 0};
        CharSequence[] names = {MgLang.t("1 soat"), MgLang.t("1 kun"), MgLang.t("1 hafta"), MgLang.t("Doimiy")};
        AlertDialog.Builder b = new AlertDialog.Builder(ctx, fragment.getResourceProvider());
        String title = MgLang.t("Yozishni cheklash") + " — " + ids.size() + " " + MgLang.t("ta a'zo");
        b.setTitle(title);
        if (skippedAdmins > 0) {
            b.setMessage(MgLang.t("Adminlar o'tkazib yuboriladi: ") + skippedAdmins);
        }
        b.setItems(names, (d, w) -> {
            int until = seconds[w] == 0 ? 0 : ConnectionsManager.getInstance(fragment.getCurrentAccount()).getCurrentTime() + seconds[w];
            new KickRun(fragment, chat, ids, null, onDone, until).start();
        });
        b.setNegativeButton(MgLang.t("Bekor qilish"), null);
        fragment.showDialog(b.create());
    }

    // ======================= Eksport =======================

    public static void export(BaseFragment fragment, TLGen_Chat chat, ArrayList<Long> ids) {
        if (fragment == null || fragment.getParentActivity() == null || ids == null || ids.isEmpty()) {
            return;
        }
        MessagesController mc = MessagesController.getInstance(fragment.getCurrentAccount());
        StringBuilder sb = new StringBuilder("\uFEFF"); // Excel UTF-8 ni to'g'ri o'qishi uchun
        sb.append("№;").append(MgLang.t("Ism")).append(';').append(MgLang.t("Familiya")).append(';')
                .append("Username;ID;").append(MgLang.t("Turi")).append('\n');
        int n = 0;
        for (long id : ids) {
            TLGen_User u = mc.getUser(id);
            if (u == null) {
                continue;
            }
            n++;
            String type = u.bot ? MgLang.t("Bot") : u.deleted ? MgLang.t("O'chirilgan") : (u.premium ? "Premium" : "");
            String un = org.telegram.messenger.UserObject.getPublicUsername(u);
            sb.append(n).append(';').append(csv(u.first_name)).append(';').append(csv(u.last_name)).append(';')
                    .append(un == null ? "" : "@" + un).append(';').append(u.id).append(';').append(csv(type)).append('\n');
        }
        try {
            java.io.File dir = AndroidUtilities.getSharingDirectory();
            dir.mkdirs();
            String safe = chat == null || chat.title == null ? "azolar" : chat.title.replaceAll("[^\\p{L}\\p{N}_ -]", "").trim();
            if (safe.isEmpty()) {
                safe = "azolar";
            }
            java.io.File file = new java.io.File(dir, "MilliyGram_azolar_" + safe + ".csv");
            try (java.io.OutputStreamWriter w = new java.io.OutputStreamWriter(new java.io.FileOutputStream(file), "UTF-8")) {
                w.write(sb.toString());
            }
            android.net.Uri uri = androidx.core.content.FileProvider.getUriForFile(fragment.getParentActivity(),
                    org.telegram.messenger.ApplicationLoader.getApplicationId() + ".provider", file);
            android.content.Intent intent = new android.content.Intent(android.content.Intent.ACTION_SEND);
            intent.setType("text/csv");
            intent.putExtra(android.content.Intent.EXTRA_STREAM, uri);
            intent.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
            fragment.getParentActivity().startActivity(android.content.Intent.createChooser(intent, MgLang.t("A'zolar ro'yxati") + " (" + n + ")"));
        } catch (Throwable e) {
            org.telegram.messenger.FileLog.e(e);
            BulletinFactory.of(fragment).createErrorBulletin(MgLang.t("Eksport qilib bo'lmadi")).show();
        }
    }

    private static String csv(String v) {
        if (v == null) {
            return "";
        }
        v = v.replace("\r", " ").replace("\n", " ");
        if (v.contains(";") || v.contains("\"")) {
            return "\"" + v.replace("\"", "\"\"") + "\"";
        }
        return v;
    }

    // ======================= Umumiy =======================

    /** Jarayon oynasi; holat matni maydoni outStatus[0] ga qaytariladi */
    private static AlertDialog showProgress(BaseFragment fragment, String title, int total, Runnable onStop, TextView[] outStatus) {
        Context ctx = fragment.getParentActivity();
        if (ctx == null) {
            return null;
        }
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView status = new TextView(ctx);
        status.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        status.setTextColor(Theme.getColor(Theme.key_dialogTextBlack, fragment.getResourceProvider()));
        status.setGravity(Gravity.CENTER);
        status.setText("0 / " + total);
        box.addView(status, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 24, 8, 24, 8));
        AlertDialog.Builder b = new AlertDialog.Builder(ctx, fragment.getResourceProvider());
        b.setTitle(title);
        b.setView(box);
        b.setNegativeButton(MgLang.t("To'xtatish"), (d, w) -> onStop.run());
        AlertDialog progress = b.create();
        progress.setCanceledOnTouchOutside(false);
        progress.setCanCancel(false);
        outStatus[0] = status;
        fragment.showDialog(progress);
        return progress;
    }

    private static void dismiss(AlertDialog d) {
        try {
            if (d != null) {
                d.dismiss();
            }
        } catch (Throwable ignore) {
        }
    }

    private static void showInfo(BaseFragment fragment, String title, String text) {
        Context ctx = fragment.getParentActivity();
        if (ctx == null) {
            return;
        }
        AlertDialog.Builder b = new AlertDialog.Builder(ctx, fragment.getResourceProvider());
        b.setTitle(title);
        b.setMessage(text);
        b.setPositiveButton(MgLang.t("Yopish"), null);
        fragment.showDialog(b.create());
    }
}
