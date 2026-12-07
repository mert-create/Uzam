package com.nexora.remote;

import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.pdf.PdfRenderer;
import android.os.Build;
import android.os.ParcelFileDescriptor;
import android.text.TextUtils;
import android.util.Xml;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.xmlpull.v1.XmlPullParser;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

final class SpeakerNotesViewer {
    static final Set<String> SUPPORTED_EXTENSIONS = new HashSet<>(Arrays.asList(
            ".pdf", ".docx", ".txt", ".md", ".csv", ".log", ".png", ".jpg", ".jpeg", ".webp"));
    private static final int MATCH = LinearLayout.LayoutParams.MATCH_PARENT;
    private static final int WRAP = LinearLayout.LayoutParams.WRAP_CONTENT;
    private static final int MAX_TEXT_BYTES = 2 * 1024 * 1024;
    private static final int MAX_PDF_PAGES = 60;

    private final PresentationActivity owner;
    private Dialog activeDialog;
    private View connDot;
    private TextView activeTextView;
    private final ArrayList<Bitmap> renderedBitmaps = new ArrayList<>();
    private final ArrayList<ImageView> renderedViews = new ArrayList<>();
    private volatile boolean dismissed;
    private int fontSize;

    SpeakerNotesViewer(PresentationActivity owner) {
        this.owner = owner;
        fontSize = Math.max(13, Math.min(30, owner.getPreferences(PresentationActivity.MODE_PRIVATE)
                .getInt("notes_viewer_font", 17)));
    }

    boolean isShowing() {
        return activeDialog != null && activeDialog.isShowing();
    }

    void updateConnection(boolean connected) {
        if (connDot == null) return;
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(connected ? 0xff22c55e : 0xffef4444);
        circle.setStroke(owner.dp(1), connected ? 0xff15803d : 0xffb91c1c);
        connDot.setBackground(circle);
    }

