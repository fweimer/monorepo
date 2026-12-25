package enyo.linux.alsa.examples.play;

sealed interface PlayPosition permits QueueItem.SampleData, SkipRequest {
    PlaylistEntry entry();
    double offsetInSeconds();
}
