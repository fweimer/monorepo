package enyo.linux;

import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.lang.ref.Cleaner;
import java.lang.ref.Reference;
import java.nio.ByteBuffer;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicLong;

/**
 * A file descriptor.
 *
 * <h2>Notes on safety</h2>
 *
 * Creating descriptor objects is a potentially unsafe operation.
 * Calling methods on descriptor objects can have arbitrary effects,
 * depending on what underlying file descriptions these descriptors
 * refer to.  This obviously applies to descriptors created using
 * {@link #of(int)}, {@link #ofShared(int)}, and {@link #dup(int)}.
 * In addition, methods such as
 * {@link #open(Path,OpenFlag,OpenOrCreateFlag[])} may be used to
 * open special files such as {@code /proc/self/mem}, where write
 * method calls can have unpredictable effects.

 * <p>The {@link #of(int)} method cannot verify that the caller
 * currently owns the descriptor.  If an unowned descriptor is passed,
 * using the returned descriptor object may interfere with the
 * original use of the descriptor.  Furthermore, if the descriptor
 * object becomes unreachable, the original descriptor will be closed
 * eventually.  This can lead to race conditions because the same
 * descriptor number may be used to identify a different file
 * description.
 *
 * <p>With descriptor objects created using {@link #ofShared(int)},
 * race conditions can happen if the original owner of the descriptor
 * closes it while the descriptor object is still in use.
 */
public final class Descriptor implements AutoCloseable {
    /**
     * Creates a file descriptor object from an integer.
     *
     * The original descriptor is associated with the object, it is not
     * duplicated.
     *
     * If a descriptor 0, 1, 2, is passed, a shared descriptor object
     * is returned, which does not obtain ownership.  This prevents
     * accidental closing of these standard descriptors.  Use
     * {@link #ofShared(int)} if this behavior is required for other
     * descriptor numbers.
     *
     * @param fd the descriptor to wrap
     * @return a new descriptor which has ownership of the raw
     *   descriptor {@code fd}, or the descriptors
     *   {@link #stdin()}, {@link #stdout()},
     *   {@link #stderr()} (for raw descriptors 0, 1, 2)
     * @throws IllegalArgumentException if {@code fd} is negative
     * @see #ofShared(int)
     * @see #dup(int)
     */
    public static Descriptor of(int fd) {
        switch (fd) {
            case 0: return STDIN;
            case 1: return STDOUT;
            case 2: return STDERR;
            default:
                if (fd < 0)
                    throw new IllegalArgumentException(
                        "Invalid descriptor: " + fd);
                return new Descriptor(fd);
        }
    }

    /**
     * Creates a new shared wrapper for a descriptor.
     *
     * The caller is responsible for ensuring that the descriptor remains
     * open while this descriptor object is used.
     *
     * <p>Closing the wrapper using {@link #close()} does not
     * close the underlying file descriptor; the call is simply ignored.
     *
     * <p><b>Note:</b> For descriptors created by {@link #of(int)},
     * locking during descriptor methods prevents file descriptor
     * races even if {@link #close()} is called concurrently.  Due to
     * the way raw file descriptors work, this does not happen for
     * shared descriptors if the underlying descriptor is closed
     * separately.
     *
     * @param fd the descriptor to wrap
     * @return a new descriptor which does not have ownership of the raw
     *   descriptor {@code fd}, or the descriptors
     *   {@link #stdin()}, {@link #stdout()},
     *   {@link #stderr()} (for raw descriptors 0, 1, 2)
     * @throws IllegalArgumentException if {@code fd} is negative
     * @see #of(int)
     */
    public static Descriptor ofShared(int fd) {
        // The standard descriptors are shared even with of().
        if (fd <= 2)
            return of(fd);
        return new Descriptor(fd, null);
    }

    /**
     * Returns whether the descriptor is shared.
     *
     * The standard descriptors {@link #stdin()}, {@link #stdout()},
     * {@link #stderr()} are shared, and so are descriptors created
     * by {@link #ofShared(int)}.
     *
     * @return true if this descriptor is shared, otherwise false
     */
    public boolean isShared() {
        // Special case.  CLOSED has no cleanable, but is not shared
        // because it is not an open descriptor.
        return cleanable == null && this != CLOSED;
    }

