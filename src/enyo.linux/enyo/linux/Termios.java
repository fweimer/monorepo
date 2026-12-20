package enyo.linux;

import java.lang.foreign.Arena;
import java.lang.foreign.MemoryLayout;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.StructLayout;
import java.lang.foreign.ValueLayout;
import java.lang.invoke.VarHandle;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import static java.lang.foreign.MemoryLayout.PathElement.groupElement;

/**
 * Terminal attributes structure.
 *
 * This class captures data obtain from terminals using
 * {@link Descriptor#tcgetattr()}.  It provides methods
 * for reconfiguring the attributes.  The changes can be applied
 * using {@link Descriptor#tcsetattr(Termios)}.
 *
 * <h2>Notes on terminal speeds and bit rates</h2>
 *
 * In this implementation, speed values (input and output speeds) are
 * numerically identical to the line speed measured in bits per
 * second.  They are not opaque enumeration constants.  The speed is
 * measured in bits per second, not symbols per second, although some
 * documentation for the terminal interface refers to measurement unit
 * as the baud rates.
 */
public final class Termios {
    /**
     * Creates a zero-initialized {@code termios} structure.
     */
    public Termios() {
    }

    @Override
    public Termios clone() {
        var result = new Termios();
        result.seg.copyFrom(seg);
        return result;
    }

    /**
     * Reads terminal attributes.
     * @param fd the raw file descriptor whose terminal attributes to read
     * @return the terminal attributes
     * @throws SyscallException if the terminal attributes cannot be obtained,
     *   for example if the descriptor is not a terminal
     */
    static Termios tcgetattr(int fd) {
        try (var arena = Arena.ofConfined()) {
            var buf = arena.allocate(Termios.structTermios());
            Ioctl.ioctl(fd, Struct.TCGETS, buf);
            var result = new Termios();
            result.seg.copyFrom(buf);
            return result;
        }
    }

    /**
     * Sets terminal attributes.
     * @param fd the raw file descriptor to operate on
     * @param tc the new terminal attributes
     * @throws NullPointerException if {@code tc} is null
     * @throws SyscallException if the terminal attributes cannot be set,
     *   for example if the descriptor is not a terminal
     */
    static void tcsetattr(int fd, Termios tc) {
        try (var arena = Arena.ofConfined()) {
            var buf = arena.allocate(Termios.structTermios());
            buf.copyFrom(tc.seg);

            // Normalize the fields, so that older applications do not
            // get confused.  See ___termios2_canonicalize_speeds in glibc.

            // First compute the c_*speed fields.
            int cflag = (int) Struct.c_cflag.get(buf, 0);
            int cbaud = cflag & TermiosConstants.CBAUD;
            int cibaud = (cflag & TermiosConstants.CIBAUD)
                >>> TermiosConstants.IBSHIFT;
            int ospeed = cbaudToSpeed(
                cbaud, (int) Struct.c_ospeed.get(buf, 0));
            int ispeed = cbaudToSpeed(
                cibaud, (int) Struct.c_ispeed.get(buf, 0));
            if (ispeed == 0)
                ispeed = ospeed;

            // Then update the legacy bits accordingly.
            cflag =
                (cflag & ~(TermiosConstants.CBAUD | TermiosConstants.CIBAUD))
                | speedToCbaud(ospeed)
                | (speedToCbaud(ispeed) << TermiosConstants.IBSHIFT);

            // Write back the fields.
            Struct.c_cflag.set(buf, 0, cflag);
            Struct.c_ospeed.set(buf, 0, ospeed);
            Struct.c_ispeed.set(buf, 0, ispeed);

            Ioctl.ioctl(fd, Struct.TCSETS, buf);
        }
    }

