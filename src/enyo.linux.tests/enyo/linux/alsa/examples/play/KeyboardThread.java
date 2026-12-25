package enyo.linux.alsa.examples.play;

import enyo.linux.Descriptor;

final class KeyboardThread extends Thread {
    private final Global global;
    private final PlayerThread player;

    KeyboardThread(Global global, PlayerThread player) {
        super("Keyboard input thread");

        // This thread does not block process exit.
        setDaemon(true);

        this.global = global;
        this.player = player;
    }

    @Override
    public void run() {
        var fd = Descriptor.stderr();

        // Do not bother reading commands if not a TTY.
        if (!fd.isatty())
            return;

        try {
            loop(fd);
        } catch (InterruptedException e) {
            interrupt();
        }
    }

    private void loop(Descriptor fd) throws InterruptedException {
        byte[] buf = new byte[1];
        while (true) {
            if (fd.read(buf) == 0)
                return;
            switch (buf[0]) {
            case 'q':
                var s = global.state.compareAndExchange(
                    Global.State.RUNNING, Global.State.QUITTING);
                // If RUNNING, let the main thread handle clearing the
                // queue.  If we clear the queue here, the player
                // thread might suddenly jump forward to newly
                // submitted sample data.
                if (s == Global.State.EXITING) {
                    // The main thread is waiting for the player
                    // thread to exit.  Clear the queue and post the
                    // marker to trigger that.
                    player.queue.clear();
                    player.queue.put(QueueItem.MARKER_END);
                }
                return;
            case 'L':
                handleShowPlaylist();
                break;
            case 'n':
                player.skipForward(currentPlaylistIndex() + 1);
                break;
            }
        }
    }

    // The index of the current playlist item.
    private int currentPlaylistIndex() {
        var item = player.current;
        if (item == null)
            return 0;
        return item.entry().index();
    }

    private void handleShowPlaylist() throws InterruptedException {
        var playlist = global.playlist;
        for (int i = 0; playlist.sizeGreaterThan(i); ++i) {
            var e = playlist.get(i);
            global.messages.add(String.format("%d. %s",
                    i, e.location().uri()));
        }
    }
}
