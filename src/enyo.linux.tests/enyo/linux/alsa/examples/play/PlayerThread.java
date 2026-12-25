package enyo.linux.alsa.examples.play;

import enyo.linux.Errno;
import enyo.linux.SyscallException;
import enyo.linux.alsa.PCM;
import enyo.linux.alsa.UnderflowException;
import enyo.sound.pcm.PCMFormat;

import java.nio.ByteBuffer;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Thread that streams samples to the ALSA device.
 */
final class PlayerThread extends Thread {
    private final Global global;
    private final PCM pcm;
    final ArrayBlockingQueue<QueueItem> queue;
    volatile PlayPosition current;
    volatile Throwable exception;
    boolean suppressUnderflow;

    PlayerThread(Global global, PCM pcm) {
        super("Player");
        this.global = global;
        this.pcm = pcm;

        // Use at least 20 MB of memory for the queue, and target
        // 50% of maximum heap size.  This needs to be changed
        // once this is not the only queue (the player thread
        // queue should probably be shortest one).
        int heapPercent  = 50;
        long maxMemory = Runtime.getRuntime().maxMemory();
        if (maxMemory >= Long.MAX_VALUE / 100)
            // If this value is not available, use the currently
            // used memory as a reference, which is clearly hack,
            // but it gives us at least some number.
            maxMemory = Runtime.getRuntime().totalMemory();
        long targetBytes = maxMemory * heapPercent / 100;
        int lowerLimit = 20 * 1024 * 1024;
        if (targetBytes < lowerLimit)
            targetBytes = lowerLimit;

        // Estimate of the SampleData and array overhead.
        int overhead = 96;

        // Assume that each queue entry uses the maximum size for its
        // array.  Cap the queue length at a fraction of the maximum
        // array length.
        int queueLength = (int) Math.min(
            targetBytes / (QueueItem.SampleData.SIZE + overhead),
            Integer.MAX_VALUE / 16);

        queue = new ArrayBlockingQueue<>(queueLength);
    }

    @Override
    public void run() {
        PCMFormat pcmFormat = null;
        ByteBuffer buffer = null;

        try {
            while (true) {
                QueueItem.SampleData item;
                {
                    QueueItem item0 = queue.take();
                    if (item0 == QueueItem.MARKER_END) {
                        if (pcmFormat != null)
                            drain(buffer);
                        current = null;
                        break;
                    }
                    if (item0.getClass() != QueueItem.SampleData.class) {
                        handleNonSampleData(item0);
                        // Non-sample processing can reconfigure
                        // the playback device.
                        pcmFormat = null;
                        continue;
                    }
                    item = (QueueItem.SampleData) item0;
                }

                {
                    var skipRequest = global.skipRequest.getOpaque();
                    if (skipRequest != null) {
                        current = skipRequest;
                        if (pcmFormat != null) {
                            drain(buffer);
                            pcmFormat = null;
                        }
                        if (skipRequest.queueReset()) {
                            handleQueueReset(skipRequest);
                            continue;
                        } else if (item.entry().index()
                            < skipRequest.entry().index())
                            continue;
                        if (item.entry() == skipRequest.entry()) {
                            long sample = (long) (skipRequest.offsetInSeconds()
                                * item.entry().format().rate());
                            if (item.entrySampleOffset() < sample)
                                continue;
                        }
                        // After skipping, there is an expected delay
                        // until the data is available.  Skipping introduces
                        // a glitch anyway.
                        suppressUnderflow = true;
                        global.skipRequest.set(null);
                    }
                }

                // Do not use queuing with the reporter thread, to
                // avoid blocking.
                current = item;

                // If the format changes, adjust the PCM device.
                {
                    var currentFormat = item.entry().format();
                    if (currentFormat != pcmFormat
                        && !currentFormat.equals(pcmFormat)) {
                        if (pcmFormat != null)
                            drain(buffer);
                        var prep = FormatSupport.prepare(
                            pcm, currentFormat);
                        pcmFormat = currentFormat;

                        if (buffer == null
                            || buffer.capacity() != prep.periodBytes())
                            buffer = ByteBuffer.allocateDirect(
                                prep.periodBytes());
                    }
                }

                // It is necessary to-repacketize the audio data
                // because with just two periods per buffer, it is
                // necessary to fill one period exactly before
                // starting the next one.  Otherwise, buffer
                // underruns occur.
                for (int dataPos = 0; dataPos < item.data().length; ) {
                    int dataRemaining = item.data().length - dataPos;
                    int toCopy = Math.min(
                        dataRemaining, buffer.remaining());
                    buffer.put(item.data(), dataPos, toCopy);
                    if (!buffer.hasRemaining())
                        play(buffer);
                    dataPos += toCopy;
                }
            }
        } catch (InterruptedException e) {
            // Exit this thread.
        } catch (Throwable e) {
            exception = e;
        } finally {
            // Wake up the main thread.
            try {
                global.resetRequests.put(ResetRequest.Marker.PLAYER_DONE);
            } catch (InterruptedException e) {
                interrupt();
            }
        }
    }

    private void handleNonSampleData(QueueItem item) {
        if (item.getClass() == QueueItem.FindTransformation.class)
            findTransformation((QueueItem.FindTransformation) item);
    }

    private void findTransformation(QueueItem.FindTransformation ctx) {
        Optional<FormatSupport.Transformation> tf;
        // The device must be in the OPEN or SETUP state, so that
        // refinement can succeed.  The drop() method moves from the
        // PREPARED state to the SETUP state.
        try {
            try {
                pcm.drop();
            } catch (SyscallException e) {
                if (e.errno() != Errno.EBADFD)
                    throw e;
                // EBADFD here likely means the device was in the OPEN
                // state, where drop() is invalid.  Refinement will
                // succeed from the OPEN state.
            }
            try {
                tf = global.formats.findTransformation(pcm, ctx.source());
            } catch (Throwable e) {
                ctx.result().completeExceptionally(e);
                return;
            }
            ctx.result().complete(tf);
        } catch (Throwable e) {
            ctx.result().completeExceptionally(e);
        }
    }

    private void handleQueueReset(SkipRequest request)
        throws InterruptedException {
        queue.clear();
        global.resetRequests.put(request);
        while (true) {
            var e = queue.take();
            if (e == QueueItem.MARKER_SKIP) {
                global.skipRequest.set(request.withoutReset());
                return;
            }
        }
    }

    // Writes the data up to buffer.position() to the device.
    // Afterwards, reset the buffer position and the limit to the
    // capacity.
    private void play(ByteBuffer buffer) {
        buffer.flip();
        while (buffer.hasRemaining()) {
            try {
                pcm.writeInterleaved(buffer);
            } catch (UnderflowException e) {
                if (!suppressUnderflow)
                    global.underflows.incrementAndGet();
                pcm.prepare();
            }
            // After playing any data, further underflows should be reported.
            suppressUnderflow = false;
        }
        buffer.clear();
    }

    // Plays the buffer contents and write until all playing has
    // completed.
    private void drain(ByteBuffer buffer) {
        if (buffer != null)
            play(buffer);
        pcm.drain();
    }
}
