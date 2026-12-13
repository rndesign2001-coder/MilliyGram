/*
 * MilliyGram — norasmiy Telegram klienti.
 * GNU GPL v2 yoki keyingi versiya asosida tarqatiladi.
 */

package org.telegram.ui;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.style.CharacterStyle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DialogObject;
import org.telegram.messenger.Emoji;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.ImageLocation;
import org.telegram.messenger.MediaDataController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MessagesStorage;
import org.telegram.messenger.MgConfig;
import org.telegram.messenger.R;
import org.telegram.messenger.SendMessagesHelper;
import org.telegram.messenger.Utilities;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Cells.TextCheckCell;
import org.telegram.ui.Components.AnimatedEmojiSpan;
import org.telegram.ui.Components.BackupImageView;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.ChatActivityEnterView;
import org.telegram.ui.Components.EditTextCaption;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.URLSpanReplacement;
import org.telegram.ui.Components.URLSpanUserMention;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * "Maxsus uzatish" — xabarni oddiy forward emas, balki tahrirlab, o'z nomingizdan uzatish.
 * Matn/izohni tahrirlash, formatlash, havolalarni olib tashlash, almashtirish,
 * imzo qo'shish, tarjima qilish, media yoki matnni alohida yuborish, albomlarni saqlash.
 */
public class MgCustomForward {

    private static final Pattern JUNK = Pattern.compile("(https?://\\S+|(?:www\\.)?t(?:elegram)?\\.me/\\S+|@[A-Za-z][A-Za-z0-9_]{3,31})");

    /** Tahrirlovchi holati: tanlash oynasidan qaytilganda saqlanib qoladi */
    static class State {
        /** Set when the editor only edits (several posts at once): its button saves instead of choosing chats. */
        Utilities.Callback<State> onSave;
        MessageObject primary;
        ArrayList<MessageObject> items = new ArrayList<>();
        CharSequence originalText;
        CharSequence text;
        boolean withMedia = true;
        boolean spoiler;
        boolean silent;
        int autoDelete;
        boolean hasMedia;
        boolean albumOk;
    }

    public static void open(BaseFragment fragment, MessageObject selected, MessageObject.GroupedMessages group) {
        if (fragment == null || selected == null || fragment.getParentActivity() == null) {
            return;
        }
        ArrayList<MessageObject> list = new ArrayList<>();
        if (group != null && group.messages != null && group.messages.size() > 1) {
            list.addAll(group.messages);
        } else {
            list.add(selected);
        }
        showEditor(fragment, buildState(list));
    }

    /** One message or one album as an editable unit, its items in id order. */
    static State buildState(java.util.List<MessageObject> messages) {
        State st = new State();
        st.items.addAll(messages);
        java.util.Collections.sort(st.items, (a, b) -> Integer.compare(a.getId(), b.getId()));
        MessageObject withText = null;
        for (MessageObject m : st.items) {
            if (m.messageOwner != null && !TextUtils.isEmpty(m.messageOwner.message)) {
                withText = m;
                break;
            }
        }
        st.primary = withText != null ? withText : st.items.get(0);
        st.hasMedia = hasSendableMedia(st.items.get(0));
        st.albumOk = true;
        for (MessageObject m : st.items) {
            if (!isPhotoOrDoc(m)) {
                st.albumOk = false;
            }
        }
        st.spoiler = st.items.get(0).hasMediaSpoilers();
        st.originalText = buildText(st.primary);
        st.text = st.originalText;
        return st;
    }

    /**
     * Several posts at once (chat selection): each message or album is a unit of its own, edited on its own and
     * all sent in order, with actions over all of them (see MgMultiForwardActivity).
     */
    public static void openMulti(BaseFragment fragment, ArrayList<MessageObject> selected) {
        if (fragment == null || selected == null || selected.isEmpty() || fragment.getParentActivity() == null) {
            return;
        }
        ArrayList<MessageObject> sorted = new ArrayList<>(selected);
        java.util.Collections.sort(sorted, (a, b) -> Integer.compare(a.getId(), b.getId()));
        ArrayList<State> units = new ArrayList<>();
        java.util.LinkedHashMap<Long, ArrayList<MessageObject>> albums = new java.util.LinkedHashMap<>();
        ArrayList<Object> order = new ArrayList<>();
        for (MessageObject m : sorted) {
            long g = m.getGroupId();
            if (g != 0) {
                ArrayList<MessageObject> l = albums.get(g);
                if (l == null) {
                    l = new ArrayList<>();
                    albums.put(g, l);
                    order.add(l);
                }
                l.add(m);
            } else {
                ArrayList<MessageObject> l = new ArrayList<>();
                l.add(m);
                order.add(l);
            }
        }
        for (Object o : order) {
            //noinspection unchecked
            units.add(buildState((ArrayList<MessageObject>) o));
        }
        if (units.size() == 1) {
            showEditor(fragment, units.get(0));
            return;
        }
        fragment.presentFragment(new MgMultiForwardActivity(units));
    }

    /** Edits [st] alone; [onSave] gets it back after "Saqlash". */
    static void editUnit(BaseFragment fragment, State st, Utilities.Callback<State> onSave) {
        st.onSave = onSave;
        showEditor(fragment, st);
    }

    /** Media bo'limida belgilangan bir nechta xabarni maxsus uzatish */
    public static void openMany(BaseFragment fragment, ArrayList<MessageObject> selected) {
        if (fragment == null || selected == null || selected.isEmpty() || fragment.getParentActivity() == null) {
            return;
        }
        if (selected.size() == 1) {
            open(fragment, selected.get(0), null);
            return;
        }
        State st = new State();
        st.items.addAll(selected);
        java.util.Collections.sort(st.items, (a, b) -> Integer.compare(a.getId(), b.getId()));
        MessageObject withText = null;
        for (MessageObject m : st.items) {
            if (m.messageOwner != null && !TextUtils.isEmpty(m.messageOwner.message)) {
                withText = m;
                break;
            }
        }
        st.primary = withText != null ? withText : st.items.get(0);
        st.hasMedia = hasSendableMedia(st.items.get(0));
        st.albumOk = true;
        for (MessageObject m : st.items) {
            if (!isPhotoOrDoc(m)) {
                st.albumOk = false;
            }
        }
        st.spoiler = st.items.get(0).hasMediaSpoilers();
        st.originalText = buildText(st.primary);
        st.text = st.originalText;
        showEditor(fragment, st);
    }

    private static boolean hasSendableMedia(MessageObject m) {
        TLRPC.MessageMedia media = m.messageOwner == null ? null : m.messageOwner.media;
        return media != null && !(media instanceof TLRPC.TL_messageMediaEmpty) && !(media instanceof TLRPC.TL_messageMediaWebPage);
    }

    private static boolean isPhotoOrDoc(MessageObject m) {
        TLRPC.MessageMedia media = m.messageOwner == null ? null : m.messageOwner.media;
        return media != null && (media.photo instanceof TLRPC.TL_photo || media.document instanceof TLRPC.TL_document);
    }

    /** Izoh qo'shib bo'lmaydigan media turlari (stiker, doira video, zar va h.k.) */
    private static boolean captionless(MessageObject m) {
        return m.isSticker() || m.isAnimatedSticker() || m.isRoundVideo() || m.isDice() || m.isPoll()
                || !isPhotoOrDoc(m);
    }

