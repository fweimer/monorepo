package enyo.linux.alsa.examples.play;

import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Global state of the player.
 */
final class Global {
    Global(Playlist playlist) {
        staticPlaylist = playlist;
    }

    // Keeps track of support formats and their transformations.
    final FormatSupport formats = new FormatSupport();

    // Used by the discovery thread to populate the actual
    // playlist and its length.  Used by the reporter thread to
    // update the playback offset.
    final Playlist staticPlaylist;

    // The playlist, as expanded by the discovery thread.
    final GrowableList<PlaylistEntry> playlist = new GrowableList<>();

    // Last item in playlist.
    final static URL PLAYLIST_END_MARKER;
    static {
        try {
            PLAYLIST_END_MARKER = new URI("file:///").toURL();
        } catch (MalformedURLException | URISyntaxException e) {
            throw new InternalError(e);
        }
    }

    // This is updated by the discovery thread as more playlist
    // entries are discovered.  It is used by the reporter thread
    // to calculate the playlist playing times.
    volatile double totalSeconds;

    // This is updated by the player thread each time an underflow
    // is encountered.  It is used by the reporter thread to
    // report underflows.
    final AtomicLong underflows = new AtomicLong();

    // Error messages to be printed by the reporter thread.
    final LinkedBlockingQueue<String> errors = new LinkedBlockingQueue<>();

    enum State {
        // Decoding is running, so is playback.  Discovery may still
        // be in progress.
        RUNNING,
        // Decoding has completed.  Playback is running.  Discovery
        // must have completed, otherwise there would be more to decode.
        // The transition from RUNNING to EXITING is triggered by the
        // main/decoder thread.
        EXITING,
        // The user has requested termination.  This transition is
        // triggered by the keyboard thread.
        QUITTING;
    };
    final AtomicReference<State> state =
        new AtomicReference<>(State.RUNNING);
}
