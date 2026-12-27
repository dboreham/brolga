import java.text.MessageFormat;
import java.text.ParsePosition;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;
import java.util.function.Supplier;

/**
 * Every format type of MessageFormat's table with every documented style, a subformat pattern and an
 * unknown style: by constant patterns, each through the constructor, applyPattern and the static
 * format, and by the same patterns read at run time, with toPattern and parse.
 */
public class MessageStyles {
    static final Object NUMBER = 1234567.891;
    static final Object DATE = new Date(1_700_000_000_000L);
    static final Object ZONED = ZonedDateTime.of(2024, 5, 6, 7, 8, 9, 0, ZoneId.of("UTC"));
    static final Object ONE = 1;
    static final Object LIST = List.of("a", "b", "c");

    static String shown(Supplier<Object> call) {
        try {
            return String.valueOf(call.get()).replace('\u202f', '~');
        } catch (RuntimeException e) {
            return e.getClass().getSimpleName();
        }
    }

    static void constant(String label, Object value, Supplier<MessageFormat> built, Supplier<String> once) {
        System.out.println(label + " constant | " + shown(() -> {
            MessageFormat format = built.get();
            return format.format(new Object[] {value}) + " | " + format.toPattern();
        }) + " | " + shown(once::get));
    }

    static void applied(String label, Object value, Runnable apply, MessageFormat format) {
        System.out.println(label + " applied | " + shown(() -> {
            apply.run();
            return format.format(new Object[] {value});
        }));
    }

    static void computed(String element, Object value) {
        String pattern = element.isEmpty() ? "a {0} b" : "a {0," + element + "} b";
        System.out.println("[" + element + "] computed | " + shown(() -> {
            MessageFormat format = new MessageFormat(pattern, Locale.US);
            String text = format.format(new Object[] {value});
            ParsePosition position = new ParsePosition(0);
            Object[] read = format.parse(text, position);
            return text + " | " + format.toPattern() + " | "
                    + (read == null ? "unread at " + position.getErrorIndex() : read[0].getClass().getSimpleName());
        }) + " | " + shown(() -> MessageFormat.format(pattern, value)));
    }

    static void numbers0() {
        constant("[number]", NUMBER, () -> new MessageFormat("a {0,number} b", Locale.US),
                () -> MessageFormat.format("a {0,number} b", NUMBER));
        MessageFormat applied1 = new MessageFormat("", Locale.US);
        applied("[number]", NUMBER, () -> applied1.applyPattern("a {0,number} b"), applied1);
        constant("[number,integer]", NUMBER, () -> new MessageFormat("a {0,number,integer} b", Locale.US),
                () -> MessageFormat.format("a {0,number,integer} b", NUMBER));
        MessageFormat applied2 = new MessageFormat("", Locale.US);
        applied("[number,integer]", NUMBER, () -> applied2.applyPattern("a {0,number,integer} b"), applied2);
        constant("[number,currency]", NUMBER, () -> new MessageFormat("a {0,number,currency} b", Locale.US),
                () -> MessageFormat.format("a {0,number,currency} b", NUMBER));
        MessageFormat applied3 = new MessageFormat("", Locale.US);
        applied("[number,currency]", NUMBER, () -> applied3.applyPattern("a {0,number,currency} b"), applied3);
        constant("[number,percent]", NUMBER, () -> new MessageFormat("a {0,number,percent} b", Locale.US),
                () -> MessageFormat.format("a {0,number,percent} b", NUMBER));
        MessageFormat applied4 = new MessageFormat("", Locale.US);
        applied("[number,percent]", NUMBER, () -> applied4.applyPattern("a {0,number,percent} b"), applied4);
        constant("[number,#,##0.0]", NUMBER, () -> new MessageFormat("a {0,number,#,##0.0} b", Locale.US),
                () -> MessageFormat.format("a {0,number,#,##0.0} b", NUMBER));
        MessageFormat applied5 = new MessageFormat("", Locale.US);
        applied("[number,#,##0.0]", NUMBER, () -> applied5.applyPattern("a {0,number,#,##0.0} b"), applied5);
        constant("[number,Integer]", NUMBER, () -> new MessageFormat("a {0,number,Integer} b", Locale.US),
                () -> MessageFormat.format("a {0,number,Integer} b", NUMBER));
        MessageFormat applied6 = new MessageFormat("", Locale.US);
        applied("[number,Integer]", NUMBER, () -> applied6.applyPattern("a {0,number,Integer} b"), applied6);
        constant("[number, percent ]", NUMBER, () -> new MessageFormat("a {0,number, percent } b", Locale.US),
                () -> MessageFormat.format("a {0,number, percent } b", NUMBER));
        MessageFormat applied7 = new MessageFormat("", Locale.US);
        applied("[number, percent ]", NUMBER, () -> applied7.applyPattern("a {0,number, percent } b"), applied7);
        constant("[number,bogus]", NUMBER, () -> new MessageFormat("a {0,number,bogus} b", Locale.US),
                () -> MessageFormat.format("a {0,number,bogus} b", NUMBER));
        MessageFormat applied8 = new MessageFormat("", Locale.US);
        applied("[number,bogus]", NUMBER, () -> applied8.applyPattern("a {0,number,bogus} b"), applied8);
        constant("[]", NUMBER, () -> new MessageFormat("a {0} b", Locale.US),
                () -> MessageFormat.format("a {0} b", NUMBER));
        MessageFormat applied9 = new MessageFormat("", Locale.US);
        applied("[]", NUMBER, () -> applied9.applyPattern("a {0} b"), applied9);
        constant("[spellout]", NUMBER, () -> new MessageFormat("a {0,spellout} b", Locale.US),
                () -> MessageFormat.format("a {0,spellout} b", NUMBER));
        MessageFormat applied10 = new MessageFormat("", Locale.US);
        applied("[spellout]", NUMBER, () -> applied10.applyPattern("a {0,spellout} b"), applied10);
    }