    /**
     * Creates a duplicated descriptor.
     *
     * See the documentation of {@link #dup()} for behavior of
     * duplicated descriptors.
     *
     * @param fd the descriptor to duplicate
     * @return a new descriptor for a duplicate of {@code fd}
     *   (which has {@code O_CLOEXEC} set)
     * @see #of(int)
     */
    public static Descriptor dup(int fd) {
        int fd0 = RawSyscalls.dup(fd);
        try {
            // This relies on RawSyscalls.dup(int) never producing 0, 1, 2.
            return of(fd0);
        } catch (Throwable e) {
            RawSyscalls.close(fd0);
            throw e;
        }
    }

    /**
     * Returns a separate descriptor object for the underlying file
     * description.
     *
     * <p>Due to the way duplicating descriptors work, the new
     * descriptor shares the underlying file description with the
     * original descriptor.  For example, for regular files, both
     * descriptors will have the same file offset: changing the offset
     * via one descriptor affects the other.
     *
     * <p>The new descriptor needs to be closed independently using
     * {@link #close()} (even if the original descriptor object was
     * created using {@link #ofShared(int)}).
     *
     * @return the new descriptor object
     */
    public Descriptor dup() {
        int fd = lock();
        try {
            return dup(fd);
        } finally {
            unlock();
        }
    }

    /**
     * Opens the specified file.
     *
     * @param path the file to open
     * @param flag the first flag, typically {@link OpenFlag#O_RDONLY},
     *   {@link OpenFlag#O_WRONLY}, or {@link OpenFlag#O_RDWR}.
     * @param flags additional open flags, including
     *   {@link OpenFlag#O_CREAT(int)} to enable file creation
     * @return a new file descriptor (which has {@code O_CLOEXEC} set)
     * @throws NullPointerException if {@code path} is null
     * @throws SyscallException if the file cannot be opened
     * @see #openat(Path,OpenFlag,OpenOrCreateFlag[])
     */
    public static Descriptor open(Path path, OpenFlag flag,
        OpenOrCreateFlag... flags) {
        return openat0(Fcntl.AT_FDCWD, path, flag, flags);
    }

    /**
     * Opens the specified file, relative to a specified directory.
     *
     * If {@code path} is not absolute, it is interpreted relative
     * to this descriptor's directory.
     *
     * @param path the file to open
     * @param flag the first flag, typically {@link OpenFlag#O_RDONLY},
     *   {@link OpenFlag#O_WRONLY}, or {@link OpenFlag#O_RDWR}.
     * @param flags additional open flags, including
     *   {@link OpenFlag#O_CREAT(int)} to enable file creation
     * @return a new file descriptor (which has {@code O_CLOEXEC} set)
     * @throws NullPointerException if {@code path} is null
     * @throws IllegalStateException if this descriptor is closed
     * @throws SyscallException if the file cannot be opened
     * @see #open(Path,OpenFlag,OpenOrCreateFlag[])
     */
    public Descriptor openat(Path path, OpenFlag flag,
        OpenOrCreateFlag... flags) {
        int dirfd = lock();
        try {
            return openat0(dirfd, path, flag, flags);
        } finally {
            unlock();
        }
    }


    private static Descriptor openat0(int dirfd, Path path, OpenFlag flag,
        OpenOrCreateFlag... flags) {
        int flagsRaw = Fcntl.O_CLOEXEC | flag.value();
        int mode = flag.mode();
        for (var flag0 : flags) {
            flagsRaw |= flag0.value();
            var m = flag0.mode();
            if (m >= 0)
                mode = m;
        }
        int fd;
        try (var arena = Arena.ofConfined()) {
            var path0 = arena.allocateFrom(path.toString());
            fd = RawSyscalls.openat(dirfd, path0, flagsRaw, mode);
        }
        return open0(fd);
    }

    private static Descriptor open0(int fd) {
        if (fd <= 2)
            // One of the 0, 1, 2 were closed. Descriptor#of(int) does
            // not obtain ownership of such descriptors.  Create a
            // duplicate, so that the return descriptor object has
            // true ownership.
            try {
                return Descriptor.dup(fd);
            } finally {
                // This could theoretically throw (but likely only
                // after file descriptor corruption leading to an
                // incorrect close(), so that we get EBADF here).  A
                // successful dup() has a cleanable, so this will not
                // result in a permanent leak.
                RawSyscalls.close(fd);
            }
        else
            try {
                return Descriptor.of(fd);
            } catch (Throwable e) {
                RawSyscalls.close(fd);
                throw e;
            }
    }

