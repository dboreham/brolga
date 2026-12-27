package brolga.internal.net;

import java.io.IOException;
import java.io.InputStream;
import java.net.ContentHandler;
import java.net.ContentHandlerFactory;
import java.net.FileNameMap;
import java.net.URLConnection;
import java.net.UnknownServiceException;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import brolga.internal.ClassPathProviders;

/**
 * The content types of names and first bytes, and the content handler of a type. Fixtures
 * {@code UrlContentTypes} and {@code UrlContent} hold what the JVM answers.
 */
public final class ContentTypes {
    private ContentTypes() {
    }

    /** By the extension, first without what follows the last {@code #}. */
    public static final FileNameMap BY_NAME = name -> {
        int hash = name.lastIndexOf('#');
        String type = hash < 0 ? null : byExtension(name.substring(0, hash));
        return type != null ? type : byExtension(name);
    };

    private static String byExtension(String name) {
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot < name.lastIndexOf('/')) {
            return null;
        }
        return switch (name.substring(dot + 1).toLowerCase(Locale.ROOT)) {
            case "bz2" -> "application/bz2";
            case "gz" -> "application/gzip";
            case "jar" -> "application/java-archive";
            case "json" -> "application/json";
            case "doc" -> "application/msword";
            case "a", "o", "z", "arc", "bin", "exe", "hqx", "dump", "saveme" ->
                    "application/octet-stream";
            case "oda" -> "application/oda";
            case "pdf" -> "application/pdf";
            case "ai", "ps", "eps" -> "application/postscript";
            case "rtf" -> "application/rtf";
            case "xls" -> "application/vnd.ms-excel";
            case "ppt" -> "application/vnd.ms-powerpoint";
            case "odp" -> "application/vnd.oasis.opendocument.presentation";
            case "ods" -> "application/vnd.oasis.opendocument.spreadsheet";
            case "odt" -> "application/vnd.oasis.opendocument.text";
            case "pptx" ->
                    "application/vnd.openxmlformats-officedocument.presentationml.presentation";
            case "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case "docx" ->
                    "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case "rar" -> "application/vnd.rar";
            case "wasm" -> "application/wasm";
            case "7z" -> "application/x-7z-compressed";
            case "bcpio" -> "application/x-bcpio";
            case "cpio" -> "application/x-cpio";
            case "dvi" -> "application/x-dvi";
            case "gtar" -> "application/x-gtar";
            case "hdf" -> "application/x-hdf";
            case "latex" -> "application/x-latex";
            case "nc", "cdf" -> "application/x-netcdf";
            case "sh", "shar" -> "application/x-shar";
            case "sv4cpio" -> "application/x-sv4cpio";
            case "sv4crc" -> "application/x-sv4crc";
            case "tar" -> "application/x-tar";
            case "tex" -> "application/x-tex";
            case "texi", "texinfo" -> "application/x-texinfo";
            case "t", "tr", "roff" -> "application/x-troff";
            case "man" -> "application/x-troff-man";
            case "me" -> "application/x-troff-me";
            case "ms" -> "application/x-troff-ms";
            case "avi" -> "application/x-troff-msvideo";
            case "ustar" -> "application/x-ustar";
            case "src", "wsrc" -> "application/x-wais-source";
            case "xml" -> "application/xml";
            case "zip" -> "application/zip";
            case "aac" -> "audio/aac";
            case "au", "snd" -> "audio/basic";
            case "flac" -> "audio/flac";
            case "m4a" -> "audio/mp4";
            case "mp2", "mp3" -> "audio/mpeg";
            case "oga", "ogg", "spx", "opus" -> "audio/ogg";
            case "aif", "aifc", "aiff" -> "audio/x-aiff";
            case "wav" -> "audio/x-wav";
            case "bmp" -> "image/bmp";
            case "gif" -> "image/gif";
            case "ief" -> "image/ief";
            case "jpe", "jpg", "jfif", "jpeg" -> "image/jpeg";
            case "png" -> "image/png";
            case "svg", "svgz" -> "image/svg+xml";
            case "tif", "tiff" -> "image/tiff";
            case "fpx", "fpix" -> "image/vnd.fpx";
            case "webp" -> "image/webp";
            case "ras" -> "image/x-cmu-rast";
            case "pnm" -> "image/x-portable-anymap";
            case "pbm" -> "image/x-portable-bitmap";
            case "pgm" -> "image/x-portable-graymap";
            case "ppm" -> "image/x-portable-pixmap";
            case "rgb" -> "image/x-rgb";
            case "xbm", "xpm" -> "image/x-xbitmap";
            case "xwd" -> "image/x-xwindowdump";
            case "mime" -> "message/rfc822";
            case "css" -> "text/css";
            case "csv" -> "text/csv";
            case "htm", "html" -> "text/html";
            case "js" -> "text/javascript";
            case "md" -> "text/markdown";
            case "c", "h", "cc", "el", "pl", "py", "php", "txt", "adoc", "java", "text" ->
                    "text/plain";
            case "tsv" -> "text/tab-separated-values";
            case "etx" -> "text/x-setext";
            case "mp4", "m4v" -> "video/mp4";
            case "mpe", "mpg", "mpeg" -> "video/mpeg";
            case "ogv" -> "video/ogg";
            case "qt", "mov" -> "video/quicktime";
            case "webm" -> "video/webm";
            case "mv", "movie" -> "video/x-sgi-movie";
            default -> null;
        };
    }

    /**
     * The type that the first bytes of {@code in} name, or null. The position is restored. A
     * compound file (d0 cf 11 e0) gets null: what names its type is not known.
     */
    public static String fromStream(InputStream in) throws IOException {
        if (!in.markSupported()) {
            return null;
        }
        in.mark(16);
        var bytes = new char[16];
        for (int i = 0; i < bytes.length; i++) {
            // The end of the stream becomes U+FFFF, which is no byte of a signature.
            bytes[i] = (char) in.read();
        }
        in.reset();
        return byStart(new String(bytes));
    }

    /** By a string of one char for each byte. No two of the signatures fit the same start. */
    private static String byStart(String start) {
        if (start.startsWith("\u00ca\u00fe\u00ba\u00be")) {
            return "application/java-vm";
        }
        if (start.startsWith("\u00ac\u00ed")) {
            return "application/x-java-serialized-object";
        }
        if (start.startsWith("<!") || start.startsWith("<html") || start.startsWith("<head")
                || start.startsWith("<body") || start.startsWith("<HTML")
                || start.startsWith("<HEAD") || start.startsWith("<BODY")) {
            return "text/html";
        }
        // XML's declaration: plain, or behind a byte order mark in UTF-8, UTF-16 or UTF-32.
        if (start.startsWith("<?xml ") || start.startsWith("\u00ef\u00bb\u00bf<?x")
                || start.startsWith("\u00fe\u00ff\0<\0?\0x")
                || start.startsWith("\u00ff\u00fe<\0?\0x\0")
                || start.startsWith("\0\0\u00fe\u00ff\0\0\0<\0\0\0?\0\0\0x")
                || start.startsWith("\u00ff\u00fe\0\0<\0\0\0?\0\0\0x\0\0\0")) {
            return "application/xml";
        }
        if (start.startsWith("GIF8")) {
            return "image/gif";
        }
        if (start.startsWith("\u0089PNG\r\n\u001a\n")) {
            return "image/png";
        }
        // JFIF's and Adobe's markers name the type alone, Exif's only with its name.
        if (start.startsWith("\u00ff\u00d8\u00ff\u00e0")
                || start.startsWith("\u00ff\u00d8\u00ff\u00ee")
                || start.startsWith("\u00ff\u00d8\u00ff\u00e1") && start.startsWith("Exif\0", 6)) {
            return "image/jpeg";
        }
        if (start.startsWith("II*\0") || start.startsWith("MM\0*")) {
            return "image/tiff";
        }
        if (start.startsWith("#def")) {
            return "image/x-bitmap";
        }
        if (start.startsWith("! XPM2")) {
            return "image/x-pixmap";
        }
        if (start.startsWith(".snd") || start.startsWith("dns.")) {
            return "audio/basic";
        }
        if (start.startsWith("RIFF")) {
            return "audio/x-wav";
        }
        return null;
    }

    /** Serves every type whose content is the stream. */
    private static final ContentHandler STREAM = new ContentHandler() {
        @Override
        public Object getContent(URLConnection connection) throws IOException {
            return connection.getInputStream();
        }
    };

    /** The types whose content the JVM makes into images and sounds, which are not here. */
    private static final Map<String, ContentHandler> UNSUPPORTED = Stream.of("image/gif",
            "image/png", "image/jpeg", "image/x-xbitmap", "image/x-xpixmap", "audio/basic",
            "audio/wav", "audio/x-wav", "audio/x-aiff", "audio/aiff")
            .collect(Collectors.toUnmodifiableMap(type -> type, Unsupported::new));

    /** What the listed factories answer when there are some and each returns null. */
    public static final ContentHandler DECLINED = new ContentHandler() {
        @Override
        public Object getContent(URLConnection connection) {
            throw new AssertionError("stands for no handler");
        }
    };

    /**
     * The handlers of providers and of the library, by type: a factory's are not kept. A type
     * without a provider's handler is here if a listed factory declined it, or if the program can
     * set a factory, which is not asked about a type seen before it was set.
     */
    private static final Map<String, ContentHandler> HANDLERS = new HashMap<>();
    private static ContentHandlerFactory factory;

    public static void setFactory(ContentHandlerFactory fac) {
        if (factory != null) {
            throw new Error("factory already defined");
        }
        factory = fac;
    }

    /** The handler of a content type, whose parameters do not count. */
    public static ContentHandler handler(String contentType) throws UnknownServiceException {
        if (contentType == null) {
            throw new UnknownServiceException("no content-type");
        }
        int end = contentType.indexOf(';');
        String type = end < 0 ? contentType : contentType.substring(0, end);
        ContentHandler handler = HANDLERS.get(type);
        if (handler != null) {
            return handler;
        }
        if (factory != null) {
            handler = factory.createContentHandler(type);
            if (handler != null) {
                return handler;
            }
        }
        // Listed factories are not asked about a type the library refuses itself.
        ContentHandler own = UNSUPPORTED.get(type);
        ContentHandler listed = own == null ? ClassPathProviders.contentHandler(type) : null;
        handler = own != null ? own : listed == null || listed == DECLINED ? STREAM : listed;
        boolean keep = listed != null;
        if (factorySettable()) {
            keep = true;
        }
        if (keep) {
            HANDLERS.put(type, handler);
        }
        return handler;
    }

    /**
     * Whether the program can call {@code URLConnection.setContentHandlerFactory}. The compiler
     * replaces each test of it with the answer, so this body never runs.
     */
    private static boolean factorySettable() {
        throw new AssertionError("the compiler folds every ContentTypes.factorySettable()");
    }

    /** Refuses the content of an image or a sound. */
    private static final class Unsupported extends ContentHandler {
        private final String type;

        Unsupported(String type) {
            this.type = type;
        }

        @Override
        public Object getContent(URLConnection connection) throws IOException {
            throw new UnknownServiceException("content of type " + type + " is not supported");
        }
    }
}
