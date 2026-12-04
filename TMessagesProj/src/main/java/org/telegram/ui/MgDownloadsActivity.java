package org.telegram.ui;

import android.content.Context;
import android.content.DialogInterface;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DownloadController;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MgLang;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.tgnet.TLRPC;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.ActionBarMenu;
import org.telegram.ui.ActionBar.ActionBarMenuItem;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.NumberTextView;
import org.telegram.ui.Components.SearchDownloadsContainer;
import org.telegram.ui.Components.SearchViewPager;

import java.util.ArrayList;
import java.util.LinkedHashMap;

/**
 * MilliyGram: downloads manager. One screen for files that are downloading and files already downloaded,
 * with type filters, search by file name, pause and resume (one file or all), selection, going to the
 * message and deleting the downloaded files from the device.
 */
public class MgDownloadsActivity extends BaseFragment implements NotificationCenter.NotificationCenterDelegate {

    private static final int ID_SEARCH = 1;
    private static final int ID_MORE = 2;
    private static final int ID_PAUSE_ALL = 3;
    private static final int ID_RESUME_ALL = 4;
    private static final int ID_CLEAR_HISTORY = 5;
    private static final int ID_DELETE_ALL = 6;
    private static final int ID_SETTINGS = 7;
    private static final int ID_SEL_ALL = 10;
    private static final int ID_SEL_GOTO = 11;
    private static final int ID_SEL_DELETE = 12;

    private SearchDownloadsContainer container;
    private TextView summaryView;
    private final TextView[] chips = new TextView[4];
    private int filter = SearchDownloadsContainer.MG_FILTER_ALL;

    private final LinkedHashMap<FilteredSearchView.MessageHashId, MessageObject> selected = new LinkedHashMap<>();
    private NumberTextView selectedCount;
    private View gotoItem;

    @Override
    public boolean onFragmentCreate() {
        getNotificationCenter().addObserver(this, NotificationCenter.onDownloadingFilesChanged);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        getNotificationCenter().removeObserver(this, NotificationCenter.onDownloadingFilesChanged);
        super.onFragmentDestroy();
    }

