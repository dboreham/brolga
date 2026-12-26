package java.nio.file;

/**
 * Media types of common file name extensions, for a host without {@code /etc/mime.types}.
 *
 * <p>The types are those registered with IANA or in general use, limited to the extensions for which
 * OpenJDK gives the same answer on such a host.
 */
final class CommonContentTypes {
    private CommonContentTypes() {
    }

    /** 1 in a program built for macOS, else 0. */
    private static native int onMacOS();

    /**
     * The type macOS itself has for a lower-case extension where it is another one than {@link #of} has.
     * Null for any other extension, and always null on Linux.
     */
    static String ofMacOS(String extension) {
        if (onMacOS() == 0) {
            return null;
        }
        return switch (extension) {
            case "bin" -> "application/macbinary";
            case "gz" -> "application/x-gzip";
            case "m4a" -> "audio/x-m4a";
            case "rtf" -> "text/rtf";
            case "wav" -> "audio/vnd.wave";
            default -> null;
        };
    }

    /** The type for a lower-case extension, or null. */
    static String of(String extension) {
        return switch (extension) {
            case "txt" -> "text/plain";
            case "htm", "html" -> "text/html";
            case "css" -> "text/css";
            case "csv" -> "text/csv";
            case "js" -> "text/javascript";
            case "md", "markdown" -> "text/markdown";

            case "json" -> "application/json";
            case "xml" -> "application/xml";
            case "pdf" -> "application/pdf";
            case "ps", "eps" -> "application/postscript";
            case "rtf" -> "application/rtf";
            case "wasm" -> "application/wasm";
            case "bin" -> "application/octet-stream";

            case "zip" -> "application/zip";
            case "gz" -> "application/gzip";
            case "tar" -> "application/x-tar";
            case "7z" -> "application/x-7z-compressed";
            case "rar" -> "application/vnd.rar";
            case "jar" -> "application/java-archive";

            case "doc" -> "application/msword";
            case "xls" -> "application/vnd.ms-excel";
            case "ppt" -> "application/vnd.ms-powerpoint";
            case "docx" -> "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
            case "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
            case "pptx" -> "application/vnd.openxmlformats-officedocument.presentationml.presentation";
            case "odt" -> "application/vnd.oasis.opendocument.text";
            case "ods" -> "application/vnd.oasis.opendocument.spreadsheet";
            case "odp" -> "application/vnd.oasis.opendocument.presentation";

            case "png" -> "image/png";
            case "jpg", "jpeg" -> "image/jpeg";
            case "gif" -> "image/gif";
            case "svg" -> "image/svg+xml";
            case "webp" -> "image/webp";
            case "bmp" -> "image/bmp";
            case "tif", "tiff" -> "image/tiff";

            case "mp3" -> "audio/mpeg";
            case "m4a" -> "audio/mp4";
            case "ogg" -> "audio/ogg";
            case "wav" -> "audio/x-wav";
            case "flac" -> "audio/flac";

            case "mp4" -> "video/mp4";
            case "mpg", "mpeg" -> "video/mpeg";
            case "webm" -> "video/webm";
            case "mov" -> "video/quicktime";

            default -> null;
        };
    }
}
