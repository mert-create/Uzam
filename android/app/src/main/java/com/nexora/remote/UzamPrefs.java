package com.nexora.remote;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Centralized preferences, 8 color themes (Klasik + 7 palette themes), and TR/EN strings.
 */
final class UzamPrefs {
    private static final String PREFS = "uzam_settings";

    static final class Theme {
        final String id;
        final String nameTr;
        final String nameEn;
        final String descTr;
        final String descEn;
        final String hexRange;
        final int bg;
        final int card;
        final int cardInner;
        final int cardStroke;
        final int padStart;
        final int padEnd;
        final int button;
        final int accent;
        final int jarvisActive;
        final int text;
        final int subText;
        final int iconTint;
        final boolean light;

        Theme(String id, String nameTr, String nameEn, String descTr, String descEn, String hexRange,
              int bg, int card, int cardInner, int cardStroke,
              int padStart, int padEnd, int button, int accent, int jarvisActive,
              int text, int subText, int iconTint, boolean light) {
            this.id = id;
            this.nameTr = nameTr;
            this.nameEn = nameEn;
            this.descTr = descTr;
            this.descEn = descEn;
            this.hexRange = hexRange;
            this.bg = bg;
            this.card = card;
            this.cardInner = cardInner;
            this.cardStroke = cardStroke;
            this.padStart = padStart;
            this.padEnd = padEnd;
            this.button = button;
            this.accent = accent;
            this.jarvisActive = jarvisActive;
            this.text = text;
            this.subText = subText;
            this.iconTint = iconTint;
            this.light = light;
        }

        String name(boolean en) { return en ? nameEn : nameTr; }
        String desc(boolean en) { return en ? descEn : descTr; }
    }

    static final Theme[] THEMES = {
            new Theme("klasik", "Klasik", "Classic", "Lacivert ve mor", "Navy & purple", "#163B83 → #4A2280",
                    0xff0b1022, 0xff131b2e, 0xff1c2640, 0xff22304f,
                    0xff163b83, 0xff4a2280, 0xff26365b, 0xff5841b2, 0xff00796b,
                    0xffffffff, 0xff9fb0d4, 0xffffffff, false),
            new Theme("okyanus", "Okyanus", "Ocean", "Mavi ve petrol", "Deep blue & teal", "#125288 → #087066",
                    0xff051622, 0xff0a2233, 0xff102f45, 0xff17435e,
                    0xff125288, 0xff087066, 0xff0d4a5e, 0xff0f6d72, 0xff14968c,
                    0xffffffff, 0xff9dcad8, 0xffffffff, false),
            new Theme("orman", "Orman", "Forest", "Zümrüt ve yosun", "Emerald & moss", "#23543D → #52681F",
                    0xff071a10, 0xff0e291a, 0xff163824, 0xff224d33,
                    0xff23543d, 0xff52681f, 0xff27573c, 0xff3d6a2e, 0xff588c34,
                    0xffffffff, 0xffafd0b8, 0xffffffff, false),
            new Theme("gun_batimi", "Gün Batımı", "Sunset", "Kiremit ve kehribar", "Terracotta & amber", "#943D34 → #925918",
                    0xff1c0e0a, 0xff2b1711, 0xff3b2017, 0xff522e22,
                    0xff943d34, 0xff925918, 0xff843e28, 0xff9e5620, 0xffc47a2c,
                    0xffffffff, 0xffe4bfb0, 0xffffffff, false),
            new Theme("visne", "Vişne", "Cherry", "Bordo ve gül", "Burgundy & rose", "#702755 → #9F3650",
                    0xff1a0814, 0xff290e20, 0xff3a162e, 0xff521f40,
                    0xff702755, 0xff9f3650, 0xff702950, 0xff993556, 0xffc24b6b,
                    0xffffffff, 0xffe3b4ca, 0xffffffff, false),
            new Theme("kutup_isigi", "Kutup Işığı", "Aurora", "Gece mavisi ve mor", "Midnight blue & violet", "#294D75 → #574589",
                    0xff0d1528, 0xff16213b, 0xff202f52, 0xff2c3f6b,
                    0xff294d75, 0xff574589, 0xff3e4a7d, 0xff574589, 0xff7363c9,
                    0xffffffff, 0xffbcc8e8, 0xffffffff, false),
            new Theme("grafit", "Grafit", "Graphite", "Koyu gri ve çelik", "Charcoal & steel", "#353D47 → #596270",
                    0xff12161b, 0xff1c2229, 0xff262e38, 0xff36404d,
                    0xff353d47, 0xff596270, 0xff414a54, 0xff596270, 0xff628496,
                    0xffffffff, 0xffbec7d1, 0xffffffff, false),
            new Theme("seftali", "Şeftali", "Peach", "Açık şeftali ve pastel", "Light peach & pastel", "#FFD1A8 → #EAB8D0",
                    0xfffff3ec, 0xffffe6d9, 0xfffad8c8, 0xffeec5b2,
                    0xffffd1a8, 0xffeab8d0, 0xffebbdb0, 0xffd98fa5, 0xffc76b8a,
                    0xff2b1b18, 0xff6e4e46, 0xff2b1b18, true),
    };

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static Theme getTheme(Context context) {
        String id = prefs(context).getString("theme_id", "klasik");
        for (Theme t : THEMES) {
            if (t.id.equals(id)) return t;
        }
        return THEMES[0];
    }

