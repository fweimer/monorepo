package enyo.linux.alsa.examples.play;

import java.net.MalformedURLException;
import java.net.URISyntaxException;
import java.net.URL;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

final class ReporterThread extends Thread {
    private final Global global;
    private final PlayerThread player;

    private final Console console = new Console();

    // The queue item from the previous loop iteration.  Used to
    // skip updates if there are no changes.
    private QueueItem.SampleData last;

    // Seconds for the current playlist entry.  Used to skip
    // updates if unchanged.
    private long currentSeconds = -1;
    private long totalSeconds = -1; // Written to by DiscoveryThread.
    private long remainingSeconds = -1;

    // The same, but for the entire playlist.
    private long fullCurrentSeconds = -1;
    private long fullTotalSeconds = -1;
    private long fullRemainingSeconds = -1;

    private final StringBuilder stringBuilder = new StringBuilder();

    ReporterThread(Global global, PlayerThread player) {
        super("Reporting player status");
        this.global = global;
        this.player = player;
    }

    @Override
    public void run() {
        long lastSeconds = -1;
        long lastUnderflows = 0;

        LinkedBlockingQueue<String> messages = global.messages;

        // Local cache of global.playlist, to avoid volatile
        // reads.
        Playlist playlist = null;


        while (true) {
            {
                String error;
                try {
                    // Hopefully a 100 ms delay results in fairly
                    // smooth updates.
                    error = messages.poll(100, TimeUnit.MILLISECONDS);
                } catch (InterruptedException e) {
                    break;
                }
                if (error != null) {
                    console.writeMessage(error);
                    lastSeconds = -1; // Trigger timestamp update.
                }
            }

            {
                long newUnderflows = global.underflows.get();
                if (newUnderflows != lastUnderflows) {
                    console.writeMessage("warning: underflow detected");
                    lastUnderflows = newUnderflows;
                    lastSeconds = -1; // Trigger timestamp update.
                }
            }

            QueueItem.SampleData current = player.current;
            if (current == null) {
                console.clearLine();
                last = null;
                continue;
            }

            if (current == last)
                continue;
            if (last == null || current.entry() != last.entry()) {
                outputNewPath(current);
                lastSeconds = -1; // Trigger timestamp update.
            }

            // None of this takes the kernel buffer size into
            // account, so it must not be too large.

            // Obtain a snapshot, so that the numbers are consistent.
            double totalSeconds0 = global.totalSeconds;

            if (console.supportsProgress()
                && checkForTimeChange(current, totalSeconds0)) {
                stringBuilder.delete(0, stringBuilder.length());
                boolean playListIncomplete = !global.playlist.isFrozen();

                stringBuilder.append('[');
                stringBuilder.append(current.entry().index() + 1);
                stringBuilder.append('/');
                stringBuilder.append(global.playlist.partialSize());
                if (playListIncomplete)
                    stringBuilder.append('+');
                stringBuilder.append("] ");

                appendMS(currentSeconds);
                stringBuilder.append(" of ");
                appendMS(totalSeconds);
                stringBuilder.append(" (");
                appendMS(remainingSeconds);
                stringBuilder.append("), total: ");
                appendMS(fullCurrentSeconds);
                stringBuilder.append(" of ");
                appendMS(fullTotalSeconds);
                if (playListIncomplete)
                    stringBuilder.append('+');
                stringBuilder.append(" (");
                appendMS(fullRemainingSeconds);
                if (playListIncomplete)
                    stringBuilder.append('+');
                stringBuilder.append(')');
                console.writeProgress(stringBuilder);
            }

            // Try to obtain the global playlist object.
            if (playlist == null)
                playlist = global.staticPlaylist;

            // Update the playback offset in the saved playlist.
            if (playlist != null
                && fullCurrentSeconds < Integer.MAX_VALUE)
                playlist.offsetInSeconds((int) fullCurrentSeconds);

            last = current;
        }
        console.clearLine();
    }

    // Writes the new path to System.out.  This message is not
    // overwritten by subsequent timestamp updates.
    private void outputNewPath(QueueItem.SampleData current) {
        String msg = abbreviatedURL(current).map(
            shortened -> String.format("info: %s/%s",
                pathPlaceholder(), shortened))
            .orElseGet(() -> String.format(
                    "info: %s", current.entry().location().uri()));
        console.writeMessage(msg);
    }

    // Returns the URL spec for abbreviation, or null if it is not
    // available.
    private static String getAbbreviatedSpec(URL url) {
        String path = url.getPath();
        int slash = path.lastIndexOf('/');
        if (slash >= 0 && slash != path.length() - 1)
            return path.substring(slash + 1);
        else if (!path.isEmpty())
            return path;
        else
            return null;
    }

    // Returns the abbreviated string (by sharing the prefix) if one
    // is available.
    private Optional<String> abbreviatedURL(QueueItem.SampleData current) {
        try {
            var url = current.entry().location().uri().toURL();
            String spec = getAbbreviatedSpec(url);
            // Prepent "./" to avoid interpreting file names containing
            // ':' as having a schema component.
            if (last != null && spec != null
                && last.entry().location().uri().resolve("./" + spec).toURL()
                .equals(url))
                return Optional.of(spec);
        } catch (MalformedURLException e) {
            // Fallthrough.
        }
        return Optional.empty();
    }

    // Returns the placeholder for the shortened path.  Use
    // Unicode if possible.
    private static String pathPlaceholder() {
        if (Charset.defaultCharset().equals(StandardCharsets.UTF_8))
            return "\u2026";
        else
            return "...";
    }

    private boolean checkForTimeChange(
        QueueItem.SampleData current, double newFullTotalSeconds0) {
        int framesPerSecond = current.entry().format().rate();
        long newCurrentSeconds = current.entrySampleOffset()
            / framesPerSecond;
        long newTotalSeconds = current.entry().sampleLength()
            / framesPerSecond;
        long newRemainingSeconds =
            (current.entry().sampleLength() - current.entrySampleOffset())
            / framesPerSecond;

        // The global timing data (across the playlist).
        double newFullCurrentSeconds0 =
            current.entry().playlistSecondsOffset()
            + (double) current.entrySampleOffset() / framesPerSecond;
        long newFullCurrentSeconds = (long) newFullCurrentSeconds0;
        long newFullTotalSeconds = (long) newFullTotalSeconds0;
        long newFullRemainingSeconds =
            (long) (newFullTotalSeconds0 - newFullCurrentSeconds0);

        boolean updated = newCurrentSeconds != currentSeconds
            || newTotalSeconds != totalSeconds
            || newRemainingSeconds != remainingSeconds
            || newFullCurrentSeconds != fullCurrentSeconds
            || newFullTotalSeconds != fullTotalSeconds
            || newFullRemainingSeconds != fullRemainingSeconds;
        currentSeconds = newCurrentSeconds;
        totalSeconds = newTotalSeconds;
        remainingSeconds = newRemainingSeconds;
        fullCurrentSeconds = newFullCurrentSeconds;
        fullTotalSeconds = newFullTotalSeconds;
        fullRemainingSeconds = newFullRemainingSeconds;
        return updated;
    }

    private void appendMS(long seconds) {
        long minutes = seconds / 60;
        seconds = seconds % 60;
        stringBuilder.append(minutes);
        stringBuilder.append(':');
        if (seconds < 10)
            stringBuilder.append('0');
        stringBuilder.append(seconds);
    }
}