    @Override
    public View createView(Context context) {
        actionBar.setBackButtonImage(R.drawable.ic_ab_back);
        actionBar.setAllowOverlayTitle(true);
        actionBar.setTitle(MgLang.t("Yuklanmalar"));
        actionBar.setActionBarMenuOnItemClick(new ActionBar.ActionBarMenuOnItemClick() {
            @Override
            public void onItemClick(int id) {
                if (id == -1) {
                    if (actionBar.isActionModeShowed()) {
                        clearSelection();
                    } else {
                        finishFragment();
                    }
                } else {
                    onMenu(id);
                }
            }
        });

        ActionBarMenu menu = actionBar.createMenu();
        ActionBarMenuItem searchItem = menu.addItem(ID_SEARCH, R.drawable.outline_header_search).setIsSearchField(true).setActionBarMenuItemSearchListener(new ActionBarMenuItem.ActionBarMenuItemSearchListener() {
            @Override
            public void onTextChanged(EditText editText) {
                if (container != null) {
                    container.search(editText.getText().toString());
                }
            }

            @Override
            public void onSearchCollapse() {
                if (container != null) {
                    container.search(null);
                }
            }
        });
        searchItem.setSearchFieldHint(MgLang.t("Fayl nomi bo'yicha qidirish"));
        ActionBarMenuItem more = menu.addItem(ID_MORE, R.drawable.ic_ab_other);
        more.addSubItem(ID_PAUSE_ALL, R.drawable.msg_round_pause_m, MgLang.t("Hammasini to'xtatish"));
        more.addSubItem(ID_RESUME_ALL, R.drawable.msg_round_play_m, MgLang.t("Hammasini davom ettirish"));
        more.addSubItem(ID_CLEAR_HISTORY, R.drawable.msg_clear, MgLang.t("Ro'yxatni tozalash"));
        more.addSubItem(ID_DELETE_ALL, R.drawable.msg_delete, MgLang.t("Yuklanganlarni qurilmadan o'chirish"));
        more.addSubItem(ID_SETTINGS, R.drawable.msg_settings, MgLang.t("Avtomatik yuklash sozlamalari"));

        ActionBarMenu actionMode = actionBar.createActionMode();
        selectedCount = new NumberTextView(context);
        selectedCount.setTextSize(18);
        selectedCount.setTypeface(AndroidUtilities.bold());
        selectedCount.setTextColor(Theme.getColor(Theme.key_actionBarActionModeDefaultIcon));
        actionMode.addView(selectedCount, LayoutHelper.createLinear(0, LayoutHelper.MATCH_PARENT, 1.0f, 72, 0, 0, 0));
        selectedCount.setOnTouchListener((v, event) -> true);
        actionMode.addItemWithWidth(ID_SEL_ALL, R.drawable.msg_select, AndroidUtilities.dp(54), MgLang.t("Hammasini belgilash"));
        gotoItem = actionMode.addItemWithWidth(ID_SEL_GOTO, R.drawable.msg_message, AndroidUtilities.dp(54), MgLang.t("Xabarga o'tish"));
        actionMode.addItemWithWidth(ID_SEL_DELETE, R.drawable.msg_delete, AndroidUtilities.dp(54), MgLang.t("O'chirish"));

        FrameLayout root = new FrameLayout(context);
        root.setBackgroundColor(Theme.getColor(Theme.key_windowBackgroundWhite));
        LinearLayout column = new LinearLayout(context);
        column.setOrientation(LinearLayout.VERTICAL);
        root.addView(column, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        HorizontalScrollView chipsScroll = new HorizontalScrollView(context);
        chipsScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chipsRow = new LinearLayout(context);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        chipsRow.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(8), AndroidUtilities.dp(12), AndroidUtilities.dp(4));
        String[] names = {MgLang.t("Hammasi"), MgLang.t("Rasm va video"), MgLang.t("Fayllar"), MgLang.t("Musiqa")};
        for (int i = 0; i < chips.length; i++) {
            final int f = i;
            TextView chip = new TextView(context);
            chip.setText(names[i]);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
            chip.setTypeface(AndroidUtilities.bold());
            chip.setGravity(Gravity.CENTER);
            chip.setPadding(AndroidUtilities.dp(14), 0, AndroidUtilities.dp(14), 0);
            chip.setOnClickListener(v -> setFilter(f));
            chips[i] = chip;
            chipsRow.addView(chip, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, 32, 0, 0, 8, 0));
        }
        chipsScroll.addView(chipsRow);
        column.addView(chipsScroll, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        summaryView = new TextView(context);
        summaryView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        summaryView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        summaryView.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(4), AndroidUtilities.dp(16), AndroidUtilities.dp(6));
        column.addView(summaryView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        container = new SearchDownloadsContainer(this, currentAccount);
        container.setUiCallback(new FilteredSearchView.UiCallback() {
            @Override
            public void goToMessage(MessageObject messageObject) {
                presentFragment(SearchViewPager.createFragmentFromMessage(currentAccount, messageObject));
            }

            @Override
            public boolean actionModeShowing() {
                return actionBar.isActionModeShowed();
            }

            @Override
            public void toggleItemSelection(MessageObject item, View view, int a) {
                toggle(item);
            }

            @Override
            public boolean isSelected(FilteredSearchView.MessageHashId messageHashId) {
                return selected.containsKey(messageHashId);
            }

            @Override
            public void showActionMode() {
                actionBar.showActionMode();
            }

            @Override
            public int getFolderId() {
                return 0;
            }
        });
        column.addView(container, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 0, 1f));

