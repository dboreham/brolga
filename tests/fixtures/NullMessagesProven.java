/** Places the optimizer proves non-null, beside one it cannot. */
public class NullMessagesProven {
    static final class Holder {
        int provenOnlyCounter;
        int checkedCounter;

        int provenOnlyCall() {
            return provenOnlyCounter;
        }
    }

    static Holder sink;

    static int proven() {
        Holder holder = new Holder();
        sink = holder;
        holder.provenOnlyCounter++;
        return holder.provenOnlyCall();
    }

    static int checked(Holder holder) {
        return holder.checkedCounter;
    }

    public static void main(String[] args) {
        System.out.println(proven());
        try {
            checked(args.length == 0 ? null : sink);
        } catch (NullPointerException e) {
            System.out.println(e.getMessage());
        }
    }
}