    private static int cbaudToSpeed(int cflag, int speed) {
        // Use the directly stored speed value if extension bits are set.
        int mask = (TermiosConstants.CBAUD & (TermiosConstants.CBAUDEX - 1))
            | TermiosConstants.CBAUDEX;
        if ((cflag & ~mask) != 0)
            return speed;

        // Otherwise, try to get the speed from the bitfield.
        if (cflag == TermiosConstants.B0)
            return 0;
        if (cflag == TermiosConstants.B50)
            return 50;
        if (cflag == TermiosConstants.B75)
            return 75;
        if (cflag == TermiosConstants.B110)
            return 110;
        if (cflag == TermiosConstants.B134)
            return 134;
        if (cflag == TermiosConstants.B150)
            return 150;
        if (cflag == TermiosConstants.B200)
            return 200;
        if (cflag == TermiosConstants.B300)
            return 300;
        if (cflag == TermiosConstants.B600)
            return 600;
        if (cflag == TermiosConstants.B1200)
            return 1200;
        if (cflag == TermiosConstants.B1800)
            return 1800;
        if (cflag == TermiosConstants.B2400)
            return 2400;
        if (cflag == TermiosConstants.B4800)
            return 4800;
        if (cflag == TermiosConstants.B9600)
            return 9600;
        if (cflag == TermiosConstants.B19200)
            return 19200;
        if (cflag == TermiosConstants.B38400)
            return 38400;
        if (cflag == TermiosConstants.B57600)
            return 57600;
        if (cflag == TermiosConstants.B115200)
            return 115200;
        if (cflag == TermiosConstants.B230400)
            return 230400;
        if (cflag == TermiosConstants.B460800)
            return 460800;
        if (cflag == TermiosConstants.B500000)
            return 500000;
        if (cflag == TermiosConstants.B576000)
            return 576000;
        if (cflag == TermiosConstants.B921600)
            return 921600;
        if (cflag == TermiosConstants.B1000000)
            return 1000000;
        if (cflag == TermiosConstants.B1152000)
            return 1152000;
        if (cflag == TermiosConstants.B1500000)
            return 1500000;
        if (cflag == TermiosConstants.B2000000)
            return 2000000;
        if (cflag == TermiosConstants.B2500000)
            return 2500000;
        if (cflag == TermiosConstants.B3000000)
            return 3000000;
        if (cflag == TermiosConstants.B3500000)
            return 3500000;
        if (cflag == TermiosConstants.B4000000)
            return 4000000;
        return speed;
    }

    private static int speedToCbaud(int speed) {
        switch (speed)
            {
            case 0:
                return TermiosConstants.B0;
            case 50:
                return TermiosConstants.B50;
            case 75:
                return TermiosConstants.B75;
            case 110:
                return TermiosConstants.B110;
            case 134:
                return TermiosConstants.B134;
            case 150:
                return TermiosConstants.B150;
            case 200:
                return TermiosConstants.B200;
            case 300:
                return TermiosConstants.B300;
            case 600:
                return TermiosConstants.B600;
            case 1200:
                return TermiosConstants.B1200;
            case 1800:
                return TermiosConstants.B1800;
            case 2400:
                return TermiosConstants.B2400;
            case 4800:
                return TermiosConstants.B4800;
            case 9600:
                return TermiosConstants.B9600;
            case 19200:
                return TermiosConstants.B19200;
            case 38400:
                return TermiosConstants.B38400;
            case 57600:
                return TermiosConstants.B57600;
            case 115200:
                return TermiosConstants.B115200;
            case 230400:
                return TermiosConstants.B230400;
            case 460800:
                return TermiosConstants.B460800;
            case 500000:
                return TermiosConstants.B500000;
            case 576000:
                return TermiosConstants.B576000;
            case 921600:
                return TermiosConstants.B921600;
            case 1000000:
                return TermiosConstants.B1000000;
            case 1152000:
                return TermiosConstants.B1152000;
            case 1500000:
                return TermiosConstants.B1500000;
            case 2000000:
                return TermiosConstants.B2000000;
            case 2500000:
                return TermiosConstants.B2500000;
            case 3000000:
                return TermiosConstants.B3000000;
            case 3500000:
                return TermiosConstants.B3500000;
            case 4000000:
                return TermiosConstants.B4000000;
             // Special SPARC constants omitted.
            }
        return TermiosConstants.BOTHER;
    }

    /**
     * Returns the input bit rate.
     * @return the input speed, in bits per second
     * @see #cfgetospeed()
     * @see #cfsetispeed(int)
     */
    public int cfgetispeed() {
        return (int) Struct.c_ispeed.get(seg, 0);
    }

