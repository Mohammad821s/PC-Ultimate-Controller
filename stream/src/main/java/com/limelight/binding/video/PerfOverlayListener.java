package com.limelight.binding.video;

public interface PerfOverlayListener {
    void onPerfUpdate(final String text);

    /** The same second in numbers: frames shown, frames lost on the way (percent), network round trip and decoding (ms). */
    default void onPerfNumbers(float fps, float lossPercent, int rttMs, float decodeMs) {}
}
