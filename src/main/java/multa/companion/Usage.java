package multa.companion;

import com.google.gson.Gson;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;

/** Counts tokens, money and memory. Every request is one line in multa/usage.jsonl. */
final class Usage {
    static final class Entry {
        long time, ms;
        String model;
        String who = "multa";
        /** The player whose private key paid, or nothing for the shared key. */
        String payer;

        int in, cached, out, thought;
        double dollars;
    }

    static final class Sum {
        int requests;
        long in, cached, out, ms;
        double dollars;

        void add(Entry e) {
            requests++;
            in += e.in;
            cached += e.cached;
            out += e.out;
            ms += e.ms;
            dollars += e.dollars;
        }

        @Override
        public String toString() {
            return requests + " requests, " + in + " tokens read (" + (in == 0 ? 0 : 100 * cached / in)
                    + "% from cache), " + out + " written, $" + String.format(Locale.ROOT, "%.4f", dollars)
                    + (requests == 0
                            ? ""
                            : ", " + String.format(Locale.ROOT, "%.1f", ms / 1000.0 / requests) + " s each");
        }
    }

    private static final Path FILE = Settings.CONFIG.resolve("usage.jsonl");
    private static final Gson LINE = new Gson();
    private static final Map<LocalDate, Sum> DAYS = new TreeMap<>();
    private static final Map<LocalDate, Map<String, Sum>> EACH = new TreeMap<>();

    private static final Map<LocalDate, Map<String, Sum>> OWN = new TreeMap<>();

    private static LocalDate day(long time) {
        return Instant.ofEpochMilli(time).atZone(ZoneId.systemDefault()).toLocalDate();
    }

    static void load() {
        DAYS.clear();
        EACH.clear();
        OWN.clear();
        try {
            if (Files.exists(FILE)) {
                for (String l : Files.readAllLines(FILE)) {
                    if (!l.isBlank()) {
                        Entry e = LINE.fromJson(l, Entry.class);
                        book(e);
                    }
                }
            }
        } catch (IOException | RuntimeException e) {
            Companion.LOG.warn("usage.jsonl could not be read completely", e);
        }
    }