    /**
     * Sets the input bit rate.
     *
     * If the bit rate is specified as zero, the
     * {@linkplain #cfgetospeed() output bit rate} stored in this object
     * at this time is used instead.
     *
     * @param speed the input bit rate, or zero
     * @return this object
     * @see #cfgetispeed()
     */
    public Termios cfsetispeed(int speed) {
        int cbaud = speedToCbaud(speed);
        Struct.c_ispeed.set(seg, 0, speed);
        return c_cflag((c_cflag() & ~TermiosConstants.CIBAUD)
            | (cbaud << TermiosConstants.IBSHIFT));
    }

    /**
     * Returns the output bit rate.
     * @return the output speed, in bits per second
     * @see #cfgetispeed()
     * @see #cfsetospeed(int)
     */
    public int cfgetospeed() {
        return (int) Struct.c_ospeed.get(seg, 0);
    }

    /**
     * Sets the output bit rate.
     *
     * @param speed the output bit rate
     * @return this object
     * @see #cfgetospeed()
     */
    public Termios cfsetospeed(int speed) {
        int cbaud = speedToCbaud(speed);
        Struct.c_ospeed.set(seg, 0, speed);
        return c_cflag((c_cflag() & ~TermiosConstants.CBAUD) | cbaud);
    }

    /**
     * Returns the value of the {@code c_iflag} struct member.
     * @return an integer containing input flags
     * @see IFlag
     * @see #c_iflag(int)
     */
    public int c_iflag() {
        return get(Struct.c_iflag);
    }

    /**
     * Sets the value of the {@code c_iflag} struct member.
     * @param flag the new {@code c_iflag} value
     * @return this object
     * @see IFlag
     * @see #c_iflag()
     */
    public Termios c_iflag(int flag) {
        return set(Struct.c_iflag, flag);
    }

    /**
     * Flags stored in the {@code c_iflag} field in {@code struct termios}.
     * @see Termios#c_iflag()
     * @see Termios#isSet(Iflag)
     * @see Termios#set(Iflag)
     * @see Termios#clear(Iflag)
     */
    @SuppressWarnings("doclint:missing")
    public enum IFlag {
        IGNBRK(TermiosConstants.IGNBRK),
        BRKINT(TermiosConstants.BRKINT),
        IGNPAR(TermiosConstants.IGNPAR),
        PARMRK(TermiosConstants.PARMRK),
        INPCK(TermiosConstants.INPCK),
        ISTRIP(TermiosConstants.ISTRIP),
        ICRNL(TermiosConstants.ICRNL),
        IUCLC(TermiosConstants.IUCLC),
        IXON(TermiosConstants.IXON),
        IXANY(TermiosConstants.IXANY),
        IXOFF(TermiosConstants.IXOFF),
        IMAXBEL(TermiosConstants.IMAXBEL),
        IUTF8(TermiosConstants.IUTF8),
        ;

        private final int value;

        IFlag(int value) {
            this.value = value;
        }
    }

    /**
     * Checks if the specified input flag is set.
     * @param flag the flag to check
     * @return true if the flag is set, false if it is unset
     */
    public boolean isSet(IFlag flag) {
        return (c_iflag() & flag.value) != 0;
    }

    /**
     * Sets the specified input flag.
     * @param flag the flag to set
     * @return this object
     */
    public Termios set(IFlag flag) {
        return c_iflag(c_iflag() | flag.value);
    }

    /**
     * Clears the specified input flag.
     * @param flag the flag to clear
     * @return this object
     */
    public Termios clear(IFlag flag) {
        return c_iflag(c_iflag() & ~flag.value);
    }

    /**
     * Returns the value of the {@code c_oflag} struct member.
     * @return an integer containing input flags
     * @see OFlag
     * @see #c_oflag(int)
     */
    public int c_oflag() {
        return get(Struct.c_oflag);
    }

    /**
     * Sets the value of the {@code c_oflag} struct member.
     * @param flag the new {@code c_oflag} value
     * @return this object
     * @see OFlag
     * @see #c_oflag()
     */
    public Termios c_oflag(int flag) {
        return set(Struct.c_oflag, flag);
    }