    static void dates0() {
        constant("[date]", DATE, () -> new MessageFormat("a {0,date} b", Locale.US),
                () -> MessageFormat.format("a {0,date} b", DATE));
        MessageFormat applied11 = new MessageFormat("", Locale.US);
        applied("[date]", DATE, () -> applied11.applyPattern("a {0,date} b"), applied11);
        constant("[date,short]", DATE, () -> new MessageFormat("a {0,date,short} b", Locale.US),
                () -> MessageFormat.format("a {0,date,short} b", DATE));
        MessageFormat applied12 = new MessageFormat("", Locale.US);
        applied("[date,short]", DATE, () -> applied12.applyPattern("a {0,date,short} b"), applied12);
        constant("[date,medium]", DATE, () -> new MessageFormat("a {0,date,medium} b", Locale.US),
                () -> MessageFormat.format("a {0,date,medium} b", DATE));
        MessageFormat applied13 = new MessageFormat("", Locale.US);
        applied("[date,medium]", DATE, () -> applied13.applyPattern("a {0,date,medium} b"), applied13);
        constant("[date,long]", DATE, () -> new MessageFormat("a {0,date,long} b", Locale.US),
                () -> MessageFormat.format("a {0,date,long} b", DATE));
        MessageFormat applied14 = new MessageFormat("", Locale.US);
        applied("[date,long]", DATE, () -> applied14.applyPattern("a {0,date,long} b"), applied14);
        constant("[date,full]", DATE, () -> new MessageFormat("a {0,date,full} b", Locale.US),
                () -> MessageFormat.format("a {0,date,full} b", DATE));
        MessageFormat applied15 = new MessageFormat("", Locale.US);
        applied("[date,full]", DATE, () -> applied15.applyPattern("a {0,date,full} b"), applied15);
        constant("[date,yyyy-MM-dd HH]", DATE, () -> new MessageFormat("a {0,date,yyyy-MM-dd HH} b", Locale.US),
                () -> MessageFormat.format("a {0,date,yyyy-MM-dd HH} b", DATE));
        MessageFormat applied16 = new MessageFormat("", Locale.US);
        applied("[date,yyyy-MM-dd HH]", DATE, () -> applied16.applyPattern("a {0,date,yyyy-MM-dd HH} b"), applied16);
        constant("[date,bogus]", DATE, () -> new MessageFormat("a {0,date,bogus} b", Locale.US),
                () -> MessageFormat.format("a {0,date,bogus} b", DATE));
        MessageFormat applied17 = new MessageFormat("", Locale.US);
        applied("[date,bogus]", DATE, () -> applied17.applyPattern("a {0,date,bogus} b"), applied17);
        constant("[date, Short ]", DATE, () -> new MessageFormat("a {0,date, Short } b", Locale.US),
                () -> MessageFormat.format("a {0,date, Short } b", DATE));
        MessageFormat applied18 = new MessageFormat("", Locale.US);
        applied("[date, Short ]", DATE, () -> applied18.applyPattern("a {0,date, Short } b"), applied18);
        constant("[time]", DATE, () -> new MessageFormat("a {0,time} b", Locale.US),
                () -> MessageFormat.format("a {0,time} b", DATE));
        MessageFormat applied19 = new MessageFormat("", Locale.US);
        applied("[time]", DATE, () -> applied19.applyPattern("a {0,time} b"), applied19);
        constant("[time,short]", DATE, () -> new MessageFormat("a {0,time,short} b", Locale.US),
                () -> MessageFormat.format("a {0,time,short} b", DATE));
        MessageFormat applied20 = new MessageFormat("", Locale.US);
        applied("[time,short]", DATE, () -> applied20.applyPattern("a {0,time,short} b"), applied20);
        constant("[time,medium]", DATE, () -> new MessageFormat("a {0,time,medium} b", Locale.US),
                () -> MessageFormat.format("a {0,time,medium} b", DATE));
        MessageFormat applied21 = new MessageFormat("", Locale.US);
        applied("[time,medium]", DATE, () -> applied21.applyPattern("a {0,time,medium} b"), applied21);
        constant("[time,long]", DATE, () -> new MessageFormat("a {0,time,long} b", Locale.US),
                () -> MessageFormat.format("a {0,time,long} b", DATE));
        MessageFormat applied22 = new MessageFormat("", Locale.US);
        applied("[time,long]", DATE, () -> applied22.applyPattern("a {0,time,long} b"), applied22);
        constant("[time,full]", DATE, () -> new MessageFormat("a {0,time,full} b", Locale.US),
                () -> MessageFormat.format("a {0,time,full} b", DATE));
        MessageFormat applied23 = new MessageFormat("", Locale.US);
        applied("[time,full]", DATE, () -> applied23.applyPattern("a {0,time,full} b"), applied23);
        constant("[time,yyyy-MM-dd HH]", DATE, () -> new MessageFormat("a {0,time,yyyy-MM-dd HH} b", Locale.US),
                () -> MessageFormat.format("a {0,time,yyyy-MM-dd HH} b", DATE));
        MessageFormat applied24 = new MessageFormat("", Locale.US);
        applied("[time,yyyy-MM-dd HH]", DATE, () -> applied24.applyPattern("a {0,time,yyyy-MM-dd HH} b"), applied24);
        constant("[time,bogus]", DATE, () -> new MessageFormat("a {0,time,bogus} b", Locale.US),
                () -> MessageFormat.format("a {0,time,bogus} b", DATE));
        MessageFormat applied25 = new MessageFormat("", Locale.US);
        applied("[time,bogus]", DATE, () -> applied25.applyPattern("a {0,time,bogus} b"), applied25);
    }

    static void dates15() {
        constant("[time, Short ]", DATE, () -> new MessageFormat("a {0,time, Short } b", Locale.US),
                () -> MessageFormat.format("a {0,time, Short } b", DATE));
        MessageFormat applied26 = new MessageFormat("", Locale.US);
        applied("[time, Short ]", DATE, () -> applied26.applyPattern("a {0,time, Short } b"), applied26);
        constant("[DATE,SHORT]", DATE, () -> new MessageFormat("a {0,DATE,SHORT} b", Locale.US),
                () -> MessageFormat.format("a {0,DATE,SHORT} b", DATE));
        MessageFormat applied27 = new MessageFormat("", Locale.US);
        applied("[DATE,SHORT]", DATE, () -> applied27.applyPattern("a {0,DATE,SHORT} b"), applied27);
        constant("[]", DATE, () -> new MessageFormat("a {0} b", Locale.US),
                () -> MessageFormat.format("a {0} b", DATE));
        MessageFormat applied28 = new MessageFormat("", Locale.US);
        applied("[]", DATE, () -> applied28.applyPattern("a {0} b"), applied28);
    }

