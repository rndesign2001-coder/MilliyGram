/*
 * MilliyGram — norasmiy Telegram klienti.
 * GNU GPL v2 yoki keyingi versiya asosida tarqatiladi.
 */

package org.telegram.ui;

import android.view.View;

import org.milliygram.utils.HistoryDb;
import org.telegram.messenger.ChatObject;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.MgLang;
import org.telegram.messenger.UserConfig;
import org.telegram.messenger.Utilities;
import org.telegram.messenger.AndroidUtilities;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.Components.UItem;
import org.telegram.ui.Components.UniversalAdapter;
import org.telegram.ui.Components.UniversalFragment;

import java.util.ArrayList;

/**
 * Settings → MilliyGram → "Barcha o'chirilgan xabarlar": every chat of this account with kept deleted messages,
 * grouped into private chats, groups and channels, newest deletion first. A tap opens that chat's list.
 */
public class MgDeletedChatsActivity extends UniversalFragment {

    private static final int ID_BASE = 1000;

    private final ArrayList<HistoryDb.ChatCount> chats = new ArrayList<>();
    private boolean loaded;
    private int loadToken;

    @Override
    protected CharSequence getTitle() {
        return MgLang.t("Barcha o'chirilgan xabarlar");
    }

    @Override
    public void onResume() {
        super.onResume();
        reload();
    }

    private void reload() {
        final int token = ++loadToken;
        final int account = currentAccount;
        final long uid = UserConfig.getInstance(account).getClientUserId();
        Utilities.globalQueue.postRunnable(() -> {
            final ArrayList<HistoryDb.ChatCount> list = HistoryDb.chatsWithDeleted(uid);
            // Chats that are not in memory (not opened since the start) are read from Telegram's cache first.
            final ArrayList<Long> userIds = new ArrayList<>();
            final ArrayList<Long> chatIds = new ArrayList<>();
            for (HistoryDb.ChatCount c : list) {
                long id = c.getDialogId();
                if (DialogObject.isEncryptedDialog(id)) {
                    continue;
                }
                if (id > 0) {
                    if (getMessagesController().getUser(id) == null) userIds.add(id);
                } else if (getMessagesController().getChat(-id) == null) {
                    chatIds.add(-id);
                }
            }
            MessagesStorage storage = MessagesStorage.getInstance(account);
            storage.getStorageQueue().postRunnable(() -> {
                final ArrayList<TLRPC.User> users = userIds.isEmpty() ? new ArrayList<>() : storage.getUsers(userIds);
                final ArrayList<TLRPC.Chat> chatList = chatIds.isEmpty() ? new ArrayList<>() : storage.getChats(chatIds);
                AndroidUtilities.runOnUIThread(() -> {
                    if (token != loadToken) {
                        return;
                    }
                    getMessagesController().putUsers(users, true);
                    getMessagesController().putChats(chatList, true);
                    chats.clear();
                    for (HistoryDb.ChatCount c : list) {
                        long id = c.getDialogId();
                        boolean known = DialogObject.isEncryptedDialog(id) ? false
                                : id > 0 ? getMessagesController().getUser(id) != null
                                : getMessagesController().getChat(-id) != null;
                        if (known) {
                            chats.add(c);
                        }
                    }
                    loaded = true;
                    if (listView != null && listView.adapter != null) {
                        listView.adapter.update(true);
                    }
                });
            });
        });
    }

    private static String countText(int count) {
        return count + " " + MgLang.t("ta o'chirilgan xabar");
    }

    @Override
    protected void fillItems(ArrayList<UItem> items, UniversalAdapter adapter) {
        if (!loaded) {
            items.add(UItem.asShadow(MgLang.t("Yuklanmoqda…")));
            return;
        }
        if (chats.isEmpty()) {
            items.add(UItem.asShadow(MgLang.t("Hozircha saqlangan o'chirilgan xabar yo'q. \"O'chirilgan xabarlarni saqlash\" yoqilgan paytda boshqalar o'chirgan xabarlar shu yerda chiqadi.")));
            return;
        }
        int total = 0;
        for (HistoryDb.ChatCount c : chats) {
            total += c.getCount();
        }
        final String[] titles = {MgLang.t("Shaxsiy chatlar"), MgLang.t("Guruhlar"), MgLang.t("Kanallar")};
        for (int section = 0; section < 3; section++) {
            boolean header = false;
            for (int i = 0; i < chats.size(); i++) {
                HistoryDb.ChatCount c = chats.get(i);
                if (sectionOf(c.getDialogId()) != section) {
                    continue;
                }
                if (!header) {
                    items.add(UItem.asHeader(titles[section]));
                    header = true;
                }
                UItem row = UItem.asFilterChat(false, c.getDialogId());
                row.id = ID_BASE + i;
                row.subtext = countText(c.getCount());
                items.add(row);
            }
        }
        items.add(UItem.asShadow(MgLang.t("Jami") + ": " + countText(total) + ". " + MgLang.t("Chatni bossangiz, undagi o'chirilgan xabarlar ochiladi. Hammasi faqat shu telefonda saqlanadi.")));
    }

    /** 0 = private chat, 1 = group, 2 = channel. */
    private int sectionOf(long dialogId) {
        if (dialogId > 0) {
            return 0;
        }
        TLRPC.Chat chat = getMessagesController().getChat(-dialogId);
        return chat != null && ChatObject.isChannelAndNotMegaGroup(chat) ? 2 : 1;
    }

    @Override
    protected void onClick(UItem item, View view, int position, float x, float y) {
        int index = item.id - ID_BASE;
        if (index >= 0 && index < chats.size()) {
            presentFragment(new org.milliygram.ui.message_history.DeletedMessagesScreen(chats.get(index).getDialogId()));
        }
    }

    @Override
    protected boolean onLongClick(UItem item, View view, int position, float x, float y) {
        return false;
    }
}