    /**
     * Closes the descriptor.
     *
     * After closing a descriptor, further operations on it result in an
     * {@link IllegalStateException} exception being thrown.
     *
     * The close request may not always result in the underlying descriptor
     * being closed:
     * <ul>
     * <li>If there is a concurrent operation on this descriptor
     *   from another thread, the closing is deferred until after
     *   this operation stops.  A best-effort attempt is made to
     *   cancel the operation, but this depends on the type of
     *   descriptor.  For example, if the descriptor refers to a
     *   regular file, operations cannot be canceled.
     * <li>Standard descriptors ({@link #stdin()}, {@link #stdout()},
     *   {@link #stderr()}) are not closed and the request is ignored.
     * <li>Shared descriptors created using {@link #ofShared(int)} are not
     *   closed.
     * <li>The descriptor is already closed.  This is not treated as an error.
     * </ul>
     *
     * If the descriptor is not closed, the underlying file descriptor
     * is not cleared, and {@link #raw()} continues to return the original
     * descriptor.  However, in the concurrent close scenario, the
     * close request is posted, and the close may happen concurrently
     * at any time.
     *
     * @throws SyscallException the kernel reported an error during the
     *   close operation; note that the descriptor is still closed
     */
    @Override
    public void close() {
        // This covers early descriptors and closed().
        if (cleanable == null)
            return;

        long oldValue;
        long newValue;
        do {
            oldValue = state.fd.getAcquire();
            // Check covers -1 as well.
            if ((oldValue & State.CLOSING_MASK) != 0)
                // Closing a closed descriptor is not an error.
                return;
            // Increment the reference counter, so that a last
            // concurrent unlock() (that would do the actual close())
            // does not race with the shutdown() call below.
            newValue = (oldValue + (1L << 32)) | State.CLOSING_MASK;
            if (newValue < 0)
                throw new InternalError(
                    "Invalid descriptor state: " + oldValue);
        } while (!state.fd.compareAndSet(oldValue, newValue));
        // Mask out CLOSING_MASK.
        int fd = (int) newValue & State.FD_MASK;
        if ((newValue >> 31) == 0b11)
            // Close request posted.  No other thread can perform
            // another system call on this descriptor (see lock() and
            // its CLOSING_MASK check).  The reference count is one
            // (incremented by us), so we can close directly.
            closeAsOwner(fd);
        else {
            // We cannot perform an immediate close.  Shutting down
            // a socket may interrupt pending operations.
            try {
                RawSyscalls.shutdown(fd, 2); // Use SHUT_RDWR.
            } catch (SyscallException e) {
            }
            // Do not use dup2 to install a new descriptor.  There
            // is only a tiny race window (between the state check
            // and the system call) where this would be helpful.
            // We have to live with the other thread blocking
            // on the descriptor.

            // Undo the reference counter increment.  This may trigger
            // the actual close() late, or it could be deferred to
            // another thread.
            unlock();
        }
    }

    /**
     * Returns whether the descriptor is in blocking mode.
     *
     * Blocking mode is the default.  Usually, this property is
     * described in the opposite term (e.g., whether non-blocking mode
     * is enabled).
     *
     * @return true if the descriptor is in blocking mode, false if it is
     *   non-blocking
     * @throws SyscallException if the descriptor status could not be
     *   obtained from the kernel
     */
    public boolean blocking() {
        int fd = lock();
        try {
            return (getfl0(fd) & Fcntl.O_NONBLOCK) == 0;
        } finally {
            unlock();
        }
    }

    private static int getfl0(int fd) {
        long result;
        try {
            result = (long) Trampolines.LL.invokeExact(
                (long) fd, (long) Fcntl.F_GETFL, SyscallConstants.fcntl);
        } catch (RuntimeException e) {
            throw e;
        } catch (Throwable e) {
            throw new RuntimeException(e);
        }
        if (SyscallException.isError(result))
            throw new SyscallException(SyscallConstants.fcntl,
                List.of((long) Fcntl.F_GETFL), List.of(), result);
        return (int) result;
    }

