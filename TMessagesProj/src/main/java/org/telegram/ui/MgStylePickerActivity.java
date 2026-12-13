/*
 * MilliyGram — norasmiy Telegram klienti.
 * GNU GPL v2 yoki keyingi versiya asosida tarqatiladi.
 */

package org.telegram.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.drawable.Drawable;
import android.text.TextPaint;
import android.text.TextUtils;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.MgLang;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.MessageDrawable;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.RecyclerListView;
import org.telegram.ui.Components.SizeNotifierFrameLayout;

import static org.telegram.messenger.AndroidUtilities.dp;

/**
 * Chooses a chat look by seeing it: every option is shown as real message bubbles over the chat wallpaper,
 * and a tap on a row picks it (the picked row stays highlighted).
 */
public class MgStylePickerActivity extends BaseFragment {

    public static final int MODE_BUBBLE = 0;
    public static final int MODE_CHECK = 1;
    public static final int MODE_EFFECT = 2;

    private final int mode;
    private RecyclerListView listView;
    private MgChatStyle.EffectView effectView;

    public MgStylePickerActivity(int mode) {
        this.mode = mode;
    }

    private String title() {
        switch (mode) {
            case MODE_CHECK:
                return MgLang.t("Belgilar uslubi");
            case MODE_EFFECT:
                return MgLang.t("Orqa fon effekti");
            default:
                return MgLang.t("Varaq ko'rinishi");
        }
    }

    private String[] names() {
        switch (mode) {
            case MODE_CHECK:
                return MgChatStyle.checkNames();
            case MODE_EFFECT:
                return MgChatStyle.effectNames();
            default:
                return MgChatStyle.shapeNames();
        }
    }

    private int selected() {
        switch (mode) {
            case MODE_CHECK:
                return MgChatStyle.checkStyle();
            case MODE_EFFECT:
                return MgChatStyle.effect();
            default:
                return MgChatStyle.shape;
        }
    }

