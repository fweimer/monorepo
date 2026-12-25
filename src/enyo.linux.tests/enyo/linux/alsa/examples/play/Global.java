package enyo.linux.alsa.examples.play;

import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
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
    final static URI PLAYLIST_END_MARKER= URI.create("file:///");

    // This is updated by the discovery thread as more playlist
    // entries are discovered.  It is used by the reporter thread
    // to calculate the playlist playing times.
    volatile double totalSeconds;

    // This is updated by the player thread each time an underflow
    // is encountered.  It is used by the reporter thread to
    // report underflows.
    final AtomicLong underflows = new AtomicLong();

    // Messages to be printed by the reporter thread.
    final LinkedBlockingQueue<String> messages = new LinkedBlockingQueue<>();

    // For the pending skip request that is handled by the player thread.
    // Set by the keyboard thread.
    final AtomicReference<SkipRequest> skipRequest = new AtomicReference<>();

    // For skip requests that need a queue reset.  The player thread
    // enqueues a queue-resetting skip request here and waits until
    // it sees QueueItem.MARKER_SKIP on its queue.
    final LinkedBlockingQueue<ResetRequest> resetRequests =
        new LinkedBlockingQueue<>();
}
