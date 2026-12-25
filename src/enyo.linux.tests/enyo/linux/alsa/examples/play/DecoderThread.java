package enyo.linux.alsa.examples.play;

import enyo.linux.alsa.PCM;

import java.io.IOException;
import java.util.Arrays;

final class DecoderThread extends Thread {
    private final Global global;
    private final PlayerThread player;
    private final long skipSeconds;

    DecoderThread(Global global, PlayerThread player, long skipSeconds) {
        super("Sample decoder");
        this.global = global;
        this.player = player;
        this.skipSeconds = skipSeconds;
    }

    @Override
    public void run() {
        try {
            run0();
        } catch (IOException e) {
            try {
                global.messages.put("error: I/O: " + e.getMessage());
            } catch (InterruptedException e0) {
                interrupt();
            }
        } catch (InterruptedException e) {
            interrupt();
        }
    }

    private void run0() throws InterruptedException, IOException {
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
    }

    // Returns the new total sample count.
    private static void play(Global global, PlayerThread thread,
        PlaylistEntry entry0, double skipSeconds)
        throws IOException, InterruptedException {
        try (var decoded0 = DecodedStream.open(entry0.location().uri())) {
            var decoded = decoded0.reencode(global, thread)
                .orElseGet(() -> {
                        System.err.format("%s: unsupported: %s%n",
                            entry0.location().uri(), decoded0.format());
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
