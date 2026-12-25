package enyo.linux.alsa.examples.play;

import enyo.io.BufferInput;
import enyo.sound.flac.FlacException;
import enyo.sound.flac.FlacInput;
import enyo.sound.pcm.PCMFormat;

import java.io.Closeable;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.net.URLConnection;
import java.nio.ByteBuffer;
import java.util.Optional;
import java.util.concurrent.ExecutionException;

record DecodedStream(BufferInput in, PCMFormat format,
    long sampleCount) implements Closeable {
    public void close() throws IOException {
        in.close();
    }

    static DecodedStream open(URI uri) throws IOException {
        URLConnection conn = uri.toURL().openConnection();
        InputStream in = conn.getInputStream();
        try {
            var result = open0(conn, in);
            in = null;
            return result;
        } finally {
            if (in != null)
                in.close();
        }
    }


    static DecodedStream open0(
        URLConnection conn, InputStream in0) throws IOException {
        BufferInput in = BufferInput.wrap(in0);

        PCMFormat pcm = null;
        long sampleCount = 0;
        ByteBuffer buffer = in.fillBuffer(WaveFormat.MINIMUM_HEADER_SIZE);
        int oldPosition = buffer.position();

        IOException wavException = null;
        try {
            WaveFormat format = WaveFormat.getHeader(buffer);
            if (conn.getContentLengthLong() >= 0
                && conn.getContentLengthLong() != format.expectedFileSize())
                wavException = new IOException(
                    conn.getURL() + ": expected file size "
                    + format.expectedFileSize()
                    + ", got " + conn.getContentLengthLong());
            else {
                pcm = format.format();
                sampleCount = format.sampleCount();
            }
        } catch (IOException e) {
            wavException = e;
        }

        if (wavException != null)
            try {
                buffer.position(oldPosition);
                FlacInput flac = new FlacInput(in);
                sampleCount = flac.streaminfo().totalSamples();
                if (sampleCount == 0)
                    throw new FlacException(
                        conn.getURL() + ": unknown total samples count");
                pcm = flac.format();
                in = flac;
            } catch (Throwable e) {
                e.addSuppressed(wavException);
                throw e;
            }

        return new DecodedStream(in, pcm, sampleCount);
    }

    Optional<DecodedStream> reencode(Global global, PlayerThread player)
        throws InterruptedException {
        // Check to see if a cached result is available (without
        // querying the PCM device).
        {
            var cached = global.formats.findTransformation(format());
            if (cached.isPresent())
                return transform(cached.get());
        }

        // The format is not directly supported.  Try to find a
        // supported transformation using the player thread.
        var item = new QueueItem.FindTransformation(format());
        player.queue.put(item);
        Optional<FormatSupport.Transformation> result;
        try {
            result = item.result().get();
        } catch (ExecutionException e) {
            var e1 = e.getCause();
            if (e1 instanceof RuntimeException)
                throw (RuntimeException) e1;
            else
                throw new RuntimeException(e);
        }
        return transform(result);
    }

    private Optional<DecodedStream> transform(
        Optional<FormatSupport.Transformation> tf) {
        return tf.map(tf1 -> new DecodedStream(
                tf1.transformer().apply(in()),
                tf1.destination(),
                // The number of samples is unchanged by the transformation.
                sampleCount()));
    }
}
