package enyo.linux.alsa.examples;

import enyo.linux.Descriptor;
import enyo.io.terminfo.TermFile;
import enyo.io.terminfo.UntypedStringCapability;

import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.locks.ReentrantLock;

// Helper class to handle terminal output.  The special feature
// is that progress report message that can be cleared are supported.
final class Console {
    private final ReentrantLock lock = new ReentrantLock();
    private boolean lastWasProgress;
    private ByteBuffer buffer;
    private final int clearLength;
    private final CharsetEncoder encoder = StandardCharsets.UTF_8.newEncoder()
        .onMalformedInput(CodingErrorAction.REPLACE)
        .onUnmappableCharacter(CodingErrorAction.REPLACE);

    Console() {
        TermFile term = TermFile.current();
        byte[] carriageReturn =
            term.get(UntypedStringCapability.CARRIAGE_RETURN);
        byte[] clearToEOL =
            term.get(UntypedStringCapability.CLR_EOL);
        if (carriageReturn != null && clearToEOL != null) {
            clearLength = carriageReturn.length + clearToEOL.length;
            buffer = ByteBuffer.allocateDirect(clearLength + 16);
            buffer.put(carriageReturn);
            buffer.put(clearToEOL);
        } else {
            clearLength = 0;
            buffer = ByteBuffer.allocateDirect(16);
        }
    }

    boolean supportsProgress() {
        return clearLength > 0;
    }

    // Writes a mesage and emits a newline.
    void writeMessage(CharSequence message) {
        lock.lock();
        try {
            beginWrite();
            serialize(message);
            append((byte) '\n');
            endWrite();
            lastWasProgress = false;
        } finally {
            lock.unlock();
        }
    }

    // Writes the progress message and leaves the cursor at the end of
    // the line.  The message should not contain control sequences.
    void writeProgress(CharSequence message) {
        lock.lock();
        try {
            beginWrite();
            serialize(message);
            endWrite();
            lastWasProgress = true;
        } finally {
            lock.unlock();
        }
    }

    void clearLine() {
        writeProgress("");
    }

    private void beginWrite() {
        // Do not over write the clear sequence.
        buffer.clear().position(clearLength);
    }

    private void endWrite() {
        buffer.flip();
        if (!lastWasProgress)
            // Do not write the clear sequence.
            buffer.position(clearLength);
        while (buffer.hasRemaining()) {
            int count = Descriptor.stderr().write(buffer);
            // FIXME: Descriptor.write(ByteBuffer) does not follow the
            // convention.
            buffer.position(buffer.position() + count);
        }
    }

    private void serialize(CharSequence s) {
        var src = CharBuffer.wrap(s);
        int startPos = buffer.position();
        while (true) {
            var result = encoder.encode(src, buffer, true);
            if (result == CoderResult.UNDERFLOW)
                break;
            assert result ==CoderResult.OVERFLOW;
            buffer.position(startPos);
            grow();
        }
    }

    private void append(byte b) {
        if (!buffer.hasRemaining())
            grow();
        buffer.put(b);
    }

    // Grow the buffer while preserving its contents.
    private void grow() {
        var newBuffer = ByteBuffer.allocateDirect(2 * buffer.capacity());
        buffer.flip();
        newBuffer.put(buffer);
        buffer = newBuffer;
    }
}