    private static CharSequence buildText(MessageObject m) {
        if (m == null || m.messageOwner == null || TextUtils.isEmpty(m.messageOwner.message)) {
            return "";
        }
        ArrayList<TLRPC.MessageEntity> ents = m.messageOwner.entities == null ? new ArrayList<>() : new ArrayList<>(m.messageOwner.entities);
        return fromEntities(m.messageOwner.message, ents);
    }

    private static CharSequence fromEntities(String text, ArrayList<TLRPC.MessageEntity> entities) {
        try {
            ArrayList<TLRPC.MessageEntity> ents = entities == null ? new ArrayList<>() : new ArrayList<>(entities);
            CharSequence cs = ChatActivityEnterView.applyMessageEntities(ents, text, Theme.chat_msgTextPaint.getFontMetricsInt());
            return Emoji.replaceEmoji(cs, Theme.chat_msgTextPaint.getFontMetricsInt(), false);
        } catch (Throwable e) {
            FileLog.e(e);
            return text;
        }
    }

    /** Ikonkali chip (emoji o'rniga — barcha telefonlarda bir xil ko'rinadi) */
    private static TextView chip(Context ctx, int icon, String label, View.OnClickListener l) {
        TextView tv = chip(ctx, label, l);
        android.graphics.drawable.Drawable d = ctx.getResources().getDrawable(icon).mutate();
        d.setColorFilter(new android.graphics.PorterDuffColorFilter(Theme.getColor(Theme.key_dialogTextBlack), android.graphics.PorterDuff.Mode.SRC_IN));
        int sz = AndroidUtilities.dp(18);
        d.setBounds(0, 0, sz, sz);
        tv.setCompoundDrawables(d, null, null, null);
        tv.setCompoundDrawablePadding(AndroidUtilities.dp(6));
        return tv;
    }