    /**
     * Flags stored in the {@code c_oflag} field in {@code struct termios}.
     * @see Termios#c_oflag()
     * @see Termios#isSet(OFlag)
     * @see Termios#set(OFlag)
     * @see Termios#clear(OFlag)
     */
    @SuppressWarnings("doclint:missing")
    public enum OFlag {
        OPOST(TermiosConstants.OPOST),
        OLCUC(TermiosConstants.OLCUC),
        ONLCR(TermiosConstants.ONLCR),
        OCRNL(TermiosConstants.OCRNL),
        ONOCR(TermiosConstants.ONOCR),
        ONLRET(TermiosConstants.ONLRET),
        OFILL(TermiosConstants.OFILL),
        OFDEL(TermiosConstants.OFDEL),
        ;

        private final int value;

        OFlag(int value) {
            this.value = value;
        }
    }

    /**
     * Checks if the specified output flag is set.
     * @param flag the flag to check
     * @return true if the flag is set, false if it is unset
     */
    public boolean isSet(OFlag flag) {
        return (c_oflag() & flag.value) != 0;
    }

    /**
     * Sets the specified output flag.
     * @param flag the flag to set
     * @return this object
     */
    public Termios set(OFlag flag) {
        return c_oflag(c_oflag() | flag.value);
    }

    /**
     * Clears the specified output flag.
     * @param flag the flag to clear
     * @return this object
     */
    public Termios clear(OFlag flag) {
        return c_oflag(c_oflag() & ~flag.value);
    }

    /**
     * Returns the value of the {@code c_oflag} struct member.
     * @return an integer containing input flags
     * @see #c_cflag(int)
     */
    public int c_cflag() {
        return get(Struct.c_cflag);
    }

    /**
     * Sets the value of the {@code c_cflag} struct member.
     * @param flag the new {@code c_cflag} value
     * @return this object
     * @see CFlag
     * @see #c_cflag()
     */
    public Termios c_cflag(int flag) {
        return set(Struct.c_cflag, flag);
    }

    /**
     * Returns the character size.
     *
     * This corresponds to the {@code CSIZE} bits in the {@code c_cflag}
     * field of {@code struct termios}.
     *
     * @return one of the integers 5, 6, 7 or 8 (the default)
     */
    public int csize() {
        int bits = c_cflag() & TermiosConstants.CSIZE;
        if (bits == TermiosConstants.CS5)
            return 5;
        if (bits == TermiosConstants.CS6)
            return 6;
        if (bits == TermiosConstants.CS7)
            return 7;
        if (bits == TermiosConstants.CS8)
            return 8;
        // CSIZE has just two bits.
        throw new InternalError();
    }

    /**
     * Sets the character size.
     *
     * This corresponds to the {@code CSIZE} bits in the {@code c_cflag}
     * field of {@code struct termios}.
     *
     * @param size the character size, from 5 to 8 (inclusive)
     * @return this object
     * @throws IllegalArgumentException if the size is not one of the
     *   permitted values
     */
    public Termios csize(int size) {
        int bits = switch (size) {
            case 5 -> TermiosConstants.CS5;
            case 6 -> TermiosConstants.CS6;
            case 7 -> TermiosConstants.CS7;
            case 8 -> TermiosConstants.CS8;
            default -> throw new IllegalArgumentException("size: " + size);
        };
        return c_cflag((c_cflag() & ~TermiosConstants.CSIZE) | bits);
    }

    /**
     * Flags stored in the {@code c_cflag} field in {@code struct termios}.
     * @see Termios#isSet(CFlag)
     * @see Termios#set(CFlag)
     * @see Termios#clear(CFlag)
     */
    @SuppressWarnings("doclint:missing")
    public enum CFlag {
        CSTOPB(TermiosConstants.CSTOPB),
        CREAD(TermiosConstants.CREAD),
        PARENB(TermiosConstants.PARENB),
        PARODD(TermiosConstants.PARODD),
        HUPCL(TermiosConstants.HUPCL),
        CLOCAL(TermiosConstants.CLOCAL),
        CMSPAR(TermiosConstants.CMSPAR),
        CRTSCTS(TermiosConstants.CRTSCTS),
        ;

        private final int value;

        CFlag(int value) {
            this.value = value;
        }
    }

    /**
     * Checks if the specified control flag is set.
     * @param flag the flag to check
     * @return true if the flag is set, false if it is unset
     */
    public boolean isSet(CFlag flag) {
        return (c_cflag() & flag.value) != 0;
    }

