package enyo.linux.alsa.examples.play;

/**
 * Request to change to a different play position.
 *
 * The keyboard thread posts these requests via Global.skipRequest
 * to the player thread.  It may transfer queue-reset requests
 * to global.skipRequests for handling by the main thread.
 */
record SkipRequest(PlaylistEntry entry, double offsetInSeconds,
    boolean queueReset) implements PlayPosition, ResetRequest {
    static SkipRequest ofForward(PlaylistEntry entry) {
        return new SkipRequest(entry, 0.0, false);
    }

    static SkipRequest ofBackward(PlaylistEntry entry) {
        return new SkipRequest(entry, 0.0, true);
    }

    static SkipRequest of(PlayPosition item) {
        return switch (item) {
        case SkipRequest skipRequest -> skipRequest;
        case QueueItem.SampleData data ->
            new SkipRequest(data.entry(), data.offsetInSeconds(), false);
        };
    }

    SkipRequest withOffsetInSeconds(double offsetInSeconds) {
        return new SkipRequest(entry(), offsetInSeconds,
            queueReset || offsetInSeconds < offsetInSeconds());
    }

    SkipRequest withoutReset() {
        return new SkipRequest(entry(), offsetInSeconds(), false);
    }

    /**
     * Returns a skip request so that the offset is within range
     * of the corresponding playlist entry.
     */
    SkipRequest normalize(Global global) throws InterruptedException {
        PlaylistEntry entry = entry();
        double offset = offsetInSeconds;
        while (offset < 0.0) {
            if (entry.index() == 0)
                return new SkipRequest(entry, 0.0, queueReset);
            entry = global.playlist.get(entry.index() - 1);
            offset = entry.lengthInSeconds() + offset;
        }
        while (offset > entry.lengthInSeconds()) {
            if (!global.playlist.sizeGreaterThan(entry.index() + 1))
                return new SkipRequest(entry, Double.POSITIVE_INFINITY,
                                       queueReset);
            offset -= entry.lengthInSeconds();
            entry = global.playlist.get(entry.index() + 1);
        }
        if (entry == entry() && offset == offset)
            return this;
        else
            return new SkipRequest(entry, offset, queueReset);
    }
}