    static void javaTime0() {
        constant("[dtf_date]", ZONED, () -> new MessageFormat("a {0,dtf_date} b", Locale.US),
                () -> MessageFormat.format("a {0,dtf_date} b", ZONED));
        MessageFormat applied29 = new MessageFormat("", Locale.US);
        applied("[dtf_date]", ZONED, () -> applied29.applyPattern("a {0,dtf_date} b"), applied29);
        constant("[dtf_date,short]", ZONED, () -> new MessageFormat("a {0,dtf_date,short} b", Locale.US),
                () -> MessageFormat.format("a {0,dtf_date,short} b", ZONED));
        MessageFormat applied30 = new MessageFormat("", Locale.US);
        applied("[dtf_date,short]", ZONED, () -> applied30.applyPattern("a {0,dtf_date,short} b"), applied30);
        constant("[dtf_date,medium]", ZONED, () -> new MessageFormat("a {0,dtf_date,medium} b", Locale.US),
                () -> MessageFormat.format("a {0,dtf_date,medium} b", ZONED));
        MessageFormat applied31 = new MessageFormat("", Locale.US);
        applied("[dtf_date,medium]", ZONED, () -> applied31.applyPattern("a {0,dtf_date,medium} b"), applied31);
        constant("[dtf_date,long]", ZONED, () -> new MessageFormat("a {0,dtf_date,long} b", Locale.US),
                () -> MessageFormat.format("a {0,dtf_date,long} b", ZONED));
        MessageFormat applied32 = new MessageFormat("", Locale.US);
        applied("[dtf_date,long]", ZONED, () -> applied32.applyPattern("a {0,dtf_date,long} b"), applied32);
        constant("[dtf_date,full]", ZONED, () -> new MessageFormat("a {0,dtf_date,full} b", Locale.US),
                () -> MessageFormat.format("a {0,dtf_date,full} b", ZONED));
        MessageFormat applied33 = new MessageFormat("", Locale.US);
        applied("[dtf_date,full]", ZONED, () -> applied33.applyPattern("a {0,dtf_date,full} b"), applied33);
        constant("[dtf_date,yyyy HH]", ZONED, () -> new MessageFormat("a {0,dtf_date,yyyy HH} b", Locale.US),
                () -> MessageFormat.format("a {0,dtf_date,yyyy HH} b", ZONED));
        MessageFormat applied34 = new MessageFormat("", Locale.US);
        applied("[dtf_date,yyyy HH]", ZONED, () -> applied34.applyPattern("a {0,dtf_date,yyyy HH} b"), applied34);
        constant("[dtf_date,bogus]", ZONED, () -> new MessageFormat("a {0,dtf_date,bogus} b", Locale.US),
                () -> MessageFormat.format("a {0,dtf_date,bogus} b", ZONED));
        MessageFormat applied35 = new MessageFormat("", Locale.US);
        applied("[dtf_date,bogus]", ZONED, () -> applied35.applyPattern("a {0,dtf_date,bogus} b"), applied35);
        constant("[dtf_date, Long ]", ZONED, () -> new MessageFormat("a {0,dtf_date, Long } b", Locale.US),
                () -> MessageFormat.format("a {0,dtf_date, Long } b", ZONED));
        MessageFormat applied36 = new MessageFormat("", Locale.US);
        applied("[dtf_date, Long ]", ZONED, () -> applied36.applyPattern("a {0,dtf_date, Long } b"), applied36);
        constant("[dtf_time]", ZONED, () -> new MessageFormat("a {0,dtf_time} b", Locale.US),
                () -> MessageFormat.format("a {0,dtf_time} b", ZONED));
        MessageFormat applied37 = new MessageFormat("", Locale.US);
        applied("[dtf_time]", ZONED, () -> applied37.applyPattern("a {0,dtf_time} b"), applied37);
        constant("[dtf_time,short]", ZONED, () -> new MessageFormat("a {0,dtf_time,short} b", Locale.US),
                () -> MessageFormat.format("a {0,dtf_time,short} b", ZONED));
        MessageFormat applied38 = new MessageFormat("", Locale.US);
        applied("[dtf_time,short]", ZONED, () -> applied38.applyPattern("a {0,dtf_time,short} b"), applied38);
        constant("[dtf_time,medium]", ZONED, () -> new MessageFormat("a {0,dtf_time,medium} b", Locale.US),
                () -> MessageFormat.format("a {0,dtf_time,medium} b", ZONED));
        MessageFormat applied39 = new MessageFormat("", Locale.US);
        applied("[dtf_time,medium]", ZONED, () -> applied39.applyPattern("a {0,dtf_time,medium} b"), applied39);
        constant("[dtf_time,long]", ZONED, () -> new MessageFormat("a {0,dtf_time,long} b", Locale.US),
                () -> MessageFormat.format("a {0,dtf_time,long} b", ZONED));
        MessageFormat applied40 = new MessageFormat("", Locale.US);
        applied("[dtf_time,long]", ZONED, () -> applied40.applyPattern("a {0,dtf_time,long} b"), applied40);
        constant("[dtf_time,full]", ZONED, () -> new MessageFormat("a {0,dtf_time,full} b", Locale.US),
                () -> MessageFormat.format("a {0,dtf_time,full} b", ZONED));
        MessageFormat applied41 = new MessageFormat("", Locale.US);
        applied("[dtf_time,full]", ZONED, () -> applied41.applyPattern("a {0,dtf_time,full} b"), applied41);
        constant("[dtf_time,yyyy HH]", ZONED, () -> new MessageFormat("a {0,dtf_time,yyyy HH} b", Locale.US),
                () -> MessageFormat.format("a {0,dtf_time,yyyy HH} b", ZONED));
        MessageFormat applied42 = new MessageFormat("", Locale.US);
        applied("[dtf_time,yyyy HH]", ZONED, () -> applied42.applyPattern("a {0,dtf_time,yyyy HH} b"), applied42);
        constant("[dtf_time,bogus]", ZONED, () -> new MessageFormat("a {0,dtf_time,bogus} b", Locale.US),
                () -> MessageFormat.format("a {0,dtf_time,bogus} b", ZONED));
        MessageFormat applied43 = new MessageFormat("", Locale.US);
        applied("[dtf_time,bogus]", ZONED, () -> applied43.applyPattern("a {0,dtf_time,bogus} b"), applied43);
    }

