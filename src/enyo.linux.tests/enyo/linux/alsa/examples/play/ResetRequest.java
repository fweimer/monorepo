package enyo.linux.alsa.examples.play;

// Used for Global.resetRequests.
sealed interface ResetRequest permits SkipRequest, ResetRequest.Marker {
    enum Marker implements ResetRequest {
        DECODER_DONE,
        PLAYER_DONE,
        QUIT,
    }
}
