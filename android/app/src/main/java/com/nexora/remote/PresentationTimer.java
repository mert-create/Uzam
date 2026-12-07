package com.nexora.remote;

import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.InputType;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Locale;

final class PresentationTimer {
    private static final long MINUTE = 60_000L;
    private static final int[] PRESETS = {0, 5, 10, 15, 20};
    private final PresentationActivity owner;
    private long accumulated;
    // elapsedRealtime includes time spent asleep. A negative anchor means paused.
    private long startedAt = -1;
    private int targetMinutes;
    private boolean minuteSignalled;
    private boolean endSignalled;
    private boolean resumed;
    private TimerCard card;

    PresentationTimer(PresentationActivity owner, Bundle savedState) {
        this.owner = owner;
        Bundle state = savedState == null ? null : savedState.getBundle("presentation_timer");
        if (state != null) {
            accumulated = state.getLong("elapsed");
            startedAt = state.getLong("started_at", -1);
            targetMinutes = state.getInt("target");
            minuteSignalled = state.getBoolean("minute_signalled");
            endSignalled = state.getBoolean("end_signalled");
        }
    }

    void save(Bundle out) {
        Bundle state = new Bundle();
        state.putLong("elapsed", accumulated);
        state.putLong("started_at", startedAt);
        state.putInt("target", targetMinutes);
        state.putBoolean("minute_signalled", minuteSignalled);
        state.putBoolean("end_signalled", endSignalled);
        out.putBundle("presentation_timer", state);
    }

    View buildView(UzamPrefs.Theme theme) {
        if (card == null) card = new TimerCard(theme);
        else if (card.getParent() instanceof ViewGroup parent) parent.removeView(card);
        return card;
    }

    void release() {
        if (card != null && card.dialog != null) card.dialog.dismiss();
    }

    void resume() {
        resumed = true;
        if (card != null) card.run();
    }

    void pause() {
        resumed = false;
        if (card != null) card.removeCallbacks(card);
    }

    private long elapsed(long now) {
        return accumulated + (startedAt < 0 ? 0 : Math.max(0, now - startedAt));
    }

    private void toggle() {
        long now = SystemClock.elapsedRealtime();
        if (startedAt < 0) {
            startedAt = now;
        } else {
            accumulated = elapsed(now);
            startedAt = -1;
        }
        card.run();
    }

    private void reset() {
        startedAt = -1;
        accumulated = 0;
        minuteSignalled = false;
        endSignalled = false;
        card.run();
    }

    private void setTarget(int minutes) {
        if (minutes == targetMinutes) return;
        targetMinutes = minutes;
        long remaining = minutes * MINUTE - elapsed(SystemClock.elapsedRealtime());
        // Changing a goal mid-talk should only arm reminders still ahead of us.
        minuteSignalled = remaining < MINUTE;
        endSignalled = remaining <= 0;
        if (card != null) card.run();
    }

    private static String time(long millis) {
        long seconds = millis / 1000;
        return String.format(Locale.ROOT, "%02d:%02d", seconds / 60, seconds % 60);
    }

    private int dp(int value) {
        return Math.round(value * owner.getResources().getDisplayMetrics().density);
    }

    private final class TimerCard extends LinearLayout implements Runnable {
        private final UzamPrefs.Theme theme;
        private final boolean en;
        private final TextView display;
        private final Button play;
        private AlertDialog dialog;

        TimerCard(UzamPrefs.Theme theme) {
            super(owner);
            this.theme = theme;
            en = UzamPrefs.isEnglish(owner);
            setOrientation(HORIZONTAL);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(dp(5), dp(3), dp(5), dp(3));
            GradientDrawable panel = rounded(theme.card, 14);
            panel.setStroke(dp(1), theme.cardStroke);
            setBackground(panel);

            display = new TextView(owner);
            display.setGravity(Gravity.CENTER);
            display.setMaxLines(2);
            display.setIncludeFontPadding(false);
            display.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
            display.setAutoSizeTextTypeUniformWithConfiguration(10, 22, 1, TypedValue.COMPLEX_UNIT_SP);
            display.setBackground(ripple(theme.cardInner));
            display.setFocusable(true);
            display.setTooltipText(en ? "Set target duration" : "Hedef süre seç");
            display.setOnClickListener(v -> showTargets());
            addView(display, new LayoutParams(0, dp(48), 1));

            play = addControl(theme.button, v -> toggle());
            Button reset = addControl(theme.button, v -> reset());
            reset.setText("↺");
            reset.setContentDescription(en ? "Reset timer" : "Zamanlayıcıyı sıfırla");
            run();
        }

