package com.nexora.remote;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.MimeTypeMap;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Space;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

public final class PresentationActivity extends Activity implements RemoteActivity.PresentationListener {
    static final int NEXT = 1, PREVIOUS = 2;
    private static final int PICK_SLIDE_REQUEST = 301;
    private static final int PICK_NOTES_REQUEST = 302;
    private static final long MAX_SLIDE_FILE_BYTES = 150L * 1024L * 1024L;
    private static final long MAX_NOTES_FILE_BYTES = 80L * 1024L * 1024L;
    private static final long DOUBLE_TAP_WINDOW_MS = 320L;
    private static final int MATCH = LinearLayout.LayoutParams.MATCH_PARENT;
    private static final int WRAP = LinearLayout.LayoutParams.WRAP_CONTENT;
    private static final String PREF_KEEP_AWAKE = "keep_awake";
    private static final String PREF_LOCAL_FILE_PATH = "saved_slide_path";
    private static final String PREF_LOCAL_FILE_NAME = "saved_slide_name";
    private static final String PREF_FILE_SOURCE = "saved_slide_source"; // "phone" or "pc"
    private static final String PREF_NOTES_PATH = "saved_notes_path";
    private static final String PREF_NOTES_NAME = "saved_notes_name";
    private static final Set<String> ALLOWED_EXTENSIONS = new HashSet<>(Arrays.asList(
            ".pptx", ".ppt", ".ppsx", ".pps", ".pptm", ".potx", ".odp", ".pdf"));

