package enyo.linux.alsa.examples.play;

import enyo.testing.Test;
import enyo.testing.Checks;
import enyo.testing.Testing;

import java.io.File;
import java.net.URI;
import java.net.URL;
import java.util.Optional;

public final class LocationTest {
    @Test
    public static void testSplit(Testing t) {
        checkSplit(t, "/music/example.wav", "file:///music/", "example.wav");
        checkSplit(t, "example.wav",
            "file:" + System.getProperty("user.dir") + '/', "example.wav");
        checkSplit(t, URI.create("example.wav"), null, null);
        checkSplit(t, URI.create("https://music.example.com/sample.wav"),
            "https://music.example.com/", "sample.wav");
        checkSplit(t, URI.create("https://music.example.com//sample.wav"),
            "https://music.example.com/", "sample.wav");
        checkSplit(t, URI.create("https://music.example.com/folder/sample.wav"),
            "https://music.example.com/folder/", "sample.wav");
        checkSplit(t
            , URI.create("https://music.example.com/folder//sample.wav"),
            "https://music.example.com/folder/", "sample.wav");
        checkSplit(t, URI.create("https://music.example.com/folder//"),
            null, null);
        checkSplit(t,
            URI.create("https://music.example.com/data/sample.wav?format=wav"),
            null, null);
        checkSplit(t, URI.create("https://music.example.com/data/sample.wav?"),
            null, null);
        checkSplit(t, URI.create("https://music.example.com/data/sample.wav#"),
            null, null);
        checkSplit(t, URI.create("ftp://music.example.com/folder/sample.wav"),
            null, null);
        checkSplit(t, URI.create("https:folder.sample.wav"),
            null, null);
    }

    private static void checkSplit(Testing t,
        String source, String folder, String file) {
        checkSplit(t, new File(source).toURI(),
            folder,
            file);
    }

    private static void checkSplit(Testing t,
        URI source, String folder, String file) {
        t.examine(folder == null).is(file == null);
        var e = t.examine(source)
            .map(Location::of);
        if (folder != null)
            e.map(Location::folder)
                .map(Optional::get)
                .is(URI.create(folder));
        else
            e.map(Location::folder).is(Optional.empty());
        if (file != null)
            e.map(Location::file)
                .map(Optional::get)
                .is(URI.create(file));
        else
            e.map(Location::file).is(Optional.empty());
    }

    @Test
    public static void testPretty(Testing t) {
        t.examine(
            "https://media.example.org/P/P%c3%a4rt,%20Arvo/Tabula%20Rasa.flac")
            .map(URI::create)
            .map(Location::of)
            .map(Location::pretty, e -> e.is(
                    "https://media.example.org/P/Pärt, Arvo/Tabula Rasa.flac"))
            .map(Location::prettyFolder,
                e -> e.map(Optional::get)
                .is("https://media.example.org/P/Pärt, Arvo/"))
            .map(Location::prettyFile, e -> e.map(Optional::get)
                .is("Tabula Rasa.flac"));
        t.examine(
            "https://media.example.org/P%c3%a4rt,%20Arvo/Tabula+Rasa.flac")
            .map(URI::create)
            .map(Location::of)
            .map(Location::pretty, e -> e.is(
                    "https://media.example.org/Pärt, Arvo/Tabula Rasa.flac"))
            .map(Location::prettyFolder,
                e -> e.map(Optional::get)
                .is("https://media.example.org/Pärt, Arvo/"))
            .map(Location::prettyFile, e -> e.map(Optional::get)
                .is("Tabula Rasa.flac"));
        t.examine(
            "https://media.example.org/Tabula%2fRasa.flac")
            .map(URI::create)
            .map(Location::of)
            .map(Location::pretty, e -> e.is(
                    "https://media.example.org/Tabula%2fRasa.flac"))
            .map(Location::prettyFolder,
                e -> e.map(Optional::get)
                .is("https://media.example.org/"))
            .map(Location::prettyFile, e -> e.map(Optional::get)
                .is("Tabula%2fRasa.flac"));
        t.examine(
            "https://media.example.org/Tabula%2520Rasa.flac")
            .map(URI::create)
            .map(Location::of)
            .map(Location::pretty, e -> e.is(
                    "https://media.example.org/Tabula%2520Rasa.flac"))
            .map(Location::prettyFolder,
                e -> e.map(Optional::get)
                .is("https://media.example.org/"))
            .map(Location::prettyFile, e -> e.map(Optional::get)
                .is("Tabula%2520Rasa.flac"));
        t.examine("/music/Tabula Rasa.wav")
            .map(File::new)
            .map(File::toURI)
            .map(Location::of)
            .map(Location::pretty, e -> e.is(
                    "/music/Tabula Rasa.wav"))
            .map(Location::prettyFolder,
                e -> e.map(Optional::get)
                .is("/music/"))
            .map(Location::prettyFile, e -> e.map(Optional::get)
                .is("Tabula Rasa.wav"));
        t.examine("/music/Tabula%Rasa.wav")
            .map(File::new)
            .map(File::toURI)
            .map(Location::of)
            .map(Location::pretty, e -> e.is(
                    "/music/Tabula%Rasa.wav"))
            .map(Location::prettyFolder,
                e -> e.map(Optional::get)
                .is("/music/"))
            .map(Location::prettyFile, e -> e.map(Optional::get)
                .is("Tabula%Rasa.wav"));
        t.examine("/music/Tabula%2fRasa.wav")
            .map(File::new)
            .map(File::toURI)
            .map(Location::of)
            .map(Location::pretty, e -> e.is(
                    "/music/Tabula%2fRasa.wav"))
            .map(Location::prettyFolder,
                e -> e.map(Optional::get)
                .is("/music/"))
            .map(Location::prettyFile, e -> e.map(Optional::get)
                .is("Tabula%2fRasa.wav"));
    }

    @Test
    public static void testSameFolder(Testing t) {
        interface Check {
            void check(String a, String b, boolean result);

            default void same(String a, String b) {
                check(a, b, true);
            }

            default void notSame(String a, String b) {
                check(a, b, false);
            }
        }
        Check c = (a, b, result) -> {
            record Pair<T>(T a, T b) {}
            t.examine(new Pair<>(a, b))
            .map(p -> new Pair<>(Location.of(URI.create(p.a)),
                    Location.of(URI.create(p.b))))
            .map(p -> p.a().hasSameFolder(p.b()))
            .is(result);
        };

        c.same("https://music.example.com/sample.wav",
            "https://music.example.com/sample2.wav");
        c.same("https://music.example.com/sub/sample.wav",
            "https://music.example.com/sub/sample2.wav");
        c.notSame("https://music.example.com/sample.wav",
            "https://music.example.com/sub/sample2.wav");
        c.notSame("https://music.example.com/sample.wav",
            "http://music.example.com/sample2.wav");
        c.notSame("https://music.example.com/sample.wav",
            "ftp://music.example.com/sample2.wav");
        c.notSame("https://music.example.com/sub/sample.wav",
            "https://music.example.com/sub2/sample.wav");
    }
}