    /**
     * Changes the blocking mode of this descriptor.
     *
     * {@linkplain #dup() Duplicated descriptors} share the underlying
     * file description, and the blocking mode is a property of the
     * file description, not the descriptor.  Consequently, changing
     * blocking mode of one descriptor automatically affects other
     * descriptors with the same underlying file description.
     *
     * <p>Not all descriptors support actual blocking mode.  For example,
     * on regular files, non-blocking mode is equivalent to blocking
     * mode.  Reads do not fail with {@code EAGAIN} even if the data
     * is not yet available in the page cache.
     *
     * @param enable whether to turn on blocking mode (true), or switch
     *   to non-blocking mode (false)
     * @return this descriptor
     * @throws SyscallException if the descriptor status could not changed
     *   by the kernel
     */
    public Descriptor blocking(boolean enable) {
        int fd = lock();
        long result;
        try {
            int flags = getfl0(fd);
            if (enable)
                flags &= ~Fcntl.O_NONBLOCK;
            else
                flags |= Fcntl.O_NONBLOCK;
            setfl0(fd, flags);
        } finally {
            unlock();
        }
        return this;
    }

    private static int setfl0(int fd, int flags) {
        long result;
        try {
            result = (long) Trampolines.LLL.invokeExact(
                (long) fd, (long) Fcntl.F_SETFL, (long) flags,
                SyscallConstants.fcntl);
        } catch (RuntimeException e) {
            throw e;
        } catch (Throwable e) {
            throw new RuntimeException(e);
        }
        if (SyscallException.isError(result))
            throw new SyscallException(SyscallConstants.fcntl,
                List.of((long) Fcntl.F_SETFL, (long) flags), List.of(), result);
        return (int) result;
    }

    /**
     * Sets the file offset and returns the new file offset.
     *
     * Various positioning methods are supported; see {@link Whence}.
     * <ul>
     * <li>For seeking to an absolute offset (from the beginning of the file),
     *   use {@code lseek(offset, Whence.SEEK_SET)}.
     * <li>To read the current file offset without changing it,
     *   use {@code lseek(0, Whence.SEKE_CUR)}.
     * </ul>
     *
     * Offsets can be negative.  For special (non-regular) files, this
     * can even be true for the return value of this method.
     *
     * @param offset the new file offset,
     *   interpreted according to {@code whence}
     * @param whence the starting point of the file offset
     * @return the new file offset
     * @throws SyscallException if the seeking operation failed, for
     *   example if the descriptor is not seekable ({@link Errno#ESPIPE})
     * @throws NullPointerException if {@code whence} is null
     */
    public long lseek(long offset, Whence whence) {
        int fd = lock();
        long result;
        try {
            result = (long) Trampolines.LLL.invokeExact(
                (long) fd, offset, (long) whence.ordinal(),
                SyscallConstants.lseek);
        } catch (RuntimeException e) {
            throw e;
        } catch (Throwable e) {
            throw new RuntimeException(e);
        }
        if (SyscallException.isError(result))
            throw new SyscallException(SyscallConstants.fcntl,
                List.of((long) fd, offset, (long) whence.ordinal()),
                List.of(), result);
        return result;
    }

    /**
     * Reads data into a slice of the array.
     *
     * This method writes at most {@code len} bytes into {@code buf}
     * starting at {@code off}.  Reading may stop prematurely for various
     * reasons, not just an end of file condition.
     *
     * @param buf the byte array into which the data is read
     * @param off index of the byte in {@code buf} which will be overwritten
     * @param len the maximum number of bytes to read
     * @return the number of bytes actually read; 0 for end of file
     * @throws NullPointerException if {@code buf} is null
     * @throws IndexOutOfBoundsException if {@code off} or {@code len}
     *   are out of bounds for {@code buf}
     * @throws SyscallException if the read operation fails
     */
    public int read(byte[] buf, int off, int len) {
        Objects.checkFromIndexSize(off, len, buf.length);
        try (var arena = Arena.ofConfined()) {
            var seg = arena.allocate(len);
            long result = read(seg);
            MemorySegment.copy(
                seg, 0, MemorySegment.ofArray(buf), off, result);
            return (int) result;
        }
    }

    /**
     * Reads data into the array.
     *
     * This method attempts to fill the array {@code buf} with data
     * read from the descriptor.  Reading may stop prematurely for various
     * reasons, not just an end of file condition.
     *
     * @param buf the byte array into which the data is read
     * @return the number of bytes actually read; 0 for end of file
     * @throws NullPointerException if {@code buf} is null
     * @throws SyscallException if the read operation fails
     */
    public int read(byte[] buf) {
        return read(buf, 0, buf.length);
    }

