package com.starflower.monitor;

import android.graphics.Bitmap;
import android.graphics.Rect;

/**
 * Shared device interaction contract for modular automation scripts.
 * Keeps individual script modules decoupled from AccessibilityService internals.
 */
public interface AutomationHost {
    void checkActive(long token,String expectedPackage) throws Exception;
    Bitmap capture(long token) throws Exception;
    void tap(Rect target,long token,String expectedPackage) throws Exception;
    void swipe(float x1,float y1,float x2,float y2,long durationMs,long token,String expectedPackage) throws Exception;
    OcrEngine ocr() throws Exception;
    void status(String message);
    void notifyUser(String title,String body);
    void sleep(long millis,long token,String expectedPackage) throws Exception;
    void pressBack();
}
