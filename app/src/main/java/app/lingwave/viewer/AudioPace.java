package app.lingwave.viewer;

/** Hysteresis for a seekable video. Frames contain 100 ms of source audio. */
final class AudioPace {
    private AudioPace() {}
    static boolean hold(int frames,boolean held) {
        return held ? frames>5 : frames>=25;
    }
}