    /**
     * Reads data into the active region of a byte buffer.
     *
     * This method reads from this descriptor at most
     * {@link ByteBuffer#remaining() buf.remaining()}
     * bytes into {@code buf} starting at
     * {@link ByteBuffer#position() buf.position()}
     * (until {@link ByteBuffer#limit() buf.limit()} is reached).  Reading may
     * stop prematurely for various reasons, not just an end of file
     * condition.
     *
     * @param buf the byte buffer into which data is read
     * @return the number of bytes actually read; 0 for end of file
     * @throws NullPointerException if {@code buf} is null
     * @throws SyscallException if the read operation fails
     * @see ByteBuffer#position()
     * @see ByteBuffer#limit()
     * @see ByteBuffer#remaining()
     */
    public int read(ByteBuffer buf) {
        if (buf.isDirect())
            return (int) read(MemorySegment.ofBuffer(buf));
        else
            return read(buf.array(), buf.arrayOffset() + buf.position(),
                buf.remaining());
    }

    /**
     * Reads data into a memory segment.
     *
     * This method reads from this descriptor at most
     * {@link MemorySegment#byteSize() buf.byteSize()}
     * bytes into {@code buf} (the entire segment).  Reading may
     * stop prematurely for various reasons, not just an end of file
     * condition.  Neither position nor limit are updated by this method.
     *
     * @param buf the memory segment into which data is read
     * @return the number of bytes actually read; 0 for end of file
     * @throws NullPointerException if {@code buf} is null
     * @throws UnsupportedOperationException if the memory segment is read-only
     * @throws SyscallException if the read operation fails
     */
    public long read(MemorySegment buf) {
        int fd = lock();
        try {
            return RawSyscalls.read(fd, buf);
        } finally {
            unlock();
        }
    }

    /**
     * Writes bytes from the array to this descriptor.
     *
     * This method writes at most {@code len} bytes to this descriptor,
     * starting at index {@code off} in {@code buf}.
     *
     * <p><b>Note:</b> Unlike other platform interfaces, short writes
     * may occur.
     * @param buf the byte array whose contents is written
     * @param off index of the byte in {@code buf} which will be written
     * @param len the maximum number of bytes to write
     * @return the number of bytes written, which may be less than {@code len}
     * @throws NullPointerException if {@code buf} is null
     * @throws IndexOutOfBoundsException {@code off} or {@code len}
     *   are out of bounds for {@code buf}
     * @throws SyscallException if the write operation fails
     */
    public int write(byte[] buf, int off, int len) {
        Objects.checkFromIndexSize(off, len, buf.length);
        try (var arena = Arena.ofConfined()) {
            var seg = arena.allocate(len);
            MemorySegment.copy(
                MemorySegment.ofArray(buf).asSlice(off, len), 0, seg, 0, len);
            return (int) write(seg);
        }
    }

    /**
     * Writes bytes from the array to this descriptor.
     *
     * This method tries to write all bytes in the array to the descriptor
     *
     * <p><b>Note:</b> Unlike other platform interfaces, short writes
     * may occur.
     * @param buf the byte array whose contents is written
     * @return the number of bytes written, which may be less than
     *  {@code buf.length}
     * @throws NullPointerException if {@code buf} is null
     * @throws SyscallException if the write operation fails
     */
    public int write(byte[] buf) {
        return write(buf, 0, buf.length);
    }


    /**
     * Writes data in the active region of a byte buffer.
     *
     * This method writes to this descriptor at most
     * {@link ByteBuffer#remaining() buf.remaining()}
     * bytes from {@code buf} starting at
     * {@link ByteBuffer#position() buf.position()}
     * (until {@link ByteBuffer#limit() buf.limit()} is reached).  Writing may
     * stop prematurely for various reasons, not just the end of the
     * active buffer region.
     * Neither position mor limit are updated by this method
     *
     * <p><b>Note:</b> Unlike other platform interfaces, short writes
     * may occur.
     * @param buf the byte buffer whose active region is written
     * @return the number of bytes written, which may be less than
     *   {@code buf.remaining()}
     * @throws NullPointerException {@code buf} is null
     * @throws SyscallException if the write operation fails
     * @see ByteBuffer#position()
     * @see ByteBuffer#limit()
     * @see ByteBuffer#remaining()
     */
    public int write(ByteBuffer buf) {
        if (buf.isDirect())
            return (int) write(MemorySegment.ofBuffer(buf));
        else
            return write(buf.array(), buf.arrayOffset() + buf.position(),
                buf.remaining());
    }

