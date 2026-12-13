/*
 * MilliyGram — norasmiy Telegram klienti.
 * GNU GPL v2 yoki keyingi versiya asosida tarqatiladi.
 */

package org.telegram.ui;

import android.content.Context;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MgConfig;
import org.telegram.messenger.MgLang;
import org.telegram.messenger.R;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.EditTextBoldCursor;
import org.telegram.ui.Components.LayoutHelper;

import java.util.ArrayList;

/**
 * "Maxsus uzatish" of several posts: each message or album is a card, edited on its own (tap it), with actions over
 * all of them (undo, replace text, replace or remove links, drop media captions, signature), then sent in order, from
 * the user's own name, to the chats picked.
 */
public class MgMultiForwardActivity extends BaseFragment {

    private static final int MENU_ALL = 1;
    private static final int MENU_SEND = 2;

    private final ArrayList<MgCustomForward.State> units;
    private LinearLayout list;

    public MgMultiForwardActivity(ArrayList<MgCustomForward.State> units) {
        this.units = units;
    }

    private static String t(String s) {
        return MgLang.t(s);
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle(t("Maxsus uzatish"));
        updateSubtitle();
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                } else if (id == MENU_ALL) {
                    showAllActions();
                } else if (id == MENU_SEND) {
                    send();
                }
            }
        });
        actionBar.createMenu().addItem(MENU_ALL, R.drawable.ic_ab_other);
        actionBar.createMenu().addItem(MENU_SEND, R.drawable.ic_send);

        FrameLayout root = new FrameLayout(context);
        root.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundGray));
        ScrollView scroll = new ScrollView(context);
        list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(0, AndroidUtilities.dp(6), 0, AndroidUtilities.dp(84));
        scroll.addView(list, LayoutHelper.createScroll(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, Gravity.TOP));
        root.addView(scroll, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        TextView sendButton = new TextView(context);
        sendButton.setText(t("Chatni tanlash ➜"));
        sendButton.setGravity(Gravity.CENTER);
        sendButton.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        sendButton.setTypeface(AndroidUtilities.bold());
        sendButton.setTextColor(Theme.getColor(Theme.key_featuredStickers_buttonText));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(AndroidUtilities.dp(24));
        bg.setColor(Theme.getColor(Theme.key_featuredStickers_addButton));
        sendButton.setBackground(bg);
        sendButton.setOnClickListener(v -> send());
        root.addView(sendButton, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, 48, Gravity.BOTTOM, 16, 0, 16, 16));

        fragmentView = root;
        rebuild();
        return fragmentView;
    }

    private void updateSubtitle() {
        if (actionBar != null) {
            actionBar.setSubtitle(units.size() + " " + t("ta xabar") + "  ·  " + t("tahrirlash uchun bosing"));
        }
    }

    private void rebuild() {
        if (list == null) {
            return;
        }
        list.removeAllViews();
        Context ctx = list.getContext();
        for (int i = 0; i < units.size(); i++) {
            list.addView(card(ctx, i), LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 12, 6, 12, 6));
        }
        updateSubtitle();
    }

    private View card(Context ctx, int index) {
        final MgCustomForward.State st = units.get(index);
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(AndroidUtilities.dp(16));
        bg.setColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        card.setBackground(bg);
        card.setPadding(AndroidUtilities.dp(14), AndroidUtilities.dp(10), AndroidUtilities.dp(14), AndroidUtilities.dp(8));

        TextView head = new TextView(ctx);
        head.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        head.setTypeface(AndroidUtilities.bold());
        head.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueHeader));
        head.setText((index + 1) + ".  " + MgCustomForward.unitLabel(st));
        card.addView(head, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        TextView body = new TextView(ctx);
        body.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        body.setMaxLines(8);
        body.setEllipsize(TextUtils.TruncateAt.END);
        boolean empty = st.text == null || st.text.toString().trim().isEmpty();
        if (empty) {
            body.setText(st.hasMedia ? t("(izohsiz)") : t("(matn yo'q — yuborilmaydi)"));
            body.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        } else {
            body.setText(st.text);
            body.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        }
        card.addView(body, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT, 0, 6, 0, 4));

        LinearLayout actions = new LinearLayout(ctx);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.addView(action(ctx, t("✎ Tahrirlash"), v -> edit(index)));
        actions.addView(action(ctx, t("↺ Asl holi"), v -> {
            MgCustomForward.bulkUndo(st);
            rebuild();
        }));
        actions.addView(action(ctx, t("✕ Olib tashlash"), v -> {
            units.remove(index);
            if (units.isEmpty()) {
                finishFragment();
            } else {
                rebuild();
            }
        }));
        card.addView(actions, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        card.setOnClickListener(v -> edit(index));
        return card;
    }

    private TextView action(Context ctx, String text, View.OnClickListener l) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        tv.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlueText4));
        tv.setPadding(0, AndroidUtilities.dp(8), AndroidUtilities.dp(18), AndroidUtilities.dp(6));
        tv.setOnClickListener(l);
        return tv;
    }

    private void edit(int index) {
        if (index < 0 || index >= units.size()) {
            return;
        }
        MgCustomForward.editUnit(this, units.get(index), st -> rebuild());
    }

    private void showAllActions() {
        if (getParentActivity() == null) {
            return;
        }
        String[] items = {
                t("↺ Barchasini asl holiga qaytarish"),
                t("🔁 Barcha matnlarda almashtirish"),
                t("🔗 Barcha havolalarni almashtirish"),
                t("🧹 Barcha havola va @larni o'chirish"),
                t("🖼 Barcha media izohlarini o'chirish"),
                t("✍️ Hammasiga imzo qo'shish"),
        };
        AlertDialog.Builder b = new AlertDialog.Builder(getParentActivity(), getResourceProvider());
        b.setTitle(t("Barcha xabarlar uchun"));
        b.setItems(items, (d, which) -> {
            switch (which) {
                case 0:
                    for (MgCustomForward.State st : units) MgCustomForward.bulkUndo(st);
                    done(t("Asl holiga qaytarildi"));
                    break;
                case 1:
                    askTwo(t("🔁 Barcha matnlarda almashtirish"), t("Nimani (masalan: @eski_kanal)"), t("Nimaga (masalan: @mening_kanalim)"),
                            MgConfig.getString("mg_cf_replace_from", ""), MgConfig.getString("mg_cf_replace_to", ""), (from, to) -> {
                                if (from.isEmpty()) return;
                                MgConfig.setString("mg_cf_replace_from", from);
                                MgConfig.setString("mg_cf_replace_to", to);
                                int n = 0;
                                for (MgCustomForward.State st : units) n += MgCustomForward.bulkReplace(st, from, to);
                                done(n > 0 ? t("✓ Almashtirildi: ") + n + t(" ta") : "\"" + from + t("\" topilmadi"));
                            });
                    break;
                case 2:
                    askTwo(t("🔗 Barcha havolalarni almashtirish"), t("Yangi havola (masalan: https://t.me/mening_kanalim)"), null,
                            MgConfig.getString("mg_cf_link_to", ""), null, (link, unused) -> {
                                if (link.isEmpty()) return;
                                MgConfig.setString("mg_cf_link_to", link);
                                int n = 0;
                                for (MgCustomForward.State st : units) n += MgCustomForward.bulkReplaceLinks(st, link);
                                done(n > 0 ? t("✓ Havolalar almashtirildi: ") + n + t(" ta") : t("Havola topilmadi"));
                            });
                    break;
                case 3: {
                    int n = 0;
                    for (MgCustomForward.State st : units) n += MgCustomForward.bulkRemoveLinks(st);
                    done(n > 0 ? t("✓ O'chirildi: ") + n + t(" ta") : t("Havola topilmadi"));
                    break;
                }
                case 4: {
                    int n = 0;
                    for (MgCustomForward.State st : units) if (MgCustomForward.bulkClearCaption(st)) n++;
                    done(n > 0 ? t("✓ Izohlar o'chirildi: ") + n + t(" ta") : t("Izohli media yo'q"));
                    break;
                }
                case 5: {
                    if (TextUtils.isEmpty(MgConfig.getString("mg_cf_signature", ""))) {
                        MgCustomForward.editSignature(this, () -> {
                            for (MgCustomForward.State st : units) MgCustomForward.bulkSignature(st);
                            done(t("✓ Imzo qo'shildi"));
                        });
                        break;
                    }
                    int n = 0;
                    for (MgCustomForward.State st : units) if (MgCustomForward.bulkSignature(st)) n++;
                    done(n > 0 ? t("✓ Imzo qo'shildi: ") + n + t(" ta") : t("Imzo allaqachon bor"));
                    break;
                }
            }
        });
        b.setNegativeButton(t("Bekor"), null);
        showDialog(b.create());
    }

    private void done(String message) {
        rebuild();
        BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, message).show();
    }

    private interface Two {
        void run(String a, String b);
    }

    /** One or two short fields; [second] null = one field. */
    private void askTwo(String title, String first, String second, String firstValue, String secondValue, Two then) {
        Context ctx = getParentActivity();
        if (ctx == null) {
            return;
        }
        LinearLayout ll = new LinearLayout(ctx);
        ll.setOrientation(LinearLayout.VERTICAL);
        EditTextBoldCursor a = field(ctx, first, firstValue);
        ll.addView(a, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 44, 24, 6, 24, 6));
        EditTextBoldCursor b = null;
        if (second != null) {
            b = field(ctx, second, secondValue);
            ll.addView(b, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 44, 24, 6, 24, 6));
        }
        final EditTextBoldCursor bf = b;
        AlertDialog.Builder d = new AlertDialog.Builder(ctx, getResourceProvider());
        d.setTitle(title);
        d.setView(ll);
        d.setPositiveButton(t("Bajarish"), (x, y) -> then.run(
                a.getText() == null ? "" : a.getText().toString().trim(),
                bf == null || bf.getText() == null ? "" : bf.getText().toString()));
        d.setNegativeButton(t("Bekor"), null);
        showDialog(d.create());
    }

    private static EditTextBoldCursor field(Context ctx, String hint, String value) {
        EditTextBoldCursor f = new EditTextBoldCursor(ctx);
        f.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16);
        f.setTextColor(Theme.getColor(Theme.key_dialogTextBlack));
        f.setHintTextColor(Theme.getColor(Theme.key_dialogTextHint));
        f.setHint(hint);
        f.setText(value == null ? "" : value);
        f.setSingleLine(true);
        f.setCursorColor(Theme.getColor(Theme.key_dialogTextBlack));
        f.setLineColors(Theme.getColor(Theme.key_windowBackgroundWhiteInputField), Theme.getColor(Theme.key_windowBackgroundWhiteInputFieldActivated), Theme.getColor(Theme.key_text_RedRegular));
        f.setPadding(0, AndroidUtilities.dp(6), 0, AndroidUtilities.dp(6));
        return f;
    }

    private void send() {
        ArrayList<MgCustomForward.State> toSend = new ArrayList<>();
        for (MgCustomForward.State st : units) {
            boolean hasText = st.text != null && st.text.toString().trim().length() > 0;
            if ((st.hasMedia && st.withMedia) || hasText) {
                toSend.add(st);
            }
        }
        if (toSend.isEmpty()) {
            BulletinFactory.of(this).createErrorBulletin(t("Yuborish uchun xabar yo'q")).show();
            return;
        }
        MgCustomForward.openPickerMulti(this, toSend, this::removeSelfFromStack);
    }
}