    /**
     * Sets the specified control flag.
     * @param flag the flag to set
     * @return this object
     */
    public Termios set(CFlag flag) {
        return c_cflag(c_cflag() | flag.value);
    }

    /**
     * Clears the specified control flag.
     * @param flag the flag to clear
     * @return this object
     */
    public Termios clear(CFlag flag) {
        return c_cflag(c_cflag() & ~flag.value);
    }

    /**
     * Returns the value of the {@code c_lflag} struct member.
     * @return an integer containing input flags
     * @see #c_lflag(int)
     */
    public int c_lflag() {
        return get(Struct.c_lflag);
    }

    /**
     * Sets the value of the {@code c_lflag} struct member.
     * @param flag the new {@code c_lflag} value
     * @return this object
     * @see LFlag
     * @see #c_lflag()
     */
    public Termios c_lflag(int flag) {
        return set(Struct.c_lflag, flag);
    }

    /**
     * Flags stored in the {@code c_lflag} field in {@code struct termios}.
     * @see Termios#c_lflag()
     * @see Termios#isSet(CFlag)
     * @see Termios#set(CFlag)
     * @see Termios#clear(CFlag)
     */
    @SuppressWarnings("doclint:missing")
    public enum LFlag {
        ISIG(TermiosConstants.ISIG),
        ICANON(TermiosConstants.ICANON),
        XCASE(TermiosConstants.XCASE),
        ECHO(TermiosConstants.ECHO),
        ECHOE(TermiosConstants.ECHOE),
        ECHOK(TermiosConstants.ECHOK),
        ECHONL(TermiosConstants.ECHONL),
        ECHOCTL(TermiosConstants.ECHOCTL),
        ECHOPRT(TermiosConstants.ECHOPRT),
        ECHOKE(TermiosConstants.ECHOKE),
        NOFLSH(TermiosConstants.NOFLSH),
        TOSTOP(TermiosConstants.TOSTOP),
        PENDIN(TermiosConstants.PENDIN),
        IEXTEN(TermiosConstants.IEXTEN),
        ;

        private final int value;

        LFlag(int value) {
            this.value = value;
        }
    }

    /**
     * Checks if the specified local flag is set.
     * @param flag the flag to check
     * @return true if the flag is set, false if it is unset
     */
    public boolean isSet(LFlag flag) {
        return (c_lflag() & flag.value) != 0;
    }

    /**
     * Sets the specified local flag.
     * @param flag the flag to set
     * @return this object
     */
    public Termios set(LFlag flag) {
        return c_lflag(c_lflag() | flag.value);
    }

    /**
     * Clears the specified local flag.
     * @param flag the flag to clear
     * @return this object
     */
    public Termios clear(LFlag flag) {
        return c_lflag(c_lflag() & ~flag.value);
    }

    /**
     * The count of special control characters and numeric parameters.
     * @see #cc(int)
     * @see #cc(int,byte)
     */
    public static final int NCCS = TermiosConstants.NCCS;

    /**
     * Returns a byte from the {@code c_cc} member of {@code struct termios}.
     * @param index the index of the byte, for 0 up to {@link #NCCS}
     * (exclusive).
     * @return the value of the byte
     * @throws IndexOutOfBoundsException if {@code cc} is out of range
     * @see #cc(Cc)
     * @see #cc(int,byte)
     */
    public byte cc(int index) {
        Objects.checkIndex(index, TermiosConstants.NCCS);
        return seg.get(ValueLayout.JAVA_BYTE, Struct.c_cc + index);
    }

    /**
     * Sets a byte in the {@code c_cc} member of {@code struct termios}.
     * @param index the index of the byte, for 0 up to {@link #NCCS}
     * (exclusive).
     * @param b the new value of the byte
     * @return this object
     * @throws IndexOutOfBoundsException if {@code cc} is out of range
     * @see #cc(Cc,byte)
     * @see #cc(int,byte)
     */
    public Termios cc(int index, byte b){
        Objects.checkIndex(index, TermiosConstants.NCCS);
        seg.set(ValueLayout.JAVA_BYTE, Struct.c_cc + index, b);
        return this;
    }