    /**
     * Writes data in a memory segment.
     *
     * This method writes to this descriptor at most
     * {@link MemorySegment#byteSize() buf.byteSize()}
     * bytes from {@code buf} (the entire segment).
     * Writing may stop prematurely for various reasons, not just the
     * end of the memory segment.
     *
     * <p><b>Note:</b> Unlike other platform interfaces, short writes
     * may occur.
     *
     * @param buf the memory segment whose bytes are written
     * @return the number of bytes written, which may be less than
     *   {@code buf.byteSize()}
     * @throws NullPointerException {@code buf} is null
     * @throws SyscallException if the write operation fails
     */
    public long write(MemorySegment buf) {
        int fd = lock();
        try {
            return RawSyscalls.write(fd, buf);
        } finally {
            unlock();
        }
    }

    /**
     * Opens the pseudo-terminal multiplexer device.
     *
     * @param flag the open mode, typically {@link OpenFlag#O_RDWR}
     * @param flags additional flags, often {@link OpenFlag#O_NOCTTY};
     *   {@code CLOEXEC} is implied
     * @return a file descriptor for a new pseudo-terminal controller
     * @see #openpt()
     * @see #unlockpt()
     */
    public static Descriptor openpt(OpenFlag flag, OpenFlag... flags) {
        return open(Path.of("/dev/ptmx"), flag, flags);
    }

    /**
     * Opens the pseudo-terminal multiplexer device.
     *
     * Equivalent to {@code openpt(OpenFlag.O_RDWR, OpenFlag.O_NOCTTY)}.
     *
     * @return a file descriptor for a new pseudo-terminal controller
     * @see #openpt(OpenFlag,OpenFlag[])
     */
    public static Descriptor openpt() {
        return openpt(OpenFlag.O_RDWR, OpenFlag.O_NOCTTY);
    }

    /**
     * Opens the service end of a pseudo-terminal multiplexer.
     *
     * Equivalent to {@code openpty(OpenFlag.O_RDWR)}.
     * @return a pseudo-terminal file descriptor
     * @see #openpt()
     * @see #unlockpt()
     * @see #openpty(OpenFlag,OpenFlag[])
     */
    public Descriptor openpty() {
        return openpty(OpenFlag.O_RDWR, OpenFlag.O_NOCTTY);
    }

    /**
     * Opens the service end of a pseudo-terminal multiplexer.
     *
     * The main pseudo-terminal must have been
     * {@linkplain #unlockpt() unlocked} before calling this method.
     *
     * @return a pseudo-terminal file descriptor
     * @param flag the first flag, typically {@link OpenFlag#O_RDONLY},
     *   {@link OpenFlag#O_WRONLY}, or {@link OpenFlag#O_RDWR}.
     * @param flags additional flags, often {@link OpenFlag#O_NOCTTY}
     * @see #openpt(OpenFlag,OpenFlag[])
     * @see #unlockpt()
     * @see #openpty()
     */
    public Descriptor openpty(OpenFlag flag, OpenFlag... flags) {
        int flagsRaw = convertFlags(flag, flags);
        int fd = lock();
        try {
            return open0(Termios.openpty(fd, flagsRaw));
        } finally {
            unlock();
        }
    }

    /**
     * Unlocks the pseudo-terminal service end.
     * This method must be called before the path returned from
     * {@link #ptsname()} can be opened.
     * @return this descriptor object
     * @throws SyscallException if this descriptor does not refer to a
     *   pseudo-terminal multiplexer
     */
    public Descriptor unlockpt() {
        int fd = lock();
        try {
            Termios.unlockpt(fd);
        } finally {
            unlock();
        }
        return this;
    }

    /**
     * Returns the path to the service side of a pseudo-terminal multiplexer.
     *
     * The {@link #unlockpt()} method must be called before the path
     * becomes usable.
     *
     * <p>If you need just the file descriptor, use {@link #openpty()}.
     *
     * @return a path under {@code /dev/pts/}.
     * @throws SyscallException if this descriptor does not refer to a
     *   pseudo-terminal multiplexer
     * @see #unlockpt()
     * @see #openpty()
     */
    public Path ptsname() {
        int fd = lock();
        try {
            return Termios.ptsname(fd);
        } finally {
            unlock();
        }
    }

    /**
     * Returns the terminal size for this descriptor.
     * @return the window size
     * @throws SyscallException if this descriptor does not refer to a terminal
     */
    public Termios.Winsize tcgetwinsize() {
        int fd = lock();
        try {
            return Termios.tcgetwinsize(fd);
        } finally {
            unlock();
        }
    }

