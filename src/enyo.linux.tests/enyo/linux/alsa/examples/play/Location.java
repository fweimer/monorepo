package enyo.linux.alsa.examples.play;

import java.net.URI;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * URI with a folder split, if available.
 */
record Location(URI uri, Optional<URI> folder, Optional<URI> file) {
    Location {
        if (folder.isPresent() != file.isPresent())
            throw new IllegalArgumentException();
        folder.ifPresent(u -> {
                String s = u.getScheme();
                String a = u.getRawAuthority();
                String q = u.getRawQuery();
                String f = u.getRawFragment();
                if (!(u.equals(u.normalize())
                        && s != null && ACCEPTABLE_SCHEMES.contains(s)
                        && (s.equals("file") || (a != null && !a.isEmpty()))
                        && u.isAbsolute() && !u.isOpaque()
                    && q == null && f == null))
                    throw new IllegalArgumentException();
            });
        file.ifPresent(u -> {
                String s = u.getScheme();
                String a = u.getRawAuthority();
                String p = u.getRawPath();
                String q = u.getRawQuery();
                String f = u.getRawFragment();
                if (!(s == null && a == null && q == null && f == null
                        && p != null && !p.isEmpty() && p.indexOf('/') < 0))
                    throw new IllegalArgumentException();
            });
    }

    static Location of(URI uri) {
        URI uri0 = uri.normalize();
        String s = uri0.getScheme();
        String a = uri0.getRawAuthority();
        String q = uri0.getRawQuery();
        String f = uri0.getRawFragment();
        if (s != null && ACCEPTABLE_SCHEMES.contains(s)
            && (s.equals("file") || (a != null && !a.isEmpty()))
            && uri0.isAbsolute() && !uri0.isOpaque()
            && q == null && f == null) {
            URI folder = uri0.resolve("./");
            URI file = folder.relativize(uri0);
            if (!(folder.toString().isEmpty() || file.toString().isEmpty()))
                return new Location(
                    uri, Optional.of(folder), Optional.of(file));
        }
        return new Location(uri, Optional.empty(), Optional.empty());
    }

    boolean hasSameFolder(Location other) {
        return folder.map(_ -> other.folder().equals(folder()))
            .orElse(false);
    }

    Optional<String> prettyFolder() {
        return folder().map(
            folder -> {
                if ("file".equals(folder.getScheme()))
                    return new File(folder).toString() + '/';
                var sb = new StringBuilder();
                // Scheme and authority are always present.
                sb.append(folder.getScheme());
                sb.append(':');
                sb.append("//");
                sb.append(folder.getRawAuthority());
                if (uri.getRawPath() != null)
                    sb.append(prettyPath(folder.getRawPath()));
                return sb.toString();
            });
    }

    Optional<String> prettyFile() {
        return file().map(u -> {
                if ("file".equals(uri.getScheme()))
                    return new File(uri).getName();
                else
                    return prettyPathComponent(u.toString());
            });
    }

    String pretty() {
        return prettyFolder().flatMap(folder -> prettyFile().map(file ->
                folder + file))
            .orElseGet(() -> uri.toString());
    }

    private static String prettyPath(String path) {
        return Arrays.stream(path.split("/", -1))
            .map(Location::prettyPathComponent)
            .collect(Collectors.joining("/"));
    }

    private static String prettyPathComponent(String s) {
        // Perform %-decoding.
        var bytes = s.getBytes(StandardCharsets.UTF_8);
        var out = new ByteArrayOutputStream();
        for (int i = 0; i < bytes.length; ++i) {
            byte b = bytes[i];
            if (b == '%') {
                int d0 = getHexDigit(bytes, i + 1);
                int d1 = getHexDigit(bytes, i + 2);
                if (d0 >= 0 && d1 >= 0) {
                    out.write((byte) ((d0 << 4) + d1));
                    i += 2;
                    continue;
                }
            } else if (b == '+')
                b = ' ';
            out.write(b);
        }
        String decoded = new String(out.toByteArray(), StandardCharsets.UTF_8);
        var sb = new StringBuilder();
        for (int i = 0; i < decoded.length(); ) {
            int ch = decoded.codePointAt(i);
            i += Character.charCount(ch);
            if (ch == '/')
                sb.append("%2f");
            else if (ch == '%'
                && getHexDigit(decoded, i) >= 0
                && getHexDigit(decoded, i + 1) >= 0)
                sb.append("%25");
            // We let # and ? through because these are unambiguous
            // because the original URL does not have a query or fragment.
            else if ((ch >= ' ' && ch <= '~' )
                || Character.isAlphabetic(ch)
                || Character.isIdeographic(ch))
                sb.appendCodePoint(ch);
            else if (ch < ' ')
                sb.append(String.format("%%%02x", ch));
            else if (ch <= 65535)
                sb.append(String.format("%%%u04x", ch));
            else
                sb.append(String.format("%%%U06x", ch));
        }
        return sb.toString();
    }

    private static int getHexDigit(byte[] bytes, int i) {
        if (i >= bytes.length)
            return -1;
        byte b = bytes[i];
        if ('0' <= b && b <= '9')
            return b - '0';
        if ('a' <= b && b <= 'f')
            return b - 'a' + 10;
        if ('A' <= b && b <= 'F')
            return b - 'A' + 10;
        return -1;
    }

    private static int getHexDigit(String s, int i) {
        if (i >= s.length())
            return -1;
        char ch = s.charAt(i);
        if ('0' <= ch && ch <= '9')
            return ch - '0';
        if ('a' <= ch && ch <= 'f')
            return ch - 'a' + 10;
        if ('A' <= ch && ch <= 'F')
            return ch - 'A' + 10;
        return -1;
    }

    private static final Set<String> ACCEPTABLE_SCHEMES = Set.of(
        "file", "http", "https");
}
