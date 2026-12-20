package enyo.linux.alsa.examples.play;

import enyo.sound.pcm.PCMFormat;

import java.net.URL;

record PlaylistEntry(int index, URL url, double playlistSecondsOffset,
    PCMFormat format, long sampleLength) {
    double lengthInSeconds() {
        return (double) sampleLength() / format().rate();
    }
}
