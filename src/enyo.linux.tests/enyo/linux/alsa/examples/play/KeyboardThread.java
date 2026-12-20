package enyo.linux.alsa.examples.play;

import enyo.linux.Descriptor;

final class KeyboardThread extends Thread {
    private final Global global;

    KeyboardThread(Global global) {
        super("Keyboard input thread");

        // This thread does not block process exit.
        setDaemon(true);

        this.global = global;
    }

    @Override
    public void run() {
        var fd = Descriptor.stderr();

        // Do not bother reading commands if not a TTY.
        if (!fd.isatty())
            return;

        loop(fd);
    }

    private void loop(Descriptor fd) {
        byte[] buf = new byte[1];
        while (true) {
            if (fd.read(buf) == 0)
                return;
            switch (buf[0]) {
                case 'q':
                    global.quitRequested = true;
                    return;
            }
        }
    }
}
