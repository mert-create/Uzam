package com.nexora.remote;

import android.app.Activity;
import android.app.AlertDialog;
import java.lang.ref.WeakReference;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.GestureDetector;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.cert.X509Certificate;
import java.util.Locale;
import java.util.concurrent.ArrayBlockingQueue;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;

public final class RemoteActivity extends Activity {
    static final String EXTRA_TRIGGER_JARVIS = "com.nexora.remote.TRIGGER_JARVIS";
    private static final int MAX_URL_BYTES = 2048;
    private static final int SHORTCUT_PROTOCOL = 25;
    private static final int PRESENTATION_ACTION = 49;
    private static final int PRESENTATION_GOTO = 50;
    private static final int PRESENTATION_UPLOAD_FILE = 51;
    private static final int MAX_PRESENTATION_FILE_BYTES = 150 * 1024 * 1024;
    private static final byte[] PRESENTATION_UPLOAD_SENTINEL = new byte[0];
    private static final byte[] MOVE_SENTINEL = new byte[0];
    private static final int VOICE_COMMAND = 46;
    private static final int VOICE_CANCEL_COMMAND = 47;
    private static final int TASK_VIEW_COMMAND = 48;
    private static final int SWITCH_WINDOW_COMMAND = 45;
    private static final int VOICE_PERMISSION_REQUEST = 100;
    private static final int JARVIS_PERMISSION_REQUEST = 101;
    private static final int SETTINGS_REQUEST = 102;
    private static final long VOICE_RESPONSE_TIMEOUT_MS = 14000;
    private static volatile java.util.function.Consumer<String> overlayVoiceCallback;
    private VoiceInput voiceInput;
    private JarvisSpeaker jarvisSpeaker;
    private android.widget.ImageButton voiceButton;
    private Button jarvisButton;
    private Button keyboardButton;
    private Button connectionToggleButton;
    private Button enterButton;
    private Button fileTransferButton;
    private android.widget.ImageButton settingsButton;
    private Button pageButton;
    private Button presentationButton;
    private Button usbButton;
    private LinearLayout rootLayout;
    private LinearLayout topBarLayout;
    private LinearLayout headerLayout;
    private LinearLayout portraitActionRow;
    private LinearLayout connectionRowLayout;
    private LinearLayout shortcutGridLayout;
    private View touchpadView;
    private JSONArray savedShortcuts;
    private JarvisWakeWord jarvisWakeWord;
    private boolean jarvisEnabled;
    private boolean pendingJarvisTrigger;
    private AlertDialog voiceDialog;
    private final android.os.Handler voiceHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private Runnable voiceTimeout;
    private static final int WINDOW_PICKER_COMMAND = 6;
    private static final int SNIPPING_COMMAND = 26;
    private static final int CAPTURE_SCREEN_COMMAND = 41;
    private static final int ENTER_COMMAND = 42;
    private static final int MAX_SCREENSHOT_BYTES = 16 * 1024 * 1024;
    private static final int SUBMIT_TEXT_COMMAND = 22;
    private static final int SHORTCUT_COLUMNS = 8;
    private static final int SHORTCUT_ROWS = 3;
    private static final String[] BUILT_IN_LABELS = {
            "Oynat", "Sessiz", "Ses azalt", "Ses aç", "Parlaklık", "Linki Al", "Kilit", "PC’yi Kapat",
            "Geri", "İleri", "Kapat", "Yeni Sekme", "Esc", "Tam ekran", "Ekran görüntüsü", "Ses Çıkışı",
            "Masaüstü", "Pencereler", "İndirilenler", "WhatsApp", "YouTube", "Pencereyi Büyüt", "Yenile", "Sekmeyi Geri Aç"
    };
    private static final String[] BUILT_IN_LABELS_EN = {
            "Play/Pause", "Mute", "Vol Down", "Vol Up", "Brightness", "Get Link", "Lock", "Shutdown",
            "Back", "Forward", "Close", "New Tab", "Esc", "Fullscreen", "Screenshot", "Audio Out",
            "Desktop", "Windows", "Downloads", "WhatsApp", "YouTube", "Maximize", "Refresh", "Reopen Tab"
    };
    private static final int DESKTOP_COMMAND = 7;
    private static final int LOCK_COMMAND = 13;
    private static final int SHUTDOWN_COMMAND = 16;
    private static final int[] BUILT_IN_COMMANDS = {
            12, 11, 27, 28, 39, 40, LOCK_COMMAND, SHUTDOWN_COMMAND,
            24, 33, 15, 32, 31, 25, SNIPPING_COMMAND, 34,
            DESKTOP_COMMAND, WINDOW_PICKER_COMMAND, 9, 8, 10, 36, 37, 38
    };
    private static final int BUILT_IN_COUNT = (int) java.util.Arrays.stream(BUILT_IN_COMMANDS)
            .filter(command -> command != 0).count();
    private static Session session;
    private static final Handler main = new Handler(Looper.getMainLooper());
    private static WeakReference<PresentationListener> presentationListener = new WeakReference<>(null);

    interface PresentationListener {
        void onConnectionChanged(boolean connected);
        void onPresentationFrames(PresentationState state, Bitmap current, Bitmap next);
    }
    private EditText address;
    private Button connect;
    private TextView status;
    private AlertDialog confirmation;
    private AlertDialog fileDialog;

    private TextView fileProgressText;
    private android.widget.ProgressBar fileProgressBar;
    private int gestureFingers;
    private float lastX;
    private float lastY;
    private float travelX;
    private float travelY;
    private boolean shortcutSent;
    private boolean fingerLifted;
    private boolean twoFingerTap;
    private final float[] tapStartX = new float[2];
    private final float[] tapStartY = new float[2];
    private int remainingTapIndex;
    private Session dragSession;
    private boolean doubleTapPending;
    private float dragX;
    private float dragY;
    private float moveCarryX;
    private float moveCarryY;
    private float cachedPointerMult = 1.225f;
    private boolean cachedTapToClick = true;
    private boolean cachedNaturalScroll;
    private final android.os.Handler screenshotTapHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private Session pendingSnipSession;
    private final Runnable openSnippingTool = () -> {
        if (session == pendingSnipSession && session != null) send(SNIPPING_COMMAND, 0, 0);
        pendingSnipSession = null;
    };
    private Button shortcutsToggle;
    private int shortcutPage;
    private int selectedShortcut = -1;
    private boolean handlingVolumeUp;
    private boolean handlingVolumeDown;

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        int key = event.getKeyCode();
        if (key != KeyEvent.KEYCODE_VOLUME_UP && key != KeyEvent.KEYCODE_VOLUME_DOWN)
            return super.dispatchKeyEvent(event);

