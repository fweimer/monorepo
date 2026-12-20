package enyo.linux.tests;

import enyo.linux.Descriptor;
import enyo.linux.Errno;
import enyo.linux.OpenFlag;
import enyo.linux.Pipe;
import enyo.linux.RawSyscalls;
import enyo.linux.SyscallException;
import enyo.linux.Termios;
import enyo.linux.Whence;

import enyo.io.function.IOBiConsumer;
import enyo.io.function.IOFunction;
import enyo.io.TempDirectory;
import enyo.io.TempFile;

import enyo.testing.Test;
import enyo.testing.Checks;
import enyo.testing.Testing;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.ValueLayout;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;

public final class TestDescriptor {
    @Test
    public static void testOfBad(Testing t) {
        t.expect(() -> Descriptor.of(-1),
            IllegalArgumentException.class);
        t.expect(() -> Descriptor.of(-2),
            IllegalArgumentException.class);
        t.expect(() -> Descriptor.of(-100),
            IllegalArgumentException.class);
        t.expect(() -> Descriptor.of(Integer.MIN_VALUE),
            IllegalArgumentException.class);
    }

    @Test
    public static void testOfStd(Testing t) {
        t.examine(Descriptor.of(0)).isSame(Descriptor.stdin());
        t.examine(Descriptor.of(1)).isSame(Descriptor.stdout());
        t.examine(Descriptor.of(2)).isSame(Descriptor.stderr());
        t.examine(Descriptor.ofShared(0)).isSame(Descriptor.stdin());
        t.examine(Descriptor.ofShared(1)).isSame(Descriptor.stdout());
        t.examine(Descriptor.ofShared(2)).isSame(Descriptor.stderr());
        t.examine(Descriptor.stdin().raw()).is(0);
        t.examine(Descriptor.stdout().raw()).is(1);
        t.examine(Descriptor.stderr().raw()).is(2);

        // These should do nothing.
        Descriptor.stdin().close();
        Descriptor.stdout().close();
        Descriptor.stderr().close();
        Descriptor.stdin().blocking(); // Validates the descriptor is valid.
        Descriptor.stdout().blocking();
        Descriptor.stderr().blocking();

        t.examine(Descriptor.of(0)).map(Descriptor::toString).is(
            "Descriptor.stdin()");
        t.examine(Descriptor.of(1)).map(Descriptor::toString).is(
            "Descriptor.stdout()");
        t.examine(Descriptor.of(2)).map(Descriptor::toString).is(
            "Descriptor.stderr()");

        // Duplicate should create a descriptor outside the standard range.
        try (var d = Descriptor.stdin().dup()) {
            t.examine(d)
                .map(Descriptor::toString,
                    e -> e.check(Checks.startsWith("Descriptor.of(")))
                .mapToInt(Descriptor::raw)
                .check(Checks.greaterThan(2));
        }
    }

    @Test
    public static void testOfShared(Testing t) {
        t.examine(17)
            .mapToObj(Descriptor::ofShared)
            .map(Descriptor::toString)
            .is("Descriptor.ofShared(17)");
        t.examine(Descriptor.stdin()).map(Descriptor::isShared).is(true);
        t.examine(Descriptor.closed()).map(Descriptor::isShared).is(false);
        try (var d = Descriptor.stdin().dup()) {
            t.examine(d).map(Descriptor::isShared).is(false);
        }
    }

    @Test
    public static void testOpen(Testing t) throws IOException {
        try (TempDirectory dir = TempDirectory.withPrefix(
            "enyo-linux-Descriptor-")) {
            testOpen(t, dir); // Separate to check declared exceptions.
        }
    }

