package com.jdogo.core.doc;

/**
 * Spec 2.2 time columns ({@code +t} and {@code +t3}): canonical UTC timestamps stored as differences.
 *
 * <p>Integer calendar arithmetic (proleptic Gregorian, UTC), identical in every SDK, so a timestamp always
 * comes back as the exact same string. {@code java.time} is not used: it accepts and normalizes forms
 * (offsets, leap-second smearing, variable fraction digits) that would not round-trip.
 */
public final class DocTime {

    /** Unit of a {@code +t} column: whole seconds since 1970-01-01T00:00:00Z. */
    public static final int SECONDS = 0;
    /** Unit of a {@code +t3} column: milliseconds since 1970-01-01T00:00:00Z. */
    public static final int MILLIS = 3;

    private static final int[] DAYS_IN_MONTH = {31, 28, 31, 30, 31, 30, 31, 31, 30, 31, 30, 31};
    static final long MIN_SECONDS = daysFromCivil(1, 1, 1) * 86400L;
    static final long MAX_SECONDS = daysFromCivil(9999, 12, 31) * 86400L + 86399L;

    private DocTime() {
    }

    static long daysFromCivil(long y, long m, long d) {
        y -= m <= 2 ? 1 : 0;
        long era = Math.floorDiv(y, 400);
        long yoe = y - era * 400;
        long doy = (153 * (m > 2 ? m - 3 : m + 9) + 2) / 5 + d - 1;
        long doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
        return era * 146097 + doe - 719468;
    }

    /**
     * The unit and value of a canonical UTC timestamp, packed as {@code [unit, value]}:
     * {@code YYYY-MM-DDTHH:MM:SSZ} gives {@code [0, seconds since 1970]},
     * {@code YYYY-MM-DDTHH:MM:SS.sssZ} gives {@code [3, milliseconds since 1970]}.
     * Null for anything else, including dates that do not exist, leap seconds and years before 0001.
     */
    public static long[] parse(String s) {
        int n = s.length();
        if (n != 20 && n != 24) return null;
        int unit = n == 20 ? SECONDS : MILLIS;
        long v = value(s, unit);
        return v == NOT_TIME ? null : new long[]{unit, v};
    }

    /** What {@link #value} returns for text that is not a canonical timestamp of the asked unit. */
    static final long NOT_TIME = Long.MIN_VALUE;

    /**
     * The value of a canonical timestamp of the given unit, without allocating: the second element of
     * {@link #parse}, or {@link #NOT_TIME} when {@code parse} gives null or the other unit. Valid values are
     * far inside the long range, so the marker cannot be a value.
     */
    static long value(String s, int unit) {
        int n = s.length();
        if (n != (unit == SECONDS ? 20 : 24)) return NOT_TIME;
        if (s.charAt(4) != '-' || s.charAt(7) != '-' || s.charAt(10) != 'T' || s.charAt(13) != ':'
                || s.charAt(16) != ':' || s.charAt(n - 1) != 'Z') return NOT_TIME;
        if (n == 24 && s.charAt(19) != '.') return NOT_TIME;
        int y = digits(s, 0, 4), mo = digits(s, 5, 2), d = digits(s, 8, 2);
        int h = digits(s, 11, 2), mi = digits(s, 14, 2), sec = digits(s, 17, 2);
        int ms = n == 24 ? digits(s, 20, 3) : 0;
        if (y < 1 || mo < 1 || mo > 12 || h < 0 || h > 23 || mi < 0 || mi > 59 || sec < 0 || sec > 59 || ms < 0) return NOT_TIME;
        boolean leap = y % 4 == 0 && (y % 100 != 0 || y % 400 == 0);
        int dim = mo == 2 && leap ? 29 : DAYS_IN_MONTH[mo - 1];
        if (d < 1 || d > dim) return NOT_TIME;
        long seconds = daysFromCivil(y, mo, d) * 86400L + h * 3600L + mi * 60L + sec;
        return n == 20 ? seconds : seconds * 1000 + ms;
    }

    /** ASCII digits only; -1 when any character is not one. */
    private static int digits(String s, int at, int len) {
        int v = 0;
        for (int i = at; i < at + len; i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') return -1;
            v = v * 10 + (c - '0');
        }
        return v;
    }