    private static TextView chip(Context ctx, String label, View.OnClickListener l) {
        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        tv.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(AndroidUtilities.dp(12), 0, AndroidUtilities.dp(12), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(AndroidUtilities.dp(16));
        bg.setColor(Theme.multAlpha(Theme.getColor(Theme.key_featuredStickers_addButton), 0.14f));
        tv.setBackground(bg);
        tv.setOnClickListener(l);
        return tv;
    }

    private static void showEditor(BaseFragment fragment, State st) {
        Context ctx = fragment.getParentActivity();
        if (ctx == null) {
            return;
        }
        final int account = fragment.getCurrentAccount();
        final boolean[] proceeding = {false};

        ScrollView scroll = new ScrollView(ctx);
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        scroll.addView(root, new ScrollView.LayoutParams(ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));

        TextCheckCell mediaCell = null;
        TextCheckCell spoilerCell = null;
        LinearLayout optionsBox = new LinearLayout(ctx);
        optionsBox.setOrientation(LinearLayout.VERTICAL);
        if (st.hasMedia) {
            FrameLayout preview = new FrameLayout(ctx);
            BackupImageView img = new BackupImageView(ctx);
            img.setRoundRadius(AndroidUtilities.dp(10));
            MessageObject first = st.items.get(0);
            try {
                TLRPC.PhotoSize size = FileLoader.getClosestPhotoSizeWithSize(first.photoThumbs, AndroidUtilities.dp(320));
                TLRPC.PhotoSize small = FileLoader.getClosestPhotoSizeWithSize(first.photoThumbs, 40);
                if (size != null) {
                    img.setImage(ImageLocation.getForObject(size, first.photoThumbsObject), "320_180", ImageLocation.getForObject(small, first.photoThumbsObject), "40_40_b", null, first);
                }
            } catch (Throwable e) {
                FileLog.e(e);
            }
            preview.addView(img, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
            TextView badge = new TextView(ctx);
            badge.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
            badge.setTextColor(0xFFFFFFFF);
            badge.setPadding(AndroidUtilities.dp(8), AndroidUtilities.dp(3), AndroidUtilities.dp(8), AndroidUtilities.dp(3));
            GradientDrawable bb = new GradientDrawable();
            bb.setCornerRadius(AndroidUtilities.dp(10));
            bb.setColor(0x88000000);
            badge.setBackground(bb);
            badge.setText(mediaLabel(first) + (st.items.size() > 1 ? org.telegram.messenger.MgLang.t("  ·  albom: ") + st.items.size() + org.telegram.messenger.MgLang.t(" ta") : ""));
            preview.addView(badge, LayoutHelper.createFrame(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.LEFT | Gravity.BOTTOM, 8, 0, 0, 8));
            GradientDrawable pbg = new GradientDrawable();
            pbg.setCornerRadius(AndroidUtilities.dp(10));
            pbg.setColor(Theme.getColor(Theme.key_windowBackgroundGray));
            preview.setBackground(pbg);
            boolean hasThumb = first.photoThumbs != null && !first.photoThumbs.isEmpty();
            root.addView(preview, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, hasThumb ? 170 : 40, 24, 4, 24, 4));

            mediaCell = new TextCheckCell(ctx, 23, true, fragment.getResourceProvider());
            mediaCell.setTextAndCheck(org.telegram.messenger.MgLang.t("Mediani ham yuborish"), st.withMedia, false);
            optionsBox.addView(mediaCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 50));
            if (isPhotoOrDoc(first) && !captionless(first)) {
                spoilerCell = new TextCheckCell(ctx, 23, true, fragment.getResourceProvider());
                spoilerCell.setTextAndCheck(org.telegram.messenger.MgLang.t("Spoiler bilan yashirish"), st.spoiler, false);
                optionsBox.addView(spoilerCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 50));
            }
        }
        TextCheckCell silentCell = new TextCheckCell(ctx, 23, true, fragment.getResourceProvider());
        silentCell.setTextAndCheck(org.telegram.messenger.MgLang.t("Ovozsiz yuborish"), st.silent, false);
        optionsBox.addView(silentCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 50));

        // MilliyGram: har bir tanlangan kanal/guruhda post vaqt o'tgach o'chiriladi
        org.telegram.ui.Cells.TextSettingsCell autoDelCell = new org.telegram.ui.Cells.TextSettingsCell(ctx, 23, fragment.getResourceProvider());
        autoDelCell.setTextAndValue(org.telegram.messenger.MgLang.t("Avto-o'chirish"), st.autoDelete > 0 ? org.telegram.messenger.MgAutoDelete.durationName(st.autoDelete) : org.telegram.messenger.MgLang.t("Yo'q"), false);
        autoDelCell.setBackground(Theme.getSelectorDrawable(false));
        autoDelCell.setOnClickListener(v -> MgAutoDeleteUI.pickDuration(ctx, fragment.getResourceProvider(), true, sec -> {
            st.autoDelete = sec == null ? 0 : sec;
            autoDelCell.setTextAndValue(org.telegram.messenger.MgLang.t("Avto-o'chirish"), st.autoDelete > 0 ? org.telegram.messenger.MgAutoDelete.durationName(st.autoDelete) : org.telegram.messenger.MgLang.t("Yo'q"), false);
        }));
        optionsBox.addView(autoDelCell, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 50));

        EditTextCaption edit = new EditTextCaption(ctx, fragment.getResourceProvider()) {
            @Override
            protected void extendActionMode(android.view.ActionMode actionMode, android.view.Menu menu) {
                // The same formatting on a selection as in the chat's field: quote, spoiler, bold, italic, mono, …
                ChatActivity.fillActionModeMenu(menu, null, true, true);
                super.extendActionMode(actionMode, menu);
            }
        };
        edit.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        edit.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        edit.setHintTextColor(Theme.getColor(Theme.key_dialogTextHint));
        edit.setHint(st.hasMedia ? org.telegram.messenger.MgLang.t("Izoh (bo'sh qoldirish mumkin)") : org.telegram.messenger.MgLang.t("Xabar matni"));
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        edit.setSingleLine(false);
        edit.setMinLines(3);
        edit.setMaxLines(12);
        edit.setGravity(Gravity.TOP | Gravity.LEFT);
        edit.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(10), AndroidUtilities.dp(12), AndroidUtilities.dp(10));
        edit.setCursorColor(Theme.getColor(Theme.key_dialogTextBlack));
        edit.setCursorSize(AndroidUtilities.dp(20));
        edit.setCursorWidth(1.5f);
        GradientDrawable ebg = new GradientDrawable();
        ebg.setCornerRadius(AndroidUtilities.dp(12));
        ebg.setStroke(AndroidUtilities.dp(1), Theme.multAlpha(Theme.getColor(Theme.key_dialogTextBlack), 0.2f));
        edit.setBackground(ebg);
        edit.setText(st.text);
        root.addView(sectionLabel(ctx, st.hasMedia ? org.telegram.messenger.MgLang.t("1. Izohni tahrirlang") : org.telegram.messenger.MgLang.t("1. Matnni tahrirlang")), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 24, 10, 24, 6));
        root.addView(edit, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 24, 0, 24, 0));

        // Formatlash paneli: matnni belgilab tugmani bosing (qayta bosish — olib tashlaydi)
        HorizontalScrollView fmtScroll = new HorizontalScrollView(ctx);
        fmtScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout fmt = new LinearLayout(ctx);
        fmt.setOrientation(LinearLayout.HORIZONTAL);
        fmt.setPadding(AndroidUtilities.dp(20), 0, AndroidUtilities.dp(20), 0);
        fmtScroll.addView(fmt);
        root.addView(fmtScroll, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 44, 0, 8, 0, 0));
        final Runnable[] fmtSay = new Runnable[1];
        addFmt(ctx, fmt, "B", android.graphics.Typeface.DEFAULT_BOLD, 0, org.telegram.messenger.MgLang.t("Qalin"), edit, () -> edit.toggleStyleForSelection(org.telegram.ui.Components.TextStyleSpan.FLAG_STYLE_BOLD), fmtSay);
        addFmt(ctx, fmt, "I", android.graphics.Typeface.create(android.graphics.Typeface.SERIF, android.graphics.Typeface.ITALIC), 0, org.telegram.messenger.MgLang.t("Qiya"), edit, () -> edit.toggleStyleForSelection(org.telegram.ui.Components.TextStyleSpan.FLAG_STYLE_ITALIC), fmtSay);
        addFmt(ctx, fmt, "U", null, android.graphics.Paint.UNDERLINE_TEXT_FLAG, org.telegram.messenger.MgLang.t("Tagiga chizilgan"), edit, () -> edit.toggleStyleForSelection(org.telegram.ui.Components.TextStyleSpan.FLAG_STYLE_UNDERLINE), fmtSay);
        addFmt(ctx, fmt, "S", null, android.graphics.Paint.STRIKE_THRU_TEXT_FLAG, org.telegram.messenger.MgLang.t("O'rtasiga chizilgan"), edit, () -> edit.toggleStyleForSelection(org.telegram.ui.Components.TextStyleSpan.FLAG_STYLE_STRIKE), fmtSay);
        addFmt(ctx, fmt, "</>", android.graphics.Typeface.MONOSPACE, 0, org.telegram.messenger.MgLang.t("Monoshrift"), edit, () -> edit.toggleStyleForSelection(org.telegram.ui.Components.TextStyleSpan.FLAG_STYLE_MONO), fmtSay);
        addFmt(ctx, fmt, org.telegram.messenger.MgLang.t("▒ Spoyler"), null, 0, org.telegram.messenger.MgLang.t("Yashirin (spoyler)"), edit, edit::makeSelectedSpoiler, fmtSay);
        addFmt(ctx, fmt, org.telegram.messenger.MgLang.t("❝ Iqtibos"), null, 0, org.telegram.messenger.MgLang.t("Iqtibos"), edit, edit::makeSelectedQuote, fmtSay);
        addFmt(ctx, fmt, org.telegram.messenger.MgLang.t("🔗 Havola"), null, 0, org.telegram.messenger.MgLang.t("Havola"), edit, edit::makeSelectedUrl, fmtSay);
        addFmt(ctx, fmt, org.telegram.messenger.MgLang.t("✕ Oddiy"), null, 0, org.telegram.messenger.MgLang.t("Formatsiz"), edit, edit::makeSelectedRegular, fmtSay);

        TextView counter = new TextView(ctx);
        counter.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        counter.setTextColor(Theme.getColor(Theme.key_dialogTextGray3));
        counter.setGravity(Gravity.RIGHT);
        root.addView(counter, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 24, 4, 24, 0));
        TextView status = new TextView(ctx);
        status.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        status.setTextColor(Theme.getColor(Theme.key_featuredStickers_addButton));
        status.setGravity(Gravity.CENTER);
        status.setVisibility(View.GONE);
        root.addView(status, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 24, 6, 24, 0));
        final Runnable[] hideStatus = new Runnable[1];
        final Utilities.Callback<String> say = msg -> {
            status.setText(msg);
            status.setVisibility(View.VISIBLE);
            if (hideStatus[0] != null) {
                AndroidUtilities.cancelRunOnUIThread(hideStatus[0]);
            }
            AndroidUtilities.runOnUIThread(hideStatus[0] = () -> status.setVisibility(View.GONE), 3500);
        };
        fmtSay[0] = () -> say.run(org.telegram.messenger.MgLang.t("Avval matnning bir qismini belgilang (bosib turing va suring)"));
        final TextCheckCell mediaCellF = mediaCell;
        Runnable updateCounter = () -> {
            int len = edit.length();
            boolean asCaption = st.hasMedia && (mediaCellF == null || mediaCellF.isChecked());
            int limit = asCaption ? MessagesController.getInstance(account).getCaptionMaxLengthLimit() : MessagesController.getInstance(account).maxMessageLength;
            String extra = asCaption && len > limit ? org.telegram.messenger.MgLang.t("  · alohida xabar bo'lib ketadi") : "";
            counter.setText(len + " / " + limit + extra);
            counter.setTextColor(Theme.getColor(len > limit ? Theme.key_text_RedRegular : Theme.key_dialogTextGray3));
        };
        edit.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(Editable s) {
                updateCounter.run();
            }
        });
        updateCounter.run();

        if (mediaCell != null) {
            mediaCell.setOnClickListener(v -> {
                ((TextCheckCell) v).setChecked(!((TextCheckCell) v).isChecked());
                updateCounter.run();
            });
        }
        if (spoilerCell != null) {
            spoilerCell.setOnClickListener(v -> ((TextCheckCell) v).setChecked(!((TextCheckCell) v).isChecked()));
        }
        silentCell.setOnClickListener(v -> ((TextCheckCell) v).setChecked(!((TextCheckCell) v).isChecked()));

        // Tezkor amallar (2 ustunli to'r)
        root.addView(sectionLabel(ctx, org.telegram.messenger.MgLang.t("2. Tezkor amallar")), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 24, 14, 24, 6));
        final LinearLayout tools = new ToolGrid(ctx);
        root.addView(tools, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 20, 0, 20, 6));

        tools.addView(chip(ctx, R.drawable.msg_reset, org.telegram.messenger.MgLang.t("Asl matn"), v -> edit.setText(st.originalText)), null);
        tools.addView(chip(ctx, R.drawable.msg_link2, org.telegram.messenger.MgLang.t("Havolalarni o'chirish"), v -> {
            Editable e = edit.getText();
            if (e == null) return;
            int removed = 0;
            for (URLSpanReplacement s : e.getSpans(0, e.length(), URLSpanReplacement.class)) {
                e.removeSpan(s);
                removed++;
            }
            say.run(removed > 0 ? org.telegram.messenger.MgLang.t("✓ Yashirin havolalar olib tashlandi: ") + removed : org.telegram.messenger.MgLang.t("Yashirin havola topilmadi"));
        }), null);
        tools.addView(chip(ctx, R.drawable.msg_clear, org.telegram.messenger.MgLang.t("@ va linklarni tozalash"), v -> {
            Editable e = edit.getText();
            if (e == null) return;
            ArrayList<int[]> ranges = new ArrayList<>();
            Matcher m = JUNK.matcher(e.toString());
            while (m.find()) {
                ranges.add(new int[]{m.start(), m.end()});
            }
            for (int i = ranges.size() - 1; i >= 0; i--) {
                e.delete(ranges.get(i)[0], ranges.get(i)[1]);
            }
            cleanupWhitespace(e);
            say.run(ranges.isEmpty() ? org.telegram.messenger.MgLang.t("Tozalanadigan narsa topilmadi") : org.telegram.messenger.MgLang.t("✓ Tozalandi: ") + ranges.size() + org.telegram.messenger.MgLang.t(" ta"));
        }), null);
        tools.addView(chip(ctx, R.drawable.msg_text_outlined, org.telegram.messenger.MgLang.t("Formatsiz"), v -> {
            Editable e = edit.getText();
            if (e == null) return;
            for (CharacterStyle s : e.getSpans(0, e.length(), CharacterStyle.class)) {
                if (s instanceof AnimatedEmojiSpan || s instanceof Emoji.EmojiSpan) {
                    continue;
                }
                e.removeSpan(s);
            }
        }), null);
        tools.addView(chip(ctx, R.drawable.msg_replace, org.telegram.messenger.MgLang.t("Almashtirish"), v -> showReplace(fragment, edit, say)), null);
        tools.addView(chip(ctx, R.drawable.msg_edit, org.telegram.messenger.MgLang.t("Imzo"), v -> addSignature(fragment, edit, say)), null);
        tools.addView(chip(ctx, R.drawable.msg_translate, org.telegram.messenger.MgLang.t("Tarjima"), v -> translateInEditor(fragment, account, edit, say, false)), null);
        tools.addView(chip(ctx, R.drawable.msg_translate, org.telegram.messenger.MgLang.t("Tarjimani qo'shish"), v -> translateInEditor(fragment, account, edit, say, true)), null);
        tools.addView(chip(ctx, R.drawable.msg_language, org.telegram.messenger.MgLang.t("Lotin ↔ Kirill"), v -> {
            Editable e0 = edit.getText();
            if (e0 == null || !org.telegram.messenger.MgTranslit.hasLetters(e0)) {
                say.run(org.telegram.messenger.MgLang.t("O'giriladigan matn yo'q"));
                return;
            }
            MgMessageTools.scriptPicker(ctx, fragment.getResourceProvider(), e0, target -> {
                Editable e = edit.getText();
                if (e == null) return;
                CharSequence out = org.telegram.messenger.MgTranslit.convertSpanned(new SpannableStringBuilder(e), target);
                edit.setText(out);
                edit.setSelection(edit.length());
                say.run(org.telegram.messenger.MgLang.t("✓ O'girildi: ") + org.telegram.messenger.MgTranslit.scriptName(target));
            }).show();
        }), null);

        root.addView(sectionLabel(ctx, org.telegram.messenger.MgLang.t("3. Yuborish")), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 24, 14, 24, 0));
        root.addView(optionsBox, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        TextView hint = new TextView(ctx);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 12);
        hint.setTextColor(Theme.getColor(Theme.key_dialogTextGray3));
        hint.setText(org.telegram.messenger.MgLang.t("Xabar sizning nomingizdan, \"Forwarded from\" belgisisiz yuboriladi. Pastdagi \"Chatni tanlash\" tugmasini bosing."));
        root.addView(hint, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 24, 0, 24, 8));

        final TextCheckCell spoilerCellF = spoilerCell;
        Runnable saveState = () -> {
            st.text = new SpannableStringBuilder(edit.getText());
            st.withMedia = mediaCellF == null || mediaCellF.isChecked();
            st.spoiler = spoilerCellF != null && spoilerCellF.isChecked();
            st.silent = silentCell.isChecked();
        };

        AlertDialog.Builder builder = new AlertDialog.Builder(ctx, fragment.getResourceProvider());
        builder.setTitle(org.telegram.messenger.MgLang.t("Maxsus uzatish"));
        builder.setView(scroll);
        if (st.onSave != null) {
            // One of several posts: saved back into the list, sent from there
            final Utilities.Callback<State> onSave = st.onSave;
            builder.setPositiveButton(org.telegram.messenger.MgLang.t("Saqlash"), (dialog, which) -> {
                saveState.run();
                st.onSave = null;
                AndroidUtilities.hideKeyboard(edit);
                onSave.run(st);
            });
            builder.setNegativeButton(org.telegram.messenger.MgLang.t("Bekor qilish"), (dialog, which) -> st.onSave = null);
            AlertDialog dialog = builder.create();
            fragment.showDialog(dialog);
            AndroidUtilities.runOnUIThread(() -> {
                edit.requestFocus();
                edit.setSelection(edit.length());
            }, 200);
            return;
        }
        builder.setPositiveButton(org.telegram.messenger.MgLang.t("Chatni tanlash ➜"), (dialog, which) -> {
            saveState.run();
            if (!st.hasMedia || !st.withMedia) {
                if (TextUtils.isEmpty(st.text.toString().trim())) {
                    BulletinFactory.of(fragment).createErrorBulletin(org.telegram.messenger.MgLang.t("Yuborish uchun matn yo'q")).show();
                    AndroidUtilities.runOnUIThread(() -> showEditor(fragment, st), 250);
                    return;
                }
            }
            proceeding[0] = true;
            AndroidUtilities.hideKeyboard(edit);
            openPicker(fragment, st);
        });
        builder.setNegativeButton(org.telegram.messenger.MgLang.t("Bekor qilish"), null);
        AlertDialog dialog = builder.create();
        fragment.showDialog(dialog);
        AndroidUtilities.runOnUIThread(() -> {
            edit.requestFocus();
            edit.setSelection(edit.length());
        }, 200);
    }

    // ---------------------------------------------------------------- several posts at once

    /** Undo every edit of [st]. */
    static void bulkUndo(State st) {
        st.text = new SpannableStringBuilder(st.originalText == null ? "" : st.originalText);
    }

    /** Replaces [from] by [to] (case-insensitive) in [st]'s text; returns how many. */
    static int bulkReplace(State st, String from, String to) {
        if (TextUtils.isEmpty(from)) return 0;
        SpannableStringBuilder e = new SpannableStringBuilder(st.text == null ? "" : st.text);
        int count = 0;
        String lower = e.toString().toLowerCase();
        String fl = from.toLowerCase();
        int idx = lower.lastIndexOf(fl);
        while (idx >= 0) {
            e.replace(idx, idx + from.length(), to);
            count++;
            if (idx == 0) break;
            idx = lower.lastIndexOf(fl, idx - 1);
        }
        st.text = e;
        return count;
    }

    /** Every link and @username in [st]'s text (and every hidden link) points to [link] instead; returns how many. */
    static int bulkReplaceLinks(State st, String link) {
        SpannableStringBuilder e = new SpannableStringBuilder(st.text == null ? "" : st.text);
        int count = 0;
        for (URLSpanReplacement s : e.getSpans(0, e.length(), URLSpanReplacement.class)) {
            int a = e.getSpanStart(s), b = e.getSpanEnd(s), f = e.getSpanFlags(s);
            e.removeSpan(s);
            e.setSpan(new URLSpanReplacement(link), a, b, f);
            count++;
        }
        ArrayList<int[]> ranges = new ArrayList<>();
        Matcher m = JUNK.matcher(e.toString());
        while (m.find()) {
            ranges.add(new int[]{m.start(), m.end()});
        }
        for (int i = ranges.size() - 1; i >= 0; i--) {
            e.replace(ranges.get(i)[0], ranges.get(i)[1], link);
            count++;
        }
        st.text = e;
        return count;
    }

    /** Removes every link, @username and hidden link from [st]'s text; returns how many. */
    static int bulkRemoveLinks(State st) {
        SpannableStringBuilder e = new SpannableStringBuilder(st.text == null ? "" : st.text);
        int count = 0;
        for (URLSpanReplacement s : e.getSpans(0, e.length(), URLSpanReplacement.class)) {
            e.removeSpan(s);
            count++;
        }
        ArrayList<int[]> ranges = new ArrayList<>();
        Matcher m = JUNK.matcher(e.toString());
        while (m.find()) {
            ranges.add(new int[]{m.start(), m.end()});
        }
        for (int i = ranges.size() - 1; i >= 0; i--) {
            e.delete(ranges.get(i)[0], ranges.get(i)[1]);
        }
        count += ranges.size();
        cleanupWhitespace(e);
        st.text = e;
        return count;
    }

    /** Media posts go without their caption. Returns whether [st] had one to drop. */
    static boolean bulkClearCaption(State st) {
        if (!st.hasMedia || TextUtils.isEmpty(st.text)) return false;
        st.text = new SpannableStringBuilder();
        return true;
    }

    /** The saved signature at the end of [st]'s text (once). */
    static boolean bulkSignature(State st) {
        String sig = MgConfig.getString("mg_cf_signature", "");
        if (TextUtils.isEmpty(sig)) return false;
        SpannableStringBuilder e = new SpannableStringBuilder(st.text == null ? "" : st.text);
        if (e.toString().endsWith(sig)) return false;
        if (e.toString().trim().length() > 0) e.append("\n\n");
        e.append(sig);
        st.text = e;
        return true;
    }

    static String unitLabel(State st) {
        MessageObject first = st.items.get(0);
        String label = st.hasMedia ? mediaLabel(first) : org.telegram.messenger.MgLang.t("💬 Matn");
        if (st.items.size() > 1) {
            label += org.telegram.messenger.MgLang.t("  ·  albom: ") + st.items.size() + org.telegram.messenger.MgLang.t(" ta");
        }
        return label;
    }

    /** Sends every unit, in order, to the chats picked; [onSent] after it went out. */
    static void openPickerMulti(BaseFragment fragment, ArrayList<State> units, Runnable onSent) {
        int count = 0;
        for (State u : units) count += u.items.size();
        Bundle args = new Bundle();
        args.putBoolean("onlySelect", true);
        args.putInt("dialogsType", DialogsActivity.DIALOGS_TYPE_FORWARD);
        args.putInt("messagesCount", count);
        args.putBoolean("canSelectTopics", true);
        DialogsActivity picker = new DialogsActivity(args);
        picker.setDelegate((dialogsFragment, dids, message, param, notify, scheduleDate, scheduleRepeatPeriod, topicsFragment) -> {
            int ok = 0;
            for (int i = 0; i < dids.size(); i++) {
                boolean any = false;
                for (int u = 0; u < units.size(); u++) {
                    State st = units.get(u);
                    try {
                        if (st.autoDelete > 0) {
                            org.telegram.messenger.MgAutoDelete.arm(fragment.getCurrentAccount(), dids.get(i).dialogId, st.autoDelete);
                        }
                        if (send(fragment, st, dids.get(i), u == 0 ? message : null, notify && !st.silent, scheduleDate)) {
                            any = true;
                        }
                    } catch (Throwable e) {
                        FileLog.e(e);
                    }
                }
                if (any) ok++;
            }
            if (topicsFragment != null) {
                topicsFragment.removeSelfFromStack();
            }
            dialogsFragment.finishFragment();
            final int okF = ok;
            final int total = dids.size();
            AndroidUtilities.runOnUIThread(() -> {
                if (onSent != null) onSent.run();
                BaseFragment shown = LaunchActivity.getSafeLastFragment();
                if (shown == null) return;
                if (okF > 0) {
                    BulletinFactory.of(shown).createSimpleBulletin(R.raw.forward, total == 1 ? org.telegram.messenger.MgLang.t("Maxsus uzatildi") : org.telegram.messenger.MgLang.t("Maxsus uzatildi: ") + okF + org.telegram.messenger.MgLang.t(" ta chatga")).show();
                } else {
                    BulletinFactory.of(shown).createErrorBulletin(org.telegram.messenger.MgLang.t("Yuborib bo'lmadi")).show();
                }
            }, 250);
            return true;
        });
        fragment.presentFragment(picker);
    }

    private static TextView sectionLabel(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        tv.setTypeface(AndroidUtilities.bold());
        tv.setTextColor(Theme.getColor(Theme.key_dialogTextBlue2));
        return tv;
    }

    private static void addFmt(Context ctx, LinearLayout bar, String label, android.graphics.Typeface tf, int paintFlags, String desc,
                               EditTextCaption edit, Runnable action, Runnable[] noSelection) {
        TextView b = new TextView(ctx);
        b.setText(label);
        b.setContentDescription(desc);
        b.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        if (tf != null) {
            b.setTypeface(tf);
        }
        if (paintFlags != 0) {
            b.setPaintFlags(b.getPaintFlags() | paintFlags);
        }
        b.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        b.setGravity(Gravity.CENTER);
        b.setMinWidth(AndroidUtilities.dp(40));
        b.setPadding(AndroidUtilities.dp(10), 0, AndroidUtilities.dp(10), 0);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(AndroidUtilities.dp(10));
        bg.setColor(Theme.multAlpha(Theme.getColor(Theme.key_dialogTextBlack), 0.07f));
        b.setBackground(bg);
        b.setFocusable(false);
        b.setOnClickListener(v -> {
            if (edit.getSelectionStart() == edit.getSelectionEnd()) {
                if (noSelection[0] != null) {
                    noSelection[0].run();
                }
                return;
            }
            try {
                action.run();
            } catch (Throwable e) {
                FileLog.e(e);
            }
        });
        bar.addView(b, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 38, 3, 3, 3, 3));
    }

    /** Qo'shilgan tugmalarni 2 ustunli qatorlarga joylaydigan oddiy to'r */
    private static class ToolGrid extends LinearLayout {
        private LinearLayout row;

        ToolGrid(Context ctx) {
            super(ctx);
            setOrientation(VERTICAL);
        }

        @Override
        public void addView(android.view.View child, android.view.ViewGroup.LayoutParams params) {
            if (row == null || row.getChildCount() >= 2) {
                row = new LinearLayout(getContext());
                row.setOrientation(HORIZONTAL);
                row.setBaselineAligned(false);
                super.addView(row, -1, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 44));
            }
            if (child instanceof TextView) {
                // bir xil ko'rinish: ikonka chapda bir chiziqda, matn bir qatorda, sig'masa kichrayadi
                TextView tv = (TextView) child;
                tv.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
                tv.setSingleLine(true);
                tv.setMaxLines(1);
                tv.setEllipsize(TextUtils.TruncateAt.END);
                tv.setPadding(AndroidUtilities.dp(12), 0, AndroidUtilities.dp(8), 0);
                tv.setCompoundDrawablePadding(AndroidUtilities.dp(8));
                androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(tv, 10, 13, 1, TypedValue.COMPLEX_UNIT_DIP);
            }
            row.addView(child, LayoutHelper.createLinear(0, 40, 1f, Gravity.CENTER_VERTICAL, 4, 2, 4, 2));
        }

        @Override
        public void addView(android.view.View child) {
            addView(child, (android.view.ViewGroup.LayoutParams) null);
        }
    }

    private static String mediaLabel(MessageObject m) {
        if (m.isPhoto()) return org.telegram.messenger.MgLang.t("🖼 Rasm");
        if (m.isRoundVideo()) return org.telegram.messenger.MgLang.t("⏺ Doira video");
        if (m.isVideo()) return org.telegram.messenger.MgLang.t("🎬 Video");
        if (m.isVoice()) return org.telegram.messenger.MgLang.t("🎙 Ovozli xabar");
        if (m.isMusic()) return org.telegram.messenger.MgLang.t("🎵 Musiqa");
        if (m.isSticker() || m.isAnimatedSticker()) return org.telegram.messenger.MgLang.t("😀 Stiker");
        if (m.isGif()) return "GIF";
        if (m.isPoll()) return org.telegram.messenger.MgLang.t("📊 So'rovnoma");
        if (m.isDice()) return org.telegram.messenger.MgLang.t("🎲 Zar");
        if (m.messageOwner != null && m.messageOwner.media != null && m.messageOwner.media.document != null) return org.telegram.messenger.MgLang.t("📎 Fayl");
        return org.telegram.messenger.MgLang.t("📎 Media");
    }

    private static void cleanupWhitespace(Editable e) {
        // Ortiqcha bo'sh joy va bo'sh qatorlarni yig'ishtirish
        String s = e.toString();
        for (int i = s.length() - 1; i > 0; i--) {
            char c = s.charAt(i), p = s.charAt(i - 1);
            if ((c == ' ' && (p == ' ' || p == '\n')) || (c == '\n' && i > 1 && p == '\n' && s.charAt(i - 2) == '\n')) {
                e.delete(i, i + 1);
                s = e.toString();
            }
        }
        while (e.length() > 0 && Character.isWhitespace(e.charAt(e.length() - 1))) {
            e.delete(e.length() - 1, e.length());
        }
        while (e.length() > 0 && Character.isWhitespace(e.charAt(0))) {
            e.delete(0, 1);
        }
    }

    private static void showReplace(BaseFragment fragment, EditTextCaption target, Utilities.Callback<String> say) {
        Context ctx = fragment.getParentActivity();
        if (ctx == null) return;
        LinearLayout ll = new LinearLayout(ctx);
        ll.setOrientation(LinearLayout.VERTICAL);
        org.telegram.ui.Components.EditTextBoldCursor from = new org.telegram.ui.Components.EditTextBoldCursor(ctx);
        org.telegram.ui.Components.EditTextBoldCursor to = new org.telegram.ui.Components.EditTextBoldCursor(ctx);
        String lastFrom = MgConfig.getString("mg_cf_replace_from", "");
        String lastTo = MgConfig.getString("mg_cf_replace_to", "");
        org.telegram.ui.Components.EditTextBoldCursor[] fields = {from, to};
        String[] hints = {org.telegram.messenger.MgLang.t("Nimani (masalan: @eski_kanal)"), org.telegram.messenger.MgLang.t("Nimaga (masalan: @mening_kanalim)")};
        String[] values = {lastFrom, lastTo};
        for (int i = 0; i < 2; i++) {
            org.telegram.ui.Components.EditTextBoldCursor f = fields[i];
            f.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
            f.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
            f.setHintTextColor(Theme.getColor(Theme.key_dialogTextHint));
            f.setHint(hints[i]);
            f.setText(values[i]);
            f.setSingleLine(true);
            f.setCursorColor(Theme.getColor(Theme.key_dialogTextBlack));
            f.setLineColors(Theme.getColor(Theme.key_windowBackgroundWhiteInputField), Theme.getColor(Theme.key_windowBackgroundWhiteInputFieldActivated), Theme.getColor(Theme.key_text_RedRegular));
            f.setPadding(0, AndroidUtilities.dp(6), 0, AndroidUtilities.dp(6));
            ll.addView(f, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 44, 24, 6, 24, 6));
        }
        AlertDialog.Builder b = new AlertDialog.Builder(ctx, fragment.getResourceProvider());
        b.setTitle(org.telegram.messenger.MgLang.t("🔁 Matnni almashtirish"));
        b.setView(ll);
        b.setPositiveButton(org.telegram.messenger.MgLang.t("Almashtirish"), (d, w) -> {
            String f = from.getText() == null ? "" : from.getText().toString();
            String t = to.getText() == null ? "" : to.getText().toString();
            if (f.isEmpty()) return;
            MgConfig.setString("mg_cf_replace_from", f);
            MgConfig.setString("mg_cf_replace_to", t);
            Editable e = target.getText();
            if (e == null) return;
            int count = 0;
            String lower = e.toString().toLowerCase();
            String fl = f.toLowerCase();
            int idx = lower.lastIndexOf(fl);
            while (idx >= 0) {
                e.replace(idx, idx + f.length(), t);
                count++;
                if (idx == 0) break;
                idx = lower.lastIndexOf(fl, idx - 1);
            }
            say.run(count > 0 ? org.telegram.messenger.MgLang.t("✓ Almashtirildi: ") + count + org.telegram.messenger.MgLang.t(" ta") : "\"" + f + org.telegram.messenger.MgLang.t("\" topilmadi"));
        });
        b.setNegativeButton(org.telegram.messenger.MgLang.t("Bekor"), null);
        b.show();
    }

    private static void addSignature(BaseFragment fragment, EditTextCaption target, Utilities.Callback<String> say) {
        String sig = MgConfig.getString("mg_cf_signature", "");
        if (TextUtils.isEmpty(sig)) {
            editSignature(fragment, () -> addSignature(fragment, target, say), true);
            return;
        }
        Editable e = target.getText();
        if (e == null) return;
        String cur = e.toString();
        if (cur.endsWith(sig)) {
            // Ikkinchi bosishda imzoni tahrirlash
            editSignature(fragment, null, true);
            return;
        }
        if (cur.trim().length() > 0) {
            e.append("\n\n");
        }
        e.append(sig);
        target.setSelection(target.length());
        say.run(org.telegram.messenger.MgLang.t("✓ Imzo qo'shildi (qayta bossangiz — tahrirlash)"));
    }

    public static void editSignature(org.telegram.ui.ActionBar.BaseFragment fragment, Runnable after) {
        editSignature(fragment, after, false);
    }

    public static void editSignature(org.telegram.ui.ActionBar.BaseFragment fragment, Runnable after, boolean overlay) {
        Context ctx = fragment.getParentActivity();
        if (ctx == null) return;
        org.telegram.ui.Components.EditTextBoldCursor f = new org.telegram.ui.Components.EditTextBoldCursor(ctx);
        f.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        f.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        f.setHintTextColor(Theme.getColor(Theme.key_dialogTextHint));
        f.setHint(org.telegram.messenger.MgLang.t("Masalan: 👉 @mening_kanalim"));
        f.setText(MgConfig.getString("mg_cf_signature", ""));
        f.setCursorColor(Theme.getColor(Theme.key_dialogTextBlack));
        f.setLineColors(Theme.getColor(Theme.key_windowBackgroundWhiteInputField), Theme.getColor(Theme.key_windowBackgroundWhiteInputFieldActivated), Theme.getColor(Theme.key_text_RedRegular));
        f.setPadding(0, AndroidUtilities.dp(6), 0, AndroidUtilities.dp(6));
        FrameLayout fl = new FrameLayout(ctx);
        fl.addView(f, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP, 24, 6, 24, 6));
        AlertDialog.Builder b = new AlertDialog.Builder(ctx, fragment.getResourceProvider());
        b.setTitle(org.telegram.messenger.MgLang.t("✍️ Imzo"));
        b.setMessage(org.telegram.messenger.MgLang.t("Maxsus uzatishda \"Imzo\" tugmasi bosilganda xabar oxiriga qo'shiladi."));
        b.setView(fl);
        b.setPositiveButton(org.telegram.messenger.MgLang.t("Saqlash"), (d, w) -> {
            MgConfig.setString("mg_cf_signature", f.getText() == null ? "" : f.getText().toString().trim());
            if (after != null && !TextUtils.isEmpty(MgConfig.getString("mg_cf_signature", ""))) {
                after.run();
            }
        });
        b.setNegativeButton(org.telegram.messenger.MgLang.t("Bekor"), null);
        if (overlay) {
            b.show();
        } else {
            fragment.showDialog(b.create());
        }
    }

    /** Muharrir ichida tarjima (dialog yopilmaydi) */
    private static void translateInEditor(BaseFragment fragment, int account, EditTextCaption edit, Utilities.Callback<String> say, boolean append) {
        Context ctx = fragment.getParentActivity();
        if (ctx == null) {
            return;
        }
        MgTranslate.chooseLanguage(fragment, append ? org.telegram.messenger.MgLang.t("Tarjima qaysi tilda qo'shilsin?") : org.telegram.messenger.MgLang.t("Qaysi tilga tarjima qilinsin?"), true, lang -> {
            CharSequence[] arr = {new SpannableStringBuilder(edit.getText())};
            ArrayList<TLRPC.MessageEntity> ents = MediaDataController.getInstance(account).getEntities(arr, true, false);
            String src = arr[0] == null ? "" : arr[0].toString();
            if (TextUtils.isEmpty(src.trim())) {
                say.run(org.telegram.messenger.MgLang.t("Tarjima uchun matn yo'q"));
                return;
            }
            say.run(org.telegram.messenger.MgLang.t("⏳ Tarjima qilinmoqda…"));
            MgTranslate.translate(account, src, ents, lang, (res, err) -> {
                if (res != null) {
                    CharSequence tr = fromEntities(res.text, res.entities);
                    if (append) {
                        Editable e = edit.getText();
                        if (e != null) {
                            e.append("\n\n");
                            e.append(tr);
                        }
                    } else {
                        edit.setText(tr);
                    }
                    edit.setSelection(edit.length());
                    say.run(org.telegram.messenger.MgLang.t("✓ Tarjima qilindi: ") + MgTranslate.nameOf(lang));
                } else {
                    say.run("⚠️ " + (err == null ? org.telegram.messenger.MgLang.t("Tarjima qilib bo'lmadi") : err));
                }
            });
        });
    }

    private static void openPicker(BaseFragment fragment, State st) {
        Bundle args = new Bundle();
        args.putBoolean("onlySelect", true);
        args.putInt("dialogsType", DialogsActivity.DIALOGS_TYPE_FORWARD);
        args.putInt("messagesCount", st.items.size());
        args.putBoolean("canSelectTopics", true);
        final boolean[] sent = {false};
        DialogsActivity picker = new DialogsActivity(args) {
            @Override
            public void onFragmentDestroy() {
                super.onFragmentDestroy();
                if (!sent[0]) {
                    // Tanlash bekor qilindi — tahrirlangan holat bilan qaytamiz
                    AndroidUtilities.runOnUIThread(() -> {
                        if (fragment.getParentActivity() != null && !fragment.isFinished && fragment.getFragmentView() != null) {
                            showEditor(fragment, st);
                        }
                    }, 300);
                }
            }
        };
        picker.setDelegate((dialogsFragment, dids, message, param, notify, scheduleDate, scheduleRepeatPeriod, topicsFragment) -> {
            sent[0] = true;
            boolean n = notify && !st.silent;
            int ok = 0;
            for (int i = 0; i < dids.size(); i++) {
                try {
                    if (st.autoDelete > 0) {
                        org.telegram.messenger.MgAutoDelete.arm(fragment.getCurrentAccount(), dids.get(i).dialogId, st.autoDelete);
                    }
                    if (send(fragment, st, dids.get(i), message, n, scheduleDate)) {
                        ok++;
                    }
                } catch (Throwable e) {
                    FileLog.e(e);
                }
            }
            if (topicsFragment != null) {
                topicsFragment.removeSelfFromStack();
            }
            dialogsFragment.finishFragment();
            final int okF = ok;
            final int total = dids.size();
            AndroidUtilities.runOnUIThread(() -> {
                if (okF > 0) {
                    BulletinFactory.of(fragment).createSimpleBulletin(R.raw.forward, total == 1 ? org.telegram.messenger.MgLang.t("Maxsus uzatildi") : org.telegram.messenger.MgLang.t("Maxsus uzatildi: ") + okF + org.telegram.messenger.MgLang.t(" ta chatga")).show();
                } else {
                    BulletinFactory.of(fragment).createErrorBulletin(org.telegram.messenger.MgLang.t("Yuborib bo'lmadi")).show();
                }
            }, 250);
            return true;
        });
        fragment.presentFragment(picker);
    }

    private static boolean send(BaseFragment fragment, State st, MessagesStorage.TopicKey key, CharSequence comment, boolean notify, int scheduleDate) {
        final int account = fragment.getCurrentAccount();
        final long did = key.dialogId;
        SendMessagesHelper helper = SendMessagesHelper.getInstance(account);
        MessagesController mc = MessagesController.getInstance(account);

        MessageObject replyTop = null;
        if (key.topicId != 0 && did < 0) {
            TLRPC.TL_forumTopic topic = mc.getTopicsController().findTopic(-did, key.topicId);
            if (topic != null && topic.topicStartMessage != null) {
                replyTop = new MessageObject(account, topic.topicStartMessage, false, false);
                replyTop.isTopicMainMessage = true;
            }
        }

        // Izoh (tanlash oynasida yozilgan qo'shimcha matn) — birinchi bo'lib
        if (!TextUtils.isEmpty(comment)) {
            SendMessagesHelper.SendMessageParams cp = SendMessagesHelper.SendMessageParams.of(comment.toString(), did, replyTop, replyTop, null, true, null, null, null, notify, scheduleDate, 0, null, false);
            helper.sendMessage(cp);
        }

        CharSequence[] arr = {new SpannableStringBuilder(st.text == null ? "" : st.text)};
        ArrayList<TLRPC.MessageEntity> entities = MediaDataController.getInstance(account).getEntities(arr, true, false);
        String text = arr[0] == null ? "" : arr[0].toString();
        // Chetdagi bo'shliqlarni olib tashlash (entity ofsetlarini buzmasdan faqat oxiridan)
        while (text.length() > 0 && Character.isWhitespace(text.charAt(text.length() - 1))) {
            text = text.substring(0, text.length() - 1);
        }
        if (entities != null) {
            for (int i = entities.size() - 1; i >= 0; i--) {
                TLRPC.MessageEntity en = entities.get(i);
                if (en.offset >= text.length()) {
                    entities.remove(i);
                } else if (en.offset + en.length > text.length()) {
                    en.length = text.length() - en.offset;
                }
            }
        }
        final boolean hasText = !TextUtils.isEmpty(text.trim());

        if (DialogObject.isEncryptedDialog(did)) {
            // Maxfiy chatlarda: media asl holicha, matn alohida
            if (st.hasMedia && st.withMedia) {
                for (MessageObject m : st.items) {
                    helper.processForwardFromMyName(m, did, 0, 0, null);
                }
            }
            if (hasText && (!st.hasMedia || !st.withMedia || !TextUtils.equals(text, st.primary.messageOwner.message))) {
                helper.sendMessage(SendMessagesHelper.SendMessageParams.of(text, did, null, null, null, true, entities, null, null, notify, scheduleDate, 0, null, false));
            }
            return true;
        }

        if (!st.hasMedia || !st.withMedia) {
            if (!hasText) {
                return false;
            }
            sendLongText(helper, mc, text, entities, did, replyTop, notify, scheduleDate);
            return true;
        }

        int captionLimit = mc.getCaptionMaxLengthLimit();
        boolean textSeparately = text.length() > captionLimit || captionless(st.items.get(0));

        if (st.items.size() > 1 && st.albumOk) {
            long groupId = Utilities.random.nextLong();
            for (int i = 0; i < st.items.size(); i++) {
                MessageObject m = st.items.get(i);
                if (i > 0 && i % 10 == 0) {
                    groupId = Utilities.random.nextLong(); // albom — ko'pi bilan 10 ta
                }
                HashMap<String, String> params = new HashMap<>();
                params.put("groupId", "" + groupId);
                if (i == st.items.size() - 1 || i % 10 == 9) {
                    params.put("final", "1");
                }
                boolean withCaption = i == 0 && !textSeparately && hasText;
                sendMedia(helper, m, did, replyTop, withCaption ? text : "", withCaption ? entities : null, params, notify, scheduleDate, st.spoiler);
            }
        } else if (st.items.size() > 1) {
            // Aralash albom (masalan, musiqa) — o'z nomimdan uzatish, izohsiz
            ArrayList<MessageObject> list = new ArrayList<>(st.items);
            helper.sendMessage(list, did, true, true, notify, scheduleDate, replyTop, -1, 0);
            textSeparately = true;
        } else {
            MessageObject m = st.items.get(0);
            if (isPhotoOrDoc(m) && !captionless(m)) {
                sendMedia(helper, m, did, replyTop, textSeparately || !hasText ? "" : text, textSeparately || !hasText ? null : entities, null, notify, scheduleDate, st.spoiler);
            } else {
                ArrayList<MessageObject> list = new ArrayList<>();
                list.add(m);
                helper.sendMessage(list, did, true, true, notify, scheduleDate, replyTop, -1, 0);
                textSeparately = true;
            }
        }
        if (textSeparately && hasText) {
            sendLongText(helper, mc, text, entities, did, replyTop, notify, scheduleDate);
        }
        return true;
    }

    private static void sendMedia(SendMessagesHelper helper, MessageObject m, long did, MessageObject replyTop, String caption,
                                  ArrayList<TLRPC.MessageEntity> entities, HashMap<String, String> params, boolean notify, int scheduleDate, boolean spoiler) {
        TLRPC.MessageMedia media = m.messageOwner.media;
        int ttl = media.ttl_seconds;
        SendMessagesHelper.SendMessageParams p;
        if (media.photo instanceof TLRPC.TL_photo) {
            p = SendMessagesHelper.SendMessageParams.of((TLRPC.TL_photo) media.photo, null, did, replyTop, replyTop, caption, entities, null, params, notify, scheduleDate, 0, ttl, m, false, spoiler);
        } else {
            p = SendMessagesHelper.SendMessageParams.of((TLRPC.TL_document) media.document, null, m.messageOwner.attachPath, did, replyTop, replyTop, caption, entities, null, params, notify, scheduleDate, 0, ttl, m, null, false, spoiler);
        }
        helper.sendMessage(p);
    }

    /** Uzun matnni limitdan oshsa bo'laklab yuboradi */
    private static void sendLongText(SendMessagesHelper helper, MessagesController mc, String text, ArrayList<TLRPC.MessageEntity> entities,
                                     long did, MessageObject replyTop, boolean notify, int scheduleDate) {
        int limit = Math.max(1024, mc.maxMessageLength);
        if (text.length() <= limit) {
            helper.sendMessage(SendMessagesHelper.SendMessageParams.of(text, did, replyTop, replyTop, null, true, entities, null, null, notify, scheduleDate, 0, null, false));
            return;
        }
        int start = 0;
        while (start < text.length()) {
            int end = Math.min(text.length(), start + limit);
            if (end < text.length()) {
                int nl = text.lastIndexOf('\n', end);
                if (nl > start + limit / 2) {
                    end = nl;
                }
            }
            ArrayList<TLRPC.MessageEntity> part = new ArrayList<>();
            if (entities != null) {
                for (TLRPC.MessageEntity en : entities) {
                    int s = Math.max(en.offset, start);
                    int e = Math.min(en.offset + en.length, end);
                    if (e > s) {
                        TLRPC.MessageEntity c = copyEntity(en);
                        if (c != null) {
                            c.offset = s - start;
                            c.length = e - s;
                            part.add(c);
                        }
                    }
                }
            }
            helper.sendMessage(SendMessagesHelper.SendMessageParams.of(text.substring(start, end), did, replyTop, replyTop, null, true, part, null, null, notify, scheduleDate, 0, null, false));
            start = end;
            while (start < text.length() && text.charAt(start) == '\n') {
                start++;
            }
        }
    }

    private static TLRPC.MessageEntity copyEntity(TLRPC.MessageEntity en) {
        try {
            org.telegram.tgnet.SerializedData data = new org.telegram.tgnet.SerializedData(en.getObjectSize());
            en.serializeToStream(data);
            org.telegram.tgnet.SerializedData in = new org.telegram.tgnet.SerializedData(data.toByteArray());
            TLRPC.MessageEntity c = TLRPC.MessageEntity.TLdeserialize(in, in.readInt32(false), false);
            data.cleanup();
            in.cleanup();
            return c;
        } catch (Throwable e) {
            FileLog.e(e);
            return null;
        }
    }
}
