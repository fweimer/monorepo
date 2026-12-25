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
                    .stream().map(Play::argToURI).toList());
            play(pcm, playlist);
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

        long offsetInSeconds = playlist.offsetInSeconds();

        try {
            RESETS: while (true) {
                var thr = new DecoderThread(
                    global, player, offsetInSeconds);
                thr.start();

                while (true) {
                    switch (global.resetRequests.take()) {
                    case SkipRequest request:
                        offsetInSeconds = (long) (
                            request.entry().playlistSecondsOffset()
                            + request.offsetInSeconds());
                        if (thr != null) {
                            thr.interrupt();
                            thr.join();
                        }
                        player.queue.put(QueueItem.MARKER_SKIP);
                        continue RESETS;
                    case ResetRequest.Marker m:
                        switch (m) {
                        case null -> new NullPointerException();
                        case ResetRequest.Marker.QUIT -> {
                            if (thr != null) {
                                thr.interrupt();
                                thr.join();
                            }
                            // Throw away the player queue, to speed
                            // up exiting.
                            player.queue.clear();
                            player.queue.put(QueueItem.MARKER_END);
                        }
                        case ResetRequest.Marker.DECODER_DONE -> {
                            thr.join();
                            thr = null;
                            player.queue.put(QueueItem.MARKER_END);
                        }
                        case ResetRequest.Marker.PLAYER_DONE -> {
                            player.join();
                            break RESETS;
                        }
                        }
                    }
                }
            }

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

    private static URI argToURI(String arg) {
        var file = new File(arg);
        if (arg.indexOf(':') < 0 // No schema part.
            || file.exists())
            return file.toURI();
        else
            return URI.create(arg);
    }
}