    /**
     * Special control characters and numeric parameters in the
     * {@code c_cc} member of {@code struct termios}.
     */
    @SuppressWarnings("doclint:missing")
    public enum Cc {
        VDISCARD(TermiosConstants.VDISCARD),
        VEOF(TermiosConstants.VEOF),
        VEOL(TermiosConstants.VEOL),
        VEOL2(TermiosConstants.VEOL2),
        VERASE(TermiosConstants.VERASE),
        VINTR(TermiosConstants.VINTR),
        VKILL(TermiosConstants.VKILL),
        VLNEXT(TermiosConstants.VLNEXT),
        VMIN(TermiosConstants.VMIN),
        VQUIT(TermiosConstants.VQUIT),
        VREPRINT(TermiosConstants.VREPRINT),
        VSTART(TermiosConstants.VSTART),
        VSTOP(TermiosConstants.VSTOP),
        VSUSP(TermiosConstants.VSUSP),
        VTIME(TermiosConstants.VTIME),
        VWERASE(TermiosConstants.VWERASE),
        ;

        private final int value;

        Cc(int value) {
            this.value = value;
        }
    }

    /**
     * Returns a special control character or numeric parameter based
     * on its index.
     *
     * This method reads the {@code c_cc} field of {@code struct termios}.
     *
     * @param index the index
     * @return the value of the byte
     * @throws NullPointerException if {@code index} is null
     * @see #cc(Cc,byte)
     */
    public byte cc(Cc index) {
        return cc(index.value);
    }

    /**
     * Sets a special control character or numeric parameter based on
     * its index.
     *
     * This method writes the {@code c_cc} field of {@code struct termios}.
     *
     * @param index the index
     * @param b the new byte value
     * @return this object
     * @throws NullPointerException if {@code index} is null
     * @see #cc(Cc,byte)
     */
    public Termios cc(Cc index, byte b) {
        return cc(index.value, b);
    }

    /**
     * Returns the layout of {@code struct termios2}.
     * On most architectures, Linux supports two structs, and this
     * function returns the newer variant, except on POWER, where
     * {@code struct termios} is used (which is equivalent to the newer
     * {@code struct termios2}).
     * @return a struct layout
     */
    public static StructLayout structTermios() {
        return Struct.TERMIOS;
    }

    /**
     * Returns true if the descriptor is a terminal.
     * @param fd the raw file descriptor
     * @return true if a terminal, false if not
     * @see Descriptor#isatty()
     */
    static boolean isatty(int fd) {
        try (var arena = Arena.ofConfined()) {
            try {
                Ioctl.ioctl(fd, Struct.TCGETS,
                    arena.allocate(Termios.structTermios()));
                return true;
            } catch (SyscallException e) {
                if (e.errno() == Errno.ENOTTY)
                    return false;
                throw e;
            }
        }
    }

    /**
     * Unlocks the service end of this pseudo-terminal.
     * @param fd the raw file descriptor
     * @see Descriptor#unlockpt()
     */
    static void unlockpt(int fd) {
        try (var arena = Arena.ofConfined()) {
            var num = arena.allocate(ValueLayout.JAVA_INT);
            long result = Ioctl.ioctl(fd, IoctlConstants.TIOCSPTLCK, num);
            if (result != 0)
                throw Ioctl.newException(
                    fd, IoctlConstants.TIOCSPTLCK, num, result);
        }
    }

    /**
     * Returns the path to the service side of a pseudo-terminal multiplexer.
     * @param fd the raw file descriptor
     * @return a path under {@code /dev/pts/}.
     * @throws SyscallException if the descriptor does not refer to a
     *   pseudo-terminal multiplexer
     * @see Descriptor#ptsname()
     */
    static Path ptsname(int fd) {
        try (var arena = Arena.ofConfined()) {
            var num = arena.allocate(ValueLayout.JAVA_INT);
            long result = Ioctl.ioctl(fd, IoctlConstants.TIOCGPTN, num);
            if (result != 0)
                throw Ioctl.newException(
                    fd, IoctlConstants.TIOCGPTN, num, result);
            return Path.of("/dev/pts/" + num.get(ValueLayout.JAVA_INT, 0));
        }
    }