        boolean volumeUp = key == KeyEvent.KEYCODE_VOLUME_UP;
        boolean handled = volumeUp ? handlingVolumeUp : handlingVolumeDown;
        if (event.getAction() == KeyEvent.ACTION_DOWN && event.getRepeatCount() == 0) {
            handled = send(35, volumeUp ? 1 : -1, 0);
            if (volumeUp) handlingVolumeUp = handled;
            else handlingVolumeDown = handled;
        } else if (event.getAction() == KeyEvent.ACTION_UP) {
            if (volumeUp) handlingVolumeUp = false;
            else handlingVolumeDown = false;
        }
        return handled || super.dispatchKeyEvent(event);
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        UzamPrefs.applyOrientation(this);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        rootLayout = layout;
        float density = getResources().getDisplayMetrics().density;
        int padding = Math.round(8 * density);
        int verticalPadding = Math.round(3 * density);
        layout.setPadding(padding, verticalPadding, padding, verticalPadding);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            getWindow().setStatusBarColor(android.graphics.Color.TRANSPARENT);
            getWindow().setNavigationBarColor(android.graphics.Color.TRANSPARENT);
            getWindow().setNavigationBarContrastEnforced(false);
            getWindow().getDecorView().setSystemUiVisibility(UzamPrefs.getTheme(this).light
                    ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0);
            layout.setOnApplyWindowInsetsListener((view, insets) -> {
                var safe = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                var keyboard = insets.getInsets(WindowInsets.Type.ime());
                view.setPadding(padding + safe.left, verticalPadding + safe.top,
                        padding + safe.right, verticalPadding + Math.max(safe.bottom, keyboard.bottom));
                return insets;
            });
        }
        UzamPrefs.Theme theme = UzamPrefs.getTheme(this);
        boolean en = UzamPrefs.isEnglish(this);
        layout.setBackgroundColor(theme.bg);

        LinearLayout topBar = new LinearLayout(this);
        topBarLayout = topBar;
        topBar.setGravity(android.view.Gravity.CENTER_VERTICAL);
        int closedGap = Math.round(2 * density);
        boolean expanded = state != null
                ? state.getBoolean("shortcuts_expanded")
                : UzamPrefs.getShowShortcutsOnStart(this);
        var topBarParams = new LinearLayout.LayoutParams(-1, Math.round(36 * density));
        topBarParams.bottomMargin = expanded ? 0 : closedGap;

        LinearLayout shortcutGrid = new LinearLayout(this);
        shortcutGrid.setOrientation(LinearLayout.VERTICAL);
        shortcutGridLayout = shortcutGrid;
        var shortcutToggle = shortcutButton(en ? "Shortcuts ▾" : "Kısayollar ▾", theme.button);
        topBar.addView(shortcutToggle, new LinearLayout.LayoutParams(0, -1, 1));

        savedShortcuts = loadShortcuts();
        pageButton = shortcutButton("›", theme.button);
        pageButton.setContentDescription(en ? "Next shortcut page" : "Sonraki kısayol sayfası");
        var pageParams = new LinearLayout.LayoutParams(-2, -1);
        pageParams.setMarginStart(Math.round(6 * density));
        topBar.addView(pageButton, pageParams);

        layout.addView(topBar, topBarParams);

        shortcutGrid.setVisibility(expanded ? View.VISIBLE : View.GONE);
        shortcutToggle.setText(expanded
                ? (en ? "Shortcuts ▴" : "Kısayollar ▴")
                : (en ? "Shortcuts ▾" : "Kısayollar ▾"));
        shortcutToggle.setOnClickListener(view -> {
            boolean open = shortcutGrid.getVisibility() != View.VISIBLE;
            if (!open) cancelPendingSnip();
            topBarParams.bottomMargin = open ? 0 : closedGap;
            topBar.setLayoutParams(topBarParams);
            shortcutGrid.setVisibility(open ? View.VISIBLE : View.GONE);
            boolean isEn = UzamPrefs.isEnglish(this);
            shortcutToggle.setText(open
                    ? (isEn ? "Shortcuts ▴" : "Kısayollar ▴")
                    : (isEn ? "Shortcuts ▾" : "Kısayollar ▾"));
            view.setSelected(open);
            styleShortcutToggle(shortcutToggle, open);
        });
        shortcutToggle.setSelected(expanded);
        styleShortcutToggle(shortcutToggle, expanded);
        shortcutsToggle = shortcutToggle;
        layout.addView(shortcutGrid);

        pageButton.setOnClickListener(view -> {
            shortcutPage = (shortcutPage + 1) % shortcutPageCount(savedShortcuts);
            showShortcuts(shortcutGrid, pageButton, savedShortcuts);
        });
        showShortcuts(shortcutGrid, pageButton, savedShortcuts);

        // TOUCHPAD
        View pad = new View(this);
        touchpadView = pad;
        pad.setContentDescription("Touchpad");
        pad.setBackground(touchpadBackground());
        layout.addView(pad, new LinearLayout.LayoutParams(-1, 0, 1));

        // PORTRAIT-ONLY ACTION ROW
        portraitActionRow = new LinearLayout(this);
        portraitActionRow.setOrientation(LinearLayout.HORIZONTAL);
        portraitActionRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        portraitActionRow.setVisibility(View.GONE);
        var portraitActionParams = new LinearLayout.LayoutParams(-1, Math.round(40 * density));
        portraitActionParams.topMargin = Math.round(4 * density);
        layout.addView(portraitActionRow, portraitActionParams);

        // BOTTOM BAR:
        // Landscape: [ ⚙ ] [ Bağlantı › ] [ IP | Bağlan | USB ] [ status (weight 1) ] [ Klavye ] [ Enter ] [ Dosyayı Telefona Al ] [ Mic ] [ Jarvis ]
        // Portrait:  [ ⚙ ] [ Bağlantı › ] [ status / IP|Bağlan|USB inline to the right ]
        LinearLayout header = new LinearLayout(this);
        headerLayout = header;
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams headerParams = new LinearLayout.LayoutParams(-1, Math.round(40 * density));
        headerParams.topMargin = Math.round(4 * density);

        settingsButton = new android.widget.ImageButton(this);
        settingsButton.setImageResource(R.drawable.ic_settings);
        settingsButton.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        settingsButton.setContentDescription(en ? "Settings" : "Ayarlar");
        styleIconButton(settingsButton, theme.button, theme.iconTint);
        header.addView(settingsButton, new LinearLayout.LayoutParams(Math.round(40 * density), -1));
        settingsButton.setOnClickListener(view ->
                startActivityForResult(new android.content.Intent(this, SettingsActivity.class), SETTINGS_REQUEST));

        connectionToggleButton = shortcutButton(en ? "Connect ›" : "Bağlantı ›", theme.button);
        var connToggleParams = new LinearLayout.LayoutParams(-2, -1);
        connToggleParams.setMarginStart(Math.round(6 * density));
        header.addView(connectionToggleButton, connToggleParams);

        LinearLayout connectionRow = new LinearLayout(this);
        connectionRow.setGravity(android.view.Gravity.CENTER_VERTICAL);
        connectionRow.setVisibility(View.GONE);
        connectionRowLayout = connectionRow;
        header.addView(connectionRow, new LinearLayout.LayoutParams(0, -1, 2));

        status = new TextView(this);
        status.setText(en ? "Disconnected." : "Bağlantı kapalı.");
        status.setTextColor(theme.text);
        status.setSingleLine(true);
        status.setEllipsize(android.text.TextUtils.TruncateAt.END);
        status.setPadding(padding, 0, padding, 0);
        header.addView(status, new LinearLayout.LayoutParams(0, -2, 1));

        connectionToggleButton.setOnClickListener(view -> setConnectionPanelExpanded(
                connectionRow.getVisibility() != View.VISIBLE));

        address = new EditText(this);
        address.setHint("Windows IP");
        address.setText(getPreferences(MODE_PRIVATE).getString("last_host", ""));
        address.setTextColor(theme.text);
        address.setHintTextColor(theme.subText);
        address.setTextSize(14);
        address.setSingleLine();
        connectionRow.addView(address, new LinearLayout.LayoutParams(0, -2, 1));

        connect = new Button(this);
        connect.setText(en ? "Connect" : "Bağlan");
        connect.setTextSize(12);
        connect.setAllCaps(false);
        connect.setMinimumWidth(0);
        connect.setMinWidth(0);
        connect.setPadding(padding, 0, padding, 0);
        styleButton(connect, theme.jarvisActive);
        connectionRow.addView(connect);

        usbButton = new Button(this);
        usbButton.setText("USB");
        usbButton.setTextSize(12);
        usbButton.setMinimumWidth(0);
        usbButton.setMinWidth(0);
        usbButton.setPadding(padding, 0, padding, 0);
        styleButton(usbButton, theme.accent);
        var usbLp = new LinearLayout.LayoutParams(-2, -1);
        usbLp.setMarginStart(Math.round(4 * density));
        connectionRow.addView(usbButton, usbLp);
        usbButton.setOnClickListener(view -> {
            if (session == null) startConnection("127.0.0.1", "USB");
        });

        // Right-side controls: Sunum, Klavye, Enter, Dosyayı Telefona Al, Konuşma, Jarvis
        presentationButton = shortcutButton(en ? "Slides" : "Sunum", theme.button);
        presentationButton.setMinWidth(Math.round(60 * density));
        presentationButton.setOnClickListener(view ->
                startActivity(new android.content.Intent(this, PresentationActivity.class)));
        var presentationParams = new LinearLayout.LayoutParams(-2, -1);
        presentationParams.setMarginStart(Math.round(6 * density));
        header.addView(presentationButton, presentationParams);

        keyboardButton = shortcutButton(en ? "Keyboard" : "Klavye", theme.button);
        var kbParams = new LinearLayout.LayoutParams(-2, -1);
        kbParams.setMarginStart(Math.round(6 * density));
        header.addView(keyboardButton, kbParams);
        keyboardButton.setOnClickListener(view -> showKeyboard());

        enterButton = shortcutButton("Enter", theme.button);
        int enterMinWidth = Math.round(88 * density);
        enterButton.setMinimumWidth(enterMinWidth);
        enterButton.setMinWidth(enterMinWidth);
        enterButton.setPadding(Math.round(24 * density), 0, Math.round(24 * density), 0);
        var enterParams = new LinearLayout.LayoutParams(-2, -1);
        enterParams.setMarginStart(Math.round(6 * density));
        header.addView(enterButton, enterParams);
        enterButton.setOnClickListener(view -> {
            if (!send(ENTER_COMMAND, 0, 0))
                status.setText(UzamPrefs.t(this, "Enter göndermek için bilgisayara bağlanın.", "Connect to PC to send Enter."));
        });

        fileTransferButton = shortcutButton(en ? "Get File" : "Dosyayı Telefona Al", theme.button);
        var fileButtonParams = new LinearLayout.LayoutParams(-2, -1);
        fileButtonParams.setMarginStart(Math.round(6 * density));
        header.addView(fileTransferButton, fileButtonParams);
        fileTransferButton.setOnClickListener(view -> requestFiles());

        voiceInput = new VoiceInput(this);
        jarvisSpeaker = new JarvisSpeaker(this);
        voiceButton = new android.widget.ImageButton(this);
        voiceButton.setImageResource(R.drawable.ic_voice_wave);
        voiceButton.setImageTintList(ColorStateList.valueOf(theme.iconTint));
        voiceButton.setScaleType(android.widget.ImageView.ScaleType.CENTER);
        voiceButton.setContentDescription(en ? "Voice command" : "Sesli komut");
        int voiceSize = Math.round(40 * density);
        var voiceParams = new LinearLayout.LayoutParams(voiceSize, voiceSize);
        voiceParams.setMarginStart(Math.round(6 * density));
        header.addView(voiceButton, voiceParams);

        jarvisButton = shortcutButton("Jarvis", theme.button);
        jarvisButton.setContentDescription(en ? "Jarvis wake word (long press: setup)" : "Jarvis sesli uyandırma (uzun bas: ayar)");
        var jarvisParams = new LinearLayout.LayoutParams(-2, -1);
        jarvisParams.setMarginStart(Math.round(6 * density));
        header.addView(jarvisButton, jarvisParams);

        jarvisWakeWord = new JarvisWakeWord(this, status::setText, this::onJarvisWake);
        jarvisEnabled = getPreferences(MODE_PRIVATE).getBoolean("jarvis_enabled", false);
        refreshJarvisButton();
        jarvisButton.setOnClickListener(view -> toggleJarvisMode());
        jarvisButton.setOnLongClickListener(view -> {
            showJarvisPowerButtonGuide();
            return true;
        });
        voiceInput.setOnStateChanged(() -> {
            refreshVoiceButton();
            syncJarvisMicState();
        });
        refreshVoiceButton();
        voiceButton.setOnClickListener(view -> startVoiceCommand());

        layout.addView(header, headerParams);
        setContentView(layout);
        widgetHost = new WeakReference<>(this);
        RemoteWidgetProvider.refresh(this);
        if (session != null && session.ready) {
            connect.setText(en ? "Disconnect" : "Kes");
            status.setText((en ? "Connected · " : "Bağlı · ") + session.transport);
        }
        if (session != null && session.files != null) showFileTransfer(session.files);
        if (state == null) {
            openSharedLink(getIntent());
            handleJarvisIntent(getIntent());
        }

        connect.setOnClickListener(view -> {
            if (session != null) {
                end(session, UzamPrefs.t(this, "Bağlantı kapalı.", "Disconnected."));
            } else {
                String host = address.getText().toString().trim();
                if (host.isEmpty()) {
                    address.setError(UzamPrefs.t(this, "Host ekranındaki IP adresini girin.", "Enter the IP shown on Windows Host."));
                    return;
                }
                startConnection(host, "Wi-Fi");
            }
        });

        GestureDetector gestures = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent event) { return true; }
            @Override public boolean onSingleTapConfirmed(MotionEvent event) {
                return cachedTapToClick && send(2, 0, 0);
            }
            @Override public boolean onDoubleTapEvent(MotionEvent event) {
                if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    doubleTapPending = true;
                    dragX = event.getX();
                    dragY = event.getY();
                }
                return true;
            }
            @Override public boolean onScroll(MotionEvent start, MotionEvent current, float dx, float dy) {
                return current.getPointerCount() == 1 && sendSmoothMove(-dx * cachedPointerMult, -dy * cachedPointerMult);
            }
        });
        refreshCachedTouchPrefs();
        pad.setOnTouchListener((view, event) -> handleTouch(gestures, event, density));
        applyOrientationLayout();
    }

    private void refreshCachedTouchPrefs() {
        cachedPointerMult = UzamPrefs.getPointerMultiplier(this);
        cachedTapToClick = UzamPrefs.isTapToClickEnabled(this);
        cachedNaturalScroll = UzamPrefs.isNaturalScrollEnabled(this);
    }

    @Override public void onConfigurationChanged(android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        applyOrientationLayout();
    }

    private boolean isPortrait() {
        return getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_PORTRAIT;
    }

    private static void detachView(View view) {
        if (view != null && view.getParent() instanceof android.view.ViewGroup parent) {
            parent.removeView(view);
        }
    }

    private void applyOrientationLayout() {
        boolean portrait = isPortrait();
        float density = getResources().getDisplayMetrics().density;
        int gap = Math.round((portrait ? 5 : 6) * density);
        int rowHeight = Math.round(40 * density);
        boolean en = UzamPrefs.isEnglish(this);

        if (topBarLayout != null) topBarLayout.setVisibility(View.VISIBLE);
        if (shortcutGridLayout != null) {
            boolean showGrid = shortcutsToggle != null && shortcutsToggle.isSelected();
            shortcutGridLayout.setVisibility(showGrid ? View.VISIBLE : View.GONE);
            if (pageButton != null && savedShortcuts != null) {
                showShortcuts(shortcutGridLayout, pageButton, savedShortcuts);
            }
        }

        // Keep connectionRowLayout inline right next to connectionToggleButton in both orientations
        if (connectionRowLayout != null) {
            var connLp = new LinearLayout.LayoutParams(0, -1, portrait ? 1f : 2f);
            connLp.setMarginStart(Math.round((portrait ? 4 : 6) * density));
            connectionRowLayout.setLayoutParams(connLp);
        }
        if (address != null) {
            address.setTextSize(portrait ? 13 : 14);
            address.setHint(portrait ? "IP" : "Windows IP");
        }
        int connBtnPad = Math.round((portrait ? 6 : 8) * density);
        if (connect != null) {
            connect.setPadding(connBtnPad, 0, connBtnPad, 0);
            connect.setTextSize(portrait ? 11.5f : 12f);
        }
        if (usbButton != null) {
            usbButton.setPadding(connBtnPad, 0, connBtnPad, 0);
            usbButton.setTextSize(portrait ? 11.5f : 12f);
        }
        if (connectionToggleButton != null) {
            connectionToggleButton.setPadding(connBtnPad, 0, connBtnPad, 0);
            connectionToggleButton.setTextSize(portrait ? 11.5f : 12f);
        }

        if (headerLayout != null && portraitActionRow != null) {
            detachView(presentationButton);
            detachView(keyboardButton);
            detachView(enterButton);
            detachView(fileTransferButton);
            detachView(voiceButton);
            detachView(jarvisButton);

            if (portrait) {
                if (presentationButton != null) {
                    presentationButton.setPadding(Math.round(10 * density), 0, Math.round(10 * density), 0);
                    presentationButton.setTextSize(12f);
                    var lp = new LinearLayout.LayoutParams(-2, -1);
                    lp.setMarginStart(gap);
                    headerLayout.addView(presentationButton, lp);
                }
                portraitActionRow.setVisibility(View.VISIBLE);
                int compactPad = Math.round(4 * density);
                if (keyboardButton != null) {
                    keyboardButton.setVisibility(View.VISIBLE);
                    keyboardButton.setPadding(compactPad, 0, compactPad, 0);
                    portraitActionRow.addView(keyboardButton, new LinearLayout.LayoutParams(0, -1, 1.1f));
                }
                if (enterButton != null) {
                    enterButton.setVisibility(View.VISIBLE);
                    enterButton.setMinimumWidth(0);
                    enterButton.setMinWidth(0);
                    enterButton.setPadding(compactPad, 0, compactPad, 0);
                    var lp = new LinearLayout.LayoutParams(0, -1, 1.0f);
                    lp.setMarginStart(gap);
                    portraitActionRow.addView(enterButton, lp);
                }
                if (fileTransferButton != null) {
                    fileTransferButton.setVisibility(View.VISIBLE);
                    fileTransferButton.setText(en ? "Get File" : "Dosya Al");
                    fileTransferButton.setPadding(compactPad, 0, compactPad, 0);
                    var lp = new LinearLayout.LayoutParams(0, -1, 1.25f);
                    lp.setMarginStart(gap);
                    portraitActionRow.addView(fileTransferButton, lp);
                }
                if (voiceButton != null) {
                    var lp = new LinearLayout.LayoutParams(rowHeight, rowHeight);
                    lp.setMarginStart(gap);
                    portraitActionRow.addView(voiceButton, lp);
                }
                if (jarvisButton != null) {
                    jarvisButton.setPadding(compactPad, 0, compactPad, 0);
                    var lp = new LinearLayout.LayoutParams(0, -1, 1.0f);
                    lp.setMarginStart(gap);
                    portraitActionRow.addView(jarvisButton, lp);
                }
            } else {
                portraitActionRow.setVisibility(View.GONE);
                int btnPad = Math.round(6 * density);
                if (presentationButton != null) {
                    presentationButton.setVisibility(View.VISIBLE);
                    presentationButton.setPadding(btnPad, 0, btnPad, 0);
                    presentationButton.setTextSize(12f);
                    var lp = new LinearLayout.LayoutParams(-2, -1);
                    lp.setMarginStart(gap);
                    headerLayout.addView(presentationButton, lp);
                }
                if (keyboardButton != null) {
                    keyboardButton.setVisibility(View.VISIBLE);
                    keyboardButton.setPadding(btnPad, 0, btnPad, 0);
                    var lp = new LinearLayout.LayoutParams(-2, -1);
                    lp.setMarginStart(gap);
                    headerLayout.addView(keyboardButton, lp);
                }
                if (enterButton != null) {
                    enterButton.setVisibility(View.VISIBLE);
                    int enterMinWidth = Math.round(88 * density);
                    enterButton.setMinimumWidth(enterMinWidth);
                    enterButton.setMinWidth(enterMinWidth);
                    enterButton.setPadding(Math.round(24 * density), 0, Math.round(24 * density), 0);
                    var lp = new LinearLayout.LayoutParams(-2, -1);
                    lp.setMarginStart(gap);
                    headerLayout.addView(enterButton, lp);
                }
                if (fileTransferButton != null) {
                    fileTransferButton.setVisibility(View.VISIBLE);
                    fileTransferButton.setText(en ? "Get File" : "Dosyayı Telefona Al");
                    fileTransferButton.setPadding(btnPad, 0, btnPad, 0);
                    var lp = new LinearLayout.LayoutParams(-2, -1);
                    lp.setMarginStart(gap);
                    headerLayout.addView(fileTransferButton, lp);
                }
                if (voiceButton != null) {
                    var lp = new LinearLayout.LayoutParams(rowHeight, rowHeight);
                    lp.setMarginStart(gap);
                    headerLayout.addView(voiceButton, lp);
                }
                if (jarvisButton != null) {
                    jarvisButton.setPadding(btnPad, 0, btnPad, 0);
                    var lp = new LinearLayout.LayoutParams(-2, -1);
                    lp.setMarginStart(gap);
                    headerLayout.addView(jarvisButton, lp);
                }
            }
        }

        boolean connOpen = connectionRowLayout != null && connectionRowLayout.getVisibility() == View.VISIBLE;
        if (status != null) {
            status.setVisibility(portrait && connOpen ? View.GONE : View.VISIBLE);
        }
        if (presentationButton != null) {
            presentationButton.setVisibility(portrait && connOpen ? View.GONE : View.VISIBLE);
        }
        applyVoiceAndJarvisVisibility();
    }

    private void applyVoiceAndJarvisVisibility() {
        boolean voiceAllowed = UzamPrefs.isVoiceCommandEnabled(this);
        boolean jarvisAllowed = UzamPrefs.isJarvisFeatureEnabled(this);
        if (voiceButton != null) {
            voiceButton.setVisibility(voiceAllowed ? View.VISIBLE : View.GONE);
        }
        if (!voiceAllowed) {
            if (voiceInput != null && voiceInput.isListening()) voiceInput.cancel();
            if (session != null && session.voicePending) cancelPendingVoice(session, null);
        }
        if (jarvisButton != null) {
            jarvisButton.setVisibility(jarvisAllowed ? View.VISIBLE : View.GONE);
        }
        if (!jarvisAllowed && jarvisEnabled) {
            jarvisEnabled = false;
            getPreferences(MODE_PRIVATE).edit().putBoolean("jarvis_enabled", false).apply();
            if (jarvisWakeWord != null) jarvisWakeWord.stop();
            refreshJarvisButton();
        }
    }

    private void setConnectionPanelExpanded(boolean open) {
        if (connectionRowLayout == null || connectionToggleButton == null) return;
        connectionRowLayout.setVisibility(open ? View.VISIBLE : View.GONE);
        boolean hideSide = isPortrait() && open;
        if (status != null) status.setVisibility(hideSide ? View.GONE : View.VISIBLE);
        if (presentationButton != null) presentationButton.setVisibility(hideSide ? View.GONE : View.VISIBLE);
        boolean en = UzamPrefs.isEnglish(this);
        connectionToggleButton.setText(open
                ? (en ? "Connect ‹" : "Bağlantı ‹")
                : (en ? "Connect ›" : "Bağlantı ›"));
    }

    private void applyThemeAndLanguage() {
        refreshCachedTouchPrefs();
        UzamPrefs.Theme theme = UzamPrefs.getTheme(this);
        boolean en = UzamPrefs.isEnglish(this);
        if (rootLayout != null) rootLayout.setBackgroundColor(theme.bg);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().getDecorView().setSystemUiVisibility(theme.light
                    ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0);
        }
        if (touchpadView != null) touchpadView.setBackground(touchpadBackground());
        if (status != null) {
            status.setTextColor(theme.text);
            if (session != null && session.ready) {
                status.setText((en ? "Connected · " : "Bağlı · ") + session.transport);
            } else if (session == null) {
                status.setText(en ? "Disconnected." : "Bağlantı kapalı.");
            }
        }
        if (address != null) {
            address.setTextColor(theme.text);
            address.setHintTextColor(theme.subText);
        }
        if (connect != null) {
            connect.setText(session != null ? (en ? "Disconnect" : "Kes") : (en ? "Connect" : "Bağlan"));
            styleButton(connect, theme.jarvisActive);
        }
        if (usbButton != null) styleButton(usbButton, theme.accent);
        if (connectionToggleButton != null) {
            styleButton(connectionToggleButton, theme.button);
            boolean open = connectionRowLayout != null && connectionRowLayout.getVisibility() == View.VISIBLE;
            connectionToggleButton.setText(open
                    ? (en ? "Connect ‹" : "Bağlantı ‹")
                    : (en ? "Connect ›" : "Bağlantı ›"));
        }
        if (keyboardButton != null) {
            keyboardButton.setText(en ? "Keyboard" : "Klavye");
            styleButton(keyboardButton, theme.button);
        }
        if (enterButton != null) styleButton(enterButton, theme.button);
        if (fileTransferButton != null) {
            fileTransferButton.setText(en ? "Get File" : (isPortrait() ? "Dosya Al" : "Dosyayı Telefona Al"));
            styleButton(fileTransferButton, theme.button);
        }
        if (settingsButton != null) {
            styleIconButton(settingsButton, theme.button, theme.iconTint);
            settingsButton.setContentDescription(en ? "Settings" : "Ayarlar");
        }
        if (pageButton != null) styleButton(pageButton, theme.button);
        if (presentationButton != null) {
            presentationButton.setText(en ? "Slides" : "Sunum");
            styleButton(presentationButton, theme.button);
        }
        if (shortcutsToggle != null) {
            boolean open = shortcutGridLayout != null && shortcutGridLayout.getVisibility() == View.VISIBLE;
            shortcutsToggle.setText(open
                    ? (en ? "Shortcuts ▴" : "Kısayollar ▴")
                    : (en ? "Shortcuts ▾" : "Kısayollar ▾"));
            styleShortcutToggle(shortcutsToggle, open);
        }
        if (shortcutGridLayout != null && pageButton != null && savedShortcuts != null) {
            showShortcuts(shortcutGridLayout, pageButton, savedShortcuts);
        }
        refreshVoiceButton();
        refreshJarvisButton();
        applyVoiceAndJarvisVisibility();
    }

    @Override protected void onResume() {
        super.onResume();
        UzamPrefs.applyOrientation(this);
        applyThemeAndLanguage();
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == SETTINGS_REQUEST && resultCode == RESULT_OK && data != null
                && data.getBooleanExtra(SettingsActivity.EXTRA_OPEN_CONNECTION, false)) {
            setConnectionPanelExpanded(true);
        }
    }

    private void showKeyboard() {
        Session active = session;
        if (active == null || !active.ready) {
            status.setText("Klavye için önce bağlanın.");
            return;
        }

        float density = getResources().getDisplayMetrics().density;
        int gap = Math.round(8 * density);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(android.view.Gravity.CENTER_VERTICAL);
        row.setPadding(gap, gap, gap, gap);
        row.setBackgroundColor(0xff0b1022);
        EditText input = new EditText(this);
        input.setHint("Windows’ta odaktaki alana yaz");
        input.setTextColor(0xfff3f6ff);
        input.setHintTextColor(0xffb9c7e9);
        input.setBackgroundTintList(ColorStateList.valueOf(0xff8e78ee));
        input.setSingleLine(true);
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEND
                | android.view.inputmethod.EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        row.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        Button send = shortcutButton("Gönder", 0xff5841b2);
        Button close = shortcutButton("Kapat", 0xff26365b);
        for (Button button : new Button[] {send, close}) {
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, Math.round(44 * density));
            params.setMarginStart(gap);
            row.addView(button, params);
        }
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setView(row)
                .create();
        var window = dialog.getWindow();
        window.setGravity(android.view.Gravity.TOP);
        window.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT));
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
                | android.view.WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        close.setOnClickListener(view -> dialog.dismiss());
        dialog.setOnShowListener(ignored -> {
            Runnable submit = () -> {
                byte[] text = input.getText().toString().getBytes(StandardCharsets.UTF_8);
                if (text.length == 0) return;
                if (text.length > 2048) {
                    input.setError("Metin çok uzun. Daha kısa parçalar hâlinde gönderin.");
                } else if (session != active || !enqueue(payloadPacket(SUBMIT_TEXT_COMMAND, text))) {
                    input.setError("Metin gönderilemedi. Bağlantıyı kontrol edin.");
                } else {
                    input.setText("");
                }
            };
            send.setOnClickListener(view -> submit.run());
            input.setOnEditorActionListener((view, action, event) -> {
                if (action != android.view.inputmethod.EditorInfo.IME_ACTION_SEND) return false;
                submit.run();
                return true;
            });
            input.requestFocus();
            input.post(() -> getSystemService(android.view.inputmethod.InputMethodManager.class)
                    .showSoftInput(input, android.view.inputmethod.InputMethodManager.SHOW_IMPLICIT));
        });
        dialog.show();
        window.setLayout(-1, -2);
    }

    @Override protected void onNewIntent(android.content.Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        openSharedLink(intent);
        handleJarvisIntent(intent);
    }

    private void openSharedLink(android.content.Intent intent) {
        if (!android.content.Intent.ACTION_SEND.equals(intent.getAction())) return;
        CharSequence text = intent.getCharSequenceExtra(android.content.Intent.EXTRA_TEXT);
        android.content.ClipData clip = intent.getClipData();
        String url = sharedWebUrl(text);
        for (int i = 0; url == null && clip != null && i < clip.getItemCount(); i++) {
            android.content.ClipData.Item item = clip.getItemAt(i);
            url = sharedWebUrl(item.getText());
            if (url == null && item.getUri() != null) url = sharedWebUrl(item.getUri().toString());
        }
        if (url == null) {
            status.setText("Paylaşılan içerikte geçerli bir web bağlantısı bulunamadı.");
        } else if (session == null || !session.ready) {
            status.setText("Bilgisayar bağlantısı kapalı. Bağlanıp tekrar paylaşın.");
        } else {
            status.setText(enqueue(webShortcutPacket(url))
                    ? "Bağlantı gönderim sırasına alındı." : "Gönderim sırası dolu. Tekrar deneyin.");
        }
    }

    private static String sharedWebUrl(CharSequence text) {
        if (text == null) return null;
        var links = java.util.regex.Pattern.compile("https?://[^\\s<>\"\\p{Cntrl}]+",
                java.util.regex.Pattern.CASE_INSENSITIVE).matcher(text);
        while (links.find()) {
            String url = links.group();
            if (isWebUrl(url)) return url;
        }
        return null;
    }
    static String widgetConnectionStatus() {
        Session active = session;
        return active == null || !active.ready ? "Bağlantı yok" : active.transport + " bağlı";
    }

    private void startConnection(String host, String transport) {
        if ("Wi-Fi".equals(transport) && host != null && !host.isBlank()) {
            getPreferences(MODE_PRIVATE).edit()
                    .putString("last_host", host)
                    .putString("last_transport", transport)
                    .apply();
        } else if ("USB".equals(transport)) {
            getPreferences(MODE_PRIVATE).edit()
                    .putString("last_transport", transport)
                    .apply();
        }
        startForegroundService(new android.content.Intent(this, ConnectionService.class));
        session = new Session(getApplicationContext(), host, transport);
        connect.setText(UzamPrefs.t(this, "Kes", "Disconnect"));
        status.setText(transport + " üzerinden bağlanıyor…");
        new Thread(session, "nexora-connection").start();
    }

    private boolean handleTouch(GestureDetector gestures, MotionEvent event, float density) {
        int action = event.getActionMasked();
        int count = event.getPointerCount();
        if (action == MotionEvent.ACTION_DOWN) {
            releaseDrag();
            doubleTapPending = false;
            moveCarryX = 0f;
            moveCarryY = 0f;
            gestureFingers = 1;
            fingerLifted = false;
            twoFingerTap = false;
        }
        if (doubleTapPending) {
            if (action == MotionEvent.ACTION_MOVE) {
                float dx = event.getX() - dragX;
                float dy = event.getY() - dragY;
                int slop = ViewConfiguration.get(this).getScaledTouchSlop();
                if (dx * dx + dy * dy > slop * slop) {
                    doubleTapPending = false;
                    if (send(19, 0, 0)) {
                        dragSession = session;
                        dragX = event.getX();
                        dragY = event.getY();
                    }
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL
                    || action == MotionEvent.ACTION_POINTER_DOWN) {
                if (action == MotionEvent.ACTION_UP) send(21, 0, 0);
                doubleTapPending = false;
            }
        }
        if (dragSession != null) {
            if (action == MotionEvent.ACTION_MOVE && count == 1 && dragSession == session) {
                sendSmoothMove((event.getX() - dragX) * cachedPointerMult, (event.getY() - dragY) * cachedPointerMult);
                dragX = event.getX();
                dragY = event.getY();
                return true;
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL
                    || action == MotionEvent.ACTION_POINTER_DOWN) {
                releaseDrag();
                return true;
            }
        }
        if (gestureFingers == 1 && action != MotionEvent.ACTION_POINTER_DOWN) {
            return gestures.onTouchEvent(event);
        }
        int slop = ViewConfiguration.get(this).getScaledTouchSlop();
        if (gestureFingers == 2 && action == MotionEvent.ACTION_POINTER_UP && count == 2) {
            checkTapMovement(event, slop);
            remainingTapIndex = 1 - event.getActionIndex();
        }
        if (action == MotionEvent.ACTION_POINTER_UP) fingerLifted = true;
        if (fingerLifted && twoFingerTap) {
            if (count != 1 && action == MotionEvent.ACTION_POINTER_DOWN) twoFingerTap = false;
            if (count == 1 && outsideTapSlop(event, 0, remainingTapIndex, slop)) twoFingerTap = false;
            if (twoFingerTap && action == MotionEvent.ACTION_UP
                    && event.getEventTime() - event.getDownTime() <= ViewConfiguration.getDoubleTapTimeout()) {
                send(3, 0, 0);
            }
        }
        if (fingerLifted) return true;

        if (action == MotionEvent.ACTION_POINTER_DOWN && count > gestureFingers) {
            if (gestureFingers == 1) {
                MotionEvent cancel = MotionEvent.obtain(event);
                cancel.setAction(MotionEvent.ACTION_CANCEL);
                gestures.onTouchEvent(cancel);
                cancel.recycle();
            }
            gestureFingers = count;
            twoFingerTap = count == 2;
            if (twoFingerTap) {
                for (int index = 0; index < 2; index++) {
                    tapStartX[index] = event.getX(index);
                    tapStartY[index] = event.getY(index);
                }
            }
            lastX = center(event, true);
            lastY = center(event, false);
            travelX = travelY = 0;
            shortcutSent = false;
        } else if (action == MotionEvent.ACTION_MOVE && count == gestureFingers) {
            float x = center(event, true);
            float y = center(event, false);
            travelX += x - lastX;
            travelY += y - lastY;
            lastX = x;
            lastY = y;
            if (count == 2) {
                checkTapMovement(event, slop);
                float step = 24 * density;
                int ticks = Math.max(-127, Math.min(127, (int) (travelY / step)));
                int scrollDir = cachedNaturalScroll ? -ticks : ticks;
                if (ticks != 0 && send(4, scrollDir, 0)) {
                    twoFingerTap = false;
                    travelY -= ticks * step;
                }
            } else if (count == 3 && !shortcutSent) {
                float threshold = 56 * density;
                float absX = Math.abs(travelX);
                float absY = Math.abs(travelY);
                if (absY >= threshold && absY > absX) {
                    if (travelY < 0) {
                        shortcutSent = send(TASK_VIEW_COMMAND, 0, 0);
                    } else {
                        shortcutSent = send(DESKTOP_COMMAND, 0, 0);
                    }
                } else if (absX >= threshold && absX > absY) {
                    shortcutSent = send(SWITCH_WINDOW_COMMAND, travelX > 0 ? 1 : -1, 0);
                }
            }
        }
        return true;
    }

    private void checkTapMovement(MotionEvent event, int slop) {
        if (outsideTapSlop(event, 0, 0, slop) || outsideTapSlop(event, 1, 1, slop)) twoFingerTap = false;
    }

    private boolean outsideTapSlop(MotionEvent event, int pointer, int start, int slop) {
        float dx = event.getX(pointer) - tapStartX[start];
        float dy = event.getY(pointer) - tapStartY[start];
        return dx * dx + dy * dy > slop * slop;
    }

    private void releaseDrag() {
        Session active = dragSession;
        dragSession = null;
        if (active != null && active == session && !send(20, 0, 0)) {
            end(active, "Sürükleme sonlandırıldı. Tekrar bağlanın.");
        }
    }

    private static float center(MotionEvent event, boolean horizontal) {
        float total = 0;
        for (int index = 0; index < event.getPointerCount(); index++) {
            total += horizontal ? event.getX(index) : event.getY(index);
        }
        return total / event.getPointerCount();
    }

    private GradientDrawable touchpadBackground() {
        UzamPrefs.Theme theme = UzamPrefs.getTheme(this);
        var background = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[] {theme.padStart, theme.padEnd});
        background.setCornerRadius(16 * getResources().getDisplayMetrics().density);
        return background;
    }

    private void styleShortcutToggle(Button button, boolean open) {
        UzamPrefs.Theme theme = UzamPrefs.getTheme(this);
        if (open) {
            styleButton(button, theme.button);
        } else {
            button.setTextColor(theme.text);
            int ripple = theme.light ? 0x33000000 : 0x55ffffff;
            button.setBackground(new RippleDrawable(
                    ColorStateList.valueOf(ripple), touchpadBackground(), null));
        }
    }

    private void styleButton(Button button, int color) {
        UzamPrefs.Theme theme = UzamPrefs.getTheme(this);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(12 * getResources().getDisplayMetrics().density);
        button.setTextColor(theme.text);
        int ripple = theme.light ? 0x33000000 : 0x55ffffff;
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), shape, null));
    }

    private void styleIconButton(android.widget.ImageButton button, int color, int tint) {
        UzamPrefs.Theme theme = UzamPrefs.getTheme(this);
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(12 * getResources().getDisplayMetrics().density);
        button.setImageTintList(ColorStateList.valueOf(tint));
        int ripple = theme.light ? 0x33000000 : 0x55ffffff;
        button.setBackground(new RippleDrawable(ColorStateList.valueOf(ripple), shape, null));
    }

    private Button shortcutButton(String label, int color) {
        Button button = new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setSingleLine();
        button.setEllipsize(android.text.TextUtils.TruncateAt.END);
        button.setTextSize(12);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        styleButton(button, color);
        int padding = Math.round(6 * getResources().getDisplayMetrics().density);
        button.setPadding(padding, 0, padding, 0);
        return button;
    }

    private int shortcutPageCount(JSONArray saved) {
        int pageSize = SHORTCUT_ROWS * SHORTCUT_COLUMNS;
        return (BUILT_IN_COUNT + saved.length() + pageSize - 1) / pageSize;
    }

    private void showShortcuts(LinearLayout grid, Button page, JSONArray saved) {
        grid.removeAllViews();
        int pages = shortcutPageCount(saved);
        page.setText((shortcutPage + 1) + "/" + pages + " ›");
        page.setVisibility(pages > 1 ? View.VISIBLE : View.GONE);
        boolean portrait = isPortrait();
        int rows = portrait ? 6 : SHORTCUT_ROWS;
        int columns = portrait ? 4 : SHORTCUT_COLUMNS;
        float density = getResources().getDisplayMetrics().density;
        int gap = Math.round(4 * density);
        int rowHeight = Math.round((portrait ? 34 : 38) * density);
        int slot = shortcutPage * SHORTCUT_ROWS * SHORTCUT_COLUMNS;

        for (int line = 0; line < rows; line++) {
            LinearLayout row = new LinearLayout(this);
            LinearLayout.LayoutParams rowParams = new LinearLayout.LayoutParams(-1, rowHeight);
            rowParams.topMargin = Math.round(2 * density);
            if (line == rows - 1) rowParams.bottomMargin = Math.round(2 * density);
            grid.addView(row, rowParams);
            for (int column = 0; column < columns; column++, slot++) {
                int position = slot;
                int source = getPreferences(MODE_PRIVATE).getInt("shortcut_slot_" + position, position);
                int command = source < BUILT_IN_COMMANDS.length ? BUILT_IN_COMMANDS[source] : 0;
                JSONObject item = command == 0 ? saved.optJSONObject(source - BUILT_IN_COUNT) : null;
                Button button = createShortcutSlot(source, command, item);
                button.setEnabled(true);
                button.setAlpha(position == selectedShortcut ? 0.5f : 1f);
                button.setOnLongClickListener(view -> {
                    if (selectedShortcut >= 0 && selectedShortcut != position) {
                        var preferences = getPreferences(MODE_PRIVATE);
                        int first = preferences.getInt("shortcut_slot_" + selectedShortcut, selectedShortcut);
                        preferences.edit().putInt("shortcut_slot_" + selectedShortcut, source)
                                .putInt("shortcut_slot_" + position, first).apply();
                        selectedShortcut = -1;
                        android.widget.Toast.makeText(this, "Düğmelerin yerleri değişti.", android.widget.Toast.LENGTH_SHORT).show();
                    } else if (selectedShortcut == position) {
                        selectedShortcut = -1;
                    } else {
                        selectedShortcut = position;
                        android.widget.Toast.makeText(this, "Diğer düğmeye de basılı tutun.", android.widget.Toast.LENGTH_SHORT).show();
                    }
                    showShortcuts(grid, page, saved);
                    return true;
                });
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -1, 1);
                if (column > 0) params.setMarginStart(gap);
                row.addView(button, params);
            }
        }
    }

    private Button createShortcutSlot(int slot, int command, JSONObject item) {
        UzamPrefs.Theme theme = UzamPrefs.getTheme(this);
        boolean en = UzamPrefs.isEnglish(this);
        if (command != 0) {
            String label = en ? BUILT_IN_LABELS_EN[slot] : BUILT_IN_LABELS[slot];
            Button button = shortcutButton(label, theme.accent);
            button.setSingleLine(false);
            button.setMaxLines(2);
            if (isPortrait()) {
                button.setTextSize(11);
                int pad = Math.round(4 * getResources().getDisplayMetrics().density);
                button.setPadding(pad, 0, pad, 0);
            }
            button.setOnClickListener(view -> {
                if (command == SHUTDOWN_COMMAND) confirmShutdown();
                else if (command == SNIPPING_COMMAND) handleScreenshotTap();
                else if (command == 39) showBrightnessSlider();
                else if (command == 24 || command == 33)
                    send(command, UzamPrefs.isYouTubeSeekBackForwardEnabled(this) ? 1 : 0, 0);
                else if (!send(command, 0, 0) && command == 40)
                    status.setText(UzamPrefs.t(this, "Bağlantıyı almak için bilgisayara bağlanın.", "Connect to PC to get browser link."));
            });
            return button;
        }
        if (item != null && isWebUrl(item.optString("url"))) {
            Button button = shortcutButton(item.optString("name"), theme.jarvisActive);
            byte[] packet = webShortcutPacket(item.optString("url"));
            button.setOnClickListener(view -> enqueue(packet));
            return button;
        }
        Button blank = shortcutButton("", theme.cardInner);
        blank.setEnabled(false);
        blank.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return blank;
    }

    private static WeakReference<RemoteActivity> widgetHost = new WeakReference<>(null);
    private static Session shutdownSession;
    private static long shutdownDeadline;

    static String runWidgetCommand(String action) {
        if (session == null || !session.ready)
            return "Önce Uzam üzerinden bilgisayara bağlanın.";
        int command;
        switch (action) {
            case RemoteWidgetProvider.DESKTOP -> command = DESKTOP_COMMAND;
            case RemoteWidgetProvider.LOCK -> command = LOCK_COMMAND;
            case RemoteWidgetProvider.SHUTDOWN -> {
                long now = android.os.SystemClock.elapsedRealtime();
                if (shutdownSession != session || now >= shutdownDeadline) {
                    shutdownSession = session;
                    shutdownDeadline = now + 5000;
                    return "Kapatmak için 5 saniye içinde tekrar dokunun.";
                }
                command = SHUTDOWN_COMMAND;
            }
            default -> { return null; }
        }
        shutdownSession = null;
        return session.commands.offer(new byte[] {(byte) command, 0, 0}) ? null : "Komut gönderilemedi.";
    }
    private void handleScreenshotTap() {
        Session active = session;
        if (active == null || !active.ready) {
            status.setText("Ekran görüntüsü için bilgisayara bağlanın.");
            return;
        }
        screenshotTapHandler.removeCallbacks(openSnippingTool);
        if (pendingSnipSession == active) {
            pendingSnipSession = null;
            if (!active.screenshotRequested.compareAndSet(false, true)) {
                status.setText("Ekran görüntüsü zaten bekleniyor.");
            } else if (!send(CAPTURE_SCREEN_COMMAND, 0, 0)) {
                active.screenshotRequested.set(false);
                status.setText("Ekran görüntüsü isteği gönderilemedi.");
            } else {
                status.setText("Ekran görüntüsü alınıyor…");
            }
        } else {
            pendingSnipSession = active;
            screenshotTapHandler.postDelayed(openSnippingTool, ViewConfiguration.getDoubleTapTimeout());
        }
    }

    private void showReceivedLink(String url) {
        if (!isWebUrl(url)) {
            status.setText("Bağlantı alınamadı. Bilgisayarda bir web sayfasını öne getirin.");
            return;
        }
        new AlertDialog.Builder(this).setTitle("Bilgisayardan gelen bağlantı")
                .setMessage(url).setNegativeButton("Vazgeç", null)
                .setPositiveButton("Telefonda Aç", (dialog, button) -> {
                    try {
                        startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                                android.net.Uri.parse(url)).addCategory(android.content.Intent.CATEGORY_BROWSABLE));
                    } catch (android.content.ActivityNotFoundException error) {
                        status.setText("Bağlantıyı açacak tarayıcı bulunamadı.");
                    }
                }).show();
    }

    private void showBrightnessSlider() {
        var slider = new android.widget.SeekBar(this);
        slider.setMax(100);
        var label = new TextView(this);
        var panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(24 * getResources().getDisplayMetrics().density);
        panel.setPadding(padding, 0, padding, 0);
        panel.addView(label);
        panel.addView(slider);
        int previous = getPreferences(MODE_PRIVATE).getInt("brightness_target", 50);
        slider.setProgress(previous);
        label.setText("Hedef: %" + previous);
        slider.setOnSeekBarChangeListener(new android.widget.SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(android.widget.SeekBar bar, int value, boolean fromUser) {
                label.setText("Hedef: %" + value);
            }
            @Override public void onStartTrackingTouch(android.widget.SeekBar bar) {}
            @Override public void onStopTrackingTouch(android.widget.SeekBar bar) {}
        });
        new AlertDialog.Builder(this).setTitle("Ekran parlaklığı").setView(panel)
                .setNegativeButton("Vazgeç", null)
                .setPositiveButton("Uygula", (dialog, button) -> {
                    int value = slider.getProgress();
                    if (send(39, value, 0)) {
                        getPreferences(MODE_PRIVATE).edit().putInt("brightness_target", value).apply();
                    } else {
                        status.setText("Parlaklığı ayarlamak için bilgisayara bağlanın.");
                    }
                }).show();
    }

    private void confirmShutdown() {
        Session active = session;
        if (active == null || !active.ready) {
            status.setText("Bilgisayarı kapatmak için önce bağlanın.");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Bilgisayar kapatılsın mı?")
                .setMessage("Açık belgelerinizi kaydettiğinizden emin olun.")
                .setNegativeButton("Vazgeç", null)
                .setPositiveButton("Kapat", (dialog, which) -> {
                    if (session == active && send(SHUTDOWN_COMMAND, 0, 0)) {
                        status.setText("Kapatma komutu gönderildi.");
                    } else {
                        status.setText("Kapatma komutu gönderilemedi.");
                    }
                })
                .show();
    }

    private JSONArray loadShortcuts() {
        String json = getPreferences(MODE_PRIVATE).getString("web_shortcuts", "[]");
        try {
            return new JSONArray(json);
        } catch (JSONException ignored) {
            return new JSONArray();
        }
    }

    private static boolean isWebUrl(String url) {
        if (url.getBytes(StandardCharsets.UTF_8).length > MAX_URL_BYTES) return false;
        try {
            URI uri = URI.create(url);
            return uri.getHost() != null && uri.getRawUserInfo() == null
                    && ("https".equalsIgnoreCase(uri.getScheme()) || "http".equalsIgnoreCase(uri.getScheme()));
        } catch (IllegalArgumentException error) {
            return false;
        }
    }

    private static byte[] webShortcutPacket(String url) {
        return payloadPacket(14, url.getBytes(StandardCharsets.UTF_8));
    }

    private static byte[] payloadPacket(int command, byte[] payload) {
        byte[] packet = new byte[payload.length + 3];
        packet[0] = (byte) command;
        packet[1] = (byte) (payload.length >>> 8);
        packet[2] = (byte) payload.length;
        System.arraycopy(payload, 0, packet, 3, payload.length);
        return packet;
    }

    private boolean sendSmoothMove(float dx, float dy) {
        Session active = session;
        if (active == null || !active.ready) return false;
        moveCarryX += dx;
        moveCarryY += dy;
        int ix = (int) moveCarryX;
        int iy = (int) moveCarryY;
        if (ix == 0 && iy == 0) return true;
        moveCarryX -= ix;
        moveCarryY -= iy;
        return active.offerMove(ix, iy);
    }

    private boolean send(int command, float dx, float dy) {
        return enqueue(new byte[] {(byte) command, motion(dx), motion(dy)});
    }

    private static boolean enqueue(byte[] packet) {
        Session active = session;
        if (active == null || !active.ready) return false;
        return active.commands.offer(packet);
    }

    private static byte motion(float delta) {
        return (byte) Math.max(-127, Math.min(127, Math.round(delta)));
    }

    private void end(Session active, String message) {
        if (session != active) return;
        session = null;
        active.endPresentation();
        cancelPendingSnip();
        shutdownSession = null;
        RemoteWidgetProvider.refresh(this);
        if (confirmation != null) {
            confirmation.dismiss();
            confirmation = null;
        }
        active.close();
        stopService(new android.content.Intent(this, ConnectionService.class));
        connect.setText(UzamPrefs.t(this, "Bağlan", "Connect"));
        finishFileTransfer(message);
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        state.putBoolean("shortcuts_expanded", shortcutsToggle.isSelected());
        super.onSaveInstanceState(state);
    }

    private void requestFiles() {
        if (Build.VERSION.SDK_INT < 29) {
            String msg = "İndirilenler’e dosya almak için Android 10 veya üzeri gerekir.";
            status.setText(msg);
            android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        Session active = session;
        if (active == null || !active.ready) {
            String msg = UzamPrefs.t(this, "Dosya almak için bilgisayara bağlanın.", "Connect to PC to receive files.");
            status.setText(msg);
            android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show();
            return;
        }
        if (active.files == null) {
            active.files = new IncomingFiles(getApplicationContext(), active.commands);
            if (!send(IncomingFiles.START, 0, 0)) {
                active.files = null;
                String msg = UzamPrefs.t(this, "Dosya isteği gönderilemedi. Tekrar deneyin.", "Could not send file request.");
                status.setText(msg);
                android.widget.Toast.makeText(this, msg, android.widget.Toast.LENGTH_SHORT).show();
                return;
            }
        }
        showFileTransfer(active.files);
    }

    private void showFileTransfer(IncomingFiles files) {
        if (fileDialog != null && fileDialog.isShowing()) return;
        var panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        int padding = Math.round(24 * getResources().getDisplayMetrics().density);
        panel.setPadding(padding, padding / 2, padding, 0);
        fileProgressText = new TextView(this);
        panel.addView(fileProgressText);
        fileProgressBar = new android.widget.ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        fileProgressBar.setMax(100);
        panel.addView(fileProgressBar);
        fileDialog = new AlertDialog.Builder(this)
                .setTitle("Dosya aktarımı")
                .setView(panel)
                .setCancelable(false)
                .setNegativeButton("İptal", null)
                .show();
        fileDialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(view -> {
            files.cancel();
            updateFileProgress(files);
        });
        updateFileProgress(files);
    }

    private void updateFileProgress(IncomingFiles files) {
        if (fileDialog == null || !fileDialog.isShowing()) return;
        IncomingFiles.Progress current = files.progress;
        boolean cancelling = files.cancelled;
        fileProgressText.setText(cancelling ? "İptal ediliyor…" : current.label());
        fileProgressBar.setIndeterminate(current.percent() < 0 && !cancelling);
        if (current.percent() >= 0) fileProgressBar.setProgress(current.percent());
        fileDialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(!cancelling);
    }

    private void finishFileTransfer(String message) {
        if (fileDialog != null) {
            fileDialog.dismiss();
            fileDialog = null;
        }
        status.setText(message);
    }

    static boolean isSessionReady() {
        Session active = session;
        return active != null && active.ready;
    }

    static void setPresentationListener(PresentationListener listener) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post(() -> setPresentationListener(listener));
            return;
        }
        presentationListener = new WeakReference<>(listener);
        if (listener == null) return;
        Session active = session;
        boolean connected = active != null && active.ready;
        listener.onConnectionChanged(connected);
        if (connected) {
            active.latestPresentation.deliver(listener);
            active.syncPresentationWatch.run();
        }
    }

    static void clearPresentationListener(PresentationListener listener) {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post(() -> clearPresentationListener(listener));
            return;
        }
        if (presentationListener.get() == listener) {
            presentationListener.clear();
            if (session != null && session.ready) session.syncPresentationWatch.run();
        }
    }

    static boolean sendPresentationAction(int action, int param) {
        return action >= 1 && action <= 13 && param >= 0 && param <= 255
                && enqueue(new byte[] {PRESENTATION_ACTION, (byte) action, (byte) param});
    }

    static boolean sendPresentationGoto(int slide) {
        return slide > 0 && slide <= 65535
                && enqueue(new byte[] {PRESENTATION_GOTO, (byte) (slide >>> 8), (byte) slide});
    }

    static boolean sendPresentationFile(java.io.File file, String displayName,
            java.util.function.Consumer<Boolean> onComplete) {
        Session active = session;
        if (active == null || !active.ready || file == null || !file.isFile() || displayName == null) return false;
        byte[] nameBytes = displayName.getBytes(StandardCharsets.UTF_8);
        long length = file.length();
        if (nameBytes.length == 0 || nameBytes.length > 255 || length <= 0 || length > MAX_PRESENTATION_FILE_BYTES)
            return false;
        Session.PendingSlideUpload upload = new Session.PendingSlideUpload(file, nameBytes, (int) length, onComplete);
        if (!active.pendingSlideUpload.compareAndSet(null, upload)) return false;
        if (active.commands.offer(PRESENTATION_UPLOAD_SENTINEL)) return true;
        active.pendingSlideUpload.compareAndSet(upload, null);
        return false;
    }

    static boolean sendPresentationMedia(int opcode) {
        return (opcode == 12 || opcode == 11 || opcode == 27 || opcode == 28)
                && enqueue(new byte[] {(byte) opcode, 0, 0});
    }

    static boolean sendVoiceFromOverlay(String transcript, java.util.function.Consumer<String> callback) {
        Session active = session;
        if (active == null || !active.ready || transcript == null || transcript.isBlank()) return false;
        byte[] bytes = transcript.getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_URL_BYTES) return false;
        overlayVoiceCallback = callback;
        active.voicePending = true;
        active.voiceIgnoreNext = false;
        active.voiceTranscript = transcript;
        boolean queued = active.commands.offer(payloadPacket(VOICE_COMMAND, bytes));
        if (!queued) {
            active.voicePending = false;
            overlayVoiceCallback = null;
        }
        return queued;
    }

    static void cancelVoiceFromOverlay() {
        overlayVoiceCallback = null;
        Session active = session;
        if (active != null && active.ready && active.voicePending) {
            active.voicePending = false;
            active.voiceIgnoreNext = true;
            active.commands.offer(new byte[] {(byte) VOICE_CANCEL_COMMAND, 0, 0});
        }
    }

    static void clearOverlayCallback() {
        overlayVoiceCallback = null;
    }

    private void refreshVoiceButton() {
        if (voiceButton == null) return;
        UzamPrefs.Theme theme = UzamPrefs.getTheme(this);
        Session active = session;
        boolean busy = (voiceInput != null && voiceInput.isListening())
                || (active != null && active.voicePending);
        GradientDrawable background;
        if (busy) {
            background = new GradientDrawable();
            background.setColor(0xffc62828);
            background.setStroke(Math.round(getResources().getDisplayMetrics().density), 0xffff8a80);
            voiceButton.setImageTintList(ColorStateList.valueOf(0xffffffff));
        } else {
            background = touchpadBackground();
            voiceButton.setImageTintList(ColorStateList.valueOf(theme.iconTint));
        }
        background.setShape(GradientDrawable.OVAL);
        int ripple = theme.light ? 0x33000000 : 0x55ffffff;
        voiceButton.setBackground(new RippleDrawable(
                ColorStateList.valueOf(ripple), background, null));
        voiceButton.setContentDescription(busy
                ? UzamPrefs.t(this, "Sesli komutu durdur", "Stop voice command")
                : UzamPrefs.t(this, "Sesli komut", "Voice command"));
    }

    private void refreshJarvisButton() {
        if (jarvisButton == null) return;
        UzamPrefs.Theme theme = UzamPrefs.getTheme(this);
        styleButton(jarvisButton, jarvisEnabled ? theme.jarvisActive : theme.button);
        jarvisButton.setText("Jarvis");
    }

    private void toggleJarvisMode() {
        if (jarvisEnabled) {
            jarvisEnabled = false;
            getPreferences(MODE_PRIVATE).edit().putBoolean("jarvis_enabled", false).apply();
            if (jarvisWakeWord != null) jarvisWakeWord.stop();
            refreshJarvisButton();
            status.setText("Jarvis sesli uyandırma kapatıldı.");
            return;
        }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {android.Manifest.permission.RECORD_AUDIO}, JARVIS_PERMISSION_REQUEST);
            return;
        }
        jarvisEnabled = true;
        getPreferences(MODE_PRIVATE).edit().putBoolean("jarvis_enabled", true).apply();
        refreshJarvisButton();
        if (jarvisWakeWord != null) {
            if (voiceInput != null && voiceInput.isListening()) jarvisWakeWord.pause();
            else jarvisWakeWord.start();
        }
    }

    private void syncJarvisMicState() {
        if (jarvisWakeWord == null || !jarvisEnabled) return;
        Session active = session;
        boolean busy = (voiceInput != null && voiceInput.isListening())
                || (active != null && active.voicePending);
        if (busy) jarvisWakeWord.pause();
        else if (hasWindowFocus()) jarvisWakeWord.resume();
    }

    private void onJarvisWake() {
        Session active = session;
        boolean en = UzamPrefs.isEnglish(this);
        if (active == null || !active.ready) {
            status.setText(en
                    ? "Jarvis woke up · Connect to PC first."
                    : "Jarvis uyandı · Komut için önce bilgisayara bağlanın.");
            if (jarvisWakeWord != null && jarvisEnabled) jarvisWakeWord.resume();
            return;
        }
        if (voiceInput != null && !voiceInput.isListening() && !active.voicePending) {
            status.setText(en ? "Jarvis: Yes sir…" : "Jarvis: Evet efendim…");
            if (jarvisSpeaker != null) {
                jarvisSpeaker.speakGreeting(this::startVoiceCommand);
            } else {
                startVoiceCommand();
            }
        }
    }

    private void handleJarvisIntent(android.content.Intent intent) {
        if (intent == null || !intent.getBooleanExtra(EXTRA_TRIGGER_JARVIS, false)) return;
        intent.removeExtra(EXTRA_TRIGGER_JARVIS);
        if (!UzamPrefs.isJarvisFeatureEnabled(this)) {
            status.setText(UzamPrefs.t(this, "Jarvis ayarlardan kapalı.", "Jarvis is disabled in Settings."));
            return;
        }
        Session active = session;
        if (active != null && active.ready) {
            voiceHandler.post(this::startVoiceCommand);
            return;
        }
        String savedTransport = getPreferences(MODE_PRIVATE).getString("last_transport", "Wi-Fi");
        String savedHost = "USB".equals(savedTransport)
                ? "127.0.0.1"
                : getPreferences(MODE_PRIVATE).getString("last_host", "");
        if (!savedHost.isBlank() && session == null) {
            pendingJarvisTrigger = true;
            startConnection(savedHost, savedTransport);
            status.setText("Jarvis · Bilgisayara bağlanıyor…");
        } else {
            status.setText("Jarvis hazır · Önce bilgisayara bağlanın.");
        }
    }

    private void showJarvisPowerButtonGuide() {
        new AlertDialog.Builder(this)
                .setTitle("Jarvis & Güç Tuşu Çift Tıklama")
                .setMessage("• Uygulama açıkken 'Jarvis' düğmesini aktif edip \"Jarvis\" diyerek sesli komutu başlatabilirsiniz (tamamen çevrimdışı).\n\n"
                        + "• Destekleyen telefonlarda (Samsung Yan Tuş, Xiaomi, OnePlus vb.) güç tuşuna çift basarak Jarvis'i uyandırmak için:\n"
                        + "  1. Telefon Ayarları → Yan Tuş / Güç Tuşu Çift Basma (veya Dijital Asistan) bölümünü açın.\n"
                        + "  2. Uygulama olarak \"Uzam Jarvis\" seçeneğini atayın.")
                .setNegativeButton("Kapat", null)
                .setPositiveButton("Asistan Ayarlarını Aç", (dialog, which) -> {
                    try {
                        startActivity(new android.content.Intent(android.provider.Settings.ACTION_VOICE_INPUT_SETTINGS));
                    } catch (RuntimeException error) {
                        try {
                            startActivity(new android.content.Intent(android.provider.Settings.ACTION_SETTINGS));
                        } catch (RuntimeException ignored) {}
                    }
                })
                .show();
    }

    private void cancelPendingVoice(Session active, String message) {
        if (voiceTimeout != null) {
            voiceHandler.removeCallbacks(voiceTimeout);
            voiceTimeout = null;
        }
        if (voiceDialog != null) {
            voiceDialog.dismiss();
            voiceDialog = null;
        }
        if (active != null) {
            boolean wasPending = active.voicePending;
            active.voicePending = false;
            active.voiceIgnoreNext = true;
            if (wasPending && session == active && active.ready) {
                send(VOICE_CANCEL_COMMAND, 0, 0);
            }
        }
        refreshVoiceButton();
        syncJarvisMicState();
        if (message != null) status.setText(message);
    }

    private void startVoiceCommand() {
        Session active = session;
        if (voiceInput.isListening()) {
            voiceInput.cancel();
            status.setText("Dinleme durduruldu.");
            return;
        }
        if (active != null && active.voicePending) {
            cancelPendingVoice(active, "Sesli komut durduruldu.");
            return;
        }
        if (voiceDialog != null) {
            voiceDialog.dismiss();
            voiceDialog = null;
        }
        if (active == null || !active.ready) {
            status.setText("Sesli komut için bilgisayara bağlanın.");
            return;
        }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {android.Manifest.permission.RECORD_AUDIO}, VOICE_PERMISSION_REQUEST);
            return;
        }
        if (jarvisWakeWord != null) jarvisWakeWord.pause();
        voiceInput.listen(status::setText, transcript -> sendVoiceText(active, transcript));
    }

    private void sendVoiceText(Session active, String transcript) {
        byte[] bytes = transcript.getBytes(StandardCharsets.UTF_8);
        if (transcript.isBlank() || bytes.length > MAX_URL_BYTES) {
            status.setText("Komut boş veya çok uzun.");
        } else if (session != active || active == null || !active.ready) {
            status.setText("Sesli komut için bilgisayara bağlanın.");
        } else if (active.voicePending) {
            cancelPendingVoice(active, "Önceki sesli komut durduruldu.");
        } else if (enqueue(payloadPacket(VOICE_COMMAND, bytes))) {
            active.voicePending = true;
            active.voiceIgnoreNext = false;
            active.voiceTranscript = transcript;
            if (voiceTimeout != null) voiceHandler.removeCallbacks(voiceTimeout);
            voiceTimeout = () -> {
                if (session != active || !active.voicePending) return;
                cancelPendingVoice(active, "Sesli komut yanıt vermedi, durduruldu.");
            };
            voiceHandler.postDelayed(voiceTimeout, VOICE_RESPONSE_TIMEOUT_MS);
            refreshVoiceButton();
            status.setText("Windows sesli komutu işliyor… (durdurmak için dokunun)");
        } else {
            status.setText("Sesli komut gönderilemedi. Tekrar deneyin.");
        }
    }

    private void showVoiceResult(Session active, String result) {
        if (voiceTimeout != null) {
            voiceHandler.removeCallbacks(voiceTimeout);
            voiceTimeout = null;
        }
        if (active.voiceIgnoreNext) {
            active.voiceIgnoreNext = false;
            refreshVoiceButton();
            return;
        }
        refreshVoiceButton();
        syncJarvisMicState();
        status.setText(result);
        if (!"Komut anlaşılamadı.".equals(result) || !hasWindowFocus()) return;
        if (voiceDialog != null) {
            voiceDialog.dismiss();
            voiceDialog = null;
        }
        var transcript = new EditText(this);
        transcript.setSingleLine(true);
        transcript.setText(active.voiceTranscript);
        transcript.setSelectAllOnFocus(true);
        voiceDialog = new AlertDialog.Builder(this)
                .setTitle("Model komutu anlayamadı")
                .setMessage("Telefonun duyduğu metni düzeltebilir veya durdurabilirsiniz.")
                .setView(transcript)
                .setCancelable(true)
                .setNegativeButton("Durdur", null)
                .setPositiveButton("Tekrar gönder", (dialog, button) ->
                        sendVoiceText(active, transcript.getText().toString().trim()))
                .show();
        voiceDialog.setOnDismissListener(dialog -> {
            if (voiceDialog == dialog) voiceDialog = null;
        });
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == VOICE_PERMISSION_REQUEST) {
            if (results.length > 0 && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED)
                startVoiceCommand();
            else
                status.setText("Sesli komut için mikrofon izni gerekiyor.");
        } else if (requestCode == JARVIS_PERMISSION_REQUEST) {
            if (results.length > 0 && results[0] == android.content.pm.PackageManager.PERMISSION_GRANTED)
                toggleJarvisMode();
            else
                status.setText("Jarvis sesli uyandırma için mikrofon izni gerekiyor.");
        }
    }

    private void cancelPendingSnip() {
        screenshotTapHandler.removeCallbacks(openSnippingTool);
        pendingSnipSession = null;
    }

    @Override protected void onStart() {
        super.onStart();
        if (jarvisEnabled && UzamPrefs.isJarvisFeatureEnabled(this) && jarvisWakeWord != null
                && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO)
                == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            if (!jarvisWakeWord.isEnabled()) jarvisWakeWord.start();
            else jarvisWakeWord.resume();
        }
    }

    @Override protected void onPause() {
        releaseDrag();
        doubleTapPending = false;
        moveCarryX = 0f;
        moveCarryY = 0f;
        super.onPause();
    }

    @Override protected void onStop() {
        cancelPendingSnip();
        if (voiceInput != null) voiceInput.cancel();
        if (jarvisWakeWord != null) jarvisWakeWord.pause();
        super.onStop();
    }

    @Override protected void onDestroy() {
        if (jarvisSpeaker != null) {
            jarvisSpeaker.release();
            jarvisSpeaker = null;
        }
        if (jarvisWakeWord != null) {
            jarvisWakeWord.release();
            jarvisWakeWord = null;
        }
        if (voiceTimeout != null) {
            voiceHandler.removeCallbacks(voiceTimeout);
            voiceTimeout = null;
        }
        if (voiceDialog != null) {
            voiceDialog.dismiss();
            voiceDialog = null;
        }
        if (fileDialog != null) fileDialog.dismiss();
        if (widgetHost.get() == this) widgetHost.clear();
        if (session != null && !session.ready && widgetHost.get() == null) end(session, "");
        super.onDestroy();
    }

    private static final class Session implements Runnable {
        private final android.content.Context context;
        final String host;
        final String transport;
        final ArrayBlockingQueue<byte[]> commands = new ArrayBlockingQueue<>(256);
        final ArrayBlockingQueue<Boolean> decision = new ArrayBlockingQueue<>(1);
        private final Object moveLock = new Object();
        private int queuedMoveX;
        private int queuedMoveY;
        private boolean moveScheduled;

        boolean offerMove(int dx, int dy) {
            boolean enqueueSentinel;
            synchronized (moveLock) {
                queuedMoveX = Math.max(-4096, Math.min(4096, queuedMoveX + dx));
                queuedMoveY = Math.max(-4096, Math.min(4096, queuedMoveY + dy));
                enqueueSentinel = !moveScheduled;
                if (enqueueSentinel) moveScheduled = true;
            }
            if (enqueueSentinel && !commands.offer(MOVE_SENTINEL)) {
                synchronized (moveLock) { moveScheduled = false; }
                return false;
            }
            return true;
        }

        private void flushCoalescedMove(java.io.OutputStream output) throws IOException {
            int dx, dy;
            synchronized (moveLock) {
                dx = queuedMoveX;
                dy = queuedMoveY;
                queuedMoveX = 0;
                queuedMoveY = 0;
                moveScheduled = false;
            }
            if (dx == 0 && dy == 0) return;
            // Pack large flicks into 3-byte move packets and send in a single TLS write.
            int steps = Math.max((Math.abs(dx) + 126) / 127, (Math.abs(dy) + 126) / 127);
            byte[] batch = new byte[steps * 3];
            int pos = 0;
            while (dx != 0 || dy != 0) {
                int stepX = Math.max(-127, Math.min(127, dx));
                int stepY = Math.max(-127, Math.min(127, dy));
                batch[pos++] = 1;
                batch[pos++] = (byte) stepX;
                batch[pos++] = (byte) stepY;
                dx -= stepX;
                dy -= stepY;
            }
            output.write(batch, 0, pos);
        }
        final java.util.concurrent.atomic.AtomicBoolean screenshotRequested =
                new java.util.concurrent.atomic.AtomicBoolean();
        volatile IncomingFiles files;
        boolean voicePending;
        boolean voiceIgnoreNext;
        String voiceTranscript;
        volatile boolean ready;
        private volatile boolean closed;
        private volatile SSLSocket socket;
        private volatile Thread worker;
        private volatile PresentationFrames latestPresentation = PresentationFrames.EMPTY;
        private boolean presentationUpdatePending;
        final java.util.concurrent.atomic.AtomicReference<PendingSlideUpload> pendingSlideUpload =
                new java.util.concurrent.atomic.AtomicReference<>();

        static final class PendingSlideUpload {
            final java.io.File file;
            final byte[] nameBytes;
            final int size;
            final java.util.function.Consumer<Boolean> onComplete;

            PendingSlideUpload(java.io.File file, byte[] nameBytes, int size,
                    java.util.function.Consumer<Boolean> onComplete) {
                this.file = file;
                this.nameBytes = nameBytes;
                this.size = size;
                this.onComplete = onComplete;
            }
        }
        // Retry lifecycle commands if rapid input temporarily fills the writer queue.
        private final Runnable syncPresentationWatch = new Runnable() {
            @Override public void run() {
                main.removeCallbacks(this);
                if (session != Session.this || !ready) return;
                int action = presentationListener.get() != null ? 9 : 10;
                if (!sendPresentationAction(action, 0)) main.postDelayed(this, 50);
            }
        };

        Session(android.content.Context context, String host, String transport) {
            this.context = context;
            this.host = host;
            this.transport = transport;
        }

        void close() {
            closed = true;
            Thread thread = worker;
            if (thread != null) thread.interrupt();
            SSLSocket connection = socket;
            if (connection != null) {
                try { connection.close(); } catch (IOException ignored) {}
            }
        }

        // The reader is the sole producer. Coalesce UI work so a busy main thread
        // cannot accumulate a queue of decoded slide bitmaps.
        private synchronized void updatePresentation(PresentationFrames frames) {
            if (closed || latestPresentation == frames) return;
            latestPresentation = frames;
            if (presentationUpdatePending) return;
            presentationUpdatePending = true;
            main.post(() -> {
                synchronized (this) { presentationUpdatePending = false; }
                PresentationListener listener = presentationListener.get();
                if (session == this && listener != null) latestPresentation.deliver(listener);
            });
        }

        private synchronized void endPresentation() {
            ready = false;
            closed = true;
            latestPresentation = PresentationFrames.EMPTY;
            main.removeCallbacks(syncPresentationWatch);
            PresentationListener listener = presentationListener.get();
            if (listener != null) {
                listener.onConnectionChanged(false);
            }
        }

        private void receiveScreenshot(java.io.DataInputStream input) throws IOException {
            int length = input.readInt();
            if (length < 0 || length > MAX_SCREENSHOT_BYTES || !screenshotRequested.get())
                throw new IOException("Geçersiz ekran görüntüsü yanıtı.");
            String message = "Windows ekran görüntüsü alamadı.";
            try {
                if (length > 0) {
                    byte[] jpeg = new byte[length];
                    input.readFully(jpeg);
                    message = ScreenshotStorage.save(context, jpeg);
                }
            } finally {
                screenshotRequested.set(false);
            }
            String result = message;
            main.post(() -> {
                RemoteActivity activity = widgetHost.get();
                if (session == this && activity != null) activity.status.setText(result);
            });
        }

        @Override public void run() {
            worker = Thread.currentThread();
            String result = "Bağlantı sona erdi.";
            try {
                SSLContext tlsContext = SSLContext.getInstance("TLS");
                // The provisional certificate is verified by comparing its fingerprint on both screens.
                tlsContext.init(null, new TrustManager[] {new X509TrustManager() {
                    @Override public X509Certificate[] getAcceptedIssuers() { return new X509Certificate[0]; }
                    @Override public void checkClientTrusted(X509Certificate[] chain, String type) {
                        throw new UnsupportedOperationException();
                    }
                    @Override public void checkServerTrusted(X509Certificate[] chain, String type)
                            throws java.security.cert.CertificateException {
                        if (chain == null || chain.length != 1) {
                            throw new java.security.cert.CertificateException("Beklenmeyen sertifika zinciri.");
                        }
                        chain[0].checkValidity();
                    }
                }}, null);
                try (SSLSocket connection = (SSLSocket) tlsContext.getSocketFactory().createSocket()) {
                    socket = connection;
                    if (closed) return;
                    connection.connect(new InetSocketAddress(host, 47832), 5000);
                    connection.setSoTimeout(60000);
                    connection.setTcpNoDelay(true);
                    connection.setKeepAlive(true);
                    connection.startHandshake();
                    byte[] digest = MessageDigest.getInstance("SHA-256")
                            .digest(connection.getSession().getPeerCertificates()[0].getEncoded());
                    StringBuilder code = new StringBuilder();
                    for (int index = 0; index < 12; index++) {
                        code.append(String.format(Locale.ROOT, "%02X", digest[index] & 255));
                    }
                    var output = connection.getOutputStream();
                    output.write(SHORTCUT_PROTOCOL);
                    int version;
                    try {
                        version = connection.getInputStream().read();
                    } catch (javax.net.ssl.SSLException error) {
                        result = "Sürüm doğrulanamadı. Windows’ta güncel Uzam uygulamasını açın.";
                        return;
                    }
                    if (version != SHORTCUT_PROTOCOL) {
                        result = "Windows sürümü eski. Bilgisayarda güncel Uzam uygulamasını açın.";
                        return;
                    }
                    main.post(() -> {
                        RemoteActivity activity = widgetHost.get();
                        if (session != this || activity == null) { decision.offer(false); return; }
                        activity.confirmation = new AlertDialog.Builder(activity)
                                .setTitle("Eşleştirme kodu")
                                .setMessage(code + "\n\nWindows ekranındaki kodla karşılaştırın.")
                                .setPositiveButton("Kod aynı", (dialog, which) -> decision.offer(true))
                                .setNegativeButton("İptal", (dialog, which) -> decision.offer(false))
                                .setOnCancelListener(dialog -> decision.offer(false))
                                .show();
                    });
                    if (!Boolean.TRUE.equals(decision.poll(60, java.util.concurrent.TimeUnit.SECONDS))
                            || connection.getInputStream().read() != 1) {
                        result = "Eşleştirme tamamlanmadı.";
                        return;
                    }
                    main.post(() -> {
                        if (session == this) {
                            ready = true;
                            PresentationListener listener = presentationListener.get();
                            if (listener != null) {
                                listener.onConnectionChanged(true);
                                syncPresentationWatch.run();
                            }
                            RemoteActivity activity = widgetHost.get();
                            if (activity != null) {
                                activity.status.setText("Bağlı · " + transport);
                                if (activity.pendingJarvisTrigger) {
                                    activity.pendingJarvisTrigger = false;
                                    activity.startVoiceCommand();
                                }
                            }
                            RemoteWidgetProvider.refresh(context);
                        }
                    });
                    connection.setSoTimeout(0);
                    Thread reader = new Thread(() -> {
                        try {
                            var input = new java.io.DataInputStream(connection.getInputStream());
                            int response;
                            while ((response = input.read()) != -1) {
                                if (response == PRESENTATION_ACTION) {
                                    updatePresentation(latestPresentation.readState(input));
                                    continue;
                                }
                                if (response == PRESENTATION_GOTO) {
                                    updatePresentation(latestPresentation.readPreview(input));
                                    continue;
                                }
                                if (response == CAPTURE_SCREEN_COMMAND) {
                                    receiveScreenshot(input);
                                    continue;
                                }
                                if (response == IncomingFiles.START) {
                                    IncomingFiles transfer = files;
                                    if (transfer == null) throw new IOException("Beklenmeyen dosya yanıtı.");
                                    String transferResult = transfer.receive(input);
                                    if (transferResult == null && !transfer.shouldRefresh()) continue;
                                    main.post(() -> {
                                        if (session != this || files != transfer) return;
                                        RemoteActivity activity = widgetHost.get();
                                        if (transferResult != null) {
                                            files = null;
                                            if (activity != null) {
                                                activity.finishFileTransfer(transferResult);
                                                android.widget.Toast.makeText(activity, transferResult, android.widget.Toast.LENGTH_LONG).show();
                                            }
                                        } else if (activity != null) {
                                            activity.updateFileProgress(transfer);
                                        }
                                    });
                                    continue;
                                }
                                if (response != 40 && response != VOICE_COMMAND) throw new IOException("Bilinmeyen Windows yanıtı.");
                                int size = input.readUnsignedShort();
                                if (size > MAX_URL_BYTES) throw new IOException("Bağlantı adresi çok uzun.");
                                byte[] payload = new byte[size];
                                input.readFully(payload);
                                String text = new String(payload, StandardCharsets.UTF_8);
                                boolean voiceResult = response == VOICE_COMMAND;
                                main.post(() -> {
                                    RemoteActivity activity = widgetHost.get();
                                    if (session != this) return;
                                    if (voiceResult) {
                                        if (!voicePending) return;
                                        voicePending = false;
                                        var overlayCb = overlayVoiceCallback;
                                        if (overlayCb != null) {
                                            overlayVoiceCallback = null;
                                            overlayCb.accept(text);
                                            if (activity != null) activity.status.setText(text);
                                        } else if (activity != null) {
                                            activity.showVoiceResult(this, text);
                                        }
                                    } else if (activity != null) {
                                        activity.showReceivedLink(text);
                                    }
                                });
                            }
                        }
                        catch (IOException ignored) {}
                        finally {
                            worker.interrupt();
                            if (files != null) files.discardPartial();
                        }
                    }, "nexora-disconnect");
                    reader.start();
                    while (!closed) {
                        byte[] packet = commands.take();
                        if (packet == MOVE_SENTINEL) {
                            flushCoalescedMove(output);
                            continue;
                        }
                        if (packet == PRESENTATION_UPLOAD_SENTINEL) {
                            PendingSlideUpload upload = pendingSlideUpload.getAndSet(null);
                            if (upload != null) {
                                boolean ok = false;
                                try (var stream = new java.io.FileInputStream(upload.file)) {
                                    long actualSize = upload.file.length();
                                    if (actualSize != upload.size) throw new IOException("Sunum dosyası değişti.");
                                    byte[] header = new byte[3 + 2 + upload.nameBytes.length + 4];
                                    header[0] = PRESENTATION_UPLOAD_FILE;
                                    header[1] = 1;
                                    header[2] = 0;
                                    header[3] = (byte) (upload.nameBytes.length >>> 8);
                                    header[4] = (byte) upload.nameBytes.length;
                                    System.arraycopy(upload.nameBytes, 0, header, 5, upload.nameBytes.length);
                                    int sizePos = 5 + upload.nameBytes.length;
                                    header[sizePos] = (byte) (upload.size >>> 24);
                                    header[sizePos + 1] = (byte) (upload.size >>> 16);
                                    header[sizePos + 2] = (byte) (upload.size >>> 8);
                                    header[sizePos + 3] = (byte) upload.size;
                                    output.write(header);
                                    byte[] chunk = new byte[65536];
                                    int remaining = upload.size;
                                    while (remaining > 0) {
                                        int count = stream.read(chunk, 0, Math.min(chunk.length, remaining));
                                        if (count <= 0) throw new IOException("Sunum dosyası okunamadı.");
                                        output.write(chunk, 0, count);
                                        remaining -= count;
                                    }
                                    output.flush();
                                    ok = true;
                                } finally {
                                    boolean finished = ok;
                                    if (upload.onComplete != null) main.post(() -> upload.onComplete.accept(finished));
                                }
                            }
                            continue;
                        }
                        output.write(packet);
                    }
                }
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            } catch (Exception error) {
                result = "USB".equals(transport) && error instanceof java.net.ConnectException
                        ? "USB bağlantısı kurulamadı. Windows’ta USB’yi hazırla ve Dinlemeyi başlat’a basın."
                        : "Bağlantı hatası · " + error.getMessage();
            } finally {
                PendingSlideUpload cancelledUpload = pendingSlideUpload.getAndSet(null);
                if (cancelledUpload != null && cancelledUpload.onComplete != null) {
                    main.post(() -> cancelledUpload.onComplete.accept(false));
                }
                String message = result;
                main.post(() -> {
                    if (session != this) return;
                    RemoteActivity activity = widgetHost.get();
                    if (activity != null) {
                        activity.end(this, message);
                    } else {
                        session = null;
                        endPresentation();
                        context.stopService(new android.content.Intent(context, ConnectionService.class));
                        RemoteWidgetProvider.refresh(context);
                    }
                });
            }
        }
    }
}