    static void javaTime15() {
        constant("[dtf_time, Long ]", ZONED, () -> new MessageFormat("a {0,dtf_time, Long } b", Locale.US),
                () -> MessageFormat.format("a {0,dtf_time, Long } b", ZONED));
        MessageFormat applied44 = new MessageFormat("", Locale.US);
        applied("[dtf_time, Long ]", ZONED, () -> applied44.applyPattern("a {0,dtf_time, Long } b"), applied44);
        constant("[dtf_datetime]", ZONED, () -> new MessageFormat("a {0,dtf_datetime} b", Locale.US),
                () -> MessageFormat.format("a {0,dtf_datetime} b", ZONED));
        MessageFormat applied45 = new MessageFormat("", Locale.US);
        applied("[dtf_datetime]", ZONED, () -> applied45.applyPattern("a {0,dtf_datetime} b"), applied45);
        constant("[dtf_datetime,short]", ZONED, () -> new MessageFormat("a {0,dtf_datetime,short} b", Locale.US),
                () -> MessageFormat.format("a {0,dtf_datetime,short} b", ZONED));
        MessageFormat applied46 = new MessageFormat("", Locale.US);
        applied("[dtf_datetime,short]", ZONED, () -> applied46.applyPattern("a {0,dtf_datetime,short} b"), applied46);
        constant("[dtf_datetime,medium]", ZONED, () -> new MessageFormat("a {0,dtf_datetime,medium} b", Locale.US),
                () -> MessageFormat.format("a {0,dtf_datetime,medium} b", ZONED));
        MessageFormat applied47 = new MessageFormat("", Locale.US);
        applied("[dtf_datetime,medium]", ZONED, () -> applied47.applyPattern("a {0,dtf_datetime,medium} b"), applied47);
        constant("[dtf_datetime,long]", ZONED, () -> new MessageFormat("a {0,dtf_datetime,long} b", Locale.US),
                () -> MessageFormat.format("a {0,dtf_datetime,long} b", ZONED));
        MessageFormat applied48 = new MessageFormat("", Locale.US);
        applied("[dtf_datetime,long]", ZONED, () -> applied48.applyPattern("a {0,dtf_datetime,long} b"), applied48);
        constant("[dtf_datetime,full]", ZONED, () -> new MessageFormat("a {0,dtf_datetime,full} b", Locale.US),
                () -> MessageFormat.format("a {0,dtf_datetime,full} b", ZONED));
        MessageFormat applied49 = new MessageFormat("", Locale.US);
        applied("[dtf_datetime,full]", ZONED, () -> applied49.applyPattern("a {0,dtf_datetime,full} b"), applied49);
        constant("[dtf_datetime,yyyy HH]", ZONED, () -> new MessageFormat("a {0,dtf_datetime,yyyy HH} b", Locale.US),
                () -> MessageFormat.format("a {0,dtf_datetime,yyyy HH} b", ZONED));
        MessageFormat applied50 = new MessageFormat("", Locale.US);
        applied("[dtf_datetime,yyyy HH]", ZONED, () -> applied50.applyPattern("a {0,dtf_datetime,yyyy HH} b"), applied50);
        constant("[dtf_datetime,bogus]", ZONED, () -> new MessageFormat("a {0,dtf_datetime,bogus} b", Locale.US),
                () -> MessageFormat.format("a {0,dtf_datetime,bogus} b", ZONED));
        MessageFormat applied51 = new MessageFormat("", Locale.US);
        applied("[dtf_datetime,bogus]", ZONED, () -> applied51.applyPattern("a {0,dtf_datetime,bogus} b"), applied51);
        constant("[dtf_datetime, Long ]", ZONED, () -> new MessageFormat("a {0,dtf_datetime, Long } b", Locale.US),
                () -> MessageFormat.format("a {0,dtf_datetime, Long } b", ZONED));
        MessageFormat applied52 = new MessageFormat("", Locale.US);
        applied("[dtf_datetime, Long ]", ZONED, () -> applied52.applyPattern("a {0,dtf_datetime, Long } b"), applied52);
    }

