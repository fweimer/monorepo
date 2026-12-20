package enyo.linux.tests;

import enyo.linux.Descriptor;
import enyo.linux.Errno;
import enyo.linux.SyscallException;
import enyo.linux.Termios;
import static enyo.linux.OpenFlag.*;

import enyo.testing.ExitDuringTest;
import enyo.testing.Test;
import enyo.testing.Checks;
import enyo.testing.Testing;

@ExitDuringTest
public final class TestTermios {
    @Test
    public static void testDefaults(Testing t) {
        try (var main = Descriptor.openpt()) {
            var tc = main.tcgetattr();
            for (var flag : Termios.CFlag.values())
                t.examine(flag)
                    .map(tc::isSet)
                    .is(flag == Termios.CFlag.CREAD);
            t.examine(tc.cfgetispeed()).is(38400);
            t.examine(tc.cfgetospeed()).is(38400);
        }
    }

    @Test
    public static void testClone(Testing t) {
        var tc1 = new Termios();
        tc1.cfsetospeed(300);
        var tc2 = tc1.clone();
        t.examine(tc2).map(Termios::cfgetospeed).is(300);
        tc1.cfsetospeed(75);
        t.examine(tc1).map(Termios::cfgetospeed).is(75);
        t.examine(tc2).map(Termios::cfgetospeed).is(300);
    }

    @Test
    public static void testSpeed(Testing t) {
        try (var main = Descriptor.openpt();
            var service = main.unlockpt().openpty()) {
            // Check that the speed settings appear on the other end.
            int ispeed = 1;
            int ospeed = 60_000;
            var tc = new Termios();
            while (ispeed < ospeed) {
                main.tcsetattr(tc.cfsetispeed(ispeed).cfsetospeed(ospeed));
                int ispeed0 = ispeed;
                int ospeed0 = ospeed;
                t.examine(service.tcgetattr())
                    .map(Termios::cfgetispeed, e -> e.is(ispeed0))
                    .map(Termios::cfgetospeed, e -> e.is(ospeed0));
                ++ispeed;
                --ospeed;
            }

            // Input speed 0 is special.  It means using output speed.
            main.tcsetattr(tc.cfsetospeed(1_000_000).cfsetispeed(0));
            t.examine(service.tcgetattr())
                    .map(Termios::cfgetispeed, e -> e.is(1_000_000))
                    .map(Termios::cfgetospeed, e -> e.is(1_000_000));
            main.tcsetattr(tc.cfsetospeed(0).cfsetispeed(0));
            t.examine(service.tcgetattr())
                    .map(Termios::cfgetispeed, e -> e.is(0))
                    .map(Termios::cfgetospeed, e -> e.is(0));
            main.tcsetattr(tc.cfsetispeed(1_000_001).cfsetospeed(0));
            t.examine(service.tcgetattr())
                    .map(Termios::cfgetispeed, e -> e.is(1_000_001))
                    .map(Termios::cfgetospeed, e -> e.is(0));
        }
    }

    @Test
    public static void testEcho(Testing t) {
        try (var main = Descriptor.openpt();
            var service = main.unlockpt().openpty()) {
            t.examine(main.write("a".getBytes())).is(1);
            byte[] buf = new byte[16];
            // The byte appears immediately even without a newline.
            t.examine(main.read(buf)).is(1);
            t.examine(buf[0]).is((byte) 'a');
            t.examine(main.write("\n".getBytes())).is(1);
            // Check that the bytes made it to the service end.
            buf[0] = 0;
            t.examine(service.read(buf)).is(2);
            t.examine(buf[0]).is((byte) 'a');
            t.examine(buf[1]).is((byte) '\n');
        }
    }

    @Test
    public static void testNoEcho(Testing t) {
        try (var main = Descriptor.openpt(O_RDWR, O_NONBLOCK);
            var service = main.unlockpt().openpty()) {
            service.tcsetattr(service.tcgetattr()
                .clear(Termios.LFlag.ECHO)
                .clear(Termios.LFlag.ECHOE)
                .clear(Termios.LFlag.ECHOK)
                .clear(Termios.LFlag.ECHONL)
                .clear(Termios.LFlag.ECHOCTL));
            t.examine(main.write("a".getBytes())).is(1);

            // No byte has been echoed.
            byte[] buf = new byte[16];
            t.expect(() -> main.read(buf),
                SyscallException.class)
                .map(SyscallException::errno)
                .is(Errno.EAGAIN);
            t.examine(main.write("\n".getBytes())).is(1);

            // Check that the byte made it to the service end.
            t.examine(service.read(buf)).is(2);
            t.examine(buf[0]).is((byte) 'a');
            t.examine(buf[1]).is((byte) '\n');
        }
    }

    @Test
    public static void testEnabledICANON(Testing t) {
        try (var main = Descriptor.openpt(O_RDWR, O_NONBLOCK);
            var service = main.unlockpt().openpty(O_RDWR, O_NONBLOCK)) {
            t.examine(main).map(Descriptor::blocking).is(false);
            t.examine(service).map(Descriptor::blocking).is(false);
            byte[] buf = new byte[16];

            // Check non-blocking mode.
            t.expect(
                () -> service.read(buf),
                SyscallException.class)
                .map(SyscallException::errno)
                .is(Errno.EAGAIN);

            // Default mode is ICANON.  Data does not appear until a newline
            // is encountered.
            t.examine(service.tcgetattr().isSet(Termios.LFlag.ICANON)).is(true);
            t.examine(main.write("a".getBytes())).is(1);
            main.tcdrain();
            t.expect(
                () -> service.read(buf),
                SyscallException.class)
                .map(SyscallException::errno)
                .is(Errno.EAGAIN);

            // Data becomes available after writing a newline.
            service.blocking(true);
            t.examine(service).map(Descriptor::blocking).is(true);
            t.examine(main.write("\n".getBytes())).is(1);
            main.tcdrain();
            t.examine(service.read(buf)).is(2);
            t.examine(buf[0]).is((byte) 'a');
            t.examine(buf[1]).is((byte) '\n');
        }
    }

    @Test
    public static void testDisableICANON(Testing t) {
        try (var main = Descriptor.openpt();
            var service = main.unlockpt().openpty()) {
            // Writing a newline makes data appear on the service side.
            t.examine(service.tcgetattr().isSet(Termios.LFlag.ICANON)).is(true);
            t.examine(main.write("a".getBytes())).is(1);
            t.examine(main.write("\n".getBytes())).is(1);

            byte[] buf = new byte[16];
            t.examine(service.read(buf)).is(2);
            t.examine(buf[0]).is((byte) 'a');
            t.examine(buf[1]).is((byte) '\n');

            // Disabling ICANON makes bytes appear without the newline.
            service.tcsetattr(service.tcgetattr().clear(Termios.LFlag.ICANON));
            t.examine(main.write("bcd".getBytes())).is(3);
            t.examine(service.read(buf)).is(3);
            t.examine(buf[0]).is((byte) 'b');
            t.examine(buf[1]).is((byte) 'c');
            t.examine(buf[2]).is((byte) 'd');
        }
    }
}