    /** The canonical string for a {@code +t} or {@code +t3} value, or null outside the years 0001-9999. */
    public static String format(int unit, long value) {
        long seconds = unit == SECONDS ? value : Math.floorDiv(value, 1000L);
        long millis = unit == SECONDS ? 0 : Math.floorMod(value, 1000L);
        if (seconds < MIN_SECONDS || seconds > MAX_SECONDS) return null;
        long days = Math.floorDiv(seconds, 86400L);
        long rem = seconds - days * 86400L;
        long z = days + 719468;
        long era = Math.floorDiv(z, 146097);
        long doe = z - era * 146097;
        long yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
        long doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
        long mp = (5 * doy + 2) / 153;
        long d = doy - (153 * mp + 2) / 5 + 1;
        long m = mp < 10 ? mp + 3 : mp - 9;
        long y = yoe + era * 400 + (m <= 2 ? 1 : 0);
        StringBuilder sb = new StringBuilder(24);
        pad(sb, y, 4).append('-');
        pad(sb, m, 2).append('-');
        pad(sb, d, 2).append('T');
        pad(sb, rem / 3600, 2).append(':');
        pad(sb, rem / 60 % 60, 2).append(':');
        pad(sb, rem % 60, 2);
        if (unit == MILLIS) pad(sb.append('.'), millis, 3);
        return sb.append('Z').toString();
    }

    /**
     * {@link #format} for the cells of one decoding column: the same text, but the {@code YYYY-MM-DDT} part is
     * kept and reused while the day stays the same, which is the usual case for consecutive rows. Not shared
     * between threads (each decode builds its own columns).
     */
    static final class ColumnFormatter {
        private final char[] buf = new char[24];
        private long day = Long.MIN_VALUE;

        /** The canonical string, or null outside the years 0001-9999, as {@link #format}. */
        String format(int unit, long value) {
            long seconds = unit == SECONDS ? value : Math.floorDiv(value, 1000L);
            if (seconds < MIN_SECONDS || seconds > MAX_SECONDS) return null;
            long days = Math.floorDiv(seconds, 86400L);
            char[] b = buf;
            if (days != day) {
                long z = days + 719468;
                long era = Math.floorDiv(z, 146097);
                long doe = z - era * 146097;
                long yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365;
                long doy = doe - (365 * yoe + yoe / 4 - yoe / 100);
                long mp = (5 * doy + 2) / 153;
                int d = (int) (doy - (153 * mp + 2) / 5 + 1);
                int m = (int) (mp < 10 ? mp + 3 : mp - 9);
                int y = (int) (yoe + era * 400 + (m <= 2 ? 1 : 0));
                b[0] = (char) ('0' + y / 1000);
                b[1] = (char) ('0' + y / 100 % 10);
                b[2] = (char) ('0' + y / 10 % 10);
                b[3] = (char) ('0' + y % 10);
                b[4] = '-';
                two(b, 5, m);
                b[7] = '-';
                two(b, 8, d);
                b[10] = 'T';
                b[13] = ':';
                b[16] = ':';
                day = days;
            }
            int rem = (int) (seconds - days * 86400L);
            two(b, 11, rem / 3600);
            two(b, 14, rem / 60 % 60);
            two(b, 17, rem % 60);
            if (unit == SECONDS) {
                b[19] = 'Z';
                return new String(b, 0, 20);
            }
            int millis = (int) (value - seconds * 1000L);
            b[19] = '.';
            b[20] = (char) ('0' + millis / 100);
            b[21] = (char) ('0' + millis / 10 % 10);
            b[22] = (char) ('0' + millis % 10);
            b[23] = 'Z';
            return new String(b, 0, 24);
        }

        private static void two(char[] b, int at, int v) {
            b[at] = (char) ('0' + v / 10);
            b[at + 1] = (char) ('0' + v % 10);
        }
    }

    private static StringBuilder pad(StringBuilder sb, long v, int width) {
        String s = Long.toString(v);
        for (int i = s.length(); i < width; i++) sb.append('0');
        return sb.append(s);
    }
}
