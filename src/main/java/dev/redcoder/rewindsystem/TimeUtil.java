package dev.redcoder.rewindsystem;

import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class TimeUtil {
    private TimeUtil() {}

    private static final Pattern HMS = Pattern.compile("^(?:(\\d+)h)?(?:(\\d+)m)?(?:(\\d+)s)?$");

    /** ticks -> mm:ss or h:mm:ss */
    public static String format(int ticks) {
        long total = Math.max(0, ticks) / 20;
        long h = total / 3600, m = (total % 3600) / 60, s = total % 60;
        return h > 0 ? String.format("%d:%02d:%02d", h, m, s) : String.format("%02d:%02d", m, s);
    }

    /** Accepts: start, end, 90, 90s, 1m30s, 1h, 01:30, 1:02:03. Returns ticks or null. */
    public static Integer parse(String in, int endTick) {
        if (in == null) return null;
        String s = in.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) return null;
        if (s.equals("start")) return 0;
        if (s.equals("end")) return endTick;
        try {
            long seconds;
            if (s.contains(":")) {
                String[] p = s.split(":");
                if (p.length == 2) seconds = Long.parseLong(p[0]) * 60 + Long.parseLong(p[1]);
                else if (p.length == 3) seconds = Long.parseLong(p[0]) * 3600 + Long.parseLong(p[1]) * 60 + Long.parseLong(p[2]);
                else return null;
            } else if (s.matches("\\d+")) {
                seconds = Long.parseLong(s);
            } else {
                Matcher m = HMS.matcher(s);
                if (!m.matches()) return null;
                seconds = group(m, 1) * 3600 + group(m, 2) * 60 + group(m, 3);
            }
            return (int) Math.min(Integer.MAX_VALUE, seconds * 20);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static long group(Matcher m, int i) {
        String g = m.group(i);
        return g == null ? 0 : Long.parseLong(g);
    }
}