    private final ArrayList<View> remoteControls = new ArrayList<>();
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private UzamPrefs.Theme theme;
    private boolean connected, keepAwake, uploadingFile;
    private String shortcutCurtain = "normal";
    private String localFilePath = "";
    private String localFileName = "";
    private String fileSource = "phone";
    private String localNotesPath = "";
    private String localNotesName = "";
    private PresentationState state;
    private Bitmap currentPreview, nextPreview;
    private PresentationTimer timer;
    private PresentationPreviews previewCard;
    private SpeakerNotesViewer notesViewer;
    private View connDot;
    private EditText gotoInput;
    private Button keepAwakeChip, openFileButton, openNotesButton, black, white;
    private AlertDialog controlDialog;
    private boolean pendingCloseTap;
    private final Runnable singleTapCloseTask = () -> {
        pendingCloseTap = false;
        if (connected && action(12)) {
            Toast.makeText(this, t("Sunu kapatılıyor…", "Closing presentation…"), Toast.LENGTH_SHORT).show();
        }
    };

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        UzamPrefs.applyOrientation(this);
        var prefs = getPreferences(MODE_PRIVATE);
        keepAwake = prefs.getBoolean(PREF_KEEP_AWAKE, true);
        localFilePath = prefs.getString(PREF_LOCAL_FILE_PATH, "");
        localFileName = prefs.getString(PREF_LOCAL_FILE_NAME, "");
        fileSource = prefs.getString(PREF_FILE_SOURCE, "phone");
        localNotesPath = prefs.getString(PREF_NOTES_PATH, "");
        localNotesName = prefs.getString(PREF_NOTES_NAME, "");
        if (!TextUtils.isEmpty(localFilePath) && !new File(localFilePath).isFile()) {
            clearLocalFile();
        }
        if (!TextUtils.isEmpty(localNotesPath) && !new File(localNotesPath).isFile()) {
            clearLocalNotes();
        }
        if (saved != null) shortcutCurtain = saved.getString("shortcut_curtain", "normal");
        timer = new PresentationTimer(this, saved);
        notesViewer = new SpeakerNotesViewer(this);
        buildUi();
    }

    @Override protected void onResume() {
        super.onResume();
        UzamPrefs.applyOrientation(this);
        timer.resume();
        // Registration replays the current connection, state and previews on the UI thread.
        RemoteActivity.setPresentationListener(this);
    }

    @Override protected void onPause() {
        RemoteActivity.clearPresentationListener(this);
        timer.pause();
        super.onPause();
    }

    @Override public void onConfigurationChanged(Configuration config) {
        super.onConfigurationChanged(config);
        String pendingGoto = gotoInput != null ? gotoInput.getText().toString() : "";
        buildUi();
        if (gotoInput != null && !pendingGoto.isEmpty()) gotoInput.setText(pendingGoto);
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        timer.save(out);
        out.putString("shortcut_curtain", shortcutCurtain);
    }

    @Override protected void onDestroy() {
        uiHandler.removeCallbacks(singleTapCloseTask);
        pendingCloseTap = false;
        dismissControlDialog();
        if (notesViewer != null) notesViewer.close();
        timer.release();
        if (previewCard != null) previewCard.release();
        currentPreview = nextPreview = null;
        super.onDestroy();
    }

    private void buildUi() {
        remoteControls.clear();
        theme = UzamPrefs.getTheme(this);
        boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;

        LinearLayout root = column();
        root.setBackgroundColor(theme.bg);
        root.setFocusable(true);
        root.setFocusableInTouchMode(true);
        applySystemBars(root);

        // Compact top bar with red/green connection indicator
        LinearLayout top = row();
        Button back = button("←", t("Geri", "Back"), this::finish);
        back.setMinHeight(dp(36));
        back.setMinimumHeight(dp(36));
        top.addView(back, new LinearLayout.LayoutParams(dp(40), dp(36)));

        TextView title = label(t("Sunum", "Slides"), 19, true);
        title.setPadding(dp(8), 0, dp(6), 0);
        top.addView(title);

        FrameLayout dotHit = new FrameLayout(this);
        connDot = new View(this);
        FrameLayout.LayoutParams dotLp = new FrameLayout.LayoutParams(dp(12), dp(12), Gravity.CENTER);
        dotHit.addView(connDot, dotLp);
        dotHit.setOnClickListener(v -> Toast.makeText(this,
                connected ? t("Bilgisayar bağlı", "PC connected")
                        : t("Bilgisayar bağlı değil — ana ekrandan bağlanın", "PC disconnected — connect from home screen"),
                Toast.LENGTH_SHORT).show());
        top.addView(dotHit, new LinearLayout.LayoutParams(dp(28), dp(28)));

        Space spacer = new Space(this);
        top.addView(spacer, new LinearLayout.LayoutParams(0, 0, 1));

        keepAwakeChip = button("", null, () -> {
            keepAwake = !keepAwake;
            getPreferences(MODE_PRIVATE).edit().putBoolean(PREF_KEEP_AWAKE, keepAwake).apply();
            updateKeepAwake();
        });
        keepAwakeChip.setMinHeight(dp(36));
        keepAwakeChip.setMinimumHeight(dp(36));
        keepAwakeChip.setTextSize(12);
        keepAwakeChip.setPadding(dp(10), 0, dp(10), 0);
        top.addView(keepAwakeChip);
        updateKeepAwake();
        root.addView(top, new LinearLayout.LayoutParams(MATCH, WRAP));

        // Slides preview card (minimal top spacing, no "Geçerli slayt" header, no "Slayt -/-" badge)
        LinearLayout slides = card(dp(6));
        if (previewCard == null) previewCard = new PresentationPreviews(this, theme, this::navigate);
        else if (previewCard.getParent() instanceof ViewGroup parent) parent.removeView(previewCard);
        previewCard.layout(landscape, buildInlineGoto(landscape));
        slides.addView(previewCard, new LinearLayout.LayoutParams(MATCH, WRAP));

        // Gösteri card, Timer card, and Konuşmacı Notları card
        LinearLayout controls = buildControls();
        View timerView = timer.buildView(theme);
        LinearLayout notesCard = buildSpeakerNotesCard();

        if (landscape) {
            LinearLayout panels = row();
            panels.setGravity(Gravity.TOP);
            panels.addView(scrollable(slides), new LinearLayout.LayoutParams(0, MATCH, 1.05f));
            LinearLayout rightCol = column();
            rightCol.addView(controls);
            rightCol.addView(timerView, spaced(MATCH, WRAP, 6));
            rightCol.addView(notesCard, spaced(MATCH, WRAP, 6));
            var rightLp = new LinearLayout.LayoutParams(0, MATCH, 0.95f);
            rightLp.setMarginStart(dp(8));
            panels.addView(scrollable(rightCol), rightLp);
            root.addView(panels, bodyParams());
        } else {
            LinearLayout body = column();
            body.addView(slides);
            body.addView(controls, spaced(MATCH, WRAP, 6));
            body.addView(timerView, spaced(MATCH, WRAP, 6));
            body.addView(notesCard, spaced(MATCH, WRAP, 6));
            root.addView(scrollable(body), bodyParams());
        }

        setContentView(root);
        root.requestFocus();
        render();
    }

    private View buildInlineGoto(boolean landscape) {
        gotoInput = new EditText(this);
        gotoInput.setTextColor(theme.text);
        gotoInput.setHintTextColor(theme.subText);
        gotoInput.setTextSize(14);
        gotoInput.setSingleLine(true);
        gotoInput.setGravity(Gravity.CENTER);
        gotoInput.setInputType(InputType.TYPE_CLASS_NUMBER);
        gotoInput.setImeOptions(EditorInfo.IME_ACTION_GO);
        gotoInput.setPadding(dp(8), dp(6), dp(8), dp(6));
        gotoInput.setMinHeight(dp(40));
        GradientDrawable inputBg = shape(theme.cardInner, 10);
        inputBg.setStroke(dp(1), theme.cardStroke);
        gotoInput.setBackground(inputBg);
        gotoInput.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                    && event.getAction() == KeyEvent.ACTION_DOWN)) {
                submitGoto();
                return true;
            }
            return false;
        });
        remoteControls.add(gotoInput);

        Button goButton = remoteButton(t("Slayta Git", "Go to slide"), this::submitGoto);
        goButton.setMinHeight(dp(38));
        goButton.setMinimumHeight(dp(38));
        goButton.setTextSize(13);

        if (landscape) {
            LinearLayout bar = row();
            bar.addView(gotoInput, weighted(1));
            goButton.setText(t("Git", "Go"));
            bar.addView(goButton, after(dp(76), 0));
            return bar;
        }
        LinearLayout stack = column();
        stack.addView(gotoInput, new LinearLayout.LayoutParams(MATCH, WRAP));
        stack.addView(goButton, spaced(MATCH, WRAP, 6));
        return stack;
    }

    private LinearLayout buildControls() {
        LinearLayout box = card(dp(8));
        box.addView(label(t("Gösteri", "Slide show"), 14, true));

        // 1 - Pre-loaded slide file open + chooser
        LinearLayout fileRow = row();
        openFileButton = button("", t("Seçili slayt dosyasını aç", "Open selected slide file"), this::onOpenSlideFileClicked);
        openFileButton.setSingleLine(true);
        openFileButton.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        openFileButton.setTextSize(13);
        openFileButton.setPadding(dp(10), dp(4), dp(10), dp(4));
        openFileButton.setOnLongClickListener(v -> {
            showFileSourceChooser();
            return true;
        });
        fileRow.addView(openFileButton, weighted(1));

        Button pickButton = button(t("Seç", "Pick"), t("Slayt dosyası seç", "Choose slide file"), this::showFileSourceChooser);
        pickButton.setPadding(dp(12), dp(4), dp(12), dp(4));
        pickButton.setTextSize(13);
        fileRow.addView(pickButton, after(WRAP, 0));
        box.addView(fileRow, spaced(MATCH, WRAP, 6));

        // 2 - Baştan, 3 - Geçerli sayfadan, 4 - Esc
        LinearLayout showRow = row();
        Button fromStart = remoteButton(t("Baştan", "From start"), () -> action(3));
        Button fromCurrent = remoteButton(t("Geçerli\nsayfadan", "From\ncurrent"), () -> action(4));
        Button escBtn = remoteButton("Esc", () -> action(5));
        for (Button b : new Button[] {fromStart, fromCurrent, escBtn}) {
            b.setTextSize(13);
            b.setMinHeight(dp(46));
            b.setMinimumHeight(dp(46));
        }
        addEqualHeight(showRow, fromStart, dp(46));
        addEqualHeight(showRow, fromCurrent, dp(46));
        addEqualHeight(showRow, escBtn, dp(46));
        box.addView(showRow, spaced(MATCH, WRAP, 6));

        // 5 & 6 - < and >
        LinearLayout navRow = row();
        Button prev = remoteButton("<", () -> navigate(PREVIOUS));
        Button next = remoteButton(">", () -> navigate(NEXT));
        prev.setContentDescription(t("Önceki slayt", "Previous slide"));
        next.setContentDescription(t("Sonraki slayt", "Next slide"));
        prev.setTextSize(20);
        next.setTextSize(20);
        prev.setTypeface(null, Typeface.BOLD);
        next.setTypeface(null, Typeface.BOLD);
        prev.setMinHeight(dp(46));
        prev.setMinimumHeight(dp(46));
        next.setMinHeight(dp(46));
        next.setMinimumHeight(dp(46));
        addEqual(navRow, prev);
        addEqual(navRow, next);
        box.addView(navRow, spaced(MATCH, WRAP, 6));

        // Siyah (B) / Beyaz (W) / Kapat (single tap: close presentation, double tap: shutdown PC)
        LinearLayout bottomRow = row();
        black = remoteButton(t("Siyah (B)", "Black (B)"), () -> toggleCurtain(6, "black"));
        white = remoteButton(t("Beyaz (W)", "White (W)"), () -> toggleCurtain(7, "white"));
        Button closeBtn = remoteButton(t("Kapat", "Close"), this::onCloseButtonTapped);
        closeBtn.setContentDescription(t("Tek tık: sunuyu kapat. Çift tık: bilgisayarı kapat",
                "Single tap: close presentation. Double tap: shut down PC"));
        closeBtn.setBackground(ripple(theme.light ? 0xffe5a3ab : 0xff7f2330));
        for (Button b : new Button[] {black, white, closeBtn}) {
            b.setTextSize(13);
            b.setMinHeight(dp(42));
            b.setMinimumHeight(dp(42));
        }
        addEqualHeight(bottomRow, black, dp(42));
        addEqualHeight(bottomRow, white, dp(42));
        addEqualHeight(bottomRow, closeBtn, dp(42));
        box.addView(bottomRow, spaced(MATCH, WRAP, 6));

        return box;
    }

    private LinearLayout buildSpeakerNotesCard() {
        LinearLayout box = card(dp(8));
        box.addView(label(t("Konuşmacı Notları", "Speaker Notes"), 14, true));

        LinearLayout notesRow = row();
        openNotesButton = button("", t("Konuşmacı notlarını tam ekran aç", "Open speaker notes full screen"),
                this::onOpenNotesClicked);
        openNotesButton.setSingleLine(true);
        openNotesButton.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        openNotesButton.setTextSize(13);
        openNotesButton.setPadding(dp(10), dp(4), dp(10), dp(4));
        openNotesButton.setOnLongClickListener(v -> {
            showNotesOptions();
            return true;
        });
        notesRow.addView(openNotesButton, weighted(1));

        Button pickNotes = button(t("Seç", "Pick"), t("Not dosyası seç", "Choose notes file"),
                this::launchNotesFilePicker);
        pickNotes.setPadding(dp(12), dp(4), dp(12), dp(4));
        pickNotes.setTextSize(13);
        notesRow.addView(pickNotes, after(WRAP, 0));

        box.addView(notesRow, spaced(MATCH, WRAP, 6));
        return box;
    }

    private void applySystemBars(LinearLayout root) {
        int h = dp(8), v = dp(2);
        root.setPadding(h, v, h, v);
        var window = getWindow();
        window.setStatusBarColor(theme.bg);
        window.setNavigationBarColor(theme.bg);
        window.getDecorView().setSystemUiVisibility(theme.light
                ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0);
        if (Build.VERSION.SDK_INT >= 30) {
            window.setDecorFitsSystemWindows(false);
            window.setStatusBarColor(Color.TRANSPARENT);
            window.setNavigationBarColor(Color.TRANSPARENT);
            window.setNavigationBarContrastEnforced(false);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                var safe = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(h + safe.left, v + safe.top, h + safe.right, v + safe.bottom);
                return insets;
            });
        }
    }

    @Override public void onConnectionChanged(boolean ready) {
        connected = ready;
        state = null;
        currentPreview = nextPreview = null;
        if (!ready) {
            shortcutCurtain = "normal";
            uploadingFile = false;
        }
        if (notesViewer != null) notesViewer.updateConnection(ready);
        render();
    }

    @Override public void onPresentationFrames(PresentationState update, Bitmap current, Bitmap next) {
        if (update.powerPointOpen || (state != null && state.powerPointOpen)) shortcutCurtain = "normal";
        state = update;
        currentPreview = current;
        nextPreview = next;
        render();
    }

    private void render() {
        updateConnectionDot();
        for (View control : remoteControls) {
            control.setEnabled(connected);
            control.setAlpha(connected ? 1f : .55f);
        }
        boolean open = state != null && state.powerPointOpen;
        if (gotoInput != null) {
            int total = open && state.totalSlides > 0 ? state.totalSlides : 0;
            gotoInput.setHint(total > 0 ? "1 - " + total : t("Slayt no", "Slide #"));
        }
        updateSlideFileButton();
        updateNotesButton();
        String curtain = open ? state.screenState : shortcutCurtain;
        setActive(black, "black".equals(curtain));
        setActive(white, "white".equals(curtain));
        previewCard.show(currentPreview, nextPreview, state);
    }

    private void updateConnectionDot() {
        if (connDot == null) return;
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(connected ? 0xff22c55e : 0xffef4444);
        circle.setStroke(dp(1), connected ? 0xff15803d : 0xffb91c1c);
        connDot.setBackground(circle);
        connDot.setContentDescription(connected ? t("Bilgisayar bağlı", "PC connected")
                : t("Bilgisayar bağlı değil", "PC disconnected"));
    }

    private String getPcSavedFileName() {
        return state != null && !TextUtils.isEmpty(state.savedFileName) ? state.savedFileName : "";
    }

    private boolean hasLocalFile() {
        return !TextUtils.isEmpty(localFilePath) && !TextUtils.isEmpty(localFileName) && new File(localFilePath).isFile();
    }

    private boolean hasLocalNotes() {
        return !TextUtils.isEmpty(localNotesPath) && !TextUtils.isEmpty(localNotesName) && new File(localNotesPath).isFile();
    }

    private String resolveActiveSource() {
        boolean hasPhone = hasLocalFile();
        boolean hasPc = !TextUtils.isEmpty(getPcSavedFileName());
        if ("pc".equals(fileSource) && hasPc) return "pc";
        if ("phone".equals(fileSource) && hasPhone) return "phone";
        if (hasPhone) return "phone";
        if (hasPc) return "pc";
        return "";
    }

    private void updateSlideFileButton() {
        if (openFileButton == null) return;
        if (uploadingFile) {
            openFileButton.setText(t("Dosya açılıyor…", "Opening file…"));
            openFileButton.setEnabled(false);
            openFileButton.setAlpha(.7f);
            return;
        }
        String active = resolveActiveSource();
        if ("phone".equals(active)) {
            openFileButton.setText(t("Aç · ", "Open · ") + localFileName);
            openFileButton.setEnabled(true);
            openFileButton.setAlpha(connected ? 1f : .65f);
        } else if ("pc".equals(active)) {
            openFileButton.setText(t("Aç · ", "Open · ") + getPcSavedFileName() + " (PC)");
            openFileButton.setEnabled(true);
            openFileButton.setAlpha(connected ? 1f : .65f);
        } else {
            openFileButton.setText(t("📂 Slayt Dosyası Seç", "📂 Choose Slide File"));
            openFileButton.setEnabled(true);
            openFileButton.setAlpha(1f);
        }
    }

    private void updateNotesButton() {
        if (openNotesButton == null) return;
        if (hasLocalNotes()) {
            openNotesButton.setText("📖 " + localNotesName);
        } else {
            openNotesButton.setText(t("📂 Not Dosyası Seç (PDF / DOCX / TXT)", "📂 Choose Notes (PDF / DOCX / TXT)"));
        }
    }

    private void onCloseButtonTapped() {
        if (!connected) return;
        if (pendingCloseTap) {
            uiHandler.removeCallbacks(singleTapCloseTask);
            pendingCloseTap = false;
            showShutdownConfirmation();
        } else {
            pendingCloseTap = true;
            uiHandler.postDelayed(singleTapCloseTask, DOUBLE_TAP_WINDOW_MS);
        }
    }

    private void showShutdownConfirmation() {
        showDialog(dialog()
                .setTitle(t("Bilgisayarı Kapat", "Shut down PC"))
                .setMessage(t("Açık tüm uygulamalar kapatılacak ve bilgisayar kapatılacak. Onaylıyor musunuz?",
                        "All open applications will be closed and the PC will shut down. Do you confirm?"))
                .setPositiveButton(t("Evet, Kapat", "Yes, Shut down"), (dlg, which) -> {
                    if (action(13)) {
                        Toast.makeText(this, t("Bilgisayar kapatılıyor…", "Shutting down PC…"), Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton(t("İptal", "Cancel"), null)
                .create());
    }

    private void onOpenSlideFileClicked() {
        if (uploadingFile) return;
        String active = resolveActiveSource();
        if (TextUtils.isEmpty(active)) {
            showFileSourceChooser();
            return;
        }
        if (!connected) {
            Toast.makeText(this, t("Açmak için önce bilgisayara bağlanın", "Connect to PC first"), Toast.LENGTH_SHORT).show();
            return;
        }
        if ("pc".equals(active)) {
            if (action(11)) {
                Toast.makeText(this, t("PC’deki sunum açılıyor…", "Opening PC presentation…"), Toast.LENGTH_SHORT).show();
            }
            return;
        }
        File file = new File(localFilePath);
        if (!file.isFile()) {
            clearLocalFile();
            updateSlideFileButton();
            Toast.makeText(this, t("Kayıtlı dosya bulunamadı, tekrar seçin", "Saved file missing, choose again"), Toast.LENGTH_SHORT).show();
            return;
        }
        uploadingFile = true;
        updateSlideFileButton();
        boolean started = RemoteActivity.sendPresentationFile(file, localFileName, ok -> {
            uploadingFile = false;
            updateSlideFileButton();
            if (ok) {
                Toast.makeText(this, t("Sunum PC’de açılıyor…", "Opening presentation on PC…"), Toast.LENGTH_SHORT).show();
            } else {
                Toast.makeText(this, t("Sunum dosyası gönderilemedi", "Could not send presentation file"), Toast.LENGTH_SHORT).show();
            }
        });
        if (!started) {
            uploadingFile = false;
            updateSlideFileButton();
            Toast.makeText(this, t("Sunum dosyası gönderilemedi", "Could not send presentation file"), Toast.LENGTH_SHORT).show();
        }
    }

    private void onOpenNotesClicked() {
        if (!hasLocalNotes()) {
            launchNotesFilePicker();
            return;
        }
        notesViewer.open(new File(localNotesPath), localNotesName, theme, connected, keepAwake);
    }

    private void showNotesOptions() {
        ArrayList<String> labels = new ArrayList<>();
        ArrayList<Runnable> actions = new ArrayList<>();
        labels.add(t("Telefondan not dosyası seç", "Choose notes file from phone"));
        actions.add(this::launchNotesFilePicker);
        if (hasLocalNotes()) {
            labels.add(t("Tam ekran aç: ", "Open full screen: ") + localNotesName);
            actions.add(this::onOpenNotesClicked);
            labels.add(t("Kayıtlı not dosyasını kaldır", "Remove saved notes file"));
            actions.add(() -> {
                clearLocalNotes();
                updateNotesButton();
            });
        }
        showDialog(dialog().setTitle(t("Konuşmacı Notları", "Speaker Notes"))
                .setItems(labels.toArray(new String[0]), (dlg, which) -> actions.get(which).run())
                .setNegativeButton(t("İptal", "Cancel"), null).create());
    }

    private void showFileSourceChooser() {
        String pcFile = getPcSavedFileName();
        boolean hasPhone = hasLocalFile();
        ArrayList<String> labels = new ArrayList<>();
        ArrayList<Runnable> actions = new ArrayList<>();

        labels.add(t("Telefondan slayt dosyası seç", "Choose slide file from phone"));
        actions.add(this::launchPhoneFilePicker);

        if (!TextUtils.isEmpty(pcFile)) {
            String activeMark = "pc".equals(resolveActiveSource()) ? " ✓" : "";
            labels.add(t("PC dosyasını kullan: ", "Use PC file: ") + pcFile + activeMark);
            actions.add(() -> {
                fileSource = "pc";
                getPreferences(MODE_PRIVATE).edit().putString(PREF_FILE_SOURCE, fileSource).apply();
                updateSlideFileButton();
            });
        } else {
            labels.add(t("PC’den seç (Windows Uzam penceresinden)", "Select on PC (via Windows Uzam window)"));
            actions.add(() -> Toast.makeText(this,
                    t("Windows’taki Uzam penceresinden “Sunum dosyası seç” butonunu kullanın.",
                            "Use “Choose slide file” in the Windows Uzam window."),
                    Toast.LENGTH_LONG).show());
        }

        if (hasPhone) {
            if (!"phone".equals(resolveActiveSource())) {
                labels.add(t("Telefon dosyasını kullan: ", "Use phone file: ") + localFileName);
                actions.add(() -> {
                    fileSource = "phone";
                    getPreferences(MODE_PRIVATE).edit().putString(PREF_FILE_SOURCE, fileSource).apply();
                    updateSlideFileButton();
                });
            }
            labels.add(t("Kayıtlı telefon dosyasını kaldır", "Remove saved phone file"));
            actions.add(() -> {
                clearLocalFile();
                updateSlideFileButton();
            });
        }

        showDialog(dialog().setTitle(t("Slayt dosyası", "Slide file"))
                .setItems(labels.toArray(new String[0]), (dlg, which) -> actions.get(which).run())
                .setNegativeButton(t("İptal", "Cancel"), null).create());
    }

    private void launchPhoneFilePicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[] {
                "application/vnd.openxmlformats-officedocument.presentationml.presentation",
                "application/vnd.ms-powerpoint",
                "application/vnd.openxmlformats-officedocument.presentationml.slideshow",
                "application/vnd.ms-powerpoint.presentation.macroEnabled.12",
                "application/vnd.oasis.opendocument.presentation",
                "application/pdf"
        });
        try {
            startActivityForResult(intent, PICK_SLIDE_REQUEST);
        } catch (android.content.ActivityNotFoundException err) {
            Toast.makeText(this, t("Dosya seçici açılamadı", "Could not open file picker"), Toast.LENGTH_SHORT).show();
        }
    }

    private void launchNotesFilePicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[] {
                "application/pdf",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "text/plain",
                "text/markdown",
                "text/csv",
                "image/png",
                "image/jpeg",
                "image/webp"
        });
        try {
            startActivityForResult(intent, PICK_NOTES_REQUEST);
        } catch (android.content.ActivityNotFoundException err) {
            Toast.makeText(this, t("Dosya seçici açılamadı", "Could not open file picker"), Toast.LENGTH_SHORT).show();
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null) return;
        Uri uri = data.getData();
        if (uri == null) return;
        if (requestCode == PICK_SLIDE_REQUEST) {
            importSlideFromUri(uri);
        } else if (requestCode == PICK_NOTES_REQUEST) {
            importNotesFromUri(uri);
        }
    }

    private String resolveExtension(Uri uri, String displayName) {
        String ext = extractExtension(displayName);
        if (!TextUtils.isEmpty(ext)) return ext;
        String mime = getContentResolver().getType(uri);
        if (!TextUtils.isEmpty(mime)) {
            if ("application/vnd.openxmlformats-officedocument.presentationml.presentation".equals(mime)) return ".pptx";
            if ("application/vnd.ms-powerpoint".equals(mime)) return ".ppt";
            if ("application/vnd.openxmlformats-officedocument.presentationml.slideshow".equals(mime)) return ".ppsx";
            if ("application/vnd.openxmlformats-officedocument.wordprocessingml.document".equals(mime)) return ".docx";
            if ("application/pdf".equals(mime)) return ".pdf";
            String guessed = MimeTypeMap.getSingleton().getExtensionFromMimeType(mime);
            if (!TextUtils.isEmpty(guessed)) return "." + guessed.toLowerCase(Locale.ROOT);
        }
        return "";
    }

    private void importSlideFromUri(Uri uri) {
        String displayName = queryDisplayName(uri);
        String ext = resolveExtension(uri, displayName);
        if (TextUtils.isEmpty(ext) || !ALLOWED_EXTENSIONS.contains(ext)) {
            Toast.makeText(this, t("Desteklenen format seçin (.pptx, .ppt, .ppsx, .odp, .pdf)",
                    "Choose a supported format (.pptx, .ppt, .ppsx, .odp, .pdf)"), Toast.LENGTH_LONG).show();
            return;
        }
        String finalName = TextUtils.isEmpty(displayName) ? ("Sunum" + ext)
                : (displayName.toLowerCase(Locale.ROOT).endsWith(ext) ? displayName : displayName + ext);
        Toast.makeText(this, t("Slayt yükleniyor…", "Loading slide file…"), Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            File target = copyUriToPrivateDir(uri, "saved_presentation", "slide" + ext, MAX_SLIDE_FILE_BYTES);
            runOnUiThread(() -> {
                if (target == null) {
                    Toast.makeText(this, t("Dosya yüklenemedi (en fazla 150 MB)",
                            "Could not load file (max 150 MB)"), Toast.LENGTH_LONG).show();
                    return;
                }
                localFilePath = target.getAbsolutePath();
                localFileName = finalName;
                fileSource = "phone";
                getPreferences(MODE_PRIVATE).edit()
                        .putString(PREF_LOCAL_FILE_PATH, localFilePath)
                        .putString(PREF_LOCAL_FILE_NAME, localFileName)
                        .putString(PREF_FILE_SOURCE, fileSource)
                        .apply();
                updateSlideFileButton();
                Toast.makeText(this, t("Hazır: ", "Ready: ") + finalName, Toast.LENGTH_SHORT).show();
            });
        }, "uzam-import-slide").start();
    }

    private void importNotesFromUri(Uri uri) {
        String displayName = queryDisplayName(uri);
        String ext = resolveExtension(uri, displayName);
        if (TextUtils.isEmpty(ext) || !SpeakerNotesViewer.SUPPORTED_EXTENSIONS.contains(ext)) {
            Toast.makeText(this, t("Desteklenen format seçin (.pdf, .docx, .txt, .md, görsel)",
                    "Choose a supported format (.pdf, .docx, .txt, .md, image)"), Toast.LENGTH_LONG).show();
            return;
        }
        String finalName = TextUtils.isEmpty(displayName) ? ("Notlar" + ext)
                : (displayName.toLowerCase(Locale.ROOT).endsWith(ext) ? displayName : displayName + ext);
        Toast.makeText(this, t("Not dosyası yükleniyor…", "Loading notes file…"), Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            File target = copyUriToPrivateDir(uri, "saved_notes", "notes" + ext, MAX_NOTES_FILE_BYTES);
            runOnUiThread(() -> {
                if (target == null) {
                    Toast.makeText(this, t("Not dosyası yüklenemedi", "Could not load notes file"), Toast.LENGTH_LONG).show();
                    return;
                }
                localNotesPath = target.getAbsolutePath();
                localNotesName = finalName;
                getPreferences(MODE_PRIVATE).edit()
                        .putString(PREF_NOTES_PATH, localNotesPath)
                        .putString(PREF_NOTES_NAME, localNotesName)
                        .apply();
                updateNotesButton();
                Toast.makeText(this, t("Not hazır: ", "Notes ready: ") + finalName, Toast.LENGTH_SHORT).show();
            });
        }, "uzam-import-notes").start();
    }

    private File copyUriToPrivateDir(Uri uri, String folderName, String fileName, long maxBytes) {
        File dir = new File(getFilesDir(), folderName);
        if (!dir.exists()) dir.mkdirs();
        File temp = new File(dir, "import.tmp");
        File target = new File(dir, fileName);
        try (InputStream in = getContentResolver().openInputStream(uri);
             FileOutputStream out = new FileOutputStream(temp)) {
            if (in == null) throw new IOException("Stream null");
            byte[] buf = new byte[65536];
            long total = 0;
            int read;
            while ((read = in.read(buf)) != -1) {
                total += read;
                if (total > maxBytes) throw new IOException("File too large");
                out.write(buf, 0, read);
            }
            if (total <= 0) throw new IOException("Empty file");
            out.flush();
        } catch (IOException error) {
            temp.delete();
            return null;
        }
        File[] existing = dir.listFiles();
        if (existing != null) {
            for (File old : existing) {
                if (!old.equals(temp)) old.delete();
            }
        }
        if (!temp.renameTo(target)) {
            temp.delete();
            return null;
        }
        return target;
    }

    private String queryDisplayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, new String[] {OpenableColumns.DISPLAY_NAME},
                null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                String name = cursor.getString(0);
                if (!TextUtils.isEmpty(name)) return name.trim();
            }
        } catch (RuntimeException ignored) {}
        String last = uri.getLastPathSegment();
        if (TextUtils.isEmpty(last)) return "";
        int slash = Math.max(last.lastIndexOf('/'), last.lastIndexOf(':'));
        return slash >= 0 ? last.substring(slash + 1) : last;
    }

    private static String extractExtension(String name) {
        if (TextUtils.isEmpty(name)) return "";
        int dot = name.lastIndexOf('.');
        return dot >= 0 ? name.substring(dot).toLowerCase(Locale.ROOT) : "";
    }

    private void clearLocalFile() {
        if (!TextUtils.isEmpty(localFilePath)) {
            new File(localFilePath).delete();
        }
        localFilePath = "";
        localFileName = "";
        if ("phone".equals(fileSource)) fileSource = "pc";
        getPreferences(MODE_PRIVATE).edit()
                .remove(PREF_LOCAL_FILE_PATH)
                .remove(PREF_LOCAL_FILE_NAME)
                .putString(PREF_FILE_SOURCE, fileSource)
                .apply();
    }

    private void clearLocalNotes() {
        if (!TextUtils.isEmpty(localNotesPath)) {
            new File(localNotesPath).delete();
        }
        localNotesPath = "";
        localNotesName = "";
        getPreferences(MODE_PRIVATE).edit()
                .remove(PREF_NOTES_PATH)
                .remove(PREF_NOTES_NAME)
                .apply();
    }

    private void submitGoto() {
        if (gotoInput == null) return;
        String raw = gotoInput.getText().toString().trim();
        if (raw.isEmpty()) {
            gotoInput.requestFocus();
            return;
        }
        int limit = state != null && state.powerPointOpen && state.totalSlides > 0
                ? Math.min(65535, state.totalSlides) : 65535;
        int number;
        try { number = Integer.parseInt(raw); }
        catch (NumberFormatException invalid) { number = 0; }
        if (number < 1 || number > limit) {
            Toast.makeText(this, t("Geçerli aralık: 1 - ", "Valid range: 1 - ") + limit, Toast.LENGTH_SHORT).show();
            return;
        }
        if (reportSend(RemoteActivity.sendPresentationGoto(number))) {
            gotoInput.setText("");
            gotoInput.clearFocus();
            InputMethodManager imm = getSystemService(InputMethodManager.class);
            if (imm != null) imm.hideSoftInputFromWindow(gotoInput.getWindowToken(), 0);
        }
    }

    private void navigate(int direction) {
        if (connected && action(direction)) {
            getWindow().getDecorView().performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
        }
    }

    private boolean action(int action) {
        boolean sent = reportSend(RemoteActivity.sendPresentationAction(action, 0));
        if (sent && action >= 3 && action <= 5) {
            shortcutCurtain = "normal";
            render();
        }
        return sent;
    }

    private boolean reportSend(boolean sent) {
        if (!sent) Toast.makeText(this, t("Komut gönderilemedi", "Could not send command"), Toast.LENGTH_SHORT).show();
        return sent;
    }

    private void toggleCurtain(int action, String color) {
        if (action(action) && (state == null || !state.powerPointOpen)) {
            shortcutCurtain = color.equals(shortcutCurtain) ? "normal" : color;
            render();
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        return handleVolumeKey(event) || super.dispatchKeyEvent(event);
    }

    boolean handleVolumeKey(KeyEvent event) {
        int code = event.getKeyCode();
        if (code != KeyEvent.KEYCODE_VOLUME_DOWN && code != KeyEvent.KEYCODE_VOLUME_UP) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            boolean swapped = UzamPrefs.isPresentationVolumeSwapped(this);
            boolean goNext = (code == KeyEvent.KEYCODE_VOLUME_DOWN) != swapped;
            navigate(goNext ? NEXT : PREVIOUS);
        }
        return true;
    }

    private void updateKeepAwake() {
        int flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON;
        if (keepAwake) getWindow().addFlags(flag);
        else getWindow().clearFlags(flag);
        keepAwakeChip.setText((keepAwake ? "✓ " : "○ ") + t("Ekran açık", "Keep awake"));
        setActive(keepAwakeChip, keepAwake);
    }

    AlertDialog.Builder dialog() {
        return new AlertDialog.Builder(this, theme.light ? android.R.style.Theme_Material_Light_Dialog_Alert
                : android.R.style.Theme_Material_Dialog_Alert);
    }

    private void showDialog(AlertDialog dlg) {
        dismissControlDialog();
        controlDialog = dlg;
        dlg.setOnKeyListener((d, key, event) -> handleVolumeKey(event));
        dlg.setOnDismissListener(d -> { if (controlDialog == dlg) controlDialog = null; });
        dlg.show();
    }

    private void dismissControlDialog() {
        if (controlDialog != null) controlDialog.dismiss();
        controlDialog = null;
    }

    String t(String tr, String en) { return UzamPrefs.t(this, tr, en); }
    int dp(float size) { return Math.round(size * getResources().getDisplayMetrics().density); }

    private LinearLayout column() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        return col;
    }

    private LinearLayout row() {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        return r;
    }

    private LinearLayout card(int pad) {
        LinearLayout box = column();
        GradientDrawable bg = shape(theme.card, 14);
        bg.setStroke(dp(1), theme.cardStroke);
        box.setBackground(bg);
        box.setPadding(pad, pad, pad, pad);
        return box;
    }

    private ScrollView scrollable(View child) {
        ScrollView scroll = new ScrollView(this);
        scroll.setNestedScrollingEnabled(true);
        scroll.addView(child);
        return scroll;
    }

    TextView label(String value, int size, boolean bold) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(theme.text);
        if (bold) text.setTypeface(null, Typeface.BOLD);
        return text;
    }

    private Button remoteButton(String value, Runnable click) {
        Button b = button(value, null, click);
        remoteControls.add(b);
        return b;
    }

    private Button button(String value, String description, Runnable click) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(value);
        if (description != null) b.setContentDescription(description);
        b.setTextColor(theme.text);
        b.setTextSize(14);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(dp(42));
        b.setMinimumHeight(dp(42));
        b.setPadding(dp(6), dp(3), dp(6), dp(3));
        b.setStateListAnimator(null);
        b.setBackground(ripple(theme.button));
        b.setOnClickListener(v -> click.run());
        return b;
    }

    private void setActive(Button button, boolean active) {
        if (button.isSelected() == active) return;
        button.setSelected(active);
        button.setBackground(ripple(active ? theme.accent : theme.button));
    }

    GradientDrawable shape(int color, int radius) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color);
        bg.setCornerRadius(dp(radius));
        return bg;
    }

    private RippleDrawable ripple(int color) {
        return new RippleDrawable(ColorStateList.valueOf(theme.light ? 0x33000000 : 0x44ffffff), shape(color, 12), null);
    }

    private LinearLayout.LayoutParams spaced(int width, int height, int top) {
        var lp = new LinearLayout.LayoutParams(width, height);
        lp.topMargin = dp(top);
        return lp;
    }

    private LinearLayout.LayoutParams bodyParams() {
        var lp = spaced(MATCH, 0, 4);
        lp.weight = 1;
        return lp;
    }

    private LinearLayout.LayoutParams weighted(float weight) {
        return new LinearLayout.LayoutParams(0, WRAP, weight);
    }

    private LinearLayout.LayoutParams after(int width, float weight) {
        var lp = new LinearLayout.LayoutParams(width, WRAP, weight);
        lp.setMarginStart(dp(6));
        return lp;
    }

    private void addEqual(LinearLayout row, View child) {
        row.addView(child, row.getChildCount() == 0 ? weighted(1) : after(0, 1));
    }

    private void addEqualHeight(LinearLayout row, View child, int height) {
        var lp = new LinearLayout.LayoutParams(0, height, 1);
        if (row.getChildCount() > 0) lp.setMarginStart(dp(6));
        row.addView(child, lp);
    }
}
