import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Types that come from the library's own list on every host. The host's table is matched in its own
 * case, which is lower, so an upper-case extension is not in it.
 */
public class CommonContentTypes412 {
    private static final String[] EXTENSIONS = {
        "TXT", "HTM", "HTML", "CSS", "CSV", "JS", "MD", "MARKDOWN", "JSON", "XML",
        "PDF", "PS", "EPS", "RTF", "WASM", "BIN", "ZIP", "GZ", "TAR", "7Z",
        "RAR", "JAR", "DOC", "XLS", "PPT", "DOCX", "XLSX", "PPTX", "ODT", "ODS",
        "ODP", "PNG", "JPG", "JPEG", "GIF", "SVG", "WEBP", "BMP", "TIF", "TIFF",
        "MP3", "M4A", "OGG", "WAV", "FLAC", "MP4", "MPG", "MPEG", "WEBM", "MOV"
    };

    public static void main(String[] args) throws Exception {
        for (String extension : EXTENSIONS) {
            System.out.println(extension + " " + Files.probeContentType(Path.of("x." + extension)));
            System.out.println("x.y." + extension + " " + Files.probeContentType(Path.of("x.y." + extension)));
        }
        for (String name : new String[] {".RTF", "x..RTF", "x.RTF.", "x.y/z.RTF", "x.RTF/y", "RTF"}) {
            System.out.println(name + " " + Files.probeContentType(Path.of(name)));
        }
    }
}
