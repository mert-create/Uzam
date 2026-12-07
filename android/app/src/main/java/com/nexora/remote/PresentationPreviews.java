package com.nexora.remote;

import android.app.Dialog;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.IntConsumer;

final class PresentationPreviews extends LinearLayout {
    private static final int MATCH = LayoutParams.MATCH_PARENT, WRAP = LayoutParams.WRAP_CONTENT;
    private final PresentationActivity owner;
    private final UzamPrefs.Theme theme;
    private final Tile current, next;
    private Dialog zoom;
    private ImageView enlarged;
    private TextView zoomPlaceholder;

    PresentationPreviews(PresentationActivity owner, UzamPrefs.Theme theme, IntConsumer navigate) {
        super(owner);
        this.owner = owner;
        this.theme = theme;
        setOrientation(VERTICAL);
        current = new Tile(null);
        next = new Tile(owner.t("Sonraki", "Next"));
        current.setOnClickListener(v -> openZoom());

        // Let the surrounding ScrollView take vertical drags, even when they start on a slide.
        OnTouchListener gestures = new OnTouchListener() {
            final int slop = ViewConfiguration.get(owner).getScaledTouchSlop();
            float startX, startY;
            boolean moved, canceled;

            @Override public boolean onTouch(View tile, MotionEvent event) {
                float dx = event.getRawX() - startX, dy = event.getRawY() - startY;
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        startX = event.getRawX();
                        startY = event.getRawY();
                        moved = canceled = false;
                        tile.getParent().requestDisallowInterceptTouchEvent(true);
                        break;
                    case MotionEvent.ACTION_MOVE:
                        if (Math.max(Math.abs(dx), Math.abs(dy)) > slop) moved = true;
                        if (Math.abs(dy) > slop && Math.abs(dy) >= Math.abs(dx)) {
                            canceled = true;
                            tile.getParent().requestDisallowInterceptTouchEvent(false);
                        }
                        break;
                    case MotionEvent.ACTION_POINTER_DOWN:
                    case MotionEvent.ACTION_CANCEL:
                        canceled = true;
                        tile.getParent().requestDisallowInterceptTouchEvent(false);
                        break;
                    case MotionEvent.ACTION_UP:
                        tile.getParent().requestDisallowInterceptTouchEvent(false);
                        if (!canceled && Math.abs(dx) >= Math.max(owner.dp(32), 2 * slop)
                                && Math.abs(dx) > Math.abs(dy)) {
                            navigate.accept(dx < 0 ? PresentationActivity.NEXT : PresentationActivity.PREVIOUS);
                        } else if (!canceled && !moved && Math.max(Math.abs(dx), Math.abs(dy)) <= slop
                                && tile == current && current.bitmap != null) {
                            tile.performClick();
                        }
                        break;
                    default:
                        break;
                }
                return true;
            }
        };
        current.setOnTouchListener(gestures);
        next.setOnTouchListener(gestures);
        setMotionEventSplittingEnabled(false);
    }

    void layout(boolean landscape, View inlineGoto) {
        detach(current);
        detach(next);
        detach(inlineGoto);
        removeAllViews();

        if (landscape) {
            LinearLayout topRow = new LinearLayout(owner);
            topRow.setOrientation(HORIZONTAL);
            topRow.setGravity(Gravity.TOP);
            topRow.addView(current, new LayoutParams(0, WRAP, 1.65f));
            LayoutParams nextLp = new LayoutParams(0, WRAP, 1f);
            nextLp.setMarginStart(owner.dp(6));
            topRow.addView(next, nextLp);
            addView(topRow, new LayoutParams(MATCH, WRAP));

            LayoutParams gotoLp = new LayoutParams(MATCH, WRAP);
            gotoLp.topMargin = owner.dp(6);
            addView(inlineGoto, gotoLp);
        } else {
            addView(current, new LayoutParams(MATCH, WRAP));

            LinearLayout bottomRow = new LinearLayout(owner);
            bottomRow.setOrientation(HORIZONTAL);
            bottomRow.setGravity(Gravity.CENTER_VERTICAL);
            bottomRow.addView(next, new LayoutParams(0, WRAP, 1.45f));
            LayoutParams gotoLp = new LayoutParams(0, WRAP, 1f);
            gotoLp.setMarginStart(owner.dp(6));
            bottomRow.addView(inlineGoto, gotoLp);

            LayoutParams rowLp = new LayoutParams(MATCH, WRAP);
            rowLp.topMargin = owner.dp(6);
            addView(bottomRow, rowLp);
        }
    }

    private static void detach(View view) {
        if (view != null && view.getParent() instanceof ViewGroup parent) {
            parent.removeView(view);
        }
    }

    void show(Bitmap currentBitmap, Bitmap nextBitmap, PresentationState state) {
        boolean closed = state != null && !state.powerPointOpen;
        boolean last = state != null && state.previewSlide(0) > 0 && state.currentSlide == state.totalSlides;
        String unavailable = owner.t("Önizleme yok", "No preview");
        current.bind(currentBitmap, closed
                ? owner.t("PowerPoint açık değil", "PowerPoint not open") : unavailable);
        next.bind(nextBitmap, last ? owner.t("Son slayt", "Last slide") : unavailable);
        current.setClickable(currentBitmap != null);
        current.setFocusable(currentBitmap != null);
        if (zoom != null) {
            if (state == null || state.previewSlide(0) == 0) closeZoom();
            else {
                if (currentBitmap == null) enlarged.setImageDrawable(null);
                else enlarged.setImageBitmap(currentBitmap);
                zoomPlaceholder.setVisibility(currentBitmap == null ? VISIBLE : GONE);
            }
        }
    }

    private final class Tile extends FrameLayout {
        final ImageView image;
        final TextView placeholder;
        final TextView cornerTag;
        Bitmap bitmap;

        Tile(String tagText) {
            super(owner);
            GradientDrawable background = owner.shape(theme.cardInner, 10);
            background.setStroke(owner.dp(1), theme.cardStroke);
            setBackground(background);
            setClipToOutline(true);

            image = new ImageView(owner);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            addView(image, new FrameLayout.LayoutParams(MATCH, MATCH));

            placeholder = owner.label("", 12, false);
            placeholder.setPadding(owner.dp(6), 0, owner.dp(6), 0);
            placeholder.setTextColor(theme.subText);
            placeholder.setGravity(Gravity.CENTER);
            addView(placeholder, new FrameLayout.LayoutParams(MATCH, MATCH));

            if (tagText != null) {
                cornerTag = new TextView(owner);
                cornerTag.setText(tagText);
                cornerTag.setTextSize(10);
                cornerTag.setTextColor(0xffffffff);
                cornerTag.setPadding(owner.dp(6), owner.dp(1), owner.dp(6), owner.dp(2));
                cornerTag.setBackground(owner.shape(0x88000000, 6));
                FrameLayout.LayoutParams tagLp = new FrameLayout.LayoutParams(WRAP, WRAP, Gravity.TOP | Gravity.START);
                tagLp.setMargins(owner.dp(4), owner.dp(4), 0, 0);
                addView(cornerTag, tagLp);
            } else {
                cornerTag = null;
            }
        }

        @Override protected void onMeasure(int widthSpec, int heightSpec) {
            int width = MeasureSpec.getSize(widthSpec);
            super.onMeasure(widthSpec, MeasureSpec.makeMeasureSpec(Math.round(width * 9f / 16f), MeasureSpec.EXACTLY));
        }

        void bind(Bitmap value, String message) {
            if (bitmap != value) {
                bitmap = value;
                if (value == null) image.setImageDrawable(null);
                else image.setImageBitmap(value);
            }
            placeholder.setText(message);
            placeholder.setVisibility(value == null ? VISIBLE : GONE);
        }
    }

    private void openZoom() {
        if (current.bitmap == null || zoom != null) return;
        Dialog dialog = new Dialog(owner, theme.light ? android.R.style.Theme_Material_Light_NoActionBar
                : android.R.style.Theme_Material_NoActionBar);
        LinearLayout panel = new LinearLayout(owner);
        panel.setOrientation(VERTICAL);
        panel.setGravity(Gravity.END);
        panel.setPadding(owner.dp(8), owner.dp(8), owner.dp(8), owner.dp(8));
        panel.setFitsSystemWindows(true);
        panel.setBackgroundColor(theme.bg);
        Button close = new Button(owner);
        close.setText(owner.t("Kapat", "Close"));
        close.setAllCaps(false);
        close.setTextColor(theme.text);
        close.setBackground(owner.shape(theme.button, 10));
        close.setOnClickListener(v -> dialog.dismiss());
        panel.addView(close, new LayoutParams(WRAP, WRAP));
        ImageView image = new ImageView(owner);
        image.setContentDescription(owner.t("Geçerli slayt", "Current slide"));
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setImageBitmap(current.bitmap);
        FrameLayout frame = new FrameLayout(owner);
        frame.addView(image, new FrameLayout.LayoutParams(MATCH, MATCH));
        zoomPlaceholder = owner.label(owner.t("Önizleme yok", "No preview"), 16, false);
        zoomPlaceholder.setGravity(Gravity.CENTER);
        zoomPlaceholder.setVisibility(GONE);
        frame.addView(zoomPlaceholder, new FrameLayout.LayoutParams(MATCH, MATCH));
        panel.addView(frame, new LayoutParams(MATCH, 0, 1));
        dialog.setContentView(panel);
        dialog.setOnKeyListener((d, key, event) -> owner.handleVolumeKey(event));
        dialog.setOnDismissListener(d -> {
            image.setImageDrawable(null);
            if (zoom == dialog) {
                zoom = null;
                enlarged = null;
                zoomPlaceholder = null;
            }
        });
        zoom = dialog;
        enlarged = image;
        dialog.show();
        Window window = dialog.getWindow();
        window.setLayout(MATCH, MATCH);
    }

    private void closeZoom() {
        if (zoom != null) {
            enlarged.setImageDrawable(null);
            zoom.dismiss();
            zoom = null;
            enlarged = null;
            zoomPlaceholder = null;
        }
    }

    void release() {
        closeZoom();
        current.bind(null, "");
        next.bind(null, "");
    }
}