    /**
     * Set the terminal size for this descriptor.
     * @param winsize the new terminal size
     * @throws SyscallException if this descriptor does not refer to a terminal
     */
    public void tcsetwinsize(Termios.Winsize winsize) {
        int fd = lock();
        try {
            Termios.tcsetwinsize(fd, winsize);
        } finally {
            unlock();
        }
    }

    /**
     * Returns true if this descriptor is a terminal.
     * @return true if a terminal, false if not
     */
    public boolean isatty() {
        int fd = lock();
        try {
            return Termios.isatty(fd);
        } finally {
            unlock();
        }
    }

    /**
     * Writes the pending data to the terminal.
     * @throws SyscallException if writing to the terminal fails, for example
     *   if the descriptor is not a terminal
     */
    public void tcdrain() {
        int fd = lock();
        try {
            Termios.tcdrain(fd);
        } finally {
            unlock();
        }
    }

    /**
     * Discards pending terminal data.
     * For writing pending data (flushing in the other sense),
     * use {@link #tcdrain()}.
     * @param what describes which data to discard
     * @throws NullPointerException if {@code what} is null
     * @throws SyscallException if discarding fails
     * @see #tcdrain()
     */
    public void tcflush(Termios.Tcflush what) {
        int fd = lock();
        try {
            Termios.tcflush(fd, what);
        } finally {
            unlock();
        }
    }

    /**
     * Reads terminal attributes.
     * @return the terminal attributes
     * @throws SyscallException if the terminal attributes cannot be obtained,
     *   for example if the descriptor is not a terminal
     */
    public Termios tcgetattr() {
        int fd = lock();
        try {
            return Termios.tcgetattr(fd);
        } finally {
            unlock();
        }
    }

    /**
     * Sets terminal attributes.
     * @param tc the new terminal attributes
     * @throws NullPointerException if {@code tc} is null
     * @throws SyscallException if the terminal attributes cannot be set,
     *   for example if the descriptor is not a terminal
     */
    public void tcsetattr(Termios tc) {
        int fd = lock();
        try {
            Termios.tcsetattr(fd, tc);
        } finally {
            unlock();
        }
    }

    /**
     * Returns a closed descriptor.
     * @return a closed descriptor
     */
    public static Descriptor closed() {
        return CLOSED;
    }

    /**
     * Returns the descriptor for standard input.
     * @return a descriptor, usually intended for reading
     */
    public static Descriptor stdin() {
        return STDIN;
    }

    /**
     * Returns the descriptor for standard output.
     * @return a descriptor, usually intended for writing
     */
    public static Descriptor stdout() {
        return STDOUT;
    }

    /**
     * Returns the descriptor for standard error.
     * @return a descriptor, usually intended for writing
     */
    public static Descriptor stderr() {
        return STDERR;
    }

    @Override
    public String toString() {
        long fd0 = state.fd.get();
        if (fd0 < 0)
            return "Descriptor()";
        int fd = (int) fd0 & State.FD_MASK;
        switch (fd) {
            case 0: return "Descriptor.stdin()";
            case 1: return "Descriptor.stdout()";
            case 2: return "Descriptor.stderr()";
        }
        String prefix;
        if (cleanable != null)
            prefix = "Descriptor.of(" + fd + ")";
        else
            prefix = "Descriptor.ofShared(";
        return prefix + fd + ')';
    }

    /**
     * Returns the raw file descriptor.
     *
     * Note that this object retains ownership of the raw descriptor,
     * and it may be closed concurrently.  The caller must not close
     * the returned descriptor because this object will close it eventually
     * (or it is one of the standard descriptors that must not be closed).
     *
     * <p>If you need a duplicate descriptor, consider using
     * {@link #dup()} instead of calling {@code ofShared(raw())}.
     *
     * @return the raw file descriptor, or -1 if the descriptor is closed
     */
    public int raw() {
        long fd = state.fd.get();
        if (fd < 0)
            return -1;
        return (int) fd & State.FD_MASK;
    }

