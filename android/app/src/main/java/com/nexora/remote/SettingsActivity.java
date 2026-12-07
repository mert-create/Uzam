package com.nexora.remote;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.Switch;
import android.widget.TextView;

public final class SettingsActivity extends Activity {
    static final String EXTRA_OPEN_CONNECTION = "open_connection";

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        UzamPrefs.applyOrientation(this);
        buildUi();
    }

    @Override protected void onResume() {
        super.onResume();
        UzamPrefs.applyOrientation(this);
    }

    @Override public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        buildUi();
    }

    private boolean isPortrait() {
        return getResources().getConfiguration().orientation == Configuration.ORIENTATION_PORTRAIT;
    }

    private void buildUi() {
        UzamPrefs.Theme theme = UzamPrefs.getTheme(this);
        boolean en = UzamPrefs.isEnglish(this);
        boolean portrait = isPortrait();
        float d = getResources().getDisplayMetrics().density;

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(theme.bg);
        int basePadH = dp(portrait ? 12 : 16, d);
        int basePadV = dp(10, d);
        root.setPadding(basePadH, basePadV, basePadH, basePadV);

        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            getWindow().setStatusBarColor(Color.TRANSPARENT);
            getWindow().setNavigationBarColor(Color.TRANSPARENT);
            getWindow().setNavigationBarContrastEnforced(false);
            getWindow().getDecorView().setSystemUiVisibility(theme.light
                    ? View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR : 0);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                var safe = insets.getInsets(WindowInsets.Type.systemBars()
                        | WindowInsets.Type.displayCutout());
                view.setPadding(basePadH + safe.left, basePadV + safe.top,
                        basePadH + safe.right, basePadV + safe.bottom);
                return insets;
            });
        }

        // Top Bar: [ ← ]  Ayarlar
        LinearLayout topBar = new LinearLayout(this);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPadding(0, dp(2, d), 0, dp(10, d));

        TextView backBtn = new TextView(this);
        backBtn.setText("←");
        backBtn.setTextColor(theme.text);
        backBtn.setTextSize(18);
        backBtn.setGravity(Gravity.CENTER);
        backBtn.setBackground(rippleRounded(theme.button, 12 * d, theme.light));
        backBtn.setOnClickListener(v -> finish());
        topBar.addView(backBtn, new LinearLayout.LayoutParams(dp(38, d), dp(38, d)));

        ImageView titleIcon = new ImageView(this);
        titleIcon.setImageResource(R.drawable.ic_settings);
        titleIcon.setImageTintList(ColorStateList.valueOf(theme.iconTint));
        titleIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        var iconLp = new LinearLayout.LayoutParams(dp(22, d), dp(22, d));
        iconLp.setMarginStart(dp(12, d));
        topBar.addView(titleIcon, iconLp);

        TextView title = new TextView(this);
        title.setText(en ? "Settings" : "Ayarlar");
        title.setTextColor(theme.text);
        title.setTextSize(21);
        title.setTypeface(null, Typeface.BOLD);
        var titleLp = new LinearLayout.LayoutParams(-2, -2);
        titleLp.setMarginStart(dp(8, d));
        topBar.addView(title, titleLp);
        root.addView(topBar, new LinearLayout.LayoutParams(-1, -2));

        // Divider
        View divider = new View(this);
        divider.setBackgroundColor(theme.cardStroke);
        var divLp = new LinearLayout.LayoutParams(-1, Math.max(1, Math.round(d)));
        divLp.bottomMargin = dp(12, d);
        root.addView(divider, divLp);

        // Scrollable Responsive Card Grid (1 column in portrait, 2 columns in landscape)
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);

        LinearLayout appearanceCard = buildAppearanceCard(theme, en, d);
        LinearLayout touchpadCard = buildTouchpadCard(theme, en, d);
        LinearLayout connectionCard = buildConnectionCard(theme, en, d);
        LinearLayout voiceCard = buildVoiceCard(theme, en, d);
        LinearLayout presentationCard = buildPresentationCard(theme, en, d);

        if (portrait) {
            LinearLayout[] cards = {appearanceCard, touchpadCard, connectionCard, voiceCard, presentationCard};
            for (int i = 0; i < cards.length; i++) {
                var lp = new LinearLayout.LayoutParams(-1, -2);
                lp.bottomMargin = dp(i == cards.length - 1 ? 6 : 10, d);
                grid.addView(cards[i], lp);
            }
        } else {
            // ROW 1: Görünüm (left) | Touchpad (right)
            LinearLayout row1 = new LinearLayout(this);
            row1.setOrientation(LinearLayout.HORIZONTAL);
            var leftLp1 = new LinearLayout.LayoutParams(0, -1, 1);
            leftLp1.setMarginEnd(dp(6, d));
            var rightLp1 = new LinearLayout.LayoutParams(0, -1, 1);
            rightLp1.setMarginStart(dp(6, d));
            row1.addView(appearanceCard, leftLp1);
            row1.addView(touchpadCard, rightLp1);
            var row1Lp = new LinearLayout.LayoutParams(-1, -2);
            row1Lp.bottomMargin = dp(12, d);
            grid.addView(row1, row1Lp);

            // ROW 2: Bağlantı (left) | Sesli komut (right)
            LinearLayout row2 = new LinearLayout(this);
            row2.setOrientation(LinearLayout.HORIZONTAL);
            var leftLp2 = new LinearLayout.LayoutParams(0, -1, 1);
            leftLp2.setMarginEnd(dp(6, d));
            var rightLp2 = new LinearLayout.LayoutParams(0, -1, 1);
            rightLp2.setMarginStart(dp(6, d));
            row2.addView(connectionCard, leftLp2);
            row2.addView(voiceCard, rightLp2);
            var row2Lp = new LinearLayout.LayoutParams(-1, -2);
            row2Lp.bottomMargin = dp(12, d);
            grid.addView(row2, row2Lp);

            // ROW 3: Sunum (Presentation settings)
            grid.addView(presentationCard, new LinearLayout.LayoutParams(-1, -2));
        }

        scroll.addView(grid, new LinearLayout.LayoutParams(-1, -2));
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        setContentView(root);
        if (Build.VERSION.SDK_INT >= 30) root.requestApplyInsets();
    }

    private LinearLayout makeCard(UzamPrefs.Theme theme, String heading, float d) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(theme.card);
        bg.setCornerRadius(16 * d);
        bg.setStroke(Math.max(1, Math.round(d)), theme.cardStroke);
        card.setBackground(bg);
        int p = dp(14, d);
        card.setPadding(p, p, p, p);

        TextView h = new TextView(this);
        h.setText(heading);
        h.setTextColor(theme.text);
        h.setTextSize(15);
        h.setTypeface(null, Typeface.BOLD);
        var hLp = new LinearLayout.LayoutParams(-1, -2);
        hLp.bottomMargin = dp(10, d);
        card.addView(h, hLp);
        return card;
    }

    private LinearLayout buildAppearanceCard(UzamPrefs.Theme theme, boolean en, float d) {
        LinearLayout card = makeCard(theme, en ? "Appearance" : "Görünüm", d);

        // Sub-card: App Theme picker
        LinearLayout themeRow = new LinearLayout(this);
        themeRow.setOrientation(LinearLayout.HORIZONTAL);
        themeRow.setGravity(Gravity.CENTER_VERTICAL);
        themeRow.setBackground(rippleRounded(theme.cardInner, 12 * d, theme.light));
        themeRow.setPadding(dp(10, d), dp(10, d), dp(12, d), dp(10, d));

        View swatch = new View(this);
        GradientDrawable swatchBg = new GradientDrawable(
                GradientDrawable.Orientation.TL_BR, new int[] {theme.padStart, theme.padEnd});
        swatchBg.setCornerRadius(8 * d);
        swatch.setBackground(swatchBg);
        themeRow.addView(swatch, new LinearLayout.LayoutParams(dp(44, d), dp(30, d)));

        LinearLayout themeTexts = new LinearLayout(this);
        themeTexts.setOrientation(LinearLayout.VERTICAL);
        var ttLp = new LinearLayout.LayoutParams(0, -2, 1);
        ttLp.setMarginStart(dp(12, d));
        TextView tTitle = new TextView(this);
        tTitle.setText(en ? "App theme" : "Uygulama teması");
        tTitle.setTextColor(theme.text);
        tTitle.setTextSize(14);
        tTitle.setTypeface(null, Typeface.BOLD);
        TextView tSub = new TextView(this);
        tSub.setText(theme.name(en) + " · " + theme.desc(en));
        tSub.setTextColor(theme.subText);
        tSub.setTextSize(12);
        themeTexts.addView(tTitle);
        themeTexts.addView(tSub);
        themeRow.addView(themeTexts, ttLp);

        TextView chevron = makeChevron(theme);
        themeRow.addView(chevron);
        themeRow.setOnClickListener(v -> showThemePickerDialog(en, d));
        var trLp = new LinearLayout.LayoutParams(-1, -2);
        trLp.bottomMargin = dp(10, d);
        card.addView(themeRow, trLp);

        // Toggle: Show shortcuts on start
        card.addView(makeSwitchRow(
                theme,
                en ? "Show shortcuts on start" : "Başlangıçta kısayolları göster",
                en ? "Keep shortcuts open when Uzam starts." : "Uzam açıldığında kısayol panelini açık tut.",
                UzamPrefs.getShowShortcutsOnStart(this),
                checked -> UzamPrefs.setShowShortcutsOnStart(this, checked),
                d));

        // Toggle: Auto-rotate screen
        boolean autoRotate = UzamPrefs.isAutoRotateEnabled(this);
        boolean lockedPortrait = UzamPrefs.isLockedPortrait(this);
        String rotateSub = autoRotate
                ? (en ? "Rotate screens automatically with device." : "Ekranı telefonun yönüne göre otomatik döndür.")
                : (lockedPortrait
                        ? (en ? "Off · Locked to portrait." : "Kapalı · Dikey moda kilitli.")
                        : (en ? "Off · Locked to landscape." : "Kapalı · Yatay moda kilitli."));
        card.addView(makeSubDivider(theme, d));
        card.addView(makeSwitchRow(
                theme,
                en ? "Auto-rotate" : "Otomatik döndür",
                rotateSub,
                autoRotate,
                checked -> {
                    UzamPrefs.setAutoRotateEnabled(this, checked, isPortrait());
                    UzamPrefs.applyOrientation(this);
                    buildUi();
                },
                d));

        // Divider + Back / Forward button behavior
        boolean ytSeek = UzamPrefs.isYouTubeSeekBackForwardEnabled(this);
        card.addView(makeSubDivider(theme, d));
        card.addView(makeValueRow(
                theme,
                en ? "Back / Forward buttons" : "İleri / Geri butonları",
                ytSeek
                        ? (en ? "5s seek on YouTube, normal elsewhere." : "YouTube’da 5 sn ileri/geri, diğer alanlarda normal.")
                        : (en ? "Same Back/Forward action everywhere." : "Tüm alanlarda aynı Geri/İleri işlemi."),
                ytSeek
                        ? (en ? "YouTube 5s" : "YouTube 5 sn")
                        : (en ? "Standard" : "Standart"),
                () -> showBackForwardModeDialog(en),
                d));

        // Divider + App Language row (TR / EN)
        card.addView(makeSubDivider(theme, d));
        card.addView(makeValueRow(
                theme,
                en ? "App language" : "Uygulama dili",
                en ? "Switch interface between English and Turkish." : "Arayüz dilini Türkçe veya English yap.",
                en ? "English" : "Türkçe",
                () -> showAppLanguageDialog(en),
                d));

        return card;
    }

    private LinearLayout buildTouchpadCard(UzamPrefs.Theme theme, boolean en, float d) {
        LinearLayout card = makeCard(theme, "Touchpad", d);

        // Sensitivity header row
        LinearLayout sensHeader = new LinearLayout(this);
        sensHeader.setGravity(Gravity.CENTER_VERTICAL);
        TextView sensLabel = new TextView(this);
        sensLabel.setText(en ? "Pointer sensitivity" : "İmleç hassasiyeti");
        sensLabel.setTextColor(theme.text);
        sensLabel.setTextSize(14);
        sensLabel.setTypeface(null, Typeface.BOLD);
        sensHeader.addView(sensLabel, new LinearLayout.LayoutParams(0, -2, 1));

        TextView sensValue = new TextView(this);
        sensValue.setTextColor(theme.subText);
        sensValue.setTextSize(12);
        int currentSens = UzamPrefs.getPointerSensitivity(this);
        sensValue.setText(sensitivityLabel(currentSens, en));
        sensHeader.addView(sensValue);
        card.addView(sensHeader, new LinearLayout.LayoutParams(-1, -2));

        SeekBar seek = new SeekBar(this);
        seek.setMax(100);
        seek.setProgress(currentSens);
        seek.setProgressTintList(ColorStateList.valueOf(theme.accent));
        seek.setThumbTintList(ColorStateList.valueOf(theme.light ? theme.accent : 0xffd5c8ff));
        seek.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int progress, boolean fromUser) {
                sensValue.setText(sensitivityLabel(progress, en));
                if (fromUser) UzamPrefs.setPointerSensitivity(SettingsActivity.this, progress);
            }
            @Override public void onStartTrackingTouch(SeekBar bar) {}
            @Override public void onStopTrackingTouch(SeekBar bar) {}
        });
        var seekLp = new LinearLayout.LayoutParams(-1, -2);
        seekLp.topMargin = dp(4, d);
        card.addView(seek, seekLp);

        LinearLayout ends = new LinearLayout(this);
        TextView slow = new TextView(this);
        slow.setText(en ? "Slow" : "Yavaş");
        slow.setTextColor(theme.subText);
        slow.setTextSize(11);
        TextView fast = new TextView(this);
        fast.setText(en ? "Fast" : "Hızlı");
        fast.setTextColor(theme.subText);
        fast.setTextSize(11);
        ends.addView(slow, new LinearLayout.LayoutParams(0, -2, 1));
        ends.addView(fast);
        var endsLp = new LinearLayout.LayoutParams(-1, -2);
        endsLp.bottomMargin = dp(10, d);
        card.addView(ends, endsLp);

        card.addView(makeSubDivider(theme, d));

        // Touch gestures row
        card.addView(makeValueRow(
                theme,
                en ? "Touch gestures" : "Dokunma hareketleri",
                en ? "Tap to click, natural scroll and shortcuts." : "Dokunarak tıklama ve kaydırma seçenekleri.",
                "",
                () -> showGesturesDialog(en),
                d));

        return card;
    }

    private LinearLayout buildConnectionCard(UzamPrefs.Theme theme, boolean en, float d) {
        LinearLayout card = makeCard(theme, en ? "Connection" : "Bağlantı", d);

        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(rippleRounded(Color.TRANSPARENT, 10 * d, theme.light));
        row.setPadding(dp(4, d), dp(6, d), dp(4, d), dp(6, d));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText("Windows Host");
        t.setTextColor(theme.text);
        t.setTextSize(14);
        t.setTypeface(null, Typeface.BOLD);
        TextView s = new TextView(this);
        s.setText(en ? "Connect over Wi-Fi or USB." : "Wi-Fi veya USB üzerinden bağlan.");
        s.setTextColor(theme.subText);
        s.setTextSize(12);
        texts.addView(t);
        texts.addView(s);
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));

        boolean connected = RemoteActivity.isSessionReady();
        TextView pill = new TextView(this);
        pill.setText(connected
                ? (en ? "Connected" : "Bağlı")
                : (en ? "Disconnected" : "Bağlı değil"));
        pill.setTextColor(theme.text);
        pill.setTextSize(11);
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(connected ? theme.jarvisActive : theme.button);
        pillBg.setCornerRadius(10 * d);
        pill.setBackground(pillBg);
        pill.setPadding(dp(10, d), dp(5, d), dp(10, d), dp(5, d));
        var pillLp = new LinearLayout.LayoutParams(-2, -2);
        pillLp.setMarginEnd(dp(8, d));
        row.addView(pill, pillLp);

        row.addView(makeChevron(theme));
        row.setOnClickListener(v -> {
            Intent res = new Intent();
            res.putExtra(EXTRA_OPEN_CONNECTION, true);
            setResult(RESULT_OK, res);
            finish();
        });
        card.addView(row, new LinearLayout.LayoutParams(-1, -2));
        return card;
    }

    private LinearLayout buildVoiceCard(UzamPrefs.Theme theme, boolean en, float d) {
        LinearLayout card = makeCard(theme, en ? "Voice command & Jarvis" : "Sesli komut & Jarvis", d);

        card.addView(makeSwitchRow(
                theme,
                en ? "Voice command" : "Sesli komut",
                en ? "Show voice command button on home screen." : "Ana ekranda sesli komut butonunu göster.",
                UzamPrefs.isVoiceCommandEnabled(this),
                checked -> UzamPrefs.setVoiceCommandEnabled(this, checked),
                d));

        card.addView(makeSubDivider(theme, d));
        card.addView(makeSwitchRow(
                theme,
                "Jarvis",
                en ? "Show Jarvis button and wake word on home screen." : "Ana ekranda Jarvis butonunu ve sesli uyandırmayı göster.",
                UzamPrefs.isJarvisFeatureEnabled(this),
                checked -> UzamPrefs.setJarvisFeatureEnabled(this, checked),
                d));

        card.addView(makeSubDivider(theme, d));
        String speechLang = UzamPrefs.getSpeechLang(this);
        String speechDisplay = "en-US".equals(speechLang)
                ? "English (US)"
                : (en ? "Turkish (Türkiye)" : "Türkçe (Türkiye)");

        card.addView(makeValueRow(
                theme,
                en ? "Speech language" : "Konuşma dili",
                en ? "Language used for voice recognition." : "Telefonun konuşmayı tanırken kullandığı dil.",
                speechDisplay,
                () -> showSpeechLanguageDialog(en),
                d));

        card.addView(makeSubDivider(theme, d));
        card.addView(makeSwitchRow(
                theme,
                en ? "Jarvis voice reply" : "Jarvis sesli yanıtı",
                en ? "Say \"Yes sir\" when Jarvis wakes up." : "Jarvis'e seslenince \"Evet efendim\" de.",
                UzamPrefs.isJarvisReplyVoiceEnabled(this),
                checked -> UzamPrefs.setJarvisReplyVoiceEnabled(this, checked),
                d));

        card.addView(makeSubDivider(theme, d));
        card.addView(makeValueRow(
                theme,
                en ? "Side key / Assistant setup" : "Yan tuş / Asistan ayarı",
                en ? "Launch floating Jarvis orb with side key." : "Yan tuşla ana ekranda animasyonlu Jarvis aç.",
                "",
                () -> showSideKeyGuide(en),
                d));

        return card;
    }

    private LinearLayout buildPresentationCard(UzamPrefs.Theme theme, boolean en, float d) {
        LinearLayout card = makeCard(theme, en ? "Presentation" : "Sunum", d);
        card.addView(makeSwitchRow(
                theme,
                en ? "Swap volume keys" : "Ses tuşlarını yer değiştir",
                en ? "Off: Vol Down = Next, Vol Up = Prev · On: Vol Up = Next, Vol Down = Prev."
                        : "Kapalı: Ses kıs = İleri, Ses aç = Geri · Açık: Ses aç = İleri, Ses kıs = Geri.",
                UzamPrefs.isPresentationVolumeSwapped(this),
                checked -> UzamPrefs.setPresentationVolumeSwapped(this, checked),
                d));
        return card;
    }

    private LinearLayout makeSwitchRow(UzamPrefs.Theme theme, String title, String subtitle,
                                       boolean checked, java.util.function.Consumer<Boolean> onChange, float d) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(dp(2, d), dp(6, d), dp(2, d), dp(6, d));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(theme.text);
        t.setTextSize(13.5f);
        TextView s = new TextView(this);
        s.setText(subtitle);
        s.setTextColor(theme.subText);
        s.setTextSize(11.5f);
        texts.addView(t);
        texts.addView(s);
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));

        Switch sw = new Switch(this);
        sw.setChecked(checked);
        sw.setThumbTintList(ColorStateList.valueOf(checked ? (theme.light ? theme.accent : 0xffd5c8ff) : 0xffb0bac9));
        sw.setTrackTintList(ColorStateList.valueOf(checked ? theme.accent : theme.cardStroke));
        sw.setOnCheckedChangeListener((buttonView, isChecked) -> {
            sw.setThumbTintList(ColorStateList.valueOf(isChecked ? (theme.light ? theme.accent : 0xffd5c8ff) : 0xffb0bac9));
            sw.setTrackTintList(ColorStateList.valueOf(isChecked ? theme.accent : theme.cardStroke));
            onChange.accept(isChecked);
        });
        row.addView(sw);
        return row;
    }

    private LinearLayout makeValueRow(UzamPrefs.Theme theme, String title, String subtitle,
                                      String value, Runnable onClick, float d) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setBackground(rippleRounded(Color.TRANSPARENT, 10 * d, theme.light));
        row.setPadding(dp(2, d), dp(7, d), dp(4, d), dp(7, d));

        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(theme.text);
        t.setTextSize(13.5f);
        t.setTypeface(null, Typeface.BOLD);
        texts.addView(t);
        if (subtitle != null && !subtitle.isEmpty()) {
            TextView s = new TextView(this);
            s.setText(subtitle);
            s.setTextColor(theme.subText);
            s.setTextSize(11.5f);
            texts.addView(s);
        }
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1));

        if (value != null && !value.isEmpty()) {
            TextView v = new TextView(this);
            v.setText(value);
            v.setTextColor(theme.subText);
            v.setTextSize(12);
            var vLp = new LinearLayout.LayoutParams(-2, -2);
            vLp.setMarginEnd(dp(8, d));
            row.addView(v, vLp);
        }
        row.addView(makeChevron(theme));
        row.setOnClickListener(v -> onClick.run());
        return row;
    }

    private View makeSubDivider(UzamPrefs.Theme theme, float d) {
        View v = new View(this);
        v.setBackgroundColor(theme.cardStroke);
        var lp = new LinearLayout.LayoutParams(-1, Math.max(1, Math.round(d * 0.75f)));
        lp.topMargin = dp(4, d);
        lp.bottomMargin = dp(4, d);
        v.setLayoutParams(lp);
        return v;
    }

    private TextView makeChevron(UzamPrefs.Theme theme) {
        TextView c = new TextView(this);
        c.setText("›");
        c.setTextColor(theme.subText);
        c.setTextSize(18);
        return c;
    }

    private void showThemePickerDialog(boolean en, float d) {
        UzamPrefs.Theme active = UzamPrefs.getTheme(this);
        ScrollView scroll = new ScrollView(this);
        LinearLayout list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(14, d);
        list.setPadding(pad, dp(8, d), pad, dp(8, d));

        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(en ? "Uzam Color Themes" : "Uzam Renk Temaları")
                .setView(scroll)
                .setNegativeButton(en ? "Close" : "Kapat", null)
                .create();

        boolean portrait = isPortrait();
        for (UzamPrefs.Theme candidate : UzamPrefs.THEMES) {
            boolean selected = candidate.id.equals(active.id);
            LinearLayout item = new LinearLayout(this);
            item.setOrientation(portrait ? LinearLayout.VERTICAL : LinearLayout.HORIZONTAL);
            if (!portrait) item.setGravity(Gravity.CENTER_VERTICAL);
            GradientDrawable pill = new GradientDrawable();
            pill.setColor(candidate.bg);
            pill.setCornerRadius(14 * d);
            pill.setStroke(dp(selected ? 2 : 1, d), selected ? candidate.accent : candidate.cardStroke);
            item.setBackground(pill);
            item.setPadding(dp(10, d), dp(8, d), dp(10, d), dp(8, d));

            // Left label (no hex color codes)
            TextView name = new TextView(this);
            name.setText((selected ? "✓ " : "") + candidate.name(en));
            name.setTextColor(candidate.text);
            name.setTextSize(13.5f);
            name.setTypeface(null, Typeface.BOLD);

            // Touchpad gradient preview bar
            View gradBar = new View(this);
            GradientDrawable gb = new GradientDrawable(
                    GradientDrawable.Orientation.LEFT_RIGHT, new int[] {candidate.padStart, candidate.padEnd});
            gb.setCornerRadius(8 * d);
            gradBar.setBackground(gb);

            if (portrait) {
                LinearLayout topRow = new LinearLayout(this);
                topRow.setOrientation(LinearLayout.HORIZONTAL);
                topRow.setGravity(Gravity.CENTER_VERTICAL);
                topRow.addView(name, new LinearLayout.LayoutParams(dp(106, d), -2));
                var gbLp = new LinearLayout.LayoutParams(0, dp(26, d), 1);
                gbLp.setMarginStart(dp(6, d));
                topRow.addView(gradBar, gbLp);
                item.addView(topRow, new LinearLayout.LayoutParams(-1, -2));

                LinearLayout chipsRow = new LinearLayout(this);
                chipsRow.setOrientation(LinearLayout.HORIZONTAL);
                chipsRow.setGravity(Gravity.END);
                var chipsLp = new LinearLayout.LayoutParams(-1, -2);
                chipsLp.topMargin = dp(6, d);
                for (String chipLabel : new String[] {en ? "Keys" : "Klavye", en ? "Link" : "Bağlantı"}) {
                    TextView chip = new TextView(this);
                    chip.setText(chipLabel);
                    chip.setTextColor(candidate.text);
                    chip.setTextSize(10.5f);
                    chip.setGravity(Gravity.CENTER);
                    GradientDrawable cb = new GradientDrawable();
                    cb.setColor(candidate.button);
                    cb.setCornerRadius(8 * d);
                    chip.setBackground(cb);
                    chip.setPadding(dp(10, d), dp(4, d), dp(10, d), dp(4, d));
                    var cLp = new LinearLayout.LayoutParams(-2, dp(26, d));
                    cLp.setMarginStart(dp(6, d));
                    chipsRow.addView(chip, cLp);
                }
                item.addView(chipsRow, chipsLp);
            } else {
                item.addView(name, new LinearLayout.LayoutParams(dp(116, d), -2));
                var gbLp = new LinearLayout.LayoutParams(0, dp(30, d), 1);
                gbLp.setMarginStart(dp(6, d));
                gbLp.setMarginEnd(dp(6, d));
                item.addView(gradBar, gbLp);

                // Mini button previews ("Klavye" + "Bağlantı")
                for (String chipLabel : new String[] {en ? "Keys" : "Klavye", en ? "Link" : "Bağlantı"}) {
                    TextView chip = new TextView(this);
                    chip.setText(chipLabel);
                    chip.setTextColor(candidate.text);
                    chip.setTextSize(10.5f);
                    chip.setGravity(Gravity.CENTER);
                    GradientDrawable cb = new GradientDrawable();
                    cb.setColor(candidate.button);
                    cb.setCornerRadius(8 * d);
                    chip.setBackground(cb);
                    chip.setPadding(dp(8, d), dp(6, d), dp(8, d), dp(6, d));
                    var cLp = new LinearLayout.LayoutParams(-2, dp(30, d));
                    cLp.setMarginStart(dp(4, d));
                    item.addView(chip, cLp);
                }
            }

            item.setOnClickListener(v -> {
                UzamPrefs.setThemeId(this, candidate.id);
                dialog.dismiss();
                buildUi();
            });
            var itemLp = new LinearLayout.LayoutParams(-1, -2);
            itemLp.bottomMargin = dp(8, d);
            list.addView(item, itemLp);
        }

        scroll.addView(list);
        dialog.show();
    }

    private void showBackForwardModeDialog(boolean en) {
        String[] labels = en
                ? new String[] {
                        "1) YouTube: 5s forward/back (normal elsewhere)",
                        "2) Same action in all apps (Back / Forward)"
                }
                : new String[] {
                        "1) YouTube’da 5 sn ileri/geri (diğer alanlarda normal)",
                        "2) Tüm alanlarda aynı işlem (Geri / İleri)"
                };
        int checked = UzamPrefs.isYouTubeSeekBackForwardEnabled(this) ? 0 : 1;
        new AlertDialog.Builder(this)
                .setTitle(en ? "Back / Forward buttons" : "İleri / Geri butonları")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    UzamPrefs.setYouTubeSeekBackForwardEnabled(this, which == 0);
                    dialog.dismiss();
                    buildUi();
                })
                .setNegativeButton(en ? "Cancel" : "İptal", null)
                .show();
    }

    private void showAppLanguageDialog(boolean en) {
        String[] labels = {"Türkçe", "English"};
        int checked = en ? 1 : 0;
        new AlertDialog.Builder(this)
                .setTitle(en ? "App language" : "Uygulama dili")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    UzamPrefs.setAppLang(this, which == 1 ? "en" : "tr");
                    dialog.dismiss();
                    buildUi();
                })
                .setNegativeButton(en ? "Cancel" : "İptal", null)
                .show();
    }

    private void showSpeechLanguageDialog(boolean en) {
        String[] labels = {"Türkçe (Türkiye)", "English (US)"};
        int checked = "en-US".equals(UzamPrefs.getSpeechLang(this)) ? 1 : 0;
        new AlertDialog.Builder(this)
                .setTitle(en ? "Speech language" : "Konuşma dili")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    UzamPrefs.setSpeechLang(this, which == 1 ? "en-US" : "tr-TR");
                    dialog.dismiss();
                    buildUi();
                })
                .setNegativeButton(en ? "Cancel" : "İptal", null)
                .show();
    }

    private void showGesturesDialog(boolean en) {
        float d = getResources().getDisplayMetrics().density;
        UzamPrefs.Theme theme = UzamPrefs.getTheme(this);
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        int p = dp(18, d);
        panel.setPadding(p, dp(10, d), p, dp(10, d));

        Switch tapClick = new Switch(this);
        tapClick.setText(en ? "Tap to click (single tap)" : "Dokunarak tıklama (tek dokunuş)");
        tapClick.setChecked(UzamPrefs.isTapToClickEnabled(this));
        tapClick.setOnCheckedChangeListener((b, c) -> UzamPrefs.setTapToClickEnabled(this, c));
        panel.addView(tapClick);

        Switch natScroll = new Switch(this);
        natScroll.setText(en ? "Natural two-finger scrolling" : "Doğal iki parmak kaydırma (ters yön)");
        natScroll.setChecked(UzamPrefs.isNaturalScrollEnabled(this));
        natScroll.setOnCheckedChangeListener((b, c) -> UzamPrefs.setNaturalScrollEnabled(this, c));
        var nsLp = new LinearLayout.LayoutParams(-1, -2);
        nsLp.topMargin = dp(8, d);
        nsLp.bottomMargin = dp(12, d);
        panel.addView(natScroll, nsLp);

        TextView guide = new TextView(this);
        guide.setText(en
                ? "• 1-finger tap: Left click\n• Double-tap & drag: Drag & drop\n• 2-finger tap: Right click\n• 2-finger slide: Scroll\n• 3-finger swipe up: Task View (open windows & virtual desktops)\n• 3-finger swipe down: Show Desktop (minimize windows)\n• 3-finger swipe left / right: Quick switch between open apps"
                : "• 1 parmak dokunuş: Sol tık\n• Çift dokunup sürükle: Sürükle bırak\n• 2 parmak dokunuş: Sağ tık\n• 2 parmak kaydırma: Sayfa kaydırma\n• 3 parmak yukarı: Görev Görünümü (açık pencereler ve sanal masaüstleri)\n• 3 parmak aşağı: Masaüstünü göster (açık pencereleri küçültür)\n• 3 parmak sağa / sola: Açık uygulamalar arasında hızlı geçiş");
        guide.setTextSize(12.5f);
        guide.setTextColor(theme.light ? 0xff444444 : 0xffcfd8eb);
        panel.addView(guide);

        ScrollView scroll = new ScrollView(this);
        scroll.addView(panel);

        new AlertDialog.Builder(this)
                .setTitle(en ? "Touch gestures" : "Dokunma hareketleri")
                .setView(scroll)
                .setPositiveButton(en ? "OK" : "Tamam", null)
                .show();
    }

    private void showSideKeyGuide(boolean en) {
        new AlertDialog.Builder(this)
                .setTitle(en ? "Side Key & Floating Jarvis" : "Yan Tuş & Animasyonlu Jarvis")
                .setMessage(en
                        ? "When you hold (or double-press) the Side/Power key, Uzam opens an animated floating voice orb right on your Home Screen without switching to the app.\n\nTo enable on supported phones:\n1. Open Default Digital Assistant (or Side Key settings).\n2. Select \"Uzam Jarvis\"."
                        : "Yan/Güç tuşunu basılı tuttuğunuzda (veya çift bastığınızda) Uzam uygulamaya atmadan doğrudan ana ekranın üstünde animasyonlu ses ikonu açar.\n\nDestekleyen telefonlarda açmak için:\n1. Dijital Asistan (veya Samsung Yan Tuş → Basılı Tutma / Çift Basma) ayarını açın.\n2. Uygulama olarak \"Uzam Jarvis\" seçin.")
                .setNegativeButton(en ? "Close" : "Kapat", null)
                .setPositiveButton(en ? "Open Assistant Settings" : "Asistan Ayarlarını Aç", (dialog, which) -> {
                    try {
                        startActivity(new Intent(Settings.ACTION_VOICE_INPUT_SETTINGS));
                    } catch (RuntimeException error) {
                        try { startActivity(new Intent(Settings.ACTION_SETTINGS)); } catch (RuntimeException ignored) {}
                    }
                })
                .show();
    }

    private static String sensitivityLabel(int value, boolean en) {
        if (value < 34) return en ? "Slow" : "Yavaş";
        if (value > 66) return en ? "Fast" : "Hızlı";
        return en ? "Medium" : "Orta";
    }

    private static RippleDrawable rippleRounded(int color, float radius, boolean light) {
        GradientDrawable shape = new GradientDrawable();
        shape.setColor(color);
        shape.setCornerRadius(radius);
        int ripple = light ? 0x33000000 : 0x44ffffff;
        return new RippleDrawable(ColorStateList.valueOf(ripple), shape, null);
    }

    private static int dp(int value, float density) {
        return Math.round(value * density);
    }
}
