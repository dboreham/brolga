import java.net.IDN;
import java.text.ParseException;

/**
 * Every table of RFC 3454 by the first and last code point of its ranges and the two next to them,
 * as the RFC lists them: each alone, inside a label and between two Hebrew letters. Of the tables
 * with hundreds of ranges, the first and last eight and every fourth or eighth between are taken.
 * Left out are the contexts where the JVM judges direction by a later Unicode (IdnDirections).
 */
public class IdnTables {
    /** Code points of Unicode 3.2 whose direction a later version changed, as first and last. */
    private static final String MOVED = "6dd-6dd 70f-70f cbf-cbf cc6-cc6 1734-1734 17b4-17b5 1885-1886 2132-2132 2800-28ff 302e-302f 1d6c1-1d6c1 1d6db-1d6db 1d6fb-1d6fb 1d715-1d715 1d735-1d735 1d74f-1d74f 1d76f-1d76f 1d789-1d789 1d7a9-1d7a9 1d7c3-1d7c3";

    public static void main(String[] args) {
        table("A.1",
                "220 221 222 233 234 24f 250 2ad 2ae 2af 2b0 2ee 2ef 2ff 300 34f " +
                "350 35f 360 36f 370 373 374 375 376 379 37a 37b 37d 37e 37f 383 " +
                "384 3ce 3cf 3d0 4f5 4f6 4f7 4f8 55f 560 561 5b9 5ba 5bb 60c 60d " +
                "61a 61b 655 656 65f 660 72c 72d 72f 730 939 93a 93b 93c 983 984 " +
                "985 9b0 9b1 9b2 9c4 9c5 9c6 9c7 9dd 9de 9df a0a a0b a0e a0f a33 " +
                "a34 a35 a42 a43 a46 a47 a5e a5f a65 a66 a8d a8e a8f ab3 ab4 ab5 " +
                "acd ace acf ad0 b03 b04 b05 b30 b31 b32 b48 b49 b4a b4b b61 b62 " +
                "b65 b66 b90 b91 b92 b9f ba0 ba2 ba3 bb9 bba bbd bbe bd7 bd8 be6 " +
                "be7 c10 c11 c12 c44 c45 c46 c61 c62 c65 c66 c90 c91 c92 cc4 cc5 " +
                "cc6 cde cdf ce0 d0c d0d d0e d43 d44 d45 d46 d61 d62 d65 d66 db1 " +
                "db2 db3 dca dcb dce dcf df4 df5 e00 e01 e84 e85 e86 e87 e97 e98 " +
                "e99 ea7 ea8 ea9 eaa ec4 ec5 ec6 edd ede eff f00 f97 f98 f99 1021 " +
                "1022 1023 1039 103a 103f 1040 10fb 10fc 10ff 1100 1206 1207 1208 1256 1257 1258 " +
                "1288 1289 128a 12b5 12b6 12b7 12b8 12ce 12cf 12d0 1310 1311 1312 135a 135b 1360 " +
                "1361 169c 169d 169f 16a0 1736 1737 173f 1740 1773 1774 177f 1780 1819 181a 181f " +
                "1820 1ef9 1efa 1eff 1f00 1f4d 1f4e 1f4f 1f50 1f5d 1f5e 1f5f 1fd3 1fd4 1fd5 1fd6 " +
                "1ffe 1fff 2000 2071 2072 2073 2074 213a 213b 213c 213d 2426 2427 243f 2440 2617 " +
                "2618 2619 2709 270a 270b 270c 2752 2753 2755 2756 27af 27b0 27b1 2e99 2e9a 2e9b " +
                "303f 3040 3041 318e 318f 3190 327b 327c 327e 327f 33dd 33de 33df 33e0 a48c a48d " +
                "a48f a490 fa6a fa6b faff fb00 fb3c fb3d fb3e fbb1 fbb2 fbd2 fbd3 fdfc fdfd fdff " +
                "fe00 fe52 fe53 fe54 fefc fefd fefe feff ffcf ffd0 ffd1 ffd2 ffee ffef fff8 fff9 " +
                "1034a 1034b 103ff 10400 1d126 1d127 1d129 1d12a 1d49f 1d4a0 1d4a1 1d4a2 1d4b9 1d4ba 1d4bb 1d505 " +
                "1d506 1d507 1d539 1d53a 1d53b 1d550 1d551 1d552 2a6d6 2a6d7 2f7ff 2f800 4ffff 50000 5fffd 5fffe " +
                "8ffff 90000 9fffd 9fffe 9ffff a0000 afffd afffe affff b0000 bfffd bfffe bffff c0000 cfffd cfffe " +
                "cffff d0000 dfffd dfffe dffff e0000 e0001 e0002 e001f e0020 e007f e0080 efffd efffe");
        table("B.1",
                "ac ad ae 34e 34f 350 1805 1806 1807 180a 180b 180d 180e 200a 200b 200d " +
                "200e 205f 2060 2061 fdff fe00 fe0f fe10 fefe feff ff00");
        table("B.2",
                "40 41 5a 5b b4 b5 b6 bf c0 d6 d7 d8 df e0 ff 100 " +
                "101 102 103 104 105 106 107 108 109 117 118 119 127 128 129 138 " +
                "139 13a 148 149 14a 14b 159 15a 15b 169 16a 16b 17a 17b 17c 192 " +
                "193 194 195 1ab 1ac 1ad 1c9 1ca 1cb 1cc 1da 1db 1dc 1eb 1ec 1ed " +
                "1ff 200 201 20f 210 211 21f 220 221 22f 230 231 3a2 3a3 3ab 3ac " +
                "3df 3e0 3e1 3ef 3f0 3f2 3f3 469 46a 46b 479 47a 47b 491 492 493 " +
                "4a1 4a2 4a3 4b1 4b2 4b3 4c2 4c3 4c4 4d3 4d4 4d5 4e3 4e4 4e5 4f3 " +
                "4f4 4f5 50b 50c 50d 1e07 1e08 1e09 1e17 1e18 1e19 1e27 1e28 1e29 1e37 1e38 " +
                "1e39 1e47 1e48 1e49 1e57 1e58 1e59 1e67 1e68 1e69 1e77 1e78 1e79 1e87 1e88 1e89 " +
                "1e9f 1ea0 1ea1 1eaf 1eb0 1eb1 1ebf 1ec0 1ec1 1ecf 1ed0 1ed1 1edf 1ee0 1ee1 1eef " +
                "1ef0 1ef1 1f37 1f38 1f3f 1f40 1f5c 1f5d 1f5e 1fc5 1fc6 1fcc 1fcd 2101 2102 2103 " +
                "2104 2123 2124 2125 215f 2160 216f 2170 33a8 33a9 33ac 33ad 33db 33dc 33dd 33de " +
                "1d49b 1d49c 1d49d 1d506 1d507 1d50a 1d50b 1d56b 1d56c 1d585 1d586 1d6e1 1d6e2 1d6fa 1d6fb 1d70c " +
                "1d70d 1d70e 1d71b 1d71c 1d734 1d735 1d746 1d747 1d748 1d755 1d756 1d76e 1d76f 1d780 1d781 1d782 " +
                "1d78f 1d790 1d7a8 1d7a9 1d7ba 1d7bb 1d7bc");
        table("C.1.1",
                "1f 20 21");
        table("C.1.2",
                "9f a0 a1 167f 1680 1681 1fff 2000 200b 200c 202e 202f 2030 205e 205f 2060 " +
                "2fff 3000 3001");
        table("C.2.1",
                "0 1f 20 7e 7f 80");
        table("C.2.2",
                "7f 80 9f a0 6dc 6dd 6de 70e 70f 710 180d 180e 180f 200b 200c 200d " +
                "200e 2027 2028 2029 202a 205f 2060 2063 2064 2069 206a 206f 2070 fefe feff ff00 " +
                "fff8 fff9 fffc fffd 1d172 1d173 1d17a 1d17b");
        table("C.3",
                "dfff e000 f8ff f900 effff f0000 ffffd ffffe fffff 100000 10fffd 10fffe");
        table("C.4",
                "fdcf fdd0 fdef fdf0 fffd fffe ffff 10000 1fffd 1fffe 1ffff 20000 2fffd 2fffe 2ffff 30000 " +
                "3fffd 3fffe 3ffff 40000 4fffd 4fffe 4ffff 50000 5fffd 5fffe 5ffff 60000 6fffd 6fffe 6ffff 70000 " +
                "7fffd 7fffe 7ffff 80000 8fffd 8fffe 8ffff 90000 9fffd 9fffe 9ffff a0000 afffd afffe affff b0000 " +
                "bfffd bfffe bffff c0000 cfffd cfffe cffff d0000 dfffd dfffe dffff e0000 efffd efffe effff f0000 " +
                "ffffd ffffe fffff 100000 10fffd 10fffe 10ffff");
        table("C.5",
                "d7ff d800 dfff e000");
        table("C.6",
                "fff8 fff9 fffd fffe");
        table("C.7",
                "2fef 2ff0 2ffb 2ffc");
        table("C.8",
                "33f 340 341 342 200d 200e 200f 2010 2029 202a 202e 202f 2069 206a 206f 2070");
        table("C.9",
                "e0000 e0001 e0002 e001f e0020 e007f e0080");
        table("D.1",
                "5bd 5be 5bf 5c0 5c1 5c2 5c3 5c4 5cf 5d0 5ea 5eb 5ef 5f0 5f4 5f5 " +
                "61a 61b 61c 61e 61f 620 621 63a 63b 63f 640 64a 64b 66c 66d 66f " +
                "670 671 6d5 6d6 6dc 6dd 6de 6e4 6e5 6e6 6e7 6f9 6fa 6fe 6ff 700 " +
                "70d 70e 70f 710 711 712 72c 72d 77f 780 7a5 7a6 7b0 7b1 7b2 200e " +
                "200f 2010 fb1c fb1d fb1e fb1f fb28 fb29 fb2a fb36 fb37 fb38 fb3c fb3d fb3e fb3f " +
                "fb40 fb41 fb42 fb43 fb44 fb45 fb46 fbb1 fbb2 fbd2 fbd3 fd3d fd3e fd4f fd50 fd8f " +
                "fd90 fd91 fd92 fdc7 fdc8 fdef fdf0 fdfc fdfd fe6f fe70 fe74 fe75 fe76 fefc fefd");
        table("D.2",
                "40 41 5a 5b 60 61 7a 7b a9 aa ab b4 b5 b6 b9 ba " +
                "bb bf c0 d6 d7 d8 f6 f7 f8 220 221 222 233 234 2cf 2d0 " +
                "2d1 2d2 385 386 387 3a2 3a3 3ce 3cf 4cf 4d0 4f5 4f6 558 559 55f " +
                "560 904 905 939 93a 957 958 961 962 98e 98f 990 991 9b5 9b6 9b9 " +
                "9ba 9d6 9d7 9d8 9f3 9f4 9fa 9fb a29 a2a a30 a31 a3d a3e a40 a41 " +
                "a71 a72 a74 a75 a8e a8f a91 a92 ab4 ab5 ab9 aba acf ad0 ad1 b04 " +
                "b05 b0c b0d b31 b32 b33 b34 b46 b47 b48 b49 b5e b5f b61 b62 b8d " +
                "b8e b90 b91 b9d b9e b9f ba0 bb6 bb7 bb9 bba bc9 bca bcc bcd c04 " +
                "c05 c0c c0d c34 c35 c39 c3a c81 c82 c83 c84 ca9 caa cb3 cb4 cc6 " +
                "cc7 cc8 cc9 cdf ce0 ce1 ce2 d0d d0e d10 d11 d45 d46 d48 d49 d65 " +
                "d66 d6f d70 db2 db3 dbb dbc dd7 dd8 ddf de0 e3f e40 e46 e47 e86 " +
                "e87 e88 e89 e98 e99 e9f ea0 ea9 eaa eab eac ebf ec0 ec4 ec5 eff " +
                "f00 f17 f18 f3d f3e f47 f48 f87 f88 f8b f8c fff 1000 1021 1022 1030 " +
                "1031 1032 10cf 10d0 10f8 10f9 11a7 11a8 11f9 11fa 1249 124a 124d 124e 125f 1260 " +
                "1286 1287 12af 12b0 12b1 12c1 12c2 12c5 12c6 12ef 12f0 130e 130f 131f 1320 1346 " +
                "1347 1400 1401 1676 1677 170d 170e 1711 1712 175f 1760 176c 176d 17c6 17c7 17c8 " +
                "17c9 180f 1810 1819 181a 1e9f 1ea0 1ef9 1efa 1f47 1f48 1f4d 1f4e 1f5c 1f5d 1f5e " +
                "1fbd 1fbe 1fbf 1fd5 1fd6 1fdb 1fdc 200d 200e 200f 2106 2107 2108 2123 2124 2125 " +
                "212e 212f 2131 2132 215f 2160 2183 2184 3004 3005 3007 3008 3040 3041 3096 3097 " +
                "3104 3105 312c 312d 321f 3220 3243 3244 32cf 32d0 32fe 32ff 33ff 3400 4db5 4db6 " +
                "d7ff d800 fa2d fa2e ff20 ff21 ff3a ff3b ffc9 ffca ffcf ffd0 1031f 10320 10323 10324 " +
                "1cfff 1d000 1d0f5 1d0f6 1d182 1d183 1d184 1d185 1d455 1d456 1d49c 1d49d 1d4a8 1d4a9 1d4ac 1d4ad " +
                "1d4c1 1d4c2 1d4c3 1d4c4 1d515 1d516 1d51c 1d51d 1d545 1d546 1d547 1d549 1d54a 1d550 1d551 1d552 " +
                "1d6a3 1d6a4 1d6a7 1d6a8 1d7c9 1d7ca 1ffff 20000 2a6d6 2a6d7 2f7ff 2f800 2fa1d 2fa1e effff f0000 " +
                "ffffd ffffe fffff 100000 10fffd 10fffe");
    }

