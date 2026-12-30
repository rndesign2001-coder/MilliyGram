package org.telegram.ui;

import android.content.Context;
import android.content.DialogInterface;
import android.text.TextUtils;
import android.util.LongSparseArray;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.telegram.messenger.AndroidUtilities;
import org.telegram.messenger.DownloadController;
import org.telegram.messenger.FileLoader;
import org.telegram.messenger.FileLog;
import org.telegram.messenger.FilePathDatabase;
import org.telegram.messenger.MediaController;
import org.telegram.messenger.MessageObject;
import org.telegram.messenger.MessagesController;
import org.telegram.messenger.MgLang;
import org.telegram.messenger.NotificationCenter;
import org.telegram.messenger.R;
import org.telegram.messenger.UserObject;
import org.telegram.tgnet.TLObject;
import org.telegram.tgnet.TLRPC;
import org.telegram.tlgen.*;
import org.telegram.ui.ActionBar.ActionBar;
import org.telegram.ui.ActionBar.ActionBarMenu;
import org.telegram.ui.ActionBar.ActionBarMenuItem;
import org.telegram.ui.ActionBar.AlertDialog;
import org.telegram.ui.ActionBar.BaseFragment;
import org.telegram.ui.ActionBar.Theme;
import org.telegram.ui.Components.BulletinFactory;
import org.telegram.ui.Components.LayoutHelper;
import org.telegram.ui.Components.NumberTextView;
import org.telegram.ui.Components.RadialProgressView;
import org.telegram.ui.Components.SearchDownloadsContainer;
import org.telegram.ui.Components.SearchViewPager;
import org.telegram.ui.Storage.CacheModel;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;

/**
 * MilliyGram: downloads manager, in two sections.
 * "Downloading": files being downloaded and files downloaded by hand (Telegram's downloads list), with search,
 * pause and resume (one or all), selection, going to the message and deleting.
 * "On the phone": every Telegram file kept on this phone (photos, videos, files, music, voice), as tabs by chat and
 * by type, with sizes; files open from here, go to their message, and are deleted one by one, by selection or by chat.
 */
public class MgDownloadsActivity extends BaseFragment implements NotificationCenter.NotificationCenterDelegate {

    private static final int ID_SEARCH = 1;
    private static final int ID_MORE = 2;
    private static final int ID_PAUSE_ALL = 3;
    private static final int ID_RESUME_ALL = 4;
    private static final int ID_CLEAR_HISTORY = 5;
    private static final int ID_REFRESH = 6;
    private static final int ID_SETTINGS = 7;
    private static final int ID_STORAGE = 8;
    private static final int ID_SEL_ALL = 10;
    private static final int ID_SEL_GOTO = 11;
    private static final int ID_SEL_DELETE = 12;

    private static final int MODE_LOADING = 0;
    private static final int MODE_PHONE = 1;

    private int mode = MODE_LOADING;
    private final TextView[] modeChips = new TextView[2];
    private TextView summaryView;
    private ActionBarMenuItem searchItem;
    private ActionBarMenuItem moreItem;

    // section "Downloading"
    private SearchDownloadsContainer container;
    private final LinkedHashMap<FilteredSearchView.MessageHashId, MessageObject> selected = new LinkedHashMap<>();

    // section "On the phone"
    private FrameLayout phoneFrame;
    private CachedMediaLayout mediaLayout;
    private LinearLayout chatBanner;
    private TextView chatBannerText;
    private LinearLayout loadingView;
    private TextView emptyView;
    private CacheModel storageModel;
    private CacheModel chatModel;
    private CacheControlActivity.DialogFileEntities chatEntities;
    private boolean storageLoading;
    private boolean storageLoaded;
    private volatile boolean destroyed;
    private long deviceFree = -1;

    private NumberTextView selectedCount;
    private View gotoItem;

    @Override
    public boolean onFragmentCreate() {
        getNotificationCenter().addObserver(this, NotificationCenter.onDownloadingFilesChanged);
        getNotificationCenter().addObserver(this, NotificationCenter.fileLoaded);
        org.milliygram.review.AppReview.used(org.milliygram.review.AppReview.Feature.DOWNLOADS, false);
        return super.onFragmentCreate();
    }

