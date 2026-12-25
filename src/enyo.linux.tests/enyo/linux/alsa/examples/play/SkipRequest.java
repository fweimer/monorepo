package enyo.linux.alsa.examples.play;

record SkipRequest(PlaylistEntry entry, double offsetInSeconds) {
    SkipRequest(PlaylistEntry entry) {
        this(entry, 0.0);
    }
}
