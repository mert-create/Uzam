package com.nexora.remote;

import org.json.JSONException;
import org.json.JSONObject;

final class PresentationState {
    final boolean powerPointOpen;
    final boolean inSlideShow;
    final String presentationName;
    final int currentSlide;
    final int totalSlides;
    final String screenState;
    final String notes;
    final String savedFileName;

    PresentationState(String json) throws JSONException {
        JSONObject object = new JSONObject(json);
        powerPointOpen = object.getBoolean("powerPointOpen");
        inSlideShow = object.getBoolean("inSlideShow");
        presentationName = object.getString("presentationName");
        currentSlide = object.getInt("currentSlide");
        totalSlides = object.getInt("totalSlides");
        screenState = object.getString("screenState");
        notes = object.getString("notes");
        savedFileName = object.optString("savedFileName", "");
    }

    int previewSlide(int kind) {
        if (!powerPointOpen || currentSlide < 1 || currentSlide > totalSlides) return 0;
        return kind == 0 ? currentSlide : (currentSlide < totalSlides ? currentSlide + 1 : 0);
    }
}
