import java.lang.annotation.Annotation;
import java.lang.constant.Constable;
import java.lang.constant.ConstantDesc;
import java.lang.foreign.Arena;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodType;
import java.lang.invoke.TypeDescriptor;
import java.lang.invoke.VarHandle;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.Watchable;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.OffsetTime;
import java.time.Year;
import java.time.YearMonth;
import java.time.ZonedDateTime;
import java.time.chrono.JapaneseDate;
import java.time.chrono.MinguoDate;
import java.time.chrono.ThaiBuddhistDate;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedList;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

public class ClassLibraryInterfaces {
    @interface Marker {
    }

    public static void main(String[] args) {
        Class<?>[] types = {
            Arena.class, StandardCharsets.class, Instant.class, LocalDate.class,
            LocalDateTime.class, LocalTime.class, OffsetTime.class, Year.class, YearMonth.class,
            ZonedDateTime.class, JapaneseDate.class, MinguoDate.class, ThaiBuddhistDate.class,
            ConcurrentHashMap.KeySetView.class, ArrayList.class, LinkedList.class, HashMap.class,
            TreeMap.class, StringBuilder.class, Path.class, Marker.class,
            String.class, Boolean.class, Byte.class, Character.class, Short.class, Integer.class,
            Long.class, Float.class, Double.class, Enum.class, Class.class, MethodType.class,
            MethodHandle.class, VarHandle.class,
        };
        for (Class<?> type : types) {
            StringBuilder text = new StringBuilder(type.getName()).append(':');
            for (Class<?> each : type.getInterfaces()) {
                text.append(' ').append(each.getName());
            }
            System.out.println(text);
        }
        Object path = Path.of("a");
        System.out.println((path instanceof Watchable) + " "
                + Annotation.class.isAssignableFrom(Marker.class));
        for (Object each : new Object[] {"s", 1, 2L, 'c', true, Thread.State.NEW, String.class, path}) {
            System.out.println(each + " " + (each instanceof Constable) + " " + (each instanceof ConstantDesc)
                    + " " + (each instanceof TypeDescriptor) + " " + (each instanceof TypeDescriptor.OfField<?>));
        }
    }
}