    private static void testOpen(Testing t, TempDirectory dir) {
        Path aPath = dir.resolve("a");

        // Without O_CREATE, the file is not created.
        t.expect(() -> Descriptor.open(aPath, OpenFlag.O_RDONLY),
            SyscallException.class)
            .check(Helpers.errno(Errno.ENOENT));
        t.assertFalse(Files.exists(aPath));
        t.expect(() -> Descriptor.open(aPath, OpenFlag.O_WRONLY),
            SyscallException.class)
            .check(Helpers.errno(Errno.ENOENT));
        t.assertFalse(Files.exists(aPath));
        t.expect(() -> Descriptor.open(aPath, OpenFlag.O_RDWR),
            SyscallException.class)
            .check(Helpers.errno(Errno.ENOENT));
        t.assertFalse(Files.exists(aPath));

        // The file has been created.
        try (var fd = Descriptor.open(aPath, OpenFlag.O_WRONLY,
            OpenFlag.O_CREAT(0600))) {
            t.expect(() -> fd.read(new byte[0]),
                SyscallException.class)
                .check(Helpers.errno(Errno.EBADF));
            fd.write("example\n".getBytes());
        }
        t.examine(IOFunction.of(Files::readAllBytes).apply(aPath))
            .check(Checks.byteArrayEquals("example\n".getBytes()));

        try (var fd = Descriptor.open(aPath, OpenFlag.O_RDONLY)) {
            var buf = ByteBuffer.allocate(10);
            buf.position(1);
            t.examine(fd.read(buf)).is(8);
            buf.limit(9);
            t.examine(buf)
                .check(Checks.byteBufferEquals("example\n".getBytes()));
        }

    }

    @Test
    public static void testLseek(Testing t) throws IOException {
        try (var tmp = TempFile.create("enyo.linux-TestDescriptor-", ".tmp");
            var d = Descriptor.open(tmp.path(), OpenFlag.O_RDWR);
            var f = new RandomAccessFile(tmp.path().toString(), "rw")) {

            IOBiConsumer<Long, Integer> verify = (offset, expected) -> {
                f.getChannel().position(offset);
                int actual = f.readUnsignedByte();
                t.examine(actual).equals(expected);
            };

            var random = new Random();
            long maxPos = 0;
            for (int i = 1; i < 256; ++i) {
                // Larger than 2**32, but still small enough to be
                // supported by all file systems.
                long pos = random.nextLong(1L << 36);
                maxPos = Math.max(pos + 3, maxPos);
                t.examine(d.lseek(pos, Whence.SEEK_SET)).is(pos);
                t.examine(d.write(new byte[] { (byte) i })).is(1);
                verify.accept(pos, i);
                // Relative to the pos + 1 position after the write.
                t.examine(d.lseek(1, Whence.SEEK_CUR)).is(pos + 2);
                int b = ((i + 1) % 255) + 1; // Avoid zero value.
                t.examine(d.write(new byte[] { (byte) b })).is(1);
                t.examine(d.lseek(0, Whence.SEEK_CUR)).is(pos + 3);
                verify.accept(pos, b);
                t.examine(d.lseek(-4, Whence.SEEK_CUR)).is(pos - 1);
                b = ((i + 2) % 255) + 1;
                t.examine(d.write(new byte[] { (byte) b })).is(1);
                verify.accept(pos - 1, b);
            }

            t.examine(d.lseek(-1, Whence.SEEK_END)).is(maxPos - 1);
            t.examine(d.write(new byte[1])).is(1);
            verify.accept(maxPos -1, 0);

            {
                // Check that this is a hole (zero data).
                long pos = d.lseek(1, Whence.SEEK_HOLE);
                t.examine(pos).check(Checks.greaterThan(0L));
                f.getChannel().position(pos);
                t.examine(f.readUnsignedByte()).is((byte) 0);

                // Check that there is data written after the hole.
                // (We never write zero bytes above.)  Assume that the
                // block size is 16 MiB or less.
                long pos1 = d.lseek(pos, Whence.SEEK_DATA);
                t.examine(pos1).check(Checks.greaterThan(pos));
                f.getChannel().position(pos1);
                boolean found = false;
                for (int i = 0; i < (16 << 20); ++i)
                    if (f.readUnsignedByte() != 0) {
                        found = true;
                        break;
                    }
                t.assertTrue(found);
            }
        }
    }

    @Test
    public static void testLseekPipe(Testing t) throws IOException {
        try (var pipe = new Pipe()) {
            t.expect(() -> pipe.readEnd().lseek(0, Whence.SEEK_CUR),
                SyscallException.class)
                .map(SyscallException::errno)
                .is(Errno.ESPIPE);
        }
    }

    @Test
    public static void testPipeClose(Testing t) {
        try (var pipe = new Pipe()) {
            pipe.readEnd().close();
            pipe.writeEnd().close();
        }
    }

