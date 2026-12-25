package enyo.linux.alsa.examples.play;

record SkipRequest(PlaylistEntry entry, double offsetInSeconds)
    implements PlayPosition {
    SkipRequest(PlaylistEntry entry) {
        this(entry, 0.0);
    }

    static SkipRequest of(PlayPosition item) {
        return switch (item) {
        case SkipRequest skipRequest -> skipRequest;
        case QueueItem.SampleData data ->
            new SkipRequest(data.entry(), data.offsetInSeconds());
        };
    }

    SkipRequest withOffsetInSeconds(double offsetInSeconds) {
        return new SkipRequest(entry(), offsetInSeconds);
    }

    SkipRequest normalize(Global global) throws InterruptedException {
        PlaylistEntry entry = entry();
        double offset = offsetInSeconds;
        while (offset < 0.0) {
            if (entry.index() == 0)
                return new SkipRequest(entry, 0.0);
            entry = global.playlist.get(entry.index() - 1);
            offset = entry.lengthInSeconds() - offset;
        }
        while (offset > entry.lengthInSeconds()) {
            if (!global.playlist.sizeGreaterThan(entry.index() + 1))
                return new SkipRequest(entry, Double.POSITIVE_INFINITY);
            offset -= entry.lengthInSeconds();
            entry = global.playlist.get(entry.index() + 1);
        }
        if (entry == entry() && offset == offset)
            return this;
        else
            return new SkipRequest(entry, offset);
    }
}
