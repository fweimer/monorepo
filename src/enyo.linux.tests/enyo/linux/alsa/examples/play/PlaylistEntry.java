package enyo.linux.alsa.examples.play;

import enyo.sound.pcm.PCMFormat;

import java.net.URL;

record PlaylistEntry(URL url, double playlistSecondsOffset,
    PCMFormat format, long sampleLength) {
}
