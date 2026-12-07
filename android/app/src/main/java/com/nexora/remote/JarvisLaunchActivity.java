package com.nexora.remote;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Translucent floating animated Jarvis voice orb shown directly over the Home Screen
 * (or any active app) when triggered by holding/double-pressing the Side/Power key or ASSIST.
 * Does NOT force the user into the full landscape RemoteActivity.
 */
public final class JarvisLaunchActivity extends Activity {
    private static final int MIC_PERMISSION_REQ = 201;

    private final Handler main = new Handler(Looper.getMainLooper());
    private JarvisSpeaker speaker;
    private VoiceInput voiceInput;
    private JarvisOrbView orbView;
    private ImageView waveIcon;
    private TextView captionView;
    private TextView openAppButton;
    private boolean processingWindows;
    private boolean dismissed;
    private Runnable autoCloseRunnable;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= 27) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        WindowManager.LayoutParams lp = getWindow().getAttributes();
        lp.dimAmount = 0.42f;
        getWindow().setAttributes(lp);

        UzamPrefs.Theme theme = UzamPrefs.getTheme(this);
        boolean en = UzamPrefs.isEnglish(this);
        float d = getResources().getDisplayMetrics().density;

        FrameLayout backdrop = new FrameLayout(this);
        backdrop.setBackgroundColor(Color.TRANSPARENT);
        backdrop.setOnClickListener(v -> cancelAndClose());

        LinearLayout centerBox = new LinearLayout(this);
        centerBox.setOrientation(LinearLayout.VERTICAL);
        centerBox.setGravity(Gravity.CENTER_HORIZONTAL);
        centerBox.setClickable(false);

        // Animated floating voice orb container
        int orbBoxSize = Math.round(184 * d);
        FrameLayout orbFrame = new FrameLayout(this);
        orbView = new JarvisOrbView(this, theme);
        orbFrame.addView(orbView, new FrameLayout.LayoutParams(-1, -1));

        waveIcon = new ImageView(this);
        waveIcon.setImageResource(R.drawable.ic_voice_wave);
        waveIcon.setImageTintList(ColorStateList.valueOf(theme.iconTint));
        waveIcon.setScaleType(ImageView.ScaleType.FIT_CENTER);
        int iconSize = Math.round(42 * d);
        var iconLp = new FrameLayout.LayoutParams(iconSize, iconSize, Gravity.CENTER);
        orbFrame.addView(waveIcon, iconLp);

        orbFrame.setOnClickListener(v -> {
            if (processingWindows || (voiceInput != null && voiceInput.isListening())) {
                orbView.setDangerMode(true);
                cancelAndClose();
            } else {
                startJarvisFlow();
            }
        });
        centerBox.addView(orbFrame, new LinearLayout.LayoutParams(orbBoxSize, orbBoxSize));

        // Status pill below orb
        captionView = new TextView(this);
        captionView.setTextColor(theme.text);
        captionView.setTextSize(14.5f);
        captionView.setTypeface(null, Typeface.BOLD);
        captionView.setGravity(Gravity.CENTER);
        captionView.setMaxWidth(Math.round(300 * d));
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor((theme.card & 0x00ffffff) | 0xE6000000);
        pillBg.setCornerRadius(20 * d);
        pillBg.setStroke(Math.max(1, Math.round(d)), theme.cardStroke);
        captionView.setBackground(pillBg);
        captionView.setPadding(Math.round(18 * d), Math.round(10 * d), Math.round(18 * d), Math.round(10 * d));
        captionView.setText(en ? "Yes sir…" : "Evet efendim…");
        var capLp = new LinearLayout.LayoutParams(-2, -2);
        capLp.topMargin = Math.round(6 * d);
        centerBox.addView(captionView, capLp);

        // Optional "Open Uzam" pill (shown only when PC is not connected)
        openAppButton = new TextView(this);
        openAppButton.setText(en ? "Open Uzam to Connect" : "Bağlanmak için Uzam'ı Aç");
        openAppButton.setTextColor(theme.text);
        openAppButton.setTextSize(13);
        openAppButton.setTypeface(null, Typeface.BOLD);
        GradientDrawable btnBg = new GradientDrawable();
        btnBg.setColor(theme.button);
        btnBg.setCornerRadius(16 * d);
        openAppButton.setBackground(new RippleDrawable(
                ColorStateList.valueOf(theme.light ? 0x33000000 : 0x55ffffff), btnBg, null));
        openAppButton.setPadding(Math.round(16 * d), Math.round(10 * d), Math.round(16 * d), Math.round(10 * d));
        openAppButton.setVisibility(View.GONE);
        openAppButton.setOnClickListener(v -> {
            Intent launch = new Intent(this, RemoteActivity.class);
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
            startActivity(launch);
            finish();
        });
        var btnLp = new LinearLayout.LayoutParams(-2, -2);
        btnLp.topMargin = Math.round(12 * d);
        centerBox.addView(openAppButton, btnLp);

        var centerLp = new FrameLayout.LayoutParams(-2, -2, Gravity.CENTER);
        backdrop.addView(centerBox, centerLp);
        setContentView(backdrop);

        // Entrance animation
        centerBox.setAlpha(0f);
        centerBox.setScaleX(0.75f);
        centerBox.setScaleY(0.75f);
        centerBox.animate().alpha(1f).scaleX(1f).scaleY(1f).setDuration(220).start();

        speaker = new JarvisSpeaker(this);
        voiceInput = new VoiceInput(this);
        voiceInput.setOnRmsChanged(rms -> {
            float norm = Math.max(0f, Math.min(1f, (rms + 2f) / 12f));
            orbView.setAmplitude(norm);
            float scale = 1f + norm * 0.16f;
            waveIcon.setScaleX(scale);
            waveIcon.setScaleY(scale);
        });

        // Start right after entrance animation begins
        main.postDelayed(this::startJarvisFlow, 100);
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (!processingWindows && (voiceInput == null || !voiceInput.isListening())) {
            startJarvisFlow();
        }
    }

    private void startJarvisFlow() {
        if (dismissed) return;
        boolean en = UzamPrefs.isEnglish(this);
        if (!UzamPrefs.isJarvisFeatureEnabled(this)) {
            orbView.setAmplitude(0.1f);
            captionView.setText(en ? "Jarvis is disabled in Settings." : "Jarvis ayarlardan kapalı.");
            openAppButton.setVisibility(View.GONE);
            scheduleAutoClose(1600);
            return;
        }
        if (!RemoteActivity.isSessionReady()) {
            orbView.setAmplitude(0.15f);
            captionView.setText(en ? "Not connected to PC." : "Bilgisayara bağlı değil.");
            openAppButton.setVisibility(View.VISIBLE);
            return;
        }
        openAppButton.setVisibility(View.GONE);
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {android.Manifest.permission.RECORD_AUDIO}, MIC_PERMISSION_REQ);
            return;
        }
        captionView.setText(en ? "Yes sir…" : "Evet efendim…");
        orbView.setAmplitude(0.35f);
        speaker.speakGreeting(() -> {
            if (dismissed || isFinishing()) return;
            voiceInput.listen(
                    msg -> {
                        if (dismissed) return;
                        captionView.setText(msg);
                        if (!voiceInput.isListening() && !processingWindows) {
                            scheduleAutoClose(1600);
                        }
                    },
                    this::sendTranscriptToHost);
        });
    }

    private void sendTranscriptToHost(String transcript) {
        if (dismissed) return;
        boolean en = UzamPrefs.isEnglish(this);
        processingWindows = true;
        orbView.setAmplitude(0.5f);
        captionView.setText(en ? "Running: \"" + transcript + "\"…" : "İşleniyor: \"" + transcript + "\"…");
        boolean sent = RemoteActivity.sendVoiceFromOverlay(transcript, result -> main.post(() -> {
            if (dismissed) return;
            processingWindows = false;
            orbView.setAmplitude(0.15f);
            captionView.setText(result);
            scheduleAutoClose(1700);
        }));
        if (!sent) {
            processingWindows = false;
            captionView.setText(en ? "Could not send to Windows." : "Windows'a gönderilemedi.");
            openAppButton.setVisibility(View.VISIBLE);
        }
    }

    private void scheduleAutoClose(long delayMs) {
        if (autoCloseRunnable != null) main.removeCallbacks(autoCloseRunnable);
        autoCloseRunnable = () -> {
            if (!dismissed) {
                dismissed = true;
                finish();
                overridePendingTransition(0, android.R.anim.fade_out);
            }
        };
        main.postDelayed(autoCloseRunnable, delayMs);
    }

    private void cancelAndClose() {
        if (dismissed) return;
        dismissed = true;
        if (autoCloseRunnable != null) main.removeCallbacks(autoCloseRunnable);
        if (speaker != null) speaker.stop();
        if (voiceInput != null) voiceInput.cancel();
        if (processingWindows) {
            processingWindows = false;
            RemoteActivity.cancelVoiceFromOverlay();
        } else {
            RemoteActivity.clearOverlayCallback();
        }
        finish();
        overridePendingTransition(0, android.R.anim.fade_out);
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == MIC_PERMISSION_REQ && results.length > 0
                && results[0] == PackageManager.PERMISSION_GRANTED) {
            startJarvisFlow();
        } else {
            captionView.setText(UzamPrefs.isEnglish(this)
                    ? "Microphone permission required." : "Mikrofon izni gerekiyor.");
            scheduleAutoClose(1600);
        }
    }

    @Override protected void onDestroy() {
        if (autoCloseRunnable != null) main.removeCallbacks(autoCloseRunnable);
        if (orbView != null) orbView.stopAnimation();
        if (voiceInput != null) voiceInput.cancel();
        if (speaker != null) speaker.release();
        RemoteActivity.clearOverlayCallback();
        super.onDestroy();
    }

    /**
     * Smooth 60fps glowing voice orb with 3 concentric theme-colored pulse rings reacting to mic RMS.
     */
    private static final class JarvisOrbView extends View {
        private final UzamPrefs.Theme theme;
        private final Paint corePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final ValueAnimator animator;
        private float phase;
        private float targetAmp = 0.2f;
        private float smoothAmp = 0.2f;
        private boolean danger;

        JarvisOrbView(Context context, UzamPrefs.Theme theme) {
            super(context);
            this.theme = theme;
            ringPaint.setStyle(Paint.Style.STROKE);
            glowPaint.setStyle(Paint.Style.FILL);
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(2200);
            animator.setRepeatCount(ValueAnimator.INFINITE);
            animator.setInterpolator(new LinearInterpolator());
            animator.addUpdateListener(anim -> {
                phase = (float) anim.getAnimatedValue();
                smoothAmp += (targetAmp - smoothAmp) * 0.22f;
                invalidate();
            });
            animator.start();
        }

        void setAmplitude(float amp) {
            targetAmp = Math.max(0.08f, Math.min(1f, amp));
        }

        void setDangerMode(boolean danger) {
            this.danger = danger;
            invalidate();
        }

        void stopAnimation() {
            animator.cancel();
        }

        @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            updateCoreShader(w, h);
        }

        private void updateCoreShader(int w, int h) {
            int c1 = danger ? 0xffc62828 : theme.padStart;
            int c2 = danger ? 0xffe53935 : theme.padEnd;
            corePaint.setShader(new LinearGradient(0, 0, w, h, c1, c2, Shader.TileMode.CLAMP));
        }

        @Override protected void onDraw(Canvas canvas) {
            float cx = getWidth() / 2f;
            float cy = getHeight() / 2f;
            float maxR = Math.min(cx, cy);
            float baseCore = maxR * (0.44f + smoothAmp * 0.07f);
            int ringColor = danger ? 0xffff5252 : theme.accent;

            // Soft outer breathing aura
            glowPaint.setColor((ringColor & 0x00ffffff) | ((int) ((55 + smoothAmp * 65)) << 24));
            canvas.drawCircle(cx, cy, baseCore + maxR * (0.14f + smoothAmp * 0.14f), glowPaint);

            // 3 expanding ripple rings
            for (int i = 0; i < 3; i++) {
                float p = (phase + i / 3f) % 1f;
                float r = baseCore + p * (maxR - baseCore) * (0.78f + smoothAmp * 0.22f);
                int alpha = (int) ((1f - p) * (135 + smoothAmp * 95));
                ringPaint.setColor((ringColor & 0x00ffffff) | (Math.max(0, Math.min(255, alpha)) << 24));
                ringPaint.setStrokeWidth((2.6f - p * 1.4f) * getResources().getDisplayMetrics().density);
                canvas.drawCircle(cx, cy, r, ringPaint);
            }

            // Core theme-gradient circle
            if (danger) updateCoreShader(getWidth(), getHeight());
            canvas.drawCircle(cx, cy, baseCore, corePaint);
        }
    }
}