    @Test
    public static void testPipeWriteRead(Testing t) {
        try (var pipe = new Pipe();
             var arena = Arena.ofConfined()) {
            byte[] input = "example".getBytes();
            t.examine(pipe.writeEnd().write(
                arena.allocateFrom(ValueLayout.JAVA_BYTE, input)))
                .is(input.length);
            t.examine(input)
                .check(Checks.byteArrayEquals("example".getBytes()));

            var output = arena.allocate(
                ValueLayout.JAVA_BYTE, input.length + 1);
            output.set(ValueLayout.JAVA_BYTE, input.length, (byte) '@');
            t.examine(pipe.readEnd().read(output))
                .is(input.length);
            t.examine(output.toArray(ValueLayout.JAVA_BYTE))
                .check(Checks.byteArrayEquals("example@".getBytes()));
        }
    }

    @Test
    public static void testPipeWriteReadByteBuffer(Testing t) {
        for (int shift = 0; shift < 1; ++shift) {
            testPipeWriteReadByteBuffer(t, false, shift);
            testPipeWriteReadByteBuffer(t, true, shift);
        }
    }

    @Test
    public static void testOpenpt(Testing t) {
        try (var fd = Descriptor.openpt()) {
            t.examine(fd).map(Descriptor::isatty).is(true);
            t.examine(fd)
                .map(Descriptor::ptsname)
                .map(Path::toString)
                .check(Checks.startsWith("/dev/pts/"));
            t.examine(fd)
                .map(Descriptor::tcgetwinsize)
                .map(Termios.Winsize::toString)
                .is("Winsize[row=0, col=0, xpixel=0, ypixel=0]");
            fd.tcsetwinsize(
                new Termios.Winsize(1, 2, 3, 4));
            t.examine(fd)
                .map(Descriptor::tcgetwinsize)
                .map(Termios.Winsize::toString)
                .is("Winsize[row=1, col=2, xpixel=3, ypixel=4]");
            fd.tcsetwinsize(
                new Termios.Winsize(0xffff, 0xfffe, 0xfffd, 0xfffc));
            t.examine(fd)
                .map(Descriptor::tcgetwinsize)
                .map(Termios.Winsize::toString)
                .is("Winsize[row=65535, col=65534,"
                    + " xpixel=65533, ypixel=65532]");
            // Stil locked.
            t.expect(() -> Descriptor.open(fd.ptsname(),
                    OpenFlag.O_RDWR, OpenFlag.O_NOCTTY),
                SyscallException.class)
                .map(SyscallException::errno)
                .is(Errno.EIO);
            // Unlock.
            t.examine(fd)
                .map(Descriptor::unlockpt)
                .isSame(fd);
            try (var fds = Descriptor.open(fd.ptsname(),
                    OpenFlag.O_RDWR, OpenFlag.O_NOCTTY)) {
                t.examine(fds).map(Descriptor::isatty).is(true);
                // Set multiplexer side.
                fd.tcsetwinsize(
                    new Termios.Winsize(1, 2, 3, 4));
                // The service side follows.
                t.examine(fds)
                    .map(Descriptor::tcgetwinsize)
                    .map(Termios.Winsize::toString)
                    .is("Winsize[row=1, col=2, xpixel=3, ypixel=4]");
                // And vice versa.
                fds.tcsetwinsize(
                    new Termios.Winsize(11, 22, 33, 44));
                t.examine(fd)
                    .map(Descriptor::tcgetwinsize)
                    .map(Termios.Winsize::toString)
                    .is("Winsize[row=11, col=22, xpixel=33, ypixel=44]");
                // Not a multiplexer.
                t.expect(() -> fds.unlockpt(),
                    SyscallException.class)
                    .map(SyscallException::errno)
                    .is(Errno.ENOTTY);
            }
        }
    }

    @Test
    public static void testOpenpty(Testing t) {
        try (var fd = Descriptor.openpt()) {
            // Unlocking is required.
            t.expect(() -> fd.openpty(),
                SyscallException.class)
                .map(SyscallException::errno)
                .is(Errno.EIO);
            fd.unlockpt();
            try (var fds = fd.openpty()) {
                t.examine(fds).map(Descriptor::isatty).is(true);
            }
        }
    }

    @Test
    public static void testIsatty(Testing t) {
        try (var fd = Descriptor.open(Path.of("/dev/null"), OpenFlag.O_RDWR)) {
            t.examine(fd).map(Descriptor::isatty).is(false);
        }
    }