    // Closing based on garbage collection.  The implementation assumes
    // that garbage collection does not happen when the reference count
    // is positive.  Reachability fences must be used to ensure this.
    private static final class State implements Runnable {
        // Encoding of the descriptor and state in the fd value:
        //
        // -1 means the descriptor is closed.  This is the terminal state,
        // no further updates.
        //
        // Bits 0 to 30 encode the actual file descriptor.
        final static int FD_MASK = 0x7fffffff;
        //
        // Bit 31 means that there is a pending close() request.
        // The close request is only acted upon by the thread that observes
        // reference count 1 after the increment in close(), or the
        // thread that observes count 0 after the decrement in unlock().
        // Only one of them performs the raw close.
        final static long CLOSING_MASK = 1L << 31;
        // Bits 32 to 62 are a reference counter of concurrently
        // running operations.  0 means that the descriptor is not busy.
        // This bit field is incremented by lock() and decremented by unlock().
        // Bit 63 is used as an overflow indicator,
        // and as part of the -1 sentinel value.
        final AtomicLong fd;

        private State(int fd) {
            this.fd = new AtomicLong(fd);
        }

        // Closes the descriptor.  This is never invoked for shared
        // descriptors because there is no cleanable, and this method
        // is only called via the cleanable.
        @Override
        public void run() {
            long fd0 = fd.get();
            if (fd0 == -1)
                return;
            // The descriptor only becomes eligible for collection
            // if there are no pending operations.
            if ((fd0 >>> 31) != 0)
                // This exception is not invisible on the cleaner
                // thread, but could be detected with a service agent.
                throw new InternalError("Invalid descriptor state: " + fd0);
            fd.set(-1);
            RawSyscalls.close((int) fd0);
        }
    }

    // Creates a descriptor that auto-closes.  If no auto-closing
    // is desired, use the Descriptor(int,Cleaner.Cleanable) constructor
    // that does not install a cleanable.
    private Descriptor(int fd) {
        state = new State(fd);
        cleanable = cleaner.register(this, state);
    }

    // Separate constructor that does not install the cleanable,
    // for Descriptor#ofShared(int).  The nullCleanable argument
    // must be null.
    private Descriptor(int fd, Cleaner.Cleanable nullCleanable) {
        state = new State(fd);
        cleanable = null;
    }

    int lock() {
        long oldValue;
        long newValue;
        do {
            oldValue = state.fd.getAcquire();
            // Check covers -1 as well.
            if ((oldValue & State.CLOSING_MASK) != 0)
                throw new IllegalStateException("Descriptor is closed");
            newValue = oldValue + (1L << 32);
            if (newValue < 0)
                throw new InternalError(
                    "Invalid descriptor state: " + oldValue);
        } while (!state.fd.compareAndSet(oldValue, newValue));
        return (int) newValue;
    }

    void unlock() {
        long newValue = state.fd.addAndGet(-1L << 32);
        if (newValue < 0)
            throw new InternalError("Invalid descriptor state: " + newValue);
        if ((newValue >> 31) == 1)
            // Close request, but zero reference counts.  No other
            // thread can perform another system call on this
            // descriptor (see lock() and its CLOSING_MASK check
            // above).  close() will not update the descriptor,
            // either.  So we can directly close it.
            closeAsOwner((int) newValue & State.FD_MASK);
        else
            // Must come last, so that the cleaner thread cannot observe
            // an intermediate value (with non-zero reference count).
            Reference.reachabilityFence(this);
    }

    // Called for a descriptor that can be closed (so not
    // CLOSED/STDIN/STDOUT/STDERR or shared) after the current thread has
    // obtained exclusive ownership, either after increment in close(),
    // or by being the last thread in unlock().
    private void closeAsOwner(int fd) {
        state.fd.set(-1);
        // This does nothing in State.run(), but still deregisters
        // the cleanable.  Not null because we have a closeable descriptor.
        cleanable.clean();
        // Fence before the raw close in case the close throws.  It
        // has to come after the state.fd update, so that the
        // cleaner thread cannot observe an intermediate value.
        Reference.reachabilityFence(this);
        RawSyscalls.close(fd);
    }

    private static int convertFlags(OpenFlag flag, OpenFlag[] flags) {
        int flagsRaw = Fcntl.O_CLOEXEC | flag.value();
        for (var flag0 : flags)
            flagsRaw |= flag0.value();
        return flagsRaw;
    }

    private final State state;
    private final Cleaner.Cleanable cleanable;

    static private final Descriptor CLOSED = new Descriptor(-1, null);
    static private final Descriptor STDIN = new Descriptor(0, null);
    static private final Descriptor STDOUT = new Descriptor(1, null);
    static private final Descriptor STDERR = new Descriptor(2, null);
    static private final Cleaner cleaner = Cleaner.create();
}
