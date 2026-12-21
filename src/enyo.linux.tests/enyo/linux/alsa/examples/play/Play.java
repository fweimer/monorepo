package enyo.linux.alsa.examples.play;

import enyo.linux.alsa.PCM;
import enyo.linux.alsa.UnderflowException;
import enyo.sound.pcm.PCMTransformation;
import enyo.util.EnumBitSet;

import java.io.BufferedInputStream;
import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLConnection;
import java.nio.Buffer;
import java.nio.ByteOrder;
import java.nio.ShortBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Objects;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.stream.Collectors;

public final class Play {
    public static void main(String[] args)
        throws IOException, InterruptedException {
        int pos = 0;
        String deviceName = args[pos++];

        PCM.Device dev = new PCM.Device(deviceName);
        try (PCM pcm = new PCM(dev)) {
            Playlist playlist;
            if (args.length == 1)
                // Restore from a crash.
                playlist = new Playlist();
            else
                // Set a new playlist.
                playlist = new Playlist(
                    Arrays.asList(args).subList(1, args.length)
                    .stream().map(Play::argToURL).toList());
            play(pcm, playlist);
        }
    }

    private static URL argToURL(String arg) {
        var file = new File(arg);
        try {
            if (arg.indexOf(':') < 0 // No schema part.
                || file.exists())
                return file.toURI().toURL();
            else
                return new URI(arg).toURL();
        } catch (MalformedURLException e) {
            throw new UncheckedIOException(e);
        } catch (URISyntaxException e) {
            throw new UncheckedIOException(new IOException(e));
        }
    }

    private static void play(PCM pcm, Playlist playlist)
        throws IOException, InterruptedException {
        Global global = new Global(playlist);

        DiscoveryThread discovery = new DiscoveryThread(global);
        discovery.start();
        PlayerThread player = new PlayerThread(global, pcm);
        player.start();
        new KeyboardThread(global, player).start();
        ReporterThread reporter = new ReporterThread(global, player);
        reporter.start();

        try {
            // Skip part of the playlist that has already been played.
            long skipSeconds = playlist.offsetInSeconds();

            double totalSeconds = 0;
            for (int i = 0; ; ++i) {
                if (!global.playlist.sizeGreaterThan(i))
                    break;
                var entry = global.playlist.get(i);
                if (entry.playlistSecondsOffset() + entry.lengthInSeconds()
                    < skipSeconds)
                    // The file is skipped entirely.
                    continue;
                play(global, player, entry,
                    skipSeconds - entry.playlistSecondsOffset());
                if (global.state.getOpaque() != Global.State.RUNNING)
                    break;
            }
            if (player.exception == null) {
                var s = global.state.compareAndExchange(
                    Global.State.RUNNING, Global.State.EXITING);
                // If QUITTING, clear the queue to exit more quickly.
                if (s == Global.State.QUITTING)
                    player.queue.clear();
                player.queue.put(QueueItem.MARKER_END);
            }
            // This may block in the EXITING state.
            player.join();
            {
                Throwable exc = player.exception;
                if (exc != null) {
                    if (exc instanceof RuntimeException)
                        throw (RuntimeException) exc;
                    else if (exc instanceof Error)
                        throw (Error) exc;
                    else
                        throw new RuntimeException(exc);
                }
            }
        } finally {
            reporter.interrupt();
            reporter.join();
            discovery.interrupt();
            discovery.join();
        }
    }

    // Returns the new total sample count.
    private static void play(Global global, PlayerThread thread,
        PlaylistEntry entry0, double skipSeconds)
        throws IOException, InterruptedException {
        try (var decoded0 = DecodedStream.open(entry0.url())) {
            var decoded = decoded0.reencode(global, thread)
                .orElseGet(() -> {
                        System.err.format("%s: unsupported: %s%n",
                            entry0.url(), decoded0.format());
                        System.exit(1);
                        return null;
                    });

            // Apply the reencoding to the playlist entry.
            var entry = entry0.withFormat(decoded.format());

            int sampleSize = decoded.format().frame().frameSizeInBytes();
            long sampleCount = decoded.sampleCount();


            // Skip over the part that has already been played.
            long byteCount;
            if (skipSeconds > 0.0) {
                // Round to a whole frame/sample.
                long skipSamples =
                    (long) (skipSeconds * decoded.format().rate());
                byteCount = skipSamples * sampleSize;
                decoded.in().skipNBytes(byteCount);
            } else
                byteCount = 0;

            byte[] blob = new byte[QueueItem.SampleData.SIZE];
            while (global.state.getOpaque() == Global.State.RUNNING) {
                var buffer = decoded.in().fillBuffer(0);
                if (!buffer.hasRemaining()) {
                    break;
                }

                byte[] allocated = null;
                if (buffer.remaining() >= blob.length)
                    buffer.get(blob);
                else {
                    int copied = buffer.remaining();
                    buffer.get(blob, 0, copied);
                    do {
                        buffer = decoded.in().fillBuffer(0);
                        if (!buffer.hasRemaining()) {
                            allocated = Arrays.copyOf(blob, copied);
                            break;
                        }
                        int toCopy = Math.min(blob.length - copied,
                            buffer.remaining());
                        buffer.get(blob, copied, toCopy);
                        copied += toCopy;
                    } while (copied < blob.length);
                }
                if (allocated == null)
                    allocated = blob.clone();

                // If the player thread has failed, do not try to
                // submit more data (which could eventually block
                // without this check).
                if (thread.exception != null)
                    break;

                // Submit the data for playback.
                thread.queue.put(new QueueItem.SampleData(
                        entry, byteCount / sampleSize, allocated));

                byteCount += blob.length;
            }
        }
    }
}