    void open(File file, String displayName, UzamPrefs.Theme theme, boolean connected, boolean keepAwake) {
        close();
        if (file == null || !file.isFile()) {
            Toast.makeText(owner, owner.t("Not dosyası bulunamadı", "Notes file not found"), Toast.LENGTH_SHORT).show();
            return;
        }
        String ext = extractExtension(displayName);
        if (TextUtils.isEmpty(ext)) ext = extractExtension(file.getName());
        if (!SUPPORTED_EXTENSIONS.contains(ext)) {
            Toast.makeText(owner, owner.t("Desteklenmeyen dosya türü (.pdf, .docx, .txt, görsel)",
                    "Unsupported file type (.pdf, .docx, .txt, image)"), Toast.LENGTH_LONG).show();
            return;
        }

        dismissed = false;
        boolean isTextLike = ".txt".equals(ext) || ".md".equals(ext) || ".csv".equals(ext)
                || ".log".equals(ext) || ".docx".equals(ext);
        boolean isPdf = ".pdf".equals(ext);

        Dialog dialog = new Dialog(owner, theme.light
                ? android.R.style.Theme_Material_Light_NoActionBar
                : android.R.style.Theme_Material_NoActionBar) {
            @Override public boolean dispatchKeyEvent(KeyEvent event) {
                if (owner.handleVolumeKey(event)) return true;
                return super.dispatchKeyEvent(event);
            }
        };

        LinearLayout root = new LinearLayout(owner);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(theme.bg);

        // Top bar inside full-screen notes viewer
        LinearLayout topBar = new LinearLayout(owner);
        topBar.setOrientation(LinearLayout.HORIZONTAL);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(owner.dp(8), owner.dp(6), owner.dp(8), owner.dp(6));
        topBar.setBackgroundColor(theme.card);

        Button closeBtn = makeBarButton(owner.t("← Kapat", "← Close"), theme);
        closeBtn.setOnClickListener(v -> dialog.dismiss());
        topBar.addView(closeBtn, new LinearLayout.LayoutParams(WRAP, owner.dp(36)));

        connDot = new View(owner);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(owner.dp(10), owner.dp(10));
        dotLp.setMarginStart(owner.dp(8));
        topBar.addView(connDot, dotLp);
        updateConnection(connected);

        TextView titleView = new TextView(owner);
        titleView.setText(TextUtils.isEmpty(displayName) ? file.getName() : displayName);
        titleView.setTextColor(theme.text);
        titleView.setTextSize(14);
        titleView.setTypeface(null, Typeface.BOLD);
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        titleView.setPadding(owner.dp(8), 0, owner.dp(6), 0);
        topBar.addView(titleView, new LinearLayout.LayoutParams(0, WRAP, 1));

        if (isTextLike) {
            Button smaller = makeBarButton("A−", theme);
            Button larger = makeBarButton("A+", theme);
            smaller.setOnClickListener(v -> adjustFontSize(-2));
            larger.setOnClickListener(v -> adjustFontSize(2));
            topBar.addView(smaller, new LinearLayout.LayoutParams(owner.dp(40), owner.dp(36)));
            LinearLayout.LayoutParams plusLp = new LinearLayout.LayoutParams(owner.dp(40), owner.dp(36));
            plusLp.setMarginStart(owner.dp(4));
            topBar.addView(larger, plusLp);
        }

        root.addView(topBar, new LinearLayout.LayoutParams(MATCH, WRAP));

        FrameLayout contentHost = new FrameLayout(owner);
        TextView loading = owner.label(owner.t("Yükleniyor…", "Loading…"), 15, false);
        loading.setTextColor(theme.subText);
        loading.setGravity(Gravity.CENTER);
        contentHost.addView(loading, new FrameLayout.LayoutParams(MATCH, MATCH));
        root.addView(contentHost, new LinearLayout.LayoutParams(MATCH, 0, 1));

        dialog.setContentView(root);
        dialog.setOnDismissListener(d -> cleanupAfterDismiss(dialog));
        activeDialog = dialog;

        Window window = dialog.getWindow();
        if (window != null) {
            window.setLayout(MATCH, MATCH);
            if (keepAwake) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            if (Build.VERSION.SDK_INT >= 30) {
                window.setDecorFitsSystemWindows(false);
                window.setStatusBarColor(Color.TRANSPARENT);
                window.setNavigationBarColor(Color.TRANSPARENT);
                window.getDecorView().setSystemUiVisibility(theme.light
                        ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0);
                root.setOnApplyWindowInsetsListener((view, insets) -> {
                    var safe = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                    view.setPadding(safe.left, safe.top, safe.right, safe.bottom);
                    return insets;
                });
            }
        }
        dialog.show();

        final String finalExt = ext;
        if (isPdf) {
            loadPdfAsync(file, contentHost, theme);
        } else if (isTextLike) {
            loadTextAsync(file, ".docx".equals(finalExt), contentHost, theme);
        } else {
            loadImageAsync(file, contentHost, theme);
        }
    }