    /**
     * Returns an open file descriptor for the service end of a pseudo-terminal.
     * @param fd the raw file descriptor of the terminal multiplexer
     * @param flags the file descriptor flags to be passed to the kernel;
     *   {@code O_CLOEXEC} is implied
     * @return an open file descriptor
     * @throws SyscallException if the descriptor does not refer to a
     *   pseudo-terminal multiplexer
     * @see Descriptor#ptsname()
     */
    static int openpty(int fd, int flags) {
        flags |= Fcntl.O_CLOEXEC;
        long result = Ioctl.ioctlUnchecked(
            fd, IoctlConstants.TIOCGPTPEER, flags);
        if (result < 0)
            throw Ioctl.newException(
                fd, IoctlConstants.TIOCGPTPEER, flags, result);
        return (int) result;
    }

    /**
     * The terminal window size.
     * @param row the number of terminal rows
     * @param col the number of terminal columns
     * @param xpixel the number of pixels in the horizontal direction
     * @param ypixel the number of pixels in the vertical direction
     * @see Descriptor#tcgetwinsize()
     * @see Descriptor#tcsetwinsize(Winsize)
     * @see Termios#tcgetwinsize(int)
     * @see Termios#tcsetwinsize(int,Winsize)
     */
    public record Winsize(int row, int col, int xpixel, int ypixel) {
        /**
         * Creates a new terminal window size record.
         * @throws IllegalArgumentException if any dimension does not
         *   fall within 0 to 65535 (inclusive)
         */
        public Winsize {
            if ((row | col | xpixel | ypixel) < 0
                || (row | col | xpixel | ypixel) >= 65536)
                throw new IllegalArgumentException(String.format(
                        "Invalid window size (%d, %d, %d, %d)",
                        row, col, xpixel, ypixel));
        }
    }

    /**
     * Returns the terminal size for a given descriptor.
     * @param fd the raw file descriptor
     * @return the window size
     * @throws SyscallException if the descriptor does not refer to a terminal
     * @see Descriptor#tcgetwinsize()
     */
    static Winsize tcgetwinsize(int fd) {
        try (var arena = Arena.ofConfined()) {
            var buf = arena.allocate(ValueLayout.JAVA_SHORT, 4);
            long result = Ioctl.ioctl(fd, IoctlConstants.TIOCGWINSZ, buf);
            if (result != 0)
                throw Ioctl.newException(
                    fd, IoctlConstants.TIOCGWINSZ, buf, result);
            return new Winsize(buf.get(ValueLayout.JAVA_SHORT, 0) & 0xffff,
                buf.get(ValueLayout.JAVA_SHORT, 2) & 0xffff,
                buf.get(ValueLayout.JAVA_SHORT, 4) & 0xffff,
                buf.get(ValueLayout.JAVA_SHORT, 6) & 0xffff);
        }
    }

    /**
     * Set the terminal size for a given descriptor.
     * @param fd the raw file descriptor
     * @param winsize the new terminal size
     * @throws SyscallException if the descriptor does not refer to a terminal
     * @see Descriptor#tcsetwinsize(Winsize)
     */
    static void tcsetwinsize(int fd, Winsize winsize) {
        try (var arena = Arena.ofConfined()) {
            var buf = arena.allocate(ValueLayout.JAVA_SHORT, 4);
            buf.set(ValueLayout.JAVA_SHORT, 0, (short) winsize.row());
            buf.set(ValueLayout.JAVA_SHORT, 2, (short) winsize.col());
            buf.set(ValueLayout.JAVA_SHORT, 4, (short) winsize.xpixel());
            buf.set(ValueLayout.JAVA_SHORT, 6, (short) winsize.ypixel());

            long result = Ioctl.ioctl(fd, IoctlConstants.TIOCSWINSZ, buf);
            if (result != 0)
                throw Ioctl.newException(
                    fd, IoctlConstants.TIOCSWINSZ, buf, result);
        }
    }

    /**
     * Writes the pending data to the terminal.
     * @param fd the raw file descriptor to operate on
     * @throws SyscallException if writing to the terminal fails, for example
     *   if the descriptor is not a terminal
     * @see Descriptor#tcdrain()
     */
    static void tcdrain(int fd) {
        long result = Ioctl.ioctlUnchecked(fd, TermiosConstants.TCSBRK, 1);
        if (result != 0)
            throw Ioctl.newException(fd, TermiosConstants.TCSBRK, 1, result);
    }