    static void setThemeId(Context context, String id) {
        prefs(context).edit().putString("theme_id", id).apply();
    }

    static boolean isEnglish(Context context) {
        return "en".equals(prefs(context).getString("app_lang", "tr"));
    }

    static String getAppLang(Context context) {
        return prefs(context).getString("app_lang", "tr");
    }

    static void setAppLang(Context context, String lang) {
        prefs(context).edit().putString("app_lang", lang).apply();
    }

    static String getSpeechLang(Context context) {
        return prefs(context).getString("speech_lang", "tr-TR");
    }

    static void setSpeechLang(Context context, String localeTag) {
        prefs(context).edit().putString("speech_lang", localeTag).apply();
    }

    static boolean getShowShortcutsOnStart(Context context) {
        return prefs(context).getBoolean("shortcuts_on_start", false);
    }

    static void setShowShortcutsOnStart(Context context, boolean value) {
        prefs(context).edit().putBoolean("shortcuts_on_start", value).apply();
    }

    static int getPointerSensitivity(Context context) {
        return Math.max(0, Math.min(100, prefs(context).getInt("pointer_sensitivity", 50)));
    }

    static void setPointerSensitivity(Context context, int value) {
        prefs(context).edit().putInt("pointer_sensitivity", Math.max(0, Math.min(100, value))).apply();
    }

    static float getPointerMultiplier(Context context) {
        int s = getPointerSensitivity(context);
        return 0.45f + (s / 100f) * 1.55f;
    }

    static boolean isTapToClickEnabled(Context context) {
        return prefs(context).getBoolean("tap_to_click", true);
    }

    static void setTapToClickEnabled(Context context, boolean value) {
        prefs(context).edit().putBoolean("tap_to_click", value).apply();
    }

    static boolean isNaturalScrollEnabled(Context context) {
        return prefs(context).getBoolean("natural_scroll", false);
    }

    static void setNaturalScrollEnabled(Context context, boolean value) {
        prefs(context).edit().putBoolean("natural_scroll", value).apply();
    }

    static boolean isJarvisReplyVoiceEnabled(Context context) {
        return prefs(context).getBoolean("jarvis_reply_voice", true);
    }

    static void setJarvisReplyVoiceEnabled(Context context, boolean value) {
        prefs(context).edit().putBoolean("jarvis_reply_voice", value).apply();
    }

    static boolean isPresentationVolumeSwapped(Context context) {
        return prefs(context).getBoolean("presentation_volume_swapped", false);
    }

    static void setPresentationVolumeSwapped(Context context, boolean value) {
        prefs(context).edit().putBoolean("presentation_volume_swapped", value).apply();
    }

    static boolean isVoiceCommandEnabled(Context context) {
        return prefs(context).getBoolean("voice_command_enabled", true);
    }

    static void setVoiceCommandEnabled(Context context, boolean value) {
        prefs(context).edit().putBoolean("voice_command_enabled", value).apply();
    }

    static boolean isJarvisFeatureEnabled(Context context) {
        return prefs(context).getBoolean("jarvis_feature_enabled", true);
    }

    static void setJarvisFeatureEnabled(Context context, boolean value) {
        prefs(context).edit().putBoolean("jarvis_feature_enabled", value).apply();
    }

    static boolean isYouTubeSeekBackForwardEnabled(Context context) {
        return prefs(context).getBoolean("youtube_seek_back_forward", false);
    }

    static void setYouTubeSeekBackForwardEnabled(Context context, boolean value) {
        prefs(context).edit().putBoolean("youtube_seek_back_forward", value).apply();
    }

    static boolean isAutoRotateEnabled(Context context) {
        return prefs(context).getBoolean("auto_rotate", true);
    }

    static void setAutoRotateEnabled(Context context, boolean enabled, boolean currentlyPortrait) {
        SharedPreferences.Editor editor = prefs(context).edit().putBoolean("auto_rotate", enabled);
        if (!enabled) {
            editor.putBoolean("locked_portrait", currentlyPortrait);
        }
        editor.apply();
    }

    static boolean isLockedPortrait(Context context) {
        return prefs(context).getBoolean("locked_portrait", false);
    }

    static void applyOrientation(android.app.Activity activity) {
        if (isAutoRotateEnabled(activity)) {
            activity.setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_FULL_SENSOR);
        } else {
            activity.setRequestedOrientation(isLockedPortrait(activity)
                    ? android.content.pm.ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    : android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        }
    }

    static String t(Context context, String tr, String en) {
        return isEnglish(context) ? en : tr;
    }
}