    @Test
    public static void testBlocking(Testing t) {
        try (var d = Descriptor.open(Path.of("/dev/null"), OpenFlag.O_RDONLY)) {
            t.examine(d).map(Descriptor::blocking).is(true);
            t.examine(d.blocking(false)).isSame(d);
            t.examine(d).map(Descriptor::blocking).is(false);
            t.examine(d.blocking(true)).isSame(d);
            t.examine(d).map(Descriptor::blocking).is(true);
            // Duplicates share the O_NONBLOCK flag.
            try (var d1 = d.dup()) {
                t.examine(d1).map(Descriptor::blocking).is(true);
                t.examine(d1.blocking(false)).isSame(d1);
                t.examine(d).map(Descriptor::blocking).is(false);
                t.examine(d1).map(Descriptor::blocking).is(false);
            }
        }
        try (var d = Descriptor.open(Path.of("/dev/null"), OpenFlag.O_RDONLY,
                                     OpenFlag.O_NONBLOCK)) {
            t.examine(d).map(Descriptor::blocking).is(false);
            t.examine(d.blocking(true)).isSame(d);
            t.examine(d).map(Descriptor::blocking).is(true);
            t.examine(d.blocking(false)).isSame(d);
            t.examine(d).map(Descriptor::blocking).is(false);
        }

        try (var pipe = new Pipe()) {
            t.examine(pipe.readEnd()).map(Descriptor::blocking).is(true);
            t.examine(pipe.writeEnd()).map(Descriptor::blocking).is(true);

            t.examine(pipe.readEnd().blocking(false)).isSame(pipe.readEnd());
            t.examine(pipe.readEnd()).map(Descriptor::blocking).is(false);
            t.examine(pipe.writeEnd()).map(Descriptor::blocking).is(true);
        }

        try (var pipe = new Pipe(OpenFlag.O_NONBLOCK)) {
            // Check that non-blocking mode is actually active.
            {
                byte[] buf = new byte[16];
                t.expect(() -> pipe.readEnd().read(buf),
                    SyscallException.class)
                    .map(SyscallException::errno)
                    .is(Errno.EAGAIN);
            }

            t.examine(pipe.readEnd()).map(Descriptor::blocking).is(false);
            t.examine(pipe.writeEnd()).map(Descriptor::blocking).is(false);

            {
                byte[] buf = new byte[16];
                t.expect(() -> pipe.readEnd().read(buf),
                    SyscallException.class)
                    .map(SyscallException::errno)
                    .is(Errno.EAGAIN);
            }

            t.examine(pipe.writeEnd().blocking(true)).isSame(pipe.writeEnd());
            t.examine(pipe.readEnd()).map(Descriptor::blocking).is(false);
            t.examine(pipe.writeEnd()).map(Descriptor::blocking).is(true);
        }
    }

    private interface ArrayOp {
        int perform(Descriptor fd, byte[] buf, int off, int len);
    }

    private static final List<ArrayOp> READ_OPS = List.of(
        (fd, buf, off, len) -> fd.read(buf, off, len),
        (fd, buf, off, len) ->
            fd.read(ByteBuffer.wrap(buf).position(off).limit(off + len)),
        // ByteBuffer with a non-zero array offset.
        (fd, buf, off, len) -> {
            int shiftL = off / 2;
            int shiftR = (buf.length - off - len) / 2;
            return fd.read(ByteBuffer.wrap(buf)
                .position(shiftL)
                .limit(buf.length - shiftR)
                .slice()
                .position(off - shiftL)
                .limit(off + len));
        },
        // Heap memory segment.
        (fd, buf, off, len) ->
            Math.toIntExact(fd.read(MemorySegment.ofArray(buf)
                .asSlice(off, len))));


    private static void testPipeWriteReadByteBuffer(Testing t,
        boolean direct, int shift) {
        ByteBuffer input;
        ByteBuffer output;
        if (direct) {
            input = ByteBuffer.allocateDirect(shift + 7);
            output = ByteBuffer.allocateDirect(shift + 8);
        } else {
            input = ByteBuffer.allocate(shift + 7);
            output = ByteBuffer.allocate(shift + 8);
        }
        input.position(shift);
        input.put("example".getBytes());
        input.position(shift);
        output.position(shift);
        output.put(shift + 7, (byte) '@');

        try (var pipe = new Pipe()) {
            t.examine(pipe.writeEnd().write(input)).is(7);
            t.examine(input)
                .check(Checks.byteBufferEquals("example".getBytes()));

            t.examine(pipe.readEnd().read(output)).is(7);
            t.examine(output)
                .check(Checks.byteBufferEquals("example@".getBytes()));
        }
    }
}
