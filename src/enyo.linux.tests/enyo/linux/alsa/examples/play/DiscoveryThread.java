package enyo.linux.alsa.examples.play;

import enyo.io.function.IOFunction;
import enyo.sound.flac.FlacException;

import java.io.File;
import java.io.IOException;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLConnection;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;

/**
 * Thread that obtains the playlist given the static playlist.
 */
final class DiscoveryThread extends Thread {
    private final Global global;
    private double currentSeconds;
    private int count;

    DiscoveryThread(Global global) {
        super("File discovery thread");
        this.global = global;
    }

    @Override
    public void run() {
        expandList(global.staticPlaylist.files());
        global.playlist.freeze();
    }

    private void expandList(List<? extends URL> unsorted) {
        for (URL url : sorted(unsorted)) {
            {
                var directoryFile = getDirectory(url);
                if (directoryFile != null) {
                    expandDirectory(directoryFile);
                    continue;
                }
            }
            try {
                var conn = url.openConnection();
                if (isHtml(conn)) {
                    var list = parseHtml(url, conn);
                    conn.getInputStream().close();
                    expandList(list);
                    continue;
                }
                PlaylistEntry ple;
                try (var decoded = DecodedStream.open0(
                        conn, conn.getInputStream())) {
                    long sampleCount = decoded.sampleCount();
                    double length = (double) sampleCount
                        / decoded.format().rate();
                    // Only this thread is writing to global.totalSeconds,
                    // so no synchronization is needed.
                    global.totalSeconds += length;
                    ple = new PlaylistEntry(count,
                        url, currentSeconds, decoded.format(), sampleCount);
                    currentSeconds += length;
                } catch (FlacException e) {
                    global.messages.add(
                        "error: " + url + ": unrecognized file format");
                    continue;
                } finally {
                    conn.getInputStream().close();
                }
                global.playlist.add(ple);
                ++count;
            } catch (IOException e) {
                // Will eventually be reported by the player thread.
            }
        }
    }

    private void expandDirectory(File directory) {
        expandList(Arrays.stream(directory.listFiles())
            .map(IOFunction.of(file -> file.toURI().toURL()))
            .toList());
    }

    private static boolean isHtml(URLConnection conn) {
        var html = "text/html";
        var ctype = conn.getContentType().trim();
        if (html.equals(ctype))
            return true;
        int semicolon = ctype.indexOf(';');
        if (semicolon < 0)
            return false;
        return html.equals(ctype.substring(0, semicolon).trim());
    }

    private static List<URL> parseHtml(
        URL url, URLConnection conn) throws IOException {
        var in = conn.getInputStream();
        String pattern = "<a href=\"";
        int patternIdx = 0;
        var sb = new StringBuilder();
        var result = new ArrayList<URL>();
        OUTER: while (true) {
            int b = in.read();
            if (b < 0)
                break OUTER;
            if (pattern.charAt(patternIdx) == b) {
                ++patternIdx;
                if (patternIdx < pattern.length())
                    continue;

                sb.delete(0, sb.length());
                boolean escaped = false;
                while (true) {
                    b = in.read();
                    if (b < 0)
                        break OUTER;
                    if (b == '"')
                        break;
                    if (b == '&')
                        escaped = true;
                    // We assume that paths are just ASCII, with
                    // %-encoded URLs.
                    sb.append((char) b);
                }
                var href = sb.toString();
                if (escaped)
                    href = RE_ENTITY.matcher(href).replaceAll(
                        DiscoveryThread::unescape);
                if (!href.startsWith("?")
                    && !href.startsWith("/")
                    && !href.isEmpty())
                    try {
                        var suburl = conn.getURL().toURI()
                            .resolve(href).toURL();
                        result.add(suburl);
                    } catch (URISyntaxException e) {
                        throw new IOException(e);
                    }
            }
            patternIdx = 0;
        }
        return result;
    }

    private static <T extends URL> List<T> sorted(List<T> urls) {
        return urls.stream()
            .sorted((a, b) -> basename(a).compareTo(basename(b)))
            .toList();
    }

    private static String basename(URL url) {
        String path = url.getPath();
        if (path.isEmpty()) {
            int slash = path.lastIndexOf('/');
            if (slash < path.length())
                return path.substring(slash + 1);
        }
        return url.toString();
    }

    private static File getDirectory(URL url) {
        if ("file".equals(url.getProtocol()))
            try {
                var file = new File(url.toURI());
                if (file.isDirectory())
                    return file;
            } catch (URISyntaxException e) {
                // Treat as non-directory.
            }
        return null;
    }

    private static final Pattern RE_ENTITY =
        Pattern.compile("&[#a-z0-9]+;");

    private static String unescape(MatchResult m) {
        String entity = m.group();
        return switch (entity) {
        case "&amp;" -> "&";
        case "&apos;" -> "'";
        case "&gt;" -> ">";
        case "&lt;" -> "<";
        case "&quot;" -> "\"";
        default -> entity.startsWith("&#x")
            ? unescapeNumeric(entity, 3, 16)
            : unescapeNumeric(entity, 2, 10);
        };
    }

    private static String unescapeNumeric(
        String entity, int start, int base) {
        return Character.toString(
            Integer.parseInt(
                entity.substring(start, entity.length() - 1), base));
    }
}
