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
                handleQuit();
                return;
            case 'L':
                handleShowPlaylist();
                break;
            case 'f':
                handleForward();
                break;
            case 'b':
                handleBackwards();
                break;
            case 'n':
                if (!handleNext()) {
                    handleQuit();
                    return;
                }
                break;
            case 'p':
                handlePrevious();
                break;
            case 'N':
                if (!handleNextFolder()) {
                    handleQuit();
                    return;
                }
                break;
            case 'P':
                handlePreviousFolder();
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

    private void handleQuit() throws InterruptedException {
        global.resetRequests.put(ResetRequest.Marker.QUIT);
    }

    private void handleShowPlaylist() throws InterruptedException {
        var playlist = global.playlist;
        for (int i = 0; playlist.sizeGreaterThan(i); ++i) {
            var e = playlist.get(i);
            global.messages.add(String.format("%d. %s",
                    i, e.location().uri()));
        }
    }


    private void handleForward() throws InterruptedException {
        var current = currentEntryAsSkipRequest();
        global.skipRequest.set(current.withOffsetInSeconds(
                current.offsetInSeconds() + 5.0)
            .normalize(global));
    }

    private void handleBackwards() throws InterruptedException {
        var current = currentEntryAsSkipRequest();
        global.skipRequest.set(current.withOffsetInSeconds(
                current.offsetInSeconds() - 5.0)
            .normalize(global));
    }

    private boolean handleNext() throws InterruptedException {
        int index = currentEntry().index() + 1;
        if (global.playlist.sizeGreaterThan(index)) {
            global.skipRequest.set(new SkipRequest(
                    global.playlist.get(index), 0.0, false));
            return true;
        }
        return false;
    }

    private void handlePrevious() throws InterruptedException {
        var current = currentEntryAsSkipRequest();
        SkipRequest req;
        if (current.offsetInSeconds() < 1.0 && current.entry().index() > 0)
            req = SkipRequest.ofBackward(
                global.playlist.get(current.entry().index() - 1));
        else
            req = current.withOffsetInSeconds(0.0);
        global.skipRequest.set(req);
    }

    private boolean handleNextFolder() throws InterruptedException {
        var current = currentEntry();
        var location = current.location();
        for (int i = current.index() + 1;
             global.playlist.sizeGreaterThan(i);
             ++i) {
            var e = global.playlist.get(i);
            if (!e.location().hasSameFolder(location)) {
                // NB: Use backwards to trigger a queue reset.
                global.skipRequest.set(SkipRequest.ofBackward(e));
                return true;
            }
        }
        return false;
    }

    private void handlePreviousFolder() throws InterruptedException {
        var current = currentEntry();
        var location = current.location();
        var req = SkipRequest.ofBackward(current);
        for (int i = current.index() - 1; i >= 0; --i) {
            var e = global.playlist.get(i);
            if (!e.location().hasSameFolder(location)) {
                req = SkipRequest.ofBackward(e);
                break;
            }
        }
        global.skipRequest.set(req);
    }

    private PlaylistEntry currentEntry() throws InterruptedException {
        return currentEntryAsSkipRequest().entry();
    }

    private SkipRequest currentEntryAsSkipRequest()
        throws InterruptedException {
        var pending = global.skipRequest.get();
        if (pending != null)
            return pending;
        var current = player.current;
        if (current != null)
            return SkipRequest.of(current);
        return SkipRequest.ofForward(global.playlist.get(0));
    }
}