    static void isoNames0() {
        constant("[BASIC_ISO_DATE]", ZONED, () -> new MessageFormat("a {0,BASIC_ISO_DATE} b", Locale.US),
                () -> MessageFormat.format("a {0,BASIC_ISO_DATE} b", ZONED));
        MessageFormat applied53 = new MessageFormat("", Locale.US);
        applied("[BASIC_ISO_DATE]", ZONED, () -> applied53.applyPattern("a {0,BASIC_ISO_DATE} b"), applied53);
        constant("[BASIC_ISO_DATE,short]", ZONED, () -> new MessageFormat("a {0,BASIC_ISO_DATE,short} b", Locale.US),
                () -> MessageFormat.format("a {0,BASIC_ISO_DATE,short} b", ZONED));
        MessageFormat applied54 = new MessageFormat("", Locale.US);
        applied("[BASIC_ISO_DATE,short]", ZONED, () -> applied54.applyPattern("a {0,BASIC_ISO_DATE,short} b"), applied54);
        constant("[BASIC_ISO_DATE,bogus]", ZONED, () -> new MessageFormat("a {0,BASIC_ISO_DATE,bogus} b", Locale.US),
                () -> MessageFormat.format("a {0,BASIC_ISO_DATE,bogus} b", ZONED));
        MessageFormat applied55 = new MessageFormat("", Locale.US);
        applied("[BASIC_ISO_DATE,bogus]", ZONED, () -> applied55.applyPattern("a {0,BASIC_ISO_DATE,bogus} b"), applied55);
        constant("[ISO_LOCAL_DATE]", ZONED, () -> new MessageFormat("a {0,ISO_LOCAL_DATE} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_LOCAL_DATE} b", ZONED));
        MessageFormat applied56 = new MessageFormat("", Locale.US);
        applied("[ISO_LOCAL_DATE]", ZONED, () -> applied56.applyPattern("a {0,ISO_LOCAL_DATE} b"), applied56);
        constant("[ISO_LOCAL_DATE,short]", ZONED, () -> new MessageFormat("a {0,ISO_LOCAL_DATE,short} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_LOCAL_DATE,short} b", ZONED));
        MessageFormat applied57 = new MessageFormat("", Locale.US);
        applied("[ISO_LOCAL_DATE,short]", ZONED, () -> applied57.applyPattern("a {0,ISO_LOCAL_DATE,short} b"), applied57);
        constant("[ISO_LOCAL_DATE,bogus]", ZONED, () -> new MessageFormat("a {0,ISO_LOCAL_DATE,bogus} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_LOCAL_DATE,bogus} b", ZONED));
        MessageFormat applied58 = new MessageFormat("", Locale.US);
        applied("[ISO_LOCAL_DATE,bogus]", ZONED, () -> applied58.applyPattern("a {0,ISO_LOCAL_DATE,bogus} b"), applied58);
        constant("[ISO_OFFSET_DATE]", ZONED, () -> new MessageFormat("a {0,ISO_OFFSET_DATE} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_OFFSET_DATE} b", ZONED));
        MessageFormat applied59 = new MessageFormat("", Locale.US);
        applied("[ISO_OFFSET_DATE]", ZONED, () -> applied59.applyPattern("a {0,ISO_OFFSET_DATE} b"), applied59);
        constant("[ISO_OFFSET_DATE,short]", ZONED, () -> new MessageFormat("a {0,ISO_OFFSET_DATE,short} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_OFFSET_DATE,short} b", ZONED));
        MessageFormat applied60 = new MessageFormat("", Locale.US);
        applied("[ISO_OFFSET_DATE,short]", ZONED, () -> applied60.applyPattern("a {0,ISO_OFFSET_DATE,short} b"), applied60);
        constant("[ISO_OFFSET_DATE,bogus]", ZONED, () -> new MessageFormat("a {0,ISO_OFFSET_DATE,bogus} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_OFFSET_DATE,bogus} b", ZONED));
        MessageFormat applied61 = new MessageFormat("", Locale.US);
        applied("[ISO_OFFSET_DATE,bogus]", ZONED, () -> applied61.applyPattern("a {0,ISO_OFFSET_DATE,bogus} b"), applied61);
        constant("[ISO_DATE]", ZONED, () -> new MessageFormat("a {0,ISO_DATE} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_DATE} b", ZONED));
        MessageFormat applied62 = new MessageFormat("", Locale.US);
        applied("[ISO_DATE]", ZONED, () -> applied62.applyPattern("a {0,ISO_DATE} b"), applied62);
        constant("[ISO_DATE,short]", ZONED, () -> new MessageFormat("a {0,ISO_DATE,short} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_DATE,short} b", ZONED));
        MessageFormat applied63 = new MessageFormat("", Locale.US);
        applied("[ISO_DATE,short]", ZONED, () -> applied63.applyPattern("a {0,ISO_DATE,short} b"), applied63);
        constant("[ISO_DATE,bogus]", ZONED, () -> new MessageFormat("a {0,ISO_DATE,bogus} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_DATE,bogus} b", ZONED));
        MessageFormat applied64 = new MessageFormat("", Locale.US);
        applied("[ISO_DATE,bogus]", ZONED, () -> applied64.applyPattern("a {0,ISO_DATE,bogus} b"), applied64);
        constant("[ISO_LOCAL_TIME]", ZONED, () -> new MessageFormat("a {0,ISO_LOCAL_TIME} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_LOCAL_TIME} b", ZONED));
        MessageFormat applied65 = new MessageFormat("", Locale.US);
        applied("[ISO_LOCAL_TIME]", ZONED, () -> applied65.applyPattern("a {0,ISO_LOCAL_TIME} b"), applied65);
        constant("[ISO_LOCAL_TIME,short]", ZONED, () -> new MessageFormat("a {0,ISO_LOCAL_TIME,short} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_LOCAL_TIME,short} b", ZONED));
        MessageFormat applied66 = new MessageFormat("", Locale.US);
        applied("[ISO_LOCAL_TIME,short]", ZONED, () -> applied66.applyPattern("a {0,ISO_LOCAL_TIME,short} b"), applied66);
        constant("[ISO_LOCAL_TIME,bogus]", ZONED, () -> new MessageFormat("a {0,ISO_LOCAL_TIME,bogus} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_LOCAL_TIME,bogus} b", ZONED));
        MessageFormat applied67 = new MessageFormat("", Locale.US);
        applied("[ISO_LOCAL_TIME,bogus]", ZONED, () -> applied67.applyPattern("a {0,ISO_LOCAL_TIME,bogus} b"), applied67);
    }