        updateChips();
        updateSummary();
        fragmentView = root;
        return fragmentView;
    }

    private void setFilter(int f) {
        if (filter == f) {
            return;
        }
        filter = f;
        updateChips();
        clearSelection();
        container.mgSetFilter(f);
        updateSummary();
    }

    private void updateChips() {
        for (int i = 0; i < chips.length; i++) {
            boolean on = i == filter;
            chips[i].setBackground(Theme.createRoundRectDrawable(AndroidUtilities.dp(16), on ? Theme.getColor(Theme.key_featuredStickers_addButton) : Theme.getColor(Theme.key_windowBackgroundGray)));
            chips[i].setTextColor(on ? Theme.getColor(Theme.key_featuredStickers_buttonText) : Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        }
    }

    private boolean matches(MessageObject o) {
        return filter == SearchDownloadsContainer.MG_FILTER_ALL || SearchDownloadsContainer.mgTypeOf(o) == filter;
    }

    private static boolean listed(MessageObject o) {
        return o != null && o.getDocument() != null && !o.isRoundVideo() && !o.isVoice();
    }

    private void updateSummary() {
        if (summaryView == null) {
            return;
        }
        DownloadController dc = getDownloadController();
        int loading = 0;
        long loadingSize = 0;
        for (MessageObject o : dc.downloadingFiles) {
            if (listed(o) && matches(o)) {
                loading++;
                loadingSize += o.getDocument().size;
            }
        }
        int done = 0;
        long doneSize = 0;
        for (MessageObject o : dc.recentDownloadingFiles) {
            if (listed(o) && matches(o)) {
                done++;
                doneSize += o.getDocument().size;
            }
        }
        StringBuilder sb = new StringBuilder();
        sb.append(MgLang.t("Yuklanmoqda")).append(": ").append(loading);
        if (loading > 0) {
            sb.append(" (").append(AndroidUtilities.formatFileSize(loadingSize)).append(")");
        }
        sb.append("  ·  ").append(MgLang.t("Yuklangan")).append(": ").append(done);
        if (done > 0) {
            sb.append(" (").append(AndroidUtilities.formatFileSize(doneSize)).append(")");
        }
        summaryView.setText(sb);
    }

    private void toggle(MessageObject item) {
        FilteredSearchView.MessageHashId id = new FilteredSearchView.MessageHashId(item.getId(), item.getDialogId());
        if (selected.containsKey(id)) {
            selected.remove(id);
        } else {
            selected.put(id, item);
        }
        onSelectionChanged();
    }

    private void onSelectionChanged() {
        if (selected.isEmpty()) {
            if (actionBar.isActionModeShowed()) {
                actionBar.hideActionMode();
            }
        } else {
            if (!actionBar.isActionModeShowed()) {
                actionBar.showActionMode();
            }
            selectedCount.setNumber(selected.size(), true);
            gotoItem.setVisibility(selected.size() == 1 ? View.VISIBLE : View.GONE);
        }
        container.mgRefreshRows();
    }

    private void clearSelection() {
        selected.clear();
        if (actionBar.isActionModeShowed()) {
            actionBar.hideActionMode();
        }
        if (container != null) {
            container.mgRefreshRows();
        }
    }

    private void onMenu(int id) {
        switch (id) {
            case ID_PAUSE_ALL:
                pauseAll(true);
                break;
            case ID_RESUME_ALL:
                pauseAll(false);
                break;
            case ID_CLEAR_HISTORY:
                confirm(MgLang.t("Ro'yxatni tozalash"), MgLang.t("Yuklangan fayllar ro'yxatdan olib tashlanadi. Fayllarning o'zi telefonda qoladi."), MgLang.t("Tozalash"), () -> {
                    getDownloadController().clearRecentDownloadedFiles();
                    BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, MgLang.t("Ro'yxat tozalandi")).show();
                });
                break;
            case ID_DELETE_ALL: {
                ArrayList<MessageObject> all = new ArrayList<>();
                for (MessageObject o : getDownloadController().recentDownloadingFiles) {
                    if (listed(o) && matches(o)) {
                        all.add(o);
                    }
                }
                if (all.isEmpty()) {
                    BulletinFactory.of(this).createSimpleBulletin(R.raw.info, MgLang.t("O'chiriladigan fayl yo'q")).show();
                    break;
                }
                deleteFiles(all);
                break;
            }
            case ID_SETTINGS:
                presentFragment(new DataSettingsActivity());
                break;
            case ID_SEL_ALL: {
                ArrayList<MessageObject> shown = new ArrayList<>(container.mgShownLoading());
                shown.addAll(container.mgShownRecent());
                boolean allSelected = !shown.isEmpty();
                for (MessageObject o : shown) {
                    if (!selected.containsKey(new FilteredSearchView.MessageHashId(o.getId(), o.getDialogId()))) {
                        allSelected = false;
                        break;
                    }
                }
                if (allSelected) {
                    clearSelection();
                } else {
                    for (MessageObject o : shown) {
                        selected.put(new FilteredSearchView.MessageHashId(o.getId(), o.getDialogId()), o);
                    }
                    onSelectionChanged();
                }
                break;
            }
            case ID_SEL_GOTO:
                if (selected.size() == 1) {
                    MessageObject o = selected.values().iterator().next();
                    clearSelection();
                    presentFragment(SearchViewPager.createFragmentFromMessage(currentAccount, o));
                }
                break;
            case ID_SEL_DELETE:
                if (!selected.isEmpty()) {
                    deleteFiles(new ArrayList<>(selected.values()));
                }
                break;
        }
    }

    private void pauseAll(boolean pause) {
        FileLoader loader = getFileLoader();
        int n = 0;
        for (MessageObject o : new ArrayList<>(getDownloadController().downloadingFiles)) {
            TLRPC.Document doc = o.getDocument();
            if (!listed(o) || !matches(o) || doc == null) {
                continue;
            }
            if (pause) {
                loader.cancelLoadFile(doc);
            } else {
                o.putInDownloadsStore = true;
                loader.loadFile(doc, o, FileLoader.PRIORITY_LOW, 0);
            }
            n++;
        }
        if (!pause) {
            getDownloadController().updateFilesLoadingPriority();
        }
        container.update(true);
        updateSummary();
        if (n == 0) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.info, MgLang.t("Hozir yuklanayotgan fayl yo'q")).show();
        } else {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.contact_check, pause ? MgLang.t("Yuklash to'xtatildi") : MgLang.t("Yuklash davom ettirildi")).show();
        }
    }

    private void deleteFiles(ArrayList<MessageObject> files) {
        long size = 0;
        for (MessageObject o : files) {
            if (o.getDocument() != null) {
                size += o.getDocument().size;
            }
        }
        String text = MgLang.t("Tanlangan fayllar telefondan o'chiriladi. Xabarlar chatda qoladi va kerak bo'lsa qayta yuklab olish mumkin.")
                + "\n\n" + MgLang.t("Fayllar") + ": " + files.size() + " (" + AndroidUtilities.formatFileSize(size) + ")";
        confirm(MgLang.t("Fayllarni o'chirish"), text, MgLang.t("O'chirish"), () -> {
            getDownloadController().deleteRecentFiles(files);
            clearSelection();
            BulletinFactory.of(this).createSimpleBulletin(R.raw.ic_delete, MgLang.t("Fayllar o'chirildi")).show();
        });
    }

    private void confirm(String title, String message, String action, Runnable onYes) {
        if (getParentActivity() == null) {
            return;
        }
        AlertDialog.Builder builder = new AlertDialog.Builder(getParentActivity());
        builder.setTitle(title);
        builder.setMessage(message);
        builder.setNegativeButton(MgLang.t("Bekor qilish"), null);
        builder.setPositiveButton(action, (dialog, which) -> onYes.run());
        AlertDialog dialog = builder.create();
        showDialog(dialog);
        TextView button = (TextView) dialog.getButton(DialogInterface.BUTTON_POSITIVE);
        if (button != null) {
            button.setTextColor(Theme.getColor(Theme.key_text_RedBold));
        }
    }

    @Override
    public boolean onBackPressed(boolean invoked) {
        if (actionBar != null && actionBar.isActionModeShowed()) {
            if (invoked) {
                clearSelection();
            }
            return false;
        }
        return super.onBackPressed(invoked);
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.onDownloadingFilesChanged) {
            // selected rows that left the lists (finished, removed) stay valid; only the counters change
            updateSummary();
        }
    }
}
