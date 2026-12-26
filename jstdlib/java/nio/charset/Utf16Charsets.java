package java.nio.charset;

/**
 * The three UTF-16 charsets. {@code StandardCharsets} inherits these constants, so reading one
 * initializes this interface and not {@code StandardCharsets}, and printing creates none of them.
 */
interface Utf16Charsets {
    Charset UTF_16 = Utf16Charset.marked();
    Charset UTF_16BE = Utf16Charset.bigEndian();
    Charset UTF_16LE = Utf16Charset.littleEndian();
}