    static void isoNames15() {
        constant("[ISO_OFFSET_TIME]", ZONED, () -> new MessageFormat("a {0,ISO_OFFSET_TIME} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_OFFSET_TIME} b", ZONED));
        MessageFormat applied68 = new MessageFormat("", Locale.US);
        applied("[ISO_OFFSET_TIME]", ZONED, () -> applied68.applyPattern("a {0,ISO_OFFSET_TIME} b"), applied68);
        constant("[ISO_OFFSET_TIME,short]", ZONED, () -> new MessageFormat("a {0,ISO_OFFSET_TIME,short} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_OFFSET_TIME,short} b", ZONED));
        MessageFormat applied69 = new MessageFormat("", Locale.US);
        applied("[ISO_OFFSET_TIME,short]", ZONED, () -> applied69.applyPattern("a {0,ISO_OFFSET_TIME,short} b"), applied69);
        constant("[ISO_OFFSET_TIME,bogus]", ZONED, () -> new MessageFormat("a {0,ISO_OFFSET_TIME,bogus} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_OFFSET_TIME,bogus} b", ZONED));
        MessageFormat applied70 = new MessageFormat("", Locale.US);
        applied("[ISO_OFFSET_TIME,bogus]", ZONED, () -> applied70.applyPattern("a {0,ISO_OFFSET_TIME,bogus} b"), applied70);
        constant("[ISO_TIME]", ZONED, () -> new MessageFormat("a {0,ISO_TIME} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_TIME} b", ZONED));
        MessageFormat applied71 = new MessageFormat("", Locale.US);
        applied("[ISO_TIME]", ZONED, () -> applied71.applyPattern("a {0,ISO_TIME} b"), applied71);
        constant("[ISO_TIME,short]", ZONED, () -> new MessageFormat("a {0,ISO_TIME,short} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_TIME,short} b", ZONED));
        MessageFormat applied72 = new MessageFormat("", Locale.US);
        applied("[ISO_TIME,short]", ZONED, () -> applied72.applyPattern("a {0,ISO_TIME,short} b"), applied72);
        constant("[ISO_TIME,bogus]", ZONED, () -> new MessageFormat("a {0,ISO_TIME,bogus} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_TIME,bogus} b", ZONED));
        MessageFormat applied73 = new MessageFormat("", Locale.US);
        applied("[ISO_TIME,bogus]", ZONED, () -> applied73.applyPattern("a {0,ISO_TIME,bogus} b"), applied73);
        constant("[ISO_LOCAL_DATE_TIME]", ZONED, () -> new MessageFormat("a {0,ISO_LOCAL_DATE_TIME} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_LOCAL_DATE_TIME} b", ZONED));
        MessageFormat applied74 = new MessageFormat("", Locale.US);
        applied("[ISO_LOCAL_DATE_TIME]", ZONED, () -> applied74.applyPattern("a {0,ISO_LOCAL_DATE_TIME} b"), applied74);
        constant("[ISO_LOCAL_DATE_TIME,short]", ZONED, () -> new MessageFormat("a {0,ISO_LOCAL_DATE_TIME,short} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_LOCAL_DATE_TIME,short} b", ZONED));
        MessageFormat applied75 = new MessageFormat("", Locale.US);
        applied("[ISO_LOCAL_DATE_TIME,short]", ZONED, () -> applied75.applyPattern("a {0,ISO_LOCAL_DATE_TIME,short} b"), applied75);
        constant("[ISO_LOCAL_DATE_TIME,bogus]", ZONED, () -> new MessageFormat("a {0,ISO_LOCAL_DATE_TIME,bogus} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_LOCAL_DATE_TIME,bogus} b", ZONED));
        MessageFormat applied76 = new MessageFormat("", Locale.US);
        applied("[ISO_LOCAL_DATE_TIME,bogus]", ZONED, () -> applied76.applyPattern("a {0,ISO_LOCAL_DATE_TIME,bogus} b"), applied76);
        constant("[ISO_OFFSET_DATE_TIME]", ZONED, () -> new MessageFormat("a {0,ISO_OFFSET_DATE_TIME} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_OFFSET_DATE_TIME} b", ZONED));
        MessageFormat applied77 = new MessageFormat("", Locale.US);
        applied("[ISO_OFFSET_DATE_TIME]", ZONED, () -> applied77.applyPattern("a {0,ISO_OFFSET_DATE_TIME} b"), applied77);
        constant("[ISO_OFFSET_DATE_TIME,short]", ZONED, () -> new MessageFormat("a {0,ISO_OFFSET_DATE_TIME,short} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_OFFSET_DATE_TIME,short} b", ZONED));
        MessageFormat applied78 = new MessageFormat("", Locale.US);
        applied("[ISO_OFFSET_DATE_TIME,short]", ZONED, () -> applied78.applyPattern("a {0,ISO_OFFSET_DATE_TIME,short} b"), applied78);
        constant("[ISO_OFFSET_DATE_TIME,bogus]", ZONED, () -> new MessageFormat("a {0,ISO_OFFSET_DATE_TIME,bogus} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_OFFSET_DATE_TIME,bogus} b", ZONED));
        MessageFormat applied79 = new MessageFormat("", Locale.US);
        applied("[ISO_OFFSET_DATE_TIME,bogus]", ZONED, () -> applied79.applyPattern("a {0,ISO_OFFSET_DATE_TIME,bogus} b"), applied79);
        constant("[ISO_ZONED_DATE_TIME]", ZONED, () -> new MessageFormat("a {0,ISO_ZONED_DATE_TIME} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_ZONED_DATE_TIME} b", ZONED));
        MessageFormat applied80 = new MessageFormat("", Locale.US);
        applied("[ISO_ZONED_DATE_TIME]", ZONED, () -> applied80.applyPattern("a {0,ISO_ZONED_DATE_TIME} b"), applied80);
        constant("[ISO_ZONED_DATE_TIME,short]", ZONED, () -> new MessageFormat("a {0,ISO_ZONED_DATE_TIME,short} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_ZONED_DATE_TIME,short} b", ZONED));
        MessageFormat applied81 = new MessageFormat("", Locale.US);
        applied("[ISO_ZONED_DATE_TIME,short]", ZONED, () -> applied81.applyPattern("a {0,ISO_ZONED_DATE_TIME,short} b"), applied81);
        constant("[ISO_ZONED_DATE_TIME,bogus]", ZONED, () -> new MessageFormat("a {0,ISO_ZONED_DATE_TIME,bogus} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_ZONED_DATE_TIME,bogus} b", ZONED));
        MessageFormat applied82 = new MessageFormat("", Locale.US);
        applied("[ISO_ZONED_DATE_TIME,bogus]", ZONED, () -> applied82.applyPattern("a {0,ISO_ZONED_DATE_TIME,bogus} b"), applied82);
    }

