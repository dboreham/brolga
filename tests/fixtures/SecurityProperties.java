import java.security.NoSuchAlgorithmException;
import java.security.NoSuchProviderException;
import java.security.SecureRandom;
import java.security.Security;

public class SecurityProperties {
    interface Call {
        String run();
    }

    static void call(String label, Call call) {
        try {
            System.out.println(label + " = " + call.run());
        } catch (IllegalArgumentException e) {
            System.out.println(label + " " + e.getClass().getName() + ": " + e.getMessage());
        } catch (NullPointerException e) {
            System.out.println(label + " " + e.getClass().getName());
        }
    }

    static String set(String key, String datum) {
        Security.setProperty(key, datum);
        return Security.getProperty(key);
    }

    interface Generator {
        SecureRandom make() throws NoSuchAlgorithmException, NoSuchProviderException;
    }

    static void random(String label, Generator generator) {
        try {
            SecureRandom random = generator.make();
            System.out.println(label + " = " + random.getAlgorithm() + " " + random);
        } catch (NoSuchAlgorithmException e) {
            System.out.println(label + " ! " + e.getMessage());
            Throwable cause = e.getCause();
            if (cause != null) {
                System.out.println("  " + cause.getClass().getName() + ": " + cause.getMessage());
            }
        } catch (NoSuchProviderException | IllegalArgumentException e) {
            System.out.println(label + " ! " + e.getClass().getName() + ": " + e.getMessage());
        }
    }

    static String shown(String value) {
        StringBuilder text = new StringBuilder("[");
        for (char c : value.toCharArray()) {
            text.append(c >= ' ' && c < 127 ? String.valueOf(c) : "<" + (int) c + ">");
        }
        return text.append(']').toString();
    }

    static void strongAlgorithms() {
        String[] values = {
            "DRBG:SUN", "DRBG", "drbg:SUN", "NoSuchAlg:SUN", "DRBG:sun", "DRBG:NoProv",
            "DRBG:SunJCE", "NoSuch:SUN,DRBG:SUN", "DRBG:NoProv,NativePRNG:SUN",
            "NativePRNGBlocking:SUN,DRBG:SUN", "", "  ", ",", ",,DRBG", "DRBG,", " DRBG : SUN ",
            "DRBG :SUN", "DRBG: SUN", "DRBG:SUN , NativePRNG", "NoSuch , DRBG", "DRBG:", ":",
            ":SUN,NativePRNG", "DRBG:SUN:x,NativePRNG", "DRBG::SUN", "x y,NativePRNG",
            "DRBG,x y", "NoSuch,x y,DRBG", "DRBG SUN,NativePRNG", "DRBG\tSUN,NativePRNG",
            "DRBG\u00a0,NativePRNG", "DRBG\n,NativePRNG", "NoSuch\n\n,DRBG", "DRBG,\nNativePRNG",
            "NoSuch,\nDRBG", "NoSuch,\rDRBG", "NoSuch,x\u2028,DRBG", "NoSuch,x\u0085,DRBG",
            "NoSuch,x\u2029,DRBG", "NoSuch,\tDRBG", "NoSuch,\u000bDRBG", "NoSuch,\fDRBG",
            "NoSuch,\u001cDRBG"
        };
        for (String value : values) {
            Security.setProperty("securerandom.strongAlgorithms", value);
            random("strong " + shown(value), SecureRandom::getInstanceStrong);
        }
    }

