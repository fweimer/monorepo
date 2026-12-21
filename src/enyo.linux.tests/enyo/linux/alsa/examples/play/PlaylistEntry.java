package enyo.linux.alsa.examples.play;

import enyo.sound.pcm.PCMFormat;

import java.net.URL;

record PlaylistEntry(int index, URL url, double playlistSecondsOffset,
    PCMFormat format, long sampleLength) {
    double lengthInSeconds() {
        return (double) sampleLength() / format().rate();
    }

    /**
     * Applies a new format to this playlist entry.
     */
    PlaylistEntry withFormat(PCMFormat newFormat) {
        // Assume that changing formats does not change sample count.
        return new PlaylistEntry(index(), url(), playlistSecondsOffset(),
                                 newFormat, sampleLength());
    }
}