    private void select(int index) {
        switch (mode) {
            case MODE_CHECK:
                MgChatStyle.setCheckStyle(index);
                break;
            case MODE_EFFECT:
                MgChatStyle.setEffect(index);
                if (effectView != null) {
                    effectView.effectOverride = index;
                    effectView.invalidate();
                }
                break;
            default:
                MgChatStyle.setShape(index);
                break;
        }
        if (listView != null) {
            for (int i = 0; i < listView.getChildCount(); i++) {
                listView.getChildAt(i).invalidate();
            }
        }
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(org.telegram.messenger.R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle(title());
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    finishFragment();
                }
            }
        });

        SizeNotifierFrameLayout frame = new SizeNotifierFrameLayout(context) {
            @Override
            protected boolean isActionBarVisible() {
                return false;
            }
        };
        Drawable wallpaper = Theme.getCachedWallpaperNonBlocking();
        if (wallpaper != null) {
            frame.setBackgroundImage(wallpaper, Theme.isWallpaperMotion());
        } else {
            frame.setBackgroundColor(Theme.getColor(Theme.key_chat_wallpaper));
        }
        fragmentView = frame;

        listView = new RecyclerListView(context);
        listView.setLayoutManager(new LinearLayoutManager(context, LinearLayoutManager.VERTICAL, false));
        listView.setVerticalScrollBarEnabled(false);
        listView.setClipToPadding(false);
        listView.setPadding(0, dp(6), 0, dp(16));
        listView.setAdapter(new RecyclerListView.SelectionAdapter() {
            @Override
            public boolean isEnabled(RecyclerView.ViewHolder holder) {
                return true;
            }

            @NonNull
            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                PreviewRow row = new PreviewRow(context);
                row.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                return new RecyclerListView.Holder(row);
            }

            @Override
            public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
                ((PreviewRow) holder.itemView).bind(position, names()[position]);
            }

            @Override
            public int getItemCount() {
                return names().length;
            }
        });
        listView.setOnItemClickListener((view, position) -> select(position));
        frame.addView(listView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        if (mode == MODE_EFFECT) {
            effectView = MgChatStyle.createEffectView(context);
            effectView.effectOverride = MgChatStyle.effect();
            frame.addView(effectView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
        }

        int sel = selected();
        if (sel > 2) {
            ((LinearLayoutManager) listView.getLayoutManager()).scrollToPositionWithOffset(sel, dp(80));
        }
        return fragmentView;
    }

    /** One option: an incoming and an outgoing message (only the outgoing one for marks) in that look. */
    private class PreviewRow extends View {
        private int index;
        private String name;
        private final MessageDrawable inDrawable = new MessageDrawable(MessageDrawable.TYPE_TEXT, false, false);
        private final MessageDrawable outDrawable = new MessageDrawable(MessageDrawable.TYPE_TEXT, true, false);
        private final TextPaint textPaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final TextPaint timePaint = new TextPaint(Paint.ANTI_ALIAS_FLAG);
        private final Paint linePaint = new Paint();
        private Drawable checkFirst, checkSecond;
        private int checkStyle = -1;

        PreviewRow(Context context) {
            super(context);
            textPaint.setTextSize(dp(16));
            timePaint.setTextSize(dp(12));
        }

        void bind(int index, String name) {
            this.index = index;
            this.name = name;
            requestLayout();
            invalidate();
        }

        @Override
        protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
            int h = mode == MODE_CHECK ? dp(54) : dp(104);
            setMeasuredDimension(MeasureSpec.getSize(widthMeasureSpec), h);
        }

        private void ensureChecks(int style) {
            if (checkStyle != style || checkFirst == null) {
                checkStyle = style;
                checkFirst = MgChatStyle.previewCheck(getContext(), style, true);
                checkSecond = MgChatStyle.previewCheck(getContext(), style, false);
            }
            PorterDuffColorFilter f = new PorterDuffColorFilter(Theme.getColor(Theme.key_chat_outSentCheckRead), PorterDuff.Mode.SRC_IN);
            checkFirst.setColorFilter(f);
            checkSecond.setColorFilter(f);
        }

        private void drawBubble(Canvas canvas, MessageDrawable d, boolean out, int top, int width, String text, boolean checks) {
            final String time = "12:00";
            textPaint.setColor(Theme.getColor(out ? Theme.key_chat_messageTextOut : Theme.key_chat_messageTextIn));
            timePaint.setColor(Theme.getColor(out ? Theme.key_chat_outTimeText : Theme.key_chat_inTimeText));
            CharSequence shown = TextUtils.ellipsize(text, textPaint, width * 0.55f, TextUtils.TruncateAt.END);
            float textW = textPaint.measureText(shown, 0, shown.length());
            float timeW = timePaint.measureText(time);
            int content = (int) (textW + dp(10) + timeW + (checks ? dp(20) : 0));
            int bubbleW = content + dp(8) + dp(26);
            int h = dp(40);
            int left = out ? width - dp(6) - bubbleW : dp(6);
            int listTop = (int) getY() + top;
            d.setTop(listTop, listView.getMeasuredWidth(), listView.getMeasuredHeight(), false, false);
            d.mgStyleOverride = mode == MODE_BUBBLE ? index : -1;
            d.setBounds(left, top, left + bubbleW, top + h);
            d.draw(canvas);

            float x = left + (out ? dp(13) : dp(21));
            float baseline = top + h / 2f + dp(5.5f);
            canvas.drawText(shown, 0, shown.length(), x, baseline, textPaint);
            float tx = x + textW + dp(10);
            canvas.drawText(time, tx, baseline + dp(2), timePaint);
            if (checks) {
                int style = mode == MODE_CHECK ? index : MgChatStyle.checkStyle();
                ensureChecks(style);
                int right = (int) (tx + timeW + dp(19));
                int cy = (int) (baseline - dp(2));
                place(checkFirst, right - dp(4.5f), cy);
                place(checkSecond, right, cy);
                checkFirst.draw(canvas);
                checkSecond.draw(canvas);
            }
        }

        private void place(Drawable d, int right, int cy) {
            int w = d.getIntrinsicWidth(), h = d.getIntrinsicHeight();
            d.setBounds(right - w, cy - h / 2, right, cy - h / 2 + h);
        }

        @Override
        protected void onDraw(@NonNull Canvas canvas) {
            if (name == null) {
                return;
            }
            int w = getMeasuredWidth();
            if (index == selected()) {
                canvas.drawColor(Theme.getColor(Theme.key_chat_selectedBackground));
            }
            if (mode == MODE_CHECK) {
                drawBubble(canvas, outDrawable, true, dp(7), w, name, true);
            } else {
                drawBubble(canvas, inDrawable, false, dp(8), w, name, false);
                drawBubble(canvas, outDrawable, true, dp(56), w, name, true);
            }
            linePaint.setColor(0x14000000);
            canvas.drawRect(0, getMeasuredHeight() - Math.max(1, dp(0.5f)), w, getMeasuredHeight(), linePaint);
        }
    }
}