    static void isoNames30() {
        constant("[ISO_DATE_TIME]", ZONED, () -> new MessageFormat("a {0,ISO_DATE_TIME} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_DATE_TIME} b", ZONED));
        MessageFormat applied83 = new MessageFormat("", Locale.US);
        applied("[ISO_DATE_TIME]", ZONED, () -> applied83.applyPattern("a {0,ISO_DATE_TIME} b"), applied83);
        constant("[ISO_DATE_TIME,short]", ZONED, () -> new MessageFormat("a {0,ISO_DATE_TIME,short} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_DATE_TIME,short} b", ZONED));
        MessageFormat applied84 = new MessageFormat("", Locale.US);
        applied("[ISO_DATE_TIME,short]", ZONED, () -> applied84.applyPattern("a {0,ISO_DATE_TIME,short} b"), applied84);
        constant("[ISO_DATE_TIME,bogus]", ZONED, () -> new MessageFormat("a {0,ISO_DATE_TIME,bogus} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_DATE_TIME,bogus} b", ZONED));
        MessageFormat applied85 = new MessageFormat("", Locale.US);
        applied("[ISO_DATE_TIME,bogus]", ZONED, () -> applied85.applyPattern("a {0,ISO_DATE_TIME,bogus} b"), applied85);
        constant("[ISO_ORDINAL_DATE]", ZONED, () -> new MessageFormat("a {0,ISO_ORDINAL_DATE} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_ORDINAL_DATE} b", ZONED));
        MessageFormat applied86 = new MessageFormat("", Locale.US);
        applied("[ISO_ORDINAL_DATE]", ZONED, () -> applied86.applyPattern("a {0,ISO_ORDINAL_DATE} b"), applied86);
        constant("[ISO_ORDINAL_DATE,short]", ZONED, () -> new MessageFormat("a {0,ISO_ORDINAL_DATE,short} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_ORDINAL_DATE,short} b", ZONED));
        MessageFormat applied87 = new MessageFormat("", Locale.US);
        applied("[ISO_ORDINAL_DATE,short]", ZONED, () -> applied87.applyPattern("a {0,ISO_ORDINAL_DATE,short} b"), applied87);
        constant("[ISO_ORDINAL_DATE,bogus]", ZONED, () -> new MessageFormat("a {0,ISO_ORDINAL_DATE,bogus} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_ORDINAL_DATE,bogus} b", ZONED));
        MessageFormat applied88 = new MessageFormat("", Locale.US);
        applied("[ISO_ORDINAL_DATE,bogus]", ZONED, () -> applied88.applyPattern("a {0,ISO_ORDINAL_DATE,bogus} b"), applied88);
        constant("[ISO_WEEK_DATE]", ZONED, () -> new MessageFormat("a {0,ISO_WEEK_DATE} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_WEEK_DATE} b", ZONED));
        MessageFormat applied89 = new MessageFormat("", Locale.US);
        applied("[ISO_WEEK_DATE]", ZONED, () -> applied89.applyPattern("a {0,ISO_WEEK_DATE} b"), applied89);
        constant("[ISO_WEEK_DATE,short]", ZONED, () -> new MessageFormat("a {0,ISO_WEEK_DATE,short} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_WEEK_DATE,short} b", ZONED));
        MessageFormat applied90 = new MessageFormat("", Locale.US);
        applied("[ISO_WEEK_DATE,short]", ZONED, () -> applied90.applyPattern("a {0,ISO_WEEK_DATE,short} b"), applied90);
        constant("[ISO_WEEK_DATE,bogus]", ZONED, () -> new MessageFormat("a {0,ISO_WEEK_DATE,bogus} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_WEEK_DATE,bogus} b", ZONED));
        MessageFormat applied91 = new MessageFormat("", Locale.US);
        applied("[ISO_WEEK_DATE,bogus]", ZONED, () -> applied91.applyPattern("a {0,ISO_WEEK_DATE,bogus} b"), applied91);
        constant("[ISO_INSTANT]", ZONED, () -> new MessageFormat("a {0,ISO_INSTANT} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_INSTANT} b", ZONED));
        MessageFormat applied92 = new MessageFormat("", Locale.US);
        applied("[ISO_INSTANT]", ZONED, () -> applied92.applyPattern("a {0,ISO_INSTANT} b"), applied92);
        constant("[ISO_INSTANT,short]", ZONED, () -> new MessageFormat("a {0,ISO_INSTANT,short} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_INSTANT,short} b", ZONED));
        MessageFormat applied93 = new MessageFormat("", Locale.US);
        applied("[ISO_INSTANT,short]", ZONED, () -> applied93.applyPattern("a {0,ISO_INSTANT,short} b"), applied93);
        constant("[ISO_INSTANT,bogus]", ZONED, () -> new MessageFormat("a {0,ISO_INSTANT,bogus} b", Locale.US),
                () -> MessageFormat.format("a {0,ISO_INSTANT,bogus} b", ZONED));
        MessageFormat applied94 = new MessageFormat("", Locale.US);
        applied("[ISO_INSTANT,bogus]", ZONED, () -> applied94.applyPattern("a {0,ISO_INSTANT,bogus} b"), applied94);
        constant("[RFC_1123_DATE_TIME]", ZONED, () -> new MessageFormat("a {0,RFC_1123_DATE_TIME} b", Locale.US),
                () -> MessageFormat.format("a {0,RFC_1123_DATE_TIME} b", ZONED));
        MessageFormat applied95 = new MessageFormat("", Locale.US);
        applied("[RFC_1123_DATE_TIME]", ZONED, () -> applied95.applyPattern("a {0,RFC_1123_DATE_TIME} b"), applied95);
        constant("[RFC_1123_DATE_TIME,short]", ZONED, () -> new MessageFormat("a {0,RFC_1123_DATE_TIME,short} b", Locale.US),
                () -> MessageFormat.format("a {0,RFC_1123_DATE_TIME,short} b", ZONED));
        MessageFormat applied96 = new MessageFormat("", Locale.US);
        applied("[RFC_1123_DATE_TIME,short]", ZONED, () -> applied96.applyPattern("a {0,RFC_1123_DATE_TIME,short} b"), applied96);
        constant("[RFC_1123_DATE_TIME,bogus]", ZONED, () -> new MessageFormat("a {0,RFC_1123_DATE_TIME,bogus} b", Locale.US),
                () -> MessageFormat.format("a {0,RFC_1123_DATE_TIME,bogus} b", ZONED));
        MessageFormat applied97 = new MessageFormat("", Locale.US);
        applied("[RFC_1123_DATE_TIME,bogus]", ZONED, () -> applied97.applyPattern("a {0,RFC_1123_DATE_TIME,bogus} b"), applied97);
    }

