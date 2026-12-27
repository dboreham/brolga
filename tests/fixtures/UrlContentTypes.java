import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class UrlContentTypes {
    public static void main(String[] args) throws Exception {
        String ext = "txt text html htm xml json js mjs css csv md jpg jpeg jpe png gif bmp ico svg svgz tif tiff webp avif pdf ps eps zip jar gz tgz tar bz2 xz 7z rar class java c h cc cpp py sh pl rtf doc docx xls xlsx ppt pptx odt ods odp mp3 mp4 mpeg mpg mpe mov qt avi wav au snd aif aiff aifc mid midi ogg flac webm mkv flv swf exe bin dll so o a deb rpm iso dmg woff woff2 ttf otf eot wasm yaml yml toml ini conf log properties manifest mf war ear xhtml xht xsl xslt dtd latex tex dvi man ms me nc cdf sv4cpio cpio shar ustar bcpio hdf gtar src wsrc roff t tr tsv etx ras rgb xbm xpm xwd pbm pgm pnm ppm ief fh jfif pct pic pict qtif qti pnt mac kar mp2 mpa abs m1v movie mpv2 ra ram rm sit hqx uu tcl texi texinfo oda ai aim art avx body cer dib hlp jnlp mif mpega vsd wbmp wml wmls wmlc wmlsc wrl vrml z ulw m3u pls smf sd2 jsf jspf vxml cdl rdf mathml crl saveme dump arc adoc fpx fpix mime oga spx opus m4a m4v ogv aac mv sv4crc lzh lzma apk map ics vcf eml mht php asp jsp rb go rs ts tsx kt scala sql bat ps1 lst diff patch el imagemap htc";
        for (String e : ext.split(" ")) {
            System.out.println(e + " " + URLConnection.guessContentTypeFromName("f." + e) + " " + URLConnection.getFileNameMap().getContentTypeFor("F." + e.toUpperCase()));
        }
        for (String n : new String[] {"", "a", "a.", ".txt", "a.b.txt", "a.txt#frag", "a.txt?q", "a#x.txt", "a.gz.zip", "dir.txt/a", "a.txt/", "/", "a.html#top", "http://h/a.png", "a.txt ", "a%2Etxt", "A.TxT"}) {
            System.out.println("[" + n + "] " + URLConnection.guessContentTypeFromName(n));
        }
        try { System.out.println(URLConnection.guessContentTypeFromName(null)); } catch (Exception e) { System.out.println(e.getClass().getName()); }
        for (String n : new String[] {"a.b#c#d.txt", "a.txt#x.y", "a.txt#", "a#.txt", "a.zip#b.txt", "txt", ".", "a..txt", "x/.txt", "a.TXT#Q", "a.txt#f/g", "a/b#c.d/e.txt", "a.txt#1.2#3", "a?b.txt", "a.t\u0131f", "a.T\u0130F", "a.GIF", "a b.txt", "a.txt;p"}) {
            System.out.println("[" + n + "] " + URLConnection.guessContentTypeFromName(n));
        }
        URLConnection.setFileNameMap(n -> "x/" + n);
        System.out.println(URLConnection.guessContentTypeFromName("q.txt"));
        URLConnection.setFileNameMap(n -> null);
        System.out.println(URLConnection.guessContentTypeFromName("q.txt"));
        try { URLConnection.setFileNameMap(null); System.out.println("null map ok"); System.out.println(URLConnection.guessContentTypeFromName("q.txt")); } catch (Exception e) { System.out.println(e.getClass().getName()); }
    }
}