    private static void table(String name, String points) {
        System.out.println("table " + name);
        for (String hex : points.split(" ")) {
            int c = Integer.parseInt(hex, 16);
            String s = new String(Character.toChars(c));
            StringBuilder line = new StringBuilder(hex);
            String alone = convert(s, 0);
            line.append(" | ").append(alone);
            line.append(" | ").append(convert(s, IDN.ALLOW_UNASSIGNED));
            if (!alone.contains("unassigned")) {
                line.append(" | ").append(convert("A" + s + "b", 0));
                if (!moved(c)) {
                    line.append(" | ").append(convert("\u05d0" + s + "\u05d0", 0));
                    line.append(" | ").append(convert(s + "\u05d0", 0));
                }
            }
            System.out.println(line);
        }
    }

    private static boolean moved(int c) {
        for (String range : MOVED.split(" ")) {
            int dash = range.indexOf('-');
            if (c >= Integer.parseInt(range.substring(0, dash), 16)
                    && c <= Integer.parseInt(range.substring(dash + 1), 16)) {
                return true;
            }
        }
        return false;
    }

    /** ToASCII of the label, and ToUnicode of what it gives. */
    private static String convert(String label, int flag) {
        try {
            String ace = IDN.toASCII(label, flag);
            return escape(ace) + " " + escape(IDN.toUnicode(ace, flag));
        } catch (IllegalArgumentException e) {
            ParseException cause = (ParseException) e.getCause();
            return cause == null ? e.getMessage() : escape(cause.getMessage()) + " " + cause.getErrorOffset();
        }
    }

    private static String escape(String s) {
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= ' ' && c < 127) {
                out.append(c);
            } else {
                out.append('<').append(Integer.toHexString(c)).append('>');
            }
        }
        return out.toString();
    }
}
