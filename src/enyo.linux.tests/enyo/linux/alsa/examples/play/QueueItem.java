package enyo.linux.alsa.examples.play;

import enyo.sound.pcm.PCMFormat;

import java.util.Optional;
import java.util.concurrent.CompletableFuture;

sealed interface QueueItem
    permits QueueItem.MarkerEnd, QueueItem.SampleData,
    QueueItem.FindTransformation {
    // Marks the end of the data stream and requests that the
    // player thread shuts down.
    static final QueueItem MARKER_END = new MarkerEnd();

    record MarkerEnd() implements QueueItem { }

    record SampleData(PlaylistEntry entry, long entrySampleOffset,
        byte[] data) implements QueueItem {

        // The target size for the data array.
        static final int SIZE = 16384;
    }

    /**
     * Discovers a reasonable transformation to a supported format on
     * the player thread.
     */
    record FindTransformation(PCMFormat source,
        CompletableFuture<Optional<FormatSupport.Transformation>> result)
        implements QueueItem {
        FindTransformation(PCMFormat source) {
            this(source, new CompletableFuture<>());
        }
    }
}