        private GradientDrawable rounded(int color, int radius) {
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(color);
            bg.setCornerRadius(dp(radius));
            return bg;
        }

        private RippleDrawable ripple(int color) {
            int ink = theme.light ? 0x22000000 : 0x33ffffff;
            return new RippleDrawable(ColorStateList.valueOf(ink), rounded(color, 10), null);
        }

        private Button addControl(int color, OnClickListener click) {
            Button button = new Button(owner);
            button.setBackground(ripple(color));
            button.setStateListAnimator(null);
            button.setMinWidth(0);
            button.setMinimumWidth(0);
            button.setPadding(0, 0, 0, 0);
            button.setTextSize(21);
            button.setTextColor(theme.iconTint);
            button.setOnClickListener(click);
            LayoutParams lp = new LayoutParams(dp(48), dp(48));
            lp.setMarginStart(dp(4));
            addView(button, lp);
            return button;
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            run();
        }

        @Override protected void onDetachedFromWindow() {
            removeCallbacks(this);
            super.onDetachedFromWindow();
        }

        @Override public void run() {
            removeCallbacks(this);
            long elapsed = elapsed(SystemClock.elapsedRealtime());
            boolean running = startedAt >= 0;
            long remaining = targetMinutes * MINUTE - elapsed;
            String reading = time(elapsed);
            int color = theme.text;
            if (targetMinutes > 0) {
                reading += " / " + time(targetMinutes * MINUTE);
                if (remaining <= 0) color = theme.light ? 0xffa52634 : 0xffff8585;
                else if (remaining <= MINUTE) color = theme.light ? 0xff835200 : 0xffffce67;
            }
            display.setText(reading);
            display.setTextColor(color);
            display.setContentDescription(reading + (en ? ". Set target duration" : ". Hedef süre seç"));
            play.setText(running ? "⏸︎" : "▶︎");
            play.setContentDescription(running
                    ? (en ? "Pause timer" : "Zamanlayıcıyı duraklat")
                    : (en ? "Start timer" : "Zamanlayıcıyı başlat"));

            if (running && resumed && card == this) {
                if (targetMinutes > 0 && isShown()) {
                    if (remaining <= 0 && !endSignalled) {
                        endSignalled = true;
                        minuteSignalled = true;
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    } else if (remaining <= MINUTE && !minuteSignalled) {
                        minuteSignalled = true;
                        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    }
                }
                postDelayed(this, 1000 - elapsed % 1000);
            }
        }

        private AlertDialog.Builder dialogBuilder() {
            return owner.dialog().setOnKeyListener((dialog, key, event) -> owner.handleVolumeKey(event));
        }

        private void showTargets() {
            String[] choices = new String[PRESETS.length + 1];
            int checked = PRESETS.length;
            for (int i = 0; i < PRESETS.length; i++) {
                int minutes = PRESETS[i];
                choices[i] = minutes == 0 ? (en ? "Stopwatch" : "Kronometre")
                        : minutes + (en ? " minutes" : " dakika");
                if (minutes == targetMinutes) checked = i;
            }
            choices[PRESETS.length] = en ? "Custom…" : "Özel…";
            dialog = dialogBuilder().setTitle(en ? "Target duration" : "Hedef süre")
                    .setSingleChoiceItems(choices, checked, (picker, which) -> {
                        picker.dismiss();
                        if (which == PRESETS.length) showCustomTarget();
                        else setTarget(PRESETS[which]);
                    }).setNegativeButton(en ? "Cancel" : "İptal", null).show();
        }

        private void showCustomTarget() {
            AlertDialog.Builder builder = dialogBuilder();
            EditText input = new EditText(builder.getContext());
            input.setSingleLine(true);
            input.setInputType(InputType.TYPE_CLASS_NUMBER);
            input.setHint(en ? "Minutes" : "Dakika");
            if (targetMinutes > 0) {
                input.setText(Integer.toString(targetMinutes));
                input.selectAll();
            }
            dialog = builder.setTitle(en ? "Custom duration" : "Özel süre").setView(input)
                    .setNegativeButton(en ? "Cancel" : "İptal", null)
                    .setPositiveButton(en ? "Set" : "Ayarla", null).show();
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
                int minutes = 0;
                try {
                    minutes = Integer.parseInt(input.getText().toString().trim());
                } catch (NumberFormatException ignored) {
                    // Empty or out-of-range input stays editable.
                }
                if (minutes <= 0) {
                    input.setError(en ? "Enter a positive whole number of minutes."
                            : "Dakikayı pozitif bir tam sayı olarak girin.");
                    return;
                }
                setTarget(minutes);
                dialog.dismiss();
            });
        }
    }
}