    static void add(Entry e) {
        book(e);
        try {
            Files.writeString(FILE, LINE.toJson(e) + "\n", StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException x) {
            Companion.LOG.error("could not write the usage", x);
        }
    }

    private static void book(Entry e) {
        if (e.payer != null) {
            OWN.computeIfAbsent(day(e.time), k -> new TreeMap<>())
                    .computeIfAbsent(e.payer, k -> new Sum())
                    .add(e);
            return;
        }
        DAYS.computeIfAbsent(day(e.time), k -> new Sum()).add(e);
        EACH.computeIfAbsent(day(e.time), k -> new TreeMap<>())
                .computeIfAbsent(e.who, k -> new Sum())
                .add(e);
    }

    /** Today, with the private key of this player. */
    static Sum own(UUID player) {
        return OWN.getOrDefault(LocalDate.now(), Map.of()).getOrDefault(player.toString(), new Sum());
    }

    /** Today, for each multa that used the shared key. */
    static Map<String, Sum> each() {
        return EACH.getOrDefault(LocalDate.now(), Map.of());
    }

    static Sum today() {
        return DAYS.getOrDefault(LocalDate.now(), new Sum());
    }

    static Sum month() {
        Sum out = new Sum();
        LocalDate now = LocalDate.now();
        DAYS.forEach((d, s) -> {
            if (d.getYear() == now.getYear() && d.getMonth() == now.getMonth()) {
                out.requests += s.requests;
                out.in += s.in;
                out.cached += s.cached;
                out.out += s.out;
                out.ms += s.ms;
                out.dollars += s.dollars;
            }
        });
        return out;
    }

    /** A sentence if the money for today or this month is used up. */
    static String over(Multa m) {
        Settings s = Settings.now;
        if (Keys.hasOwn(m.is.player)) {
            double most = s.limit(m.is.player);
            return own(m.is.player).dollars >= most
                    ? "I have used up what I may spend in a day ($" + most + ")."
                    : null;
        }
        if (s.dollarsPerPlayer > 0 && each().getOrDefault(m.name(), new Sum()).dollars >= s.dollarsPerPlayer) {
            return "I have used up what I may spend in a day ($" + s.dollarsPerPlayer
                    + "). Tomorrow I can think again.";
        }
        if (month().dollars >= s.dollarsPerMonth) {
            return "Our budget for this month is used up ($" + s.dollarsPerMonth + ").";
        }
        return today().dollars >= s.dollarsPerDay
                ? "Our budget for today is used up ($" + s.dollarsPerDay + "). Tomorrow I can think again."
                : null;
    }

    /** What may be spent on each day until the end of the month, within the limit for a day. */
    static double pace() {
        LocalDate d = LocalDate.now();
        int left = d.lengthOfMonth() - d.getDayOfMonth() + 1;
        double month = Settings.now.dollarsPerMonth - month().dollars + today().dollars;
        return Math.max(0, Math.min(Settings.now.dollarsPerDay, month / left));
    }

    /** What the multas do by themselves, planning and talking, may take half of the day; the other half is kept for what players want. */
    static boolean spare() {
        return Multa.cur != null && Keys.hasOwn(Multa.cur.is.player) ? over(Multa.cur) == null : today().dollars < pace() / 2;
    }

    private static double talked;
    private static int talks;

    static void talk(double dollars) {
        talked += dollars;
        talks++;
    }

    /** What one answer in a talk costs, measured. */
    static double talk() {
        return Math.max(0.00002, (talked + 0.002) / (talks + 10));
    }

    static List<String> outlook() {
        LocalDate d = LocalDate.now();
        double month = month().dollars, week = 0;
        int days = 0;
        for (int i = 1; i <= 7; i++) {
            Sum s = DAYS.get(d.minusDays(i));
            week += s == null ? 0 : s.dollars;
            days += s == null ? 0 : 1;
        }
        double each = Math.max(today().dollars, days == 0 ? 0 : week / days), left = Math.max(0, Settings.now.dollarsPerMonth - month);
        return List.of(
                String.format(Locale.ROOT, "This month: $%.3f of $%s spent, $%.3f left for %d days. Today: $%.4f of $%s.", month, Settings.now.dollarsPerMonth, left, d.lengthOfMonth() - d.getDayOfMonth() + 1, today().dollars, Settings.now.dollarsPerDay),
                each == 0 ? "Nothing was spent lately." : String.format(Locale.ROOT, "At this pace ($%.4f a day) that lasts %d days.", each, (int) Math.min(999, left / each)),
                String.format(Locale.ROOT, "By themselves they spend at most $%.4f a day now; the rest is kept for you. Change the limits with /multa budget <a day> <a month>.", pace() / 2));
    }

    static List<String> server() {
        Runtime r = Runtime.getRuntime();
        long mb = 1024 * 1024;
        String machine = "";
        try {
            Map<String, Long> m = new TreeMap<>();
            for (String l : Files.readAllLines(Path.of("/proc/meminfo"))) {
                String[] p = l.split("[: ]+");
                m.put(p[0], Long.parseLong(p[1]) / 1024);
            }
            machine = String.format(
                    Locale.ROOT,
                    "Machine: %.1f of %.1f GB in use, ",
                    (m.get("MemTotal") - m.get("MemAvailable")) / 1024.0,
                    m.get("MemTotal") / 1024.0);
        } catch (IOException | RuntimeException e) {
            machine = "Machine: ";
        }
        double load = ManagementFactory.getOperatingSystemMXBean().getSystemLoadAverage(),
                ms = Companion.server.getAverageTickTimeNanos() / 1e6;
        return List.of(
                String.format(
                        Locale.ROOT,
                        "Minecraft: %.1f of %.1f GB memory in use",
                        (r.totalMemory() - r.freeMemory()) / mb / 1024.0,
                        r.maxMemory() / mb / 1024.0),
                machine + String.format(Locale.ROOT, "load %.2f on %d cores", load, r.availableProcessors()),
                String.format(Locale.ROOT, "Speed: %.1f ms per tick (above 50 it starts to lag)", ms));
    }
}
