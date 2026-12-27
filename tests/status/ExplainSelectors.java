import java.net.JarURLConnection;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.StringConcatFactory;
import java.time.chrono.HijrahDate;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import javax.crypto.Mac;
import javax.xml.crypto.dsig.XMLSignatureFactory;

public class ExplainSelectors {
    public static void main(String[] args) throws Exception {
        System.out.println(HijrahDate.now());
        System.out.println(JarURLConnection.class);
        System.out.println(Executors.newSingleThreadScheduledExecutor());
        System.out.println(CompletableFuture.delayedExecutor(1, java.util.concurrent.TimeUnit.SECONDS));
        System.out.println(Class.forName(args[0]));
        System.out.println(MethodHandles.publicLookup().defineHiddenClassWithClassData(new byte[0], "a", false));
        System.out.println(StringConcatFactory.class);
        System.out.println(XMLSignatureFactory.getInstance("DOM"));
        System.out.println(Mac.getInstance("HmacSHA256"));
        System.out.println(new java.lang.ref.SoftReference<>("value").get());
        System.out.println(java.util.concurrent.ForkJoinPool.commonPool());
        System.out.println(ProcessHandle.allProcesses().count());
    }
}