    /**
     * Controlling terminal discard requests.
     * @see Descriptor#tcflush(Tcflush)
     * @see #tcflush(int,Tcflush)
     */
    public enum Tcflush {
        /**
         * Discard pending input.
         */
        TCIFLUSH(TermiosConstants.TCIFLUSH),
        /**
         * Discard pending output.
         */
        TCOFLUSH(TermiosConstants.TCOFLUSH),
        /**
         * Discard pending input and output.
         */
        TCIOFLUSH(TermiosConstants.TCIOFLUSH),
        ;

        private final int value;

        Tcflush(int value) {
            this.value = value;
        }
    }

    /**
     * Discards pending terminal data.
     * For writing pending data (flushing in the other sense),
     * use {@link #tcdrain(int)}.
     * @param fd the raw file descriptor to operate on
     * @param what describes which data to discard
     * @throws NullPointerException if {@code what} is null
     * @throws SyscallException if discarding fails
     * @see Descriptor#tcflush(Tcflush)
     */
    static void tcflush(int fd, Tcflush what) {
        long result = Ioctl.ioctlUnchecked(
            fd, TermiosConstants.TCFLSH, what.value);
        if (result != 0)
            throw Ioctl.newException(
                fd, TermiosConstants.TCFLSH, what.value, result);
    }

    private final MemorySegment seg = MemorySegment.ofArray(
        new int[(int) Struct.TERMIOS.byteSize() / 4]);

    private int get(VarHandle field) {
        return (int) field.get(seg, 0);
    }

    private Termios set(VarHandle field, int flag) {
        field.set(seg, 0, flag);
        return this;
    }

    private final static class Struct {
        static final int TCGETS; // Either TCGETS or TCGETS2.
        static final int TCSETS; // Either TCSETS or TCSETS2.

        static final StructLayout TERMIOS;
        static final ValueLayout.OfInt tcflag_t
            = ValueLayout.JAVA_INT; // Actually unsigned int.
        static final ValueLayout.OfByte cc_t
            = ValueLayout.JAVA_BYTE;    // Actually unsigned char.
        static final ValueLayout.OfInt speed_t
            = ValueLayout.JAVA_INT; // Actually unsigned int.

        // These are the offset values.
        static final VarHandle c_iflag;
        static final VarHandle c_oflag;
        static final VarHandle c_cflag;
        static final VarHandle c_lflag;
        static final long c_cc; // Struct offset in bytes.
        static final VarHandle c_ispeed;
        static final VarHandle c_ospeed;

        static {
            if (TermiosConstants.TCGETS2 == 0)
                TCGETS = TermiosConstants.TCGETS;
            else
                TCGETS = TermiosConstants.TCGETS2;
            if (TermiosConstants.TCSETS2 == 0)
                TCSETS = TermiosConstants.TCSETS;
            else
                TCSETS = TermiosConstants.TCSETS2;

            TERMIOS = MemoryLayout.structLayout(
                tcflag_t.withName("c_iflag"),
                tcflag_t.withName("c_oflag"),
                tcflag_t.withName("c_cflag"),
                tcflag_t.withName("c_lflag"),
                cc_t.withName("c_line"),
                MemoryLayout.sequenceLayout(TermiosConstants.NCCS, cc_t)
                .withName("c_cc"),
                speed_t.withName("c_ispeed"),
                speed_t.withName("c_ospeed"));
            var iter = TERMIOS.memberLayouts().iterator();
            c_iflag = TERMIOS.varHandle(groupElement("c_iflag"));
            c_oflag = TERMIOS.varHandle(groupElement("c_oflag"));
            c_cflag = TERMIOS.varHandle(groupElement("c_cflag"));
            c_lflag = TERMIOS.varHandle(groupElement("c_lflag"));
            c_cc = TERMIOS.byteOffset(groupElement("c_cc"));
            c_ispeed = TERMIOS.varHandle(groupElement("c_ispeed"));
            c_ospeed = TERMIOS.varHandle(groupElement("c_ospeed"));
        }
    }
}
