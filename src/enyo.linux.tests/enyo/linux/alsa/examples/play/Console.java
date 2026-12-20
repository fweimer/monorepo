package enyo.linux.alsa.examples.play;

import enyo.io.terminfo.TermFile;
import enyo.io.terminfo.UntypedStringCapability;
import enyo.linux.Descriptor;
import enyo.linux.Errno;
import enyo.linux.SyscallException;
import enyo.linux.Termios;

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

    private Termios originalTermios;

    private byte[] capHideCursor; // Set to null on first write.
    private byte[] capShowCursor;

    private final CharsetEncoder encoder = StandardCharsets.UTF_8.newEncoder()
        .onMalformedInput(CodingErrorAction.REPLACE)
        .onUnmappableCharacter(CodingErrorAction.REPLACE);

    Console() {
        try {
            originalTermios = Descriptor.stdin().tcgetattr();
        } catch (SyscallException e) {
            if (e.errno() != Errno.ENOTTY)
                throw e;
        }
        boolean tty = originalTermios != null;

        TermFile term = TermFile.current();
        byte[] carriageReturn =
            term.get(UntypedStringCapability.CARRIAGE_RETURN);
        byte[] clearToEOL = term.get(UntypedStringCapability.CLR_EOL);
        if (tty && carriageReturn != null && clearToEOL != null) {
            clearLength = carriageReturn.length + clearToEOL.length;
            buffer = ByteBuffer.allocateDirect(clearLength + 16);
            buffer.put(carriageReturn);
            buffer.put(clearToEOL);
        } else {
            clearLength = 0;
            buffer = ByteBuffer.allocateDirect(16);
        }

        byte[] capHideCursor = term.get(
            UntypedStringCapability.CURSOR_INVISIBLE);
        byte[] capShowCursor = term.get(UntypedStringCapability.CURSOR_NORMAL);
        if (!tty || capHideCursor == null || capShowCursor == null) {
            capHideCursor = null;
            capShowCursor = null;
        }
        this.capHideCursor = capHideCursor;
        this.capShowCursor = capShowCursor;

        if (capHideCursor != null) {
            var shutdownThread = new Thread(this::shutdownHandler);
            shutdownThread.setName("Console shutdown thread");
            Runtime.getRuntime().addShutdownHook(shutdownThread);
        }

        // Disable echo and canonical mode.
        Descriptor.stderr().tcsetattr(
            originalTermios.clone()
            .clear(Termios.LFlag.ECHO)
            .clear(Termios.LFlag.ECHOE)
            .clear(Termios.LFlag.ECHOK)
            .clear(Termios.LFlag.ECHONL)
            .clear(Termios.LFlag.ECHOCTL)
            .clear(Termios.LFlag.ICANON));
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
        // Hide the cursor.
        if (capHideCursor != null) {
            Descriptor.stderr().write(capHideCursor);
            capHideCursor = null;
        }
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
        while (true) {
            var result = encoder.encode(src, buffer, true);
            if (result == CoderResult.UNDERFLOW)
                break;
            assert result ==CoderResult.OVERFLOW;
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

    private void shutdownHandler() {
        try {
            if (capShowCursor != null)
                Descriptor.stderr().write(capShowCursor);
        } finally {
            if (originalTermios != null)
                Descriptor.stderr().tcsetattr(originalTermios);
        }
    }
}