    @Override
    public void onFragmentDestroy() {
        destroyed = true;
        getNotificationCenter().removeObserver(this, NotificationCenter.onDownloadingFilesChanged);
        getNotificationCenter().removeObserver(this, NotificationCenter.fileLoaded);
        org.milliygram.review.AppReview.askPending(org.milliygram.review.AppReview.Feature.DOWNLOADS);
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
        searchItem = menu.addItem(ID_SEARCH, R.drawable.outline_header_search).setIsSearchField(true).setActionBarMenuItemSearchListener(new ActionBarMenuItem.ActionBarMenuItemSearchListener() {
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
        moreItem = menu.addItem(ID_MORE, R.drawable.ic_ab_other);
        moreItem.addSubItem(ID_PAUSE_ALL, R.drawable.msg_round_pause_m, MgLang.t("Hammasini to'xtatish"));
        moreItem.addSubItem(ID_RESUME_ALL, R.drawable.msg_round_play_m, MgLang.t("Hammasini davom ettirish"));
        moreItem.addSubItem(ID_CLEAR_HISTORY, R.drawable.msg_clear, MgLang.t("Ro'yxatni tozalash"));
        moreItem.addSubItem(ID_REFRESH, R.drawable.msg_retry, MgLang.t("Qayta hisoblash"));
        moreItem.addSubItem(ID_STORAGE, R.drawable.msg2_data, MgLang.t("Xotiradan foydalanish"));
        moreItem.addSubItem(ID_SETTINGS, R.drawable.msg_settings, MgLang.t("Avtomatik yuklash sozlamalari"));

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

        // the two sections
        LinearLayout modeRow = new LinearLayout(context);
        modeRow.setOrientation(LinearLayout.HORIZONTAL);
        modeRow.setPadding(AndroidUtilities.dp(12), AndroidUtilities.dp(8), AndroidUtilities.dp(12), AndroidUtilities.dp(2));
        String[] names = {MgLang.t("Yuklanmoqda"), MgLang.t("Telefondagi fayllar")};
        for (int i = 0; i < modeChips.length; i++) {
            final int m = i;
            TextView chip = new TextView(context);
            chip.setText(names[i]);
            chip.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
            chip.setTypeface(AndroidUtilities.bold());
            chip.setGravity(Gravity.CENTER);
            chip.setSingleLine(true);
            chip.setEllipsize(TextUtils.TruncateAt.END);
            chip.setPadding(AndroidUtilities.dp(8), 0, AndroidUtilities.dp(8), 0);
            chip.setOnClickListener(v -> setMode(m));
            modeChips[i] = chip;
            modeRow.addView(chip, LayoutHelper.createLinear(0, 36, 1f, i == 0 ? 0 : 4, 0, i == 0 ? 4 : 0, 0));
        }
        column.addView(modeRow, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        summaryView = new TextView(context);
        summaryView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        summaryView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        summaryView.setPadding(AndroidUtilities.dp(16), AndroidUtilities.dp(6), AndroidUtilities.dp(16), AndroidUtilities.dp(6));
        column.addView(summaryView, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, LayoutHelper.WRAP_CONTENT));

        FrameLayout content = new FrameLayout(context);
        column.addView(content, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 0, 1f));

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
        content.addView(container, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        createPhoneSection(context);
        content.addView(phoneFrame, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        // open where the files are: "Downloading" only while something is in Telegram's downloads list
        DownloadController dc = getDownloadController();
        mode = dc.downloadingFiles.isEmpty() && dc.recentDownloadingFiles.isEmpty() ? MODE_PHONE : MODE_LOADING;
        applyMode();
        if (mode == MODE_PHONE) {
            loadStorage();
        }
        CacheControlActivity.getDeviceTotalSize((total, free) -> {
            deviceFree = free == null ? -1 : free;
            updateSummary();
        });
        fragmentView = root;
        return fragmentView;
    }

    private void createPhoneSection(Context context) {
        phoneFrame = new FrameLayout(context);
        LinearLayout phoneColumn = new LinearLayout(context);
        phoneColumn.setOrientation(LinearLayout.VERTICAL);
        phoneFrame.addView(phoneColumn, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        chatBanner = new LinearLayout(context);
        chatBanner.setOrientation(LinearLayout.HORIZONTAL);
        chatBanner.setGravity(Gravity.CENTER_VERTICAL);
        chatBanner.setBackground(Theme.createRoundRectDrawable(AndroidUtilities.dp(10), Theme.getColor(Theme.key_windowBackgroundGray)));
        chatBanner.setPadding(AndroidUtilities.dp(12), 0, AndroidUtilities.dp(4), 0);
        chatBannerText = new TextView(context);
        chatBannerText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        chatBannerText.setTypeface(AndroidUtilities.bold());
        chatBannerText.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteBlackText));
        chatBannerText.setSingleLine(true);
        chatBannerText.setEllipsize(TextUtils.TruncateAt.END);
        chatBanner.addView(chatBannerText, LayoutHelper.createLinear(0, LayoutHelper.WRAP_CONTENT, 1f));
        TextView deleteChat = new TextView(context);
        deleteChat.setText(MgLang.t("Hammasini o'chirish"));
        deleteChat.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 13);
        deleteChat.setTypeface(AndroidUtilities.bold());
        deleteChat.setTextColor(Theme.getColor(Theme.key_text_RedBold));
        deleteChat.setPadding(AndroidUtilities.dp(8), AndroidUtilities.dp(8), AndroidUtilities.dp(8), AndroidUtilities.dp(8));
        deleteChat.setOnClickListener(v -> {
            if (chatModel != null) {
                deleteFiles(allFiles(chatModel));
            }
        });
        chatBanner.addView(deleteChat, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT));
        ImageView close = new ImageView(context);
        close.setImageResource(R.drawable.ic_close_white);
        close.setColorFilter(Theme.getColor(Theme.key_windowBackgroundWhiteGrayIcon));
        close.setScaleType(ImageView.ScaleType.CENTER);
        close.setOnClickListener(v -> closeChat());
        chatBanner.addView(close, LayoutHelper.createLinear(40, 40));
        chatBanner.setVisibility(View.GONE);
        phoneColumn.addView(chatBanner, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 44, 12, 2, 12, 4));