    static void others0() {
        constant("[choice,0#none|1#one|1<many]", ONE, () -> new MessageFormat("a {0,choice,0#none|1#one|1<many} b", Locale.US),
                () -> MessageFormat.format("a {0,choice,0#none|1#one|1<many} b", ONE));
        MessageFormat applied98 = new MessageFormat("", Locale.US);
        applied("[choice,0#none|1#one|1<many]", ONE, () -> applied98.applyPattern("a {0,choice,0#none|1#one|1<many} b"), applied98);
        constant("[choice]", ONE, () -> new MessageFormat("a {0,choice} b", Locale.US),
                () -> MessageFormat.format("a {0,choice} b", ONE));
        MessageFormat applied99 = new MessageFormat("", Locale.US);
        applied("[choice]", ONE, () -> applied99.applyPattern("a {0,choice} b"), applied99);
        constant("[choice,bogus]", ONE, () -> new MessageFormat("a {0,choice,bogus} b", Locale.US),
                () -> MessageFormat.format("a {0,choice,bogus} b", ONE));
        MessageFormat applied100 = new MessageFormat("", Locale.US);
        applied("[choice,bogus]", ONE, () -> applied100.applyPattern("a {0,choice,bogus} b"), applied100);
        constant("[choice,0#{0,number,percent}]", ONE, () -> new MessageFormat("a {0,choice,0#{0,number,percent}} b", Locale.US),
                () -> MessageFormat.format("a {0,choice,0#{0,number,percent}} b", ONE));
        MessageFormat applied101 = new MessageFormat("", Locale.US);
        applied("[choice,0#{0,number,percent}]", ONE, () -> applied101.applyPattern("a {0,choice,0#{0,number,percent}} b"), applied101);
        constant("[list]", LIST, () -> new MessageFormat("a {0,list} b", Locale.US),
                () -> MessageFormat.format("a {0,list} b", LIST));
        MessageFormat applied102 = new MessageFormat("", Locale.US);
        applied("[list]", LIST, () -> applied102.applyPattern("a {0,list} b"), applied102);
        constant("[list,or]", LIST, () -> new MessageFormat("a {0,list,or} b", Locale.US),
                () -> MessageFormat.format("a {0,list,or} b", LIST));
        MessageFormat applied103 = new MessageFormat("", Locale.US);
        applied("[list,or]", LIST, () -> applied103.applyPattern("a {0,list,or} b"), applied103);
        constant("[list,unit]", LIST, () -> new MessageFormat("a {0,list,unit} b", Locale.US),
                () -> MessageFormat.format("a {0,list,unit} b", LIST));
        MessageFormat applied104 = new MessageFormat("", Locale.US);
        applied("[list,unit]", LIST, () -> applied104.applyPattern("a {0,list,unit} b"), applied104);
        constant("[list,and]", LIST, () -> new MessageFormat("a {0,list,and} b", Locale.US),
                () -> MessageFormat.format("a {0,list,and} b", LIST));
        MessageFormat applied105 = new MessageFormat("", Locale.US);
        applied("[list,and]", LIST, () -> applied105.applyPattern("a {0,list,and} b"), applied105);
        constant("[list,bogus]", LIST, () -> new MessageFormat("a {0,list,bogus} b", Locale.US),
                () -> MessageFormat.format("a {0,list,bogus} b", LIST));
        MessageFormat applied106 = new MessageFormat("", Locale.US);
        applied("[list,bogus]", LIST, () -> applied106.applyPattern("a {0,list,bogus} b"), applied106);
        constant("[list, OR ]", LIST, () -> new MessageFormat("a {0,list, OR } b", Locale.US),
                () -> MessageFormat.format("a {0,list, OR } b", LIST));
        MessageFormat applied107 = new MessageFormat("", Locale.US);
        applied("[list, OR ]", LIST, () -> applied107.applyPattern("a {0,list, OR } b"), applied107);
    }

    public static void main(String[] args) {
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        Locale.setDefault(Locale.US);
        numbers0();
        dates0();
        dates15();
        javaTime0();
        javaTime15();
        isoNames0();
        isoNames15();
        isoNames30();
        others0();
        for (String element : new String[] {"number",
                "number,integer",
                "number,currency",
                "number,percent",
                "number,#,##0.0",
                "number,Integer",
                "number, percent ",
                "number,bogus",
                "",
                "spellout"}) {
            computed(element, NUMBER);
        }
        for (String element : new String[] {"date",
                "date,short",
                "date,medium",
                "date,long",
                "date,full",
                "date,yyyy-MM-dd HH",
                "date,bogus",
                "date, Short ",
                "time",
                "time,short",
                "time,medium",
                "time,long",
                "time,full",
                "time,yyyy-MM-dd HH",
                "time,bogus",
                "time, Short ",
                "DATE,SHORT",
                ""}) {
            computed(element, DATE);
        }
        for (String element : new String[] {"dtf_date",
                "dtf_date,short",
                "dtf_date,medium",
                "dtf_date,long",
                "dtf_date,full",
                "dtf_date,yyyy HH",
                "dtf_date,bogus",
                "dtf_date, Long ",
                "dtf_time",
                "dtf_time,short",
                "dtf_time,medium",
                "dtf_time,long",
                "dtf_time,full",
                "dtf_time,yyyy HH",
                "dtf_time,bogus",
                "dtf_time, Long ",
                "dtf_datetime",
                "dtf_datetime,short",
                "dtf_datetime,medium",
                "dtf_datetime,long",
                "dtf_datetime,full",
                "dtf_datetime,yyyy HH",
                "dtf_datetime,bogus",
                "dtf_datetime, Long "}) {
            computed(element, ZONED);
        }
        for (String element : new String[] {"BASIC_ISO_DATE",
                "BASIC_ISO_DATE,short",
                "BASIC_ISO_DATE,bogus",
                "ISO_LOCAL_DATE",
                "ISO_LOCAL_DATE,short",
                "ISO_LOCAL_DATE,bogus",
                "ISO_OFFSET_DATE",
                "ISO_OFFSET_DATE,short",
                "ISO_OFFSET_DATE,bogus",
                "ISO_DATE",
                "ISO_DATE,short",
                "ISO_DATE,bogus",
                "ISO_LOCAL_TIME",
                "ISO_LOCAL_TIME,short",
                "ISO_LOCAL_TIME,bogus",
                "ISO_OFFSET_TIME",
                "ISO_OFFSET_TIME,short",
                "ISO_OFFSET_TIME,bogus",
                "ISO_TIME",
                "ISO_TIME,short",
                "ISO_TIME,bogus",
                "ISO_LOCAL_DATE_TIME",
                "ISO_LOCAL_DATE_TIME,short",
                "ISO_LOCAL_DATE_TIME,bogus",
                "ISO_OFFSET_DATE_TIME",
                "ISO_OFFSET_DATE_TIME,short",
                "ISO_OFFSET_DATE_TIME,bogus",
                "ISO_ZONED_DATE_TIME",
                "ISO_ZONED_DATE_TIME,short",
                "ISO_ZONED_DATE_TIME,bogus",
                "ISO_DATE_TIME",
                "ISO_DATE_TIME,short",
                "ISO_DATE_TIME,bogus",
                "ISO_ORDINAL_DATE",
                "ISO_ORDINAL_DATE,short",
                "ISO_ORDINAL_DATE,bogus",
                "ISO_WEEK_DATE",
                "ISO_WEEK_DATE,short",
                "ISO_WEEK_DATE,bogus",
                "ISO_INSTANT",
                "ISO_INSTANT,short",
                "ISO_INSTANT,bogus",
                "RFC_1123_DATE_TIME",
                "RFC_1123_DATE_TIME,short",
                "RFC_1123_DATE_TIME,bogus"}) {
            computed(element, ZONED);
        }
        for (String element : new String[] {"choice,0#none|1#one|1<many",
                "choice",
                "choice,bogus",
                "choice,0#{0,number,percent}"}) {
            computed(element, ONE);
        }
        for (String element : new String[] {"list",
                "list,or",
                "list,unit",
                "list,and",
                "list,bogus",
                "list, OR "}) {
            computed(element, LIST);
        }
    }
}