    private void loadPdfAsync(File file, FrameLayout host, UzamPrefs.Theme theme) {
        int screenWidth = Math.max(480, Math.min(1440, owner.getResources().getDisplayMetrics().widthPixels));
        new Thread(() -> {
            ArrayList<Bitmap> pages = new ArrayList<>();
            int totalCount = 0;
            String errorMsg = null;
            try (ParcelFileDescriptor pfd = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
                 PdfRenderer renderer = new PdfRenderer(pfd)) {
                totalCount = renderer.getPageCount();
                int count = Math.min(totalCount, MAX_PDF_PAGES);
                for (int i = 0; i < count; i++) {
                    if (dismissed) break;
                    try (PdfRenderer.Page page = renderer.openPage(i)) {
                        int pw = Math.max(1, page.getWidth());
                        int ph = Math.max(1, page.getHeight());
                        int targetW = screenWidth;
                        int targetH = Math.max(1, Math.round((float) ph * targetW / pw));
                        Bitmap bmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888);
                        Canvas canvas = new Canvas(bmp);
                        canvas.drawColor(Color.WHITE);
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                        pages.add(bmp);
                    }
                }
            } catch (Exception err) {
                errorMsg = owner.t("PDF açılamadı.", "Could not open PDF.");
            }
            int finalTotal = totalCount;
            String finalError = errorMsg;
            owner.runOnUiThread(() -> {
                if (dismissed || activeDialog == null) {
                    for (Bitmap b : pages) b.recycle();
                    return;
                }
                host.removeAllViews();
                if (finalError != null || pages.isEmpty()) {
                    for (Bitmap b : pages) b.recycle();
                    TextView err = owner.label(finalError != null ? finalError : owner.t("PDF boş.", "Empty PDF."), 15, false);
                    err.setGravity(Gravity.CENTER);
                    host.addView(err, new FrameLayout.LayoutParams(MATCH, MATCH));
                    return;
                }
                ScrollView scroll = new ScrollView(owner);
                LinearLayout list = new LinearLayout(owner);
                list.setOrientation(LinearLayout.VERTICAL);
                list.setPadding(owner.dp(6), owner.dp(6), owner.dp(6), owner.dp(12));
                for (int i = 0; i < pages.size(); i++) {
                    Bitmap bmp = pages.get(i);
                    renderedBitmaps.add(bmp);
                    ImageView iv = new ImageView(owner);
                    iv.setAdjustViewBounds(true);
                    iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                    iv.setImageBitmap(bmp);
                    renderedViews.add(iv);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(MATCH, WRAP);
                    if (i > 0) lp.topMargin = owner.dp(8);
                    list.addView(iv, lp);

                    TextView pageLabel = new TextView(owner);
                    pageLabel.setText((i + 1) + " / " + finalTotal);
                    pageLabel.setTextColor(theme.subText);
                    pageLabel.setTextSize(11);
                    pageLabel.setGravity(Gravity.CENTER);
                    pageLabel.setPadding(0, owner.dp(2), 0, owner.dp(4));
                    list.addView(pageLabel, new LinearLayout.LayoutParams(MATCH, WRAP));
                }
                if (finalTotal > pages.size()) {
                    TextView note = owner.label(owner.t("İlk " + pages.size() + " sayfa gösteriliyor.",
                            "Showing first " + pages.size() + " pages."), 12, false);
                    note.setTextColor(theme.subText);
                    note.setGravity(Gravity.CENTER);
                    list.addView(note, new LinearLayout.LayoutParams(MATCH, WRAP));
                }
                scroll.addView(list, new FrameLayout.LayoutParams(MATCH, WRAP));
                host.addView(scroll, new FrameLayout.LayoutParams(MATCH, MATCH));
            });
        }, "uzam-notes-pdf").start();
    }

    private void loadTextAsync(File file, boolean isDocx, FrameLayout host, UzamPrefs.Theme theme) {
        new Thread(() -> {
            String content;
            try {
                content = isDocx ? readDocxText(file) : readPlainText(file);
            } catch (Exception err) {
                content = null;
            }
            String finalContent = content;
            owner.runOnUiThread(() -> {
                if (dismissed || activeDialog == null) return;
                host.removeAllViews();
                if (finalContent == null) {
                    TextView err = owner.label(owner.t("Belge okunamadı.", "Could not read document."), 15, false);
                    err.setGravity(Gravity.CENTER);
                    host.addView(err, new FrameLayout.LayoutParams(MATCH, MATCH));
                    return;
                }
                ScrollView scroll = new ScrollView(owner);
                scroll.setFillViewport(true);
                TextView tv = new TextView(owner);
                tv.setText(finalContent.isEmpty() ? owner.t("Belge boş.", "Document is empty.") : finalContent);
                tv.setTextColor(theme.text);
                tv.setTextSize(fontSize);
                tv.setLineSpacing(owner.dp(4), 1.05f);
                tv.setPadding(owner.dp(14), owner.dp(12), owner.dp(14), owner.dp(24));
                tv.setTextIsSelectable(true);
                activeTextView = tv;
                scroll.addView(tv, new FrameLayout.LayoutParams(MATCH, WRAP));
                host.addView(scroll, new FrameLayout.LayoutParams(MATCH, MATCH));
            });
        }, "uzam-notes-text").start();
    }

    private void loadImageAsync(File file, FrameLayout host, UzamPrefs.Theme theme) {
        int maxDim = Math.max(1080, owner.getResources().getDisplayMetrics().heightPixels);
        new Thread(() -> {
            Bitmap bmp = decodeSampledBitmap(file, maxDim, maxDim);
            owner.runOnUiThread(() -> {
                if (dismissed || activeDialog == null) {
                    if (bmp != null) bmp.recycle();
                    return;
                }
                host.removeAllViews();
                if (bmp == null) {
                    TextView err = owner.label(owner.t("Görsel açılamadı.", "Could not open image."), 15, false);
                    err.setGravity(Gravity.CENTER);
                    host.addView(err, new FrameLayout.LayoutParams(MATCH, MATCH));
                    return;
                }
                renderedBitmaps.add(bmp);
                ScrollView scroll = new ScrollView(owner);
                scroll.setFillViewport(true);
                ImageView iv = new ImageView(owner);
                iv.setAdjustViewBounds(true);
                iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
                iv.setImageBitmap(bmp);
                renderedViews.add(iv);
                scroll.addView(iv, new FrameLayout.LayoutParams(MATCH, MATCH));
                host.addView(scroll, new FrameLayout.LayoutParams(MATCH, MATCH));
            });
        }, "uzam-notes-img").start();
    }

    private void adjustFontSize(int delta) {
        fontSize = Math.max(13, Math.min(30, fontSize + delta));
        owner.getPreferences(PresentationActivity.MODE_PRIVATE).edit()
                .putInt("notes_viewer_font", fontSize).apply();
        if (activeTextView != null) activeTextView.setTextSize(fontSize);
    }

    private Button makeBarButton(String text, UzamPrefs.Theme theme) {
        Button b = new Button(owner);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextColor(theme.text);
        b.setTextSize(13);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(owner.dp(10), 0, owner.dp(10), 0);
        b.setStateListAnimator(null);
        b.setBackground(owner.shape(theme.button, 10));
        return b;
    }

    private static String readPlainText(File file) throws IOException {
        try (InputStream in = new FileInputStream(file);
             ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buf = new byte[16384];
            int total = 0;
            int read;
            while ((read = in.read(buf)) != -1) {
                int take = Math.min(read, MAX_TEXT_BYTES - total);
                if (take > 0) {
                    out.write(buf, 0, take);
                    total += take;
                }
                if (total >= MAX_TEXT_BYTES) break;
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static String readDocxText(File file) throws Exception {
        try (ZipInputStream zip = new ZipInputStream(new FileInputStream(file))) {
            ZipEntry entry;
            while ((entry = zip.getNextEntry()) != null) {
                if (!"word/document.xml".equals(entry.getName())) continue;
                XmlPullParser parser = Xml.newPullParser();
                parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true);
                parser.setInput(zip, "UTF-8");
                StringBuilder result = new StringBuilder();
                StringBuilder paragraph = new StringBuilder();
                int event = parser.getEventType();
                while (event != XmlPullParser.END_DOCUMENT) {
                    String name = parser.getName();
                    if (event == XmlPullParser.START_TAG) {
                        if ("t".equals(name)) {
                            paragraph.append(parser.nextText());
                        } else if ("tab".equals(name)) {
                            paragraph.append("    ");
                        } else if ("br".equals(name) || "cr".equals(name)) {
                            paragraph.append('\n');
                        }
                    } else if (event == XmlPullParser.END_TAG && "p".equals(name)) {
                        if (result.length() > 0) result.append("\n\n");
                        result.append(paragraph);
                        paragraph.setLength(0);
                        if (result.length() > MAX_TEXT_BYTES) break;
                    }
                    event = parser.next();
                }
                if (paragraph.length() > 0) {
                    if (result.length() > 0) result.append("\n\n");
                    result.append(paragraph);
                }
                return result.toString().trim();
            }
        }
        throw new IOException("word/document.xml not found");
    }

    private static Bitmap decodeSampledBitmap(File file, int reqWidth, int reqHeight) {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
        int sample = 1;
        while ((opts.outWidth / sample) > reqWidth * 2 || (opts.outHeight / sample) > reqHeight * 2) {
            sample *= 2;
        }
        opts.inJustDecodeBounds = false;
        opts.inSampleSize = sample;
        return BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
    }

    static String extractExtension(String name) {
        if (TextUtils.isEmpty(name)) return "";
        int dot = name.lastIndexOf('.');
        return dot >= 0 ? name.substring(dot).toLowerCase(Locale.ROOT) : "";
    }

    private void cleanupAfterDismiss(Dialog dialog) {
        if (activeDialog != dialog) return;
        dismissed = true;
        activeDialog = null;
        connDot = null;
        activeTextView = null;
        for (ImageView iv : renderedViews) iv.setImageDrawable(null);
        renderedViews.clear();
        for (Bitmap bmp : renderedBitmaps) {
            if (!bmp.isRecycled()) bmp.recycle();
        }
        renderedBitmaps.clear();
    }

    void close() {
        Dialog dlg = activeDialog;
        dismissed = true;
        if (dlg != null) {
            cleanupAfterDismiss(dlg);
            if (dlg.isShowing()) dlg.dismiss();
        }
    }
}