        FrameLayout listFrame = new FrameLayout(context);
        phoneColumn.addView(listFrame, LayoutHelper.createLinear(LayoutHelper.MATCH_PARENT, 0, 1f));

        mediaLayout = new CachedMediaLayout(context, this, null) {
            @Override
            protected boolean actionModeIsVisible() {
                return actionBar.isActionModeShowed();
            }
        };
        mediaLayout.setListPadding(0, AndroidUtilities.dp(24));
        mediaLayout.setDelegate(new CachedMediaLayout.Delegate() {
            @Override
            public void onItemSelected(CacheControlActivity.DialogFileEntities entities, CacheModel.FileInfo fileInfo, boolean longPress) {
                CacheModel model = activeModel();
                if (model == null) {
                    return;
                }
                if (entities != null) {
                    if (model.getSelectedFiles() > 0 || longPress) {
                        model.toggleSelect(entities);
                        onStorageSelectionChanged();
                    } else {
                        openChat(entities);
                    }
                    return;
                }
                if (fileInfo != null) {
                    if (model.getSelectedFiles() > 0 || longPress) {
                        model.toggleSelect(fileInfo);
                        onStorageSelectionChanged();
                    } else {
                        openFile(fileInfo);
                    }
                }
            }

            @Override
            public void clear() {
                CacheModel model = activeModel();
                if (model != null && model.getSelectedFiles() > 0) {
                    deleteFiles(new ArrayList<>(model.selectedFiles));
                }
            }

            @Override
            public void clearSelection() {
                MgDownloadsActivity.this.clearSelection();
            }
        });
        listFrame.addView(mediaLayout, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        loadingView = new LinearLayout(context);
        loadingView.setOrientation(LinearLayout.VERTICAL);
        loadingView.setGravity(Gravity.CENTER);
        RadialProgressView progress = new RadialProgressView(context);
        loadingView.addView(progress, LayoutHelper.createLinear(40, 40, Gravity.CENTER_HORIZONTAL));
        TextView loadingText = new TextView(context);
        loadingText.setText(MgLang.t("Telefondagi fayllar hisoblanmoqda…"));
        loadingText.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 14);
        loadingText.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        loadingText.setGravity(Gravity.CENTER);
        loadingView.addView(loadingText, LayoutHelper.createLinear(LayoutHelper.WRAP_CONTENT, LayoutHelper.WRAP_CONTENT, Gravity.CENTER_HORIZONTAL, 24, 12, 24, 0));
        listFrame.addView(loadingView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));

        emptyView = new TextView(context);
        emptyView.setText(MgLang.t("Telefonda Telegram fayllari yo'q. Yuklab olingan rasm, video, fayl va musiqalar shu yerda ko'rinadi."));
        emptyView.setTextSize(TypedValue.COMPLEX_UNIT_DIP, 15);
        emptyView.setTextColor(Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setPadding(AndroidUtilities.dp(32), 0, AndroidUtilities.dp(32), 0);
        emptyView.setVisibility(View.GONE);
        listFrame.addView(emptyView, LayoutHelper.createFrame(LayoutHelper.MATCH_PARENT, LayoutHelper.MATCH_PARENT));
    }

    // ---------------------------------------------------------------- sections

    private void setMode(int m) {
        if (mode == m) {
            return;
        }
        clearSelection();
        if (searchItem != null && searchItem.isSearchFieldVisible()) {
            actionBar.closeSearchField();
        }
        mode = m;
        applyMode();
        if (mode == MODE_PHONE && !storageLoaded && !storageLoading) {
            loadStorage();
        }
    }

    private void applyMode() {
        for (int i = 0; i < modeChips.length; i++) {
            boolean on = i == mode;
            modeChips[i].setBackground(Theme.createRoundRectDrawable(AndroidUtilities.dp(18), on ? Theme.getColor(Theme.key_featuredStickers_addButton) : Theme.getColor(Theme.key_windowBackgroundGray)));
            modeChips[i].setTextColor(on ? Theme.getColor(Theme.key_featuredStickers_buttonText) : Theme.getColor(Theme.key_windowBackgroundWhiteGrayText));
        }
        container.setVisibility(mode == MODE_LOADING ? View.VISIBLE : View.GONE);
        phoneFrame.setVisibility(mode == MODE_PHONE ? View.VISIBLE : View.GONE);
        searchItem.setVisibility(mode == MODE_LOADING ? View.VISIBLE : View.GONE);
        moreItem.setSubItemShown(ID_PAUSE_ALL, mode == MODE_LOADING);
        moreItem.setSubItemShown(ID_RESUME_ALL, mode == MODE_LOADING);
        moreItem.setSubItemShown(ID_CLEAR_HISTORY, mode == MODE_LOADING);
        moreItem.setSubItemShown(ID_REFRESH, mode == MODE_PHONE);
        updatePhoneViews();
        updateSummary();
    }

    private void updatePhoneViews() {
        if (loadingView == null) {
            return;
        }
        loadingView.setVisibility(storageLoading && !storageLoaded ? View.VISIBLE : View.GONE);
        CacheModel model = activeModel();
        boolean empty = storageLoaded && (model == null || model.isEmpty());
        emptyView.setVisibility(empty ? View.VISIBLE : View.GONE);
        mediaLayout.setVisibility(storageLoaded && !empty ? View.VISIBLE : View.INVISIBLE);
        chatBanner.setVisibility(chatModel != null ? View.VISIBLE : View.GONE);
        if (chatEntities != null) {
            chatBannerText.setText(chatName(chatEntities.dialogId) + "  ·  " + AndroidUtilities.formatFileSize(sizeOf(allFiles(chatModel))));
        }
    }

    // ---------------------------------------------------------------- summary

    private static boolean listed(MessageObject o) {
        return o != null && o.getDocument() != null && !o.isRoundVideo() && !o.isVoice();
    }

    private void updateSummary() {
        if (summaryView == null) {
            return;
        }
        StringBuilder sb = new StringBuilder();
        if (mode == MODE_LOADING) {
            DownloadController dc = getDownloadController();
            int loading = 0;
            long loadingSize = 0;
            for (MessageObject o : dc.downloadingFiles) {
                if (listed(o)) {
                    loading++;
                    loadingSize += o.getDocument().size;
                }
            }
            int done = 0;
            for (MessageObject o : dc.recentDownloadingFiles) {
                if (listed(o)) {
                    done++;
                }
            }
            sb.append(MgLang.t("Yuklanmoqda")).append(": ").append(loading);
            if (loading > 0) {
                sb.append(" (").append(AndroidUtilities.formatFileSize(loadingSize)).append(")");
            }
            sb.append("  ·  ").append(MgLang.t("Yuklangan")).append(": ").append(done);
        } else if (storageModel != null) {
            ArrayList<CacheModel.FileInfo> files = allFiles(storageModel);
            sb.append(MgLang.t("Telefonda")).append(": ").append(AndroidUtilities.formatFileSize(sizeOf(files)))
                    .append("  ·  ").append(files.size()).append(MgLang.t(" ta fayl"));
            if (deviceFree >= 0) {
                sb.append("  ·  ").append(MgLang.t("Bo'sh joy")).append(": ").append(AndroidUtilities.formatFileSize(deviceFree));
            }
        } else {
            sb.append(MgLang.t("Telefondagi fayllar hisoblanmoqda…"));
        }
        summaryView.setText(sb);
    }

    private static ArrayList<CacheModel.FileInfo> allFiles(CacheModel model) {
        ArrayList<CacheModel.FileInfo> files = new ArrayList<>();
        if (model != null) {
            files.addAll(model.media);
            files.addAll(model.documents);
            files.addAll(model.music);
        }
        return files;
    }

    private static long sizeOf(ArrayList<CacheModel.FileInfo> files) {
        long size = 0;
        for (CacheModel.FileInfo f : files) {
            size += f.size;
        }
        return size;
    }

    private String chatName(long dialogId) {
        if (dialogId == CacheControlActivity.UNKNOWN_CHATS_DIALOG_ID) {
            return MgLang.t("Boshqa chatlar");
        }
        TLObject o = getMessagesController().getUserOrChat(dialogId);
        if (o instanceof TLGen_User) {
            return UserObject.getUserName((TLGen_User) o);
        } else if (o instanceof TLGen_Chat) {
            return ((TLGen_Chat) o).title;
        }
        return MgLang.t("Chat");
    }

    // ---------------------------------------------------------------- phone storage

    private CacheModel activeModel() {
        return chatModel != null ? chatModel : storageModel;
    }

    private void loadStorage() {
        storageLoading = true;
        updatePhoneViews();
        final FilePathDatabase db = getFileLoader().getFileDatabase();
        db.getQueue().postRunnable(() -> {
            CacheModel model = new CacheModel(false);
            LongSparseArray<CacheControlActivity.DialogFileEntities> byDialog = new LongSparseArray<>();
            try {
                db.ensureDatabaseCreated();
                scan(db, FileLoader.checkDirectory(FileLoader.MEDIA_DIR_IMAGE), CacheControlActivity.TYPE_PHOTOS, byDialog, model);
                scan(db, FileLoader.checkDirectory(FileLoader.MEDIA_DIR_IMAGE_PUBLIC), CacheControlActivity.TYPE_PHOTOS, byDialog, model);
                scan(db, FileLoader.checkDirectory(FileLoader.MEDIA_DIR_VIDEO), CacheControlActivity.TYPE_VIDEOS, byDialog, model);
                scan(db, FileLoader.checkDirectory(FileLoader.MEDIA_DIR_VIDEO_PUBLIC), CacheControlActivity.TYPE_VIDEOS, byDialog, model);
                // voice messages are left out: the layout has no voice tab, so they could be neither seen nor chosen
                scan(db, FileLoader.checkDirectory(FileLoader.MEDIA_DIR_DOCUMENT), CacheControlActivity.TYPE_DOCUMENTS, byDialog, model);
                scan(db, FileLoader.checkDirectory(FileLoader.MEDIA_DIR_FILES), CacheControlActivity.TYPE_DOCUMENTS, byDialog, model);
            } catch (Throwable e) {
                FileLog.e(e);
            }
            if (destroyed) {
                return;
            }
            model.sortBySize();
            ArrayList<CacheControlActivity.DialogFileEntities> entities = new ArrayList<>();
            ArrayList<Long> unknownUsers = new ArrayList<>();
            ArrayList<Long> unknownChats = new ArrayList<>();
            MessagesController mc = getMessagesController();
            for (int i = 0; i < byDialog.size(); i++) {
                CacheControlActivity.DialogFileEntities e = byDialog.valueAt(i);
                if (e.totalSize <= 0) {
                    continue;
                }
                entities.add(e);
                if (mc.getUserOrChat(e.dialogId) == null) {
                    if (e.dialogId > 0) {
                        unknownUsers.add(e.dialogId);
                    } else {
                        unknownChats.add(-e.dialogId);
                    }
                }
            }
            getMessagesStorage().getStorageQueue().postRunnable(() -> {
                ArrayList<TLGen_User> users = new ArrayList<>();
                ArrayList<TLGen_Chat> chats = new ArrayList<>();
                try {
                    if (!unknownUsers.isEmpty()) {
                        getMessagesStorage().getUsersInternal(unknownUsers, users);
                    }
                    if (!unknownChats.isEmpty()) {
                        getMessagesStorage().getChatsInternal(TextUtils.join(",", unknownChats), chats);
                    }
                } catch (Exception e) {
                    FileLog.e(e);
                }
                AndroidUtilities.runOnUIThread(() -> {
                    if (destroyed) {
                        return;
                    }
                    getMessagesController().putUsers(users, true);
                    getMessagesController().putChats(chats, true);
                    CacheControlActivity.DialogFileEntities unknown = null;
                    for (int i = 0; i < entities.size(); i++) {
                        CacheControlActivity.DialogFileEntities e = entities.get(i);
                        if (getMessagesController().getUserOrChat(e.dialogId) == null) {
                            if (unknown == null) {
                                unknown = e;
                                e.dialogId = CacheControlActivity.UNKNOWN_CHATS_DIALOG_ID;
                            } else {
                                unknown.merge(e);
                                entities.remove(i);
                                i--;
                            }
                        }
                    }
                    Collections.sort(entities, (a, b) -> Long.compare(b.totalSize, a.totalSize));
                    model.setEntities(entities);
                    storageModel = model;
                    chatModel = null;
                    chatEntities = null;
                    storageLoading = false;
                    storageLoaded = true;
                    mediaLayout.setCacheModel(model);
                    updatePhoneViews();
                    updateSummary();
                });
            });
        });
    }

    private void scan(FilePathDatabase db, File folder, int type, LongSparseArray<CacheControlActivity.DialogFileEntities> byDialog, CacheModel model) {
        if (folder == null || destroyed) {
            return;
        }
        File[] files = folder.listFiles();
        if (files == null) {
            return;
        }
        for (File f : files) {
            if (destroyed) {
                return;
            }
            if (f.isDirectory()) {
                scan(db, f, type, byDialog, model);
                continue;
            }
            String name = f.getName().toLowerCase(Locale.ROOT);
            if (name.equals(".nomedia") || name.endsWith(".temp") || name.endsWith(".pt") || name.endsWith(".preload")) {
                continue;
            }
            long size = f.length();
            if (size <= 0) {
                continue;
            }
            int addToType = type;
            if (name.endsWith(".mp3") || name.endsWith(".m4a") || name.endsWith(".flac") || name.endsWith(".aac")) {
                addToType = CacheControlActivity.TYPE_MUSIC;
            }
            CacheModel.FileInfo info = new CacheModel.FileInfo(f);
            info.size = size;
            FilePathDatabase.FileMeta meta = db.getFileDialogId(f, null);
            if (meta != null) {
                info.dialogId = meta.dialogId;
                info.messageId = meta.messageId;
                info.messageType = meta.messageType;
            }
            info.type = addToType;
            if (info.dialogId != 0) {
                CacheControlActivity.DialogFileEntities e = byDialog.get(info.dialogId);
                if (e == null) {
                    e = new CacheControlActivity.DialogFileEntities(info.dialogId);
                    byDialog.put(info.dialogId, e);
                }
                e.addFile(info, addToType);
            }
            model.add(addToType, info);
        }
    }

    private void openChat(CacheControlActivity.DialogFileEntities entities) {
        CacheModel model = entities.createCacheModel();
        model.clearSelection();
        chatEntities = entities;
        chatModel = model;
        mediaLayout.setCacheModel(model);
        updatePhoneViews();
    }

    private void closeChat() {
        clearSelection();
        chatModel = null;
        chatEntities = null;
        if (storageModel != null) {
            mediaLayout.setCacheModel(storageModel);
        }
        updatePhoneViews();
    }

    private static boolean isMediaFile(File f) {
        String n = f.getName().toLowerCase(Locale.ROOT);
        return n.endsWith(".jpg") || n.endsWith(".jpeg") || n.endsWith(".png") || n.endsWith(".webp") || n.endsWith(".heic")
                || n.endsWith(".mp4") || n.endsWith(".mov") || n.endsWith(".webm") || n.endsWith(".mkv") || n.endsWith(".3gp");
    }

    private void openFile(CacheModel.FileInfo info) {
        if (getParentActivity() == null || info == null || info.file == null) {
            return;
        }
        if (!info.file.exists()) {
            BulletinFactory.of(this).createErrorBulletin(MgLang.t("Fayl topilmadi")).show();
            return;
        }
        try {
            if (info.type == CacheControlActivity.TYPE_MUSIC && info.messageObject != null) {
                if (MediaController.getInstance().isPlayingMessage(info.messageObject) && !MediaController.getInstance().isMessagePaused()) {
                    MediaController.getInstance().pauseMessage(info.messageObject);
                } else {
                    MediaController.getInstance().playMessage(info.messageObject);
                }
                return;
            }
            if (isMediaFile(info.file)) {
                ArrayList<Object> entries = new ArrayList<>();
                entries.add(new MediaController.PhotoEntry(0, 0, 0, info.file.getPath(), 0, info.type == CacheControlActivity.TYPE_VIDEOS, 0, 0, 0));
                PhotoViewer.getInstance().setParentActivity(this);
                PhotoViewer.getInstance().openPhotoForSelect(entries, 0, PhotoViewer.SELECT_TYPE_NO_SELECT, false, new PhotoViewer.EmptyPhotoViewerProvider(), null);
            } else {
                AndroidUtilities.openForView(info.file, info.file.getName(), null, getParentActivity(), getResourceProvider(), false);
            }
        } catch (Throwable e) {
            FileLog.e(e);
        }
    }

    private void openFileMessage(CacheModel.FileInfo info) {
        if (info.dialogId == 0 || info.messageId == 0) {
            BulletinFactory.of(this).createSimpleBulletin(R.raw.info, MgLang.t("Bu fayl qaysi xabardan kelgani ma'lum emas")).show();
            return;
        }
        android.os.Bundle args = new android.os.Bundle();
        if (info.dialogId > 0) {
            args.putLong("user_id", info.dialogId);
        } else {
            args.putLong("chat_id", -info.dialogId);
        }
        args.putInt("message_id", info.messageId);
        presentFragment(new ChatActivity(args));
    }

    // ---------------------------------------------------------------- selection

    private void toggle(MessageObject item) {
        FilteredSearchView.MessageHashId id = new FilteredSearchView.MessageHashId(item.getId(), item.getDialogId());
        if (selected.containsKey(id)) {
            selected.remove(id);
        } else {
            selected.put(id, item);
        }
        onSelectionChanged(selected.size());
        container.mgRefreshRows();
    }

    private void onStorageSelectionChanged() {
        CacheModel model = activeModel();
        onSelectionChanged(model == null ? 0 : model.getSelectedFiles());
        mediaLayout.updateVisibleRows();
    }

    private void onSelectionChanged(int count) {
        if (count == 0) {
            if (actionBar.isActionModeShowed()) {
                actionBar.hideActionMode();
            }
            return;
        }
        if (!actionBar.isActionModeShowed()) {
            actionBar.showActionMode();
        }
        selectedCount.setNumber(count, true);
        gotoItem.setVisibility(count == 1 ? View.VISIBLE : View.GONE);
    }

    private void clearSelection() {
        selected.clear();
        if (storageModel != null) {
            storageModel.clearSelection();
        }
        if (chatModel != null) {
            chatModel.clearSelection();
        }
        if (actionBar.isActionModeShowed()) {
            actionBar.hideActionMode();
        }
        if (container != null) {
            container.mgRefreshRows();
        }
        if (mediaLayout != null) {
            mediaLayout.updateVisibleRows();
        }
    }

    // ---------------------------------------------------------------- actions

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
            case ID_REFRESH:
                clearSelection();
                storageLoaded = false;
                storageModel = null;
                chatModel = null;
                chatEntities = null;
                updateSummary();
                loadStorage();
                break;
            case ID_STORAGE:
                presentFragment(new CacheControlActivity());
                break;
            case ID_SETTINGS:
                presentFragment(new DataSettingsActivity());
                break;
            case ID_SEL_ALL:
                if (mode == MODE_LOADING) {
                    selectAllDownloads();
                } else {
                    selectAllStorage();
                }
                break;
            case ID_SEL_GOTO:
                if (mode == MODE_LOADING) {
                    if (selected.size() == 1) {
                        MessageObject o = selected.values().iterator().next();
                        clearSelection();
                        presentFragment(SearchViewPager.createFragmentFromMessage(currentAccount, o));
                    }
                } else {
                    CacheModel model = activeModel();
                    if (model != null && model.selectedFiles.size() == 1) {
                        CacheModel.FileInfo info = model.selectedFiles.iterator().next();
                        clearSelection();
                        openFileMessage(info);
                    }
                }
                break;
            case ID_SEL_DELETE:
                if (mode == MODE_LOADING) {
                    if (!selected.isEmpty()) {
                        deleteDownloads(new ArrayList<>(selected.values()));
                    }
                } else {
                    CacheModel model = activeModel();
                    if (model != null && model.getSelectedFiles() > 0) {
                        deleteFiles(new ArrayList<>(model.selectedFiles));
                    }
                }
                break;
        }
    }

    private void selectAllDownloads() {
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
            return;
        }
        for (MessageObject o : shown) {
            selected.put(new FilteredSearchView.MessageHashId(o.getId(), o.getDialogId()), o);
        }
        onSelectionChanged(selected.size());
        container.mgRefreshRows();
    }

    private void selectAllStorage() {
        CacheModel model = activeModel();
        if (model == null) {
            return;
        }
        ArrayList<CacheModel.FileInfo> files = allFiles(model);
        if (!files.isEmpty() && model.selectedFiles.size() >= files.size()) {
            clearSelection();
            return;
        }
        for (CacheModel.FileInfo f : files) {
            if (!model.isSelected(f)) {
                model.toggleSelect(f);
            }
        }
        onStorageSelectionChanged();
    }

    private void pauseAll(boolean pause) {
        FileLoader loader = getFileLoader();
        int n = 0;
        for (MessageObject o : new ArrayList<>(getDownloadController().downloadingFiles)) {
            TLRPC.Document doc = o.getDocument();
            if (!listed(o) || doc == null) {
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

    private void deleteDownloads(ArrayList<MessageObject> files) {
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
            storageLoaded = false; // the phone section is counted again when opened
            BulletinFactory.of(this).createSimpleBulletin(R.raw.ic_delete, MgLang.t("Fayllar o'chirildi")).show();
        });
    }

    private void deleteFiles(ArrayList<CacheModel.FileInfo> files) {
        if (files.isEmpty()) {
            return;
        }
        long size = sizeOf(files);
        String text = MgLang.t("Tanlangan fayllar telefondan o'chiriladi. Xabarlar chatda qoladi va kerak bo'lsa qayta yuklab olish mumkin.")
                + "\n\n" + MgLang.t("Fayllar") + ": " + files.size() + " (" + AndroidUtilities.formatFileSize(size) + ")";
        confirm(MgLang.t("Fayllarni o'chirish"), text, MgLang.t("O'chirish"), () -> {
            for (CacheModel.FileInfo f : files) {
                if (storageModel != null) {
                    storageModel.onFileDeleted(f);
                    for (int i = 0; i < storageModel.entities.size(); i++) {
                        CacheControlActivity.DialogFileEntities e = storageModel.entities.get(i);
                        e.removeFile(f);
                        if (e.isEmpty()) {
                            storageModel.entities.remove(i);
                            i--;
                        }
                    }
                }
                if (chatModel != null) {
                    chatModel.onFileDeleted(f);
                }
            }
            if (storageModel != null) {
                storageModel.clearSelection();
            }
            if (chatModel != null) {
                chatModel.clearSelection();
                if (chatModel.isEmpty()) {
                    chatModel = null;
                    chatEntities = null;
                }
            }
            deviceFree = deviceFree >= 0 ? deviceFree + size : deviceFree;
            final FilePathDatabase db = getFileLoader().getFileDatabase();
            db.removeFiles(files);
            getFileLoader().getFileLoaderQueue().postRunnable(() -> {
                for (CacheModel.FileInfo f : files) {
                    try {
                        f.file.delete();
                    } catch (Throwable e) {
                        FileLog.e(e);
                    }
                }
                AndroidUtilities.runOnUIThread(() -> getFileLoader().checkCurrentDownloadsFiles());
            });
            clearSelection();
            CacheControlActivity.resetCalculatedTotalSIze();
            CacheModel model = activeModel();
            if (model != null) {
                mediaLayout.setCacheModel(model);
            }
            updatePhoneViews();
            updateSummary();
            BulletinFactory.of(this).createSimpleBulletin(R.raw.ic_delete, MgLang.t("Bo'shatildi") + ": " + AndroidUtilities.formatFileSize(size)).show();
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
        if (mode == MODE_PHONE && chatModel != null) {
            if (invoked) {
                closeChat();
            }
            return false;
        }
        return super.onBackPressed(invoked);
    }

    @Override
    public void didReceivedNotification(int id, int account, Object... args) {
        if (id == NotificationCenter.onDownloadingFilesChanged) {
            updateSummary();
        } else if (id == NotificationCenter.fileLoaded) {
            // a new file on the phone: counted again the next time the section opens
            if (mode != MODE_PHONE) {
                storageLoaded = false;
            }
        }
    }
}