    static void drbgConfig() {
        String[] values = {
            "", "HMAC_DRBG", "CTR_DRBG", "Hash_drbg", "SHA-512", "hmac_drbg,sha-384",
            "SHA-512,HMAC_DRBG", "CTR_DRBG,AES-192", "CTR_DRBG,AES-128,use_df",
            "ctr_Drbg,aes-256,NO_DF", "Hash_DRBG,no_df", "SHA-224", "SHA-512/224",
            "SHA-512/256", "0", "111", "113", "129", "193", "256", "-0", "+128",
            "\u0661\u0662\u0668", "Pr_And_Reseed", "reseed_only", "NONE",
            " HMAC_DRBG , 192 , none ", "\nHMAC_DRBG,\u001c192", "HMAC_DRBG,,", ",",
            "SHA-224,192", "CTR_DRBG,AES-128,128",
            "257", "-1", "99999999999", "1.5", "+", "bogus thing", "\u00a0HMAC_DRBG", "SHA-1",
            "SHA256", "AES-128", "CTR_DRBG,SHA-256", "HMAC_DRBG,AES-128", "SHA-224,193",
            "CTR_DRBG,AES-128,129", "HMAC_DRBG,CTR_DRBG", "SHA-256,sha-256", "128,128",
            "none,reseed_only", "use_df,no_df", "bogus,1000", "1000,bogus", "bogus,-1",
            "-1,128", "128,-1", "1000,1000", "HMAC_DRBG,HMAC_DRBG,-1", "bogus,SHA-1"
        };
        for (String value : values) {
            Security.setProperty("securerandom.drbg.config", value);
            random("drbg " + shown(value), () -> SecureRandom.getInstance("DRBG"));
        }
        Security.setProperty("securerandom.drbg.config", "HMAC_DRBG,pr_and_reseed");
        random("lower case", () -> SecureRandom.getInstance("drbg"));
        random("with provider", () -> SecureRandom.getInstance("DRBG", "SUN"));
        random("new", SecureRandom::new);
        random("native", () -> SecureRandom.getInstance("NativePRNG"));
        Security.setProperty("securerandom.drbg.config", "");
        try {
            SecureRandom made = SecureRandom.getInstance("DRBG");
            Security.setProperty("securerandom.drbg.config", "HMAC_DRBG");
            System.out.println("made before = " + made);
            made.reseed();
        } catch (NoSuchAlgorithmException e) {
            System.out.println(e.getMessage());
        }
        Security.setProperty("securerandom.drbg.config", "bogus");
        random("provider", () -> SecureRandom.getInstance("DRBG", "SUN"));
        Security.setProperty("securerandom.strongAlgorithms", "DRBG,NativePRNG");
        random("strong past a bad DRBG", SecureRandom::getInstanceStrong);
    }

    public static void main(String[] args) throws InterruptedException {
        call("unset", () -> Security.getProperty("brolga.unset"));
        call("set", () -> set("brolga.key", "one"));
        call("replaced", () -> set("brolga.key", "two"));
        call("other case", () -> Security.getProperty("brolga.KEY"));
        call("equal key", () -> Security.getProperty(new StringBuilder("brolga.").append("key").toString()));
        call("empty", () -> set("", ""));
        call("spaces", () -> set(" brolga ", " v "));
        call("controls", () -> "[" + set("brolga.trim", "\u0000\t\r\n a \t b \u001f ") + "]");
        call("other spaces", () -> "[" + set("brolga.trim", "\u00a0\u2003a\u007f") + "]");
        call("blank", () -> "[" + set("brolga.trim", " \t ") + "]");
        call("untrimmed", () -> Security.getProperty("brolga"));
        call("get null", () -> Security.getProperty(null));
        call("null key", () -> set(null, "v"));
        call("null datum", () -> set("brolga.key", null));
        call("both null", () -> set(null, null));
        call("kept", () -> Security.getProperty("brolga.key"));
        call("get reserved", () -> Security.getProperty("include"));
        call("set reserved", () -> set("include", "v"));
        call("set reserved null", () -> set("include", null));
        call("capital", () -> set("Include", "v"));
        call("padded", () -> set(" include", "v"));
        System.setProperty("brolga.system", "s");
        call("system property", () -> Security.getProperty("brolga.system"));
        System.out.println(System.getProperty("brolga.key"));

        Thread[] threads = new Thread[4];
        for (int t = 0; t < threads.length; t++) {
            int id = t;
            threads[t] = new Thread(() -> {
                for (int i = 0; i < 500; i++) {
                    Security.setProperty("brolga." + id + "." + i, "v" + i);
                    Security.setProperty("brolga.shared", "s" + id);
                    Thread.yield();
                }
            });
            threads[t].start();
        }
        for (Thread thread : threads) {
            thread.join();
        }
        int held = 0;
        for (int t = 0; t < threads.length; t++) {
            for (int i = 0; i < 500; i++) {
                held += ("v" + i).equals(Security.getProperty("brolga." + t + "." + i)) ? 1 : 0;
            }
        }
        System.out.println(held + " " + Security.getProperty("brolga.shared").startsWith("s"));
        random("strong before it is set", SecureRandom::getInstanceStrong);
        strongAlgorithms();
        drbgConfig();
    }
}
