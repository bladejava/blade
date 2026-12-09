package dev.bladejava.internal.model;

import dev.bladejava.Write;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.BitSet;
import java.util.regex.Pattern;

/** A cron line: minute, hour, day of the month, month and day of the week, in UTC. */
public record Cron(BitSet minutes, BitSet hours, BitSet days, BitSet months, BitSet weekdays, boolean eitherDay) {
    private static final Pattern PART = Pattern.compile("(\\*|(\\d{1,2})(?:-(\\d{1,2}))?)(?:/(\\d{1,2}))?");
    private static final int LONGEST_GAP = 366 * 8; // days between two 29ths of February around 2100

    /** Fails when it is not a cron line, or its time never comes. */
    public static Cron of(String line) {
        var fields = line.strip().split("\\s+");
        if (fields.length != 5) throw wrong(line);
        var weekdays = field(line, fields[4], 0, 7);
        if (weekdays.get(7)) weekdays.set(0);
        var cron = new Cron(field(line, fields[0], 0, 59), field(line, fields[1], 0, 23), field(line, fields[2], 1, 31),
                field(line, fields[3], 1, 12), weekdays, !fields[2].startsWith("*") && !fields[4].startsWith("*"));
        cron.after(Instant.EPOCH);
        return cron;
    }

    private static BitSet field(String line, String text, int least, int most) {
        var values = new BitSet();
        for (var part : text.split(",", -1)) {
            var match = PART.matcher(part);
            if (!match.matches()) throw wrong(line);
            boolean all = match.group(1).equals("*");
            int from = all ? least : Integer.parseInt(match.group(2));
            int step = match.group(4) == null ? 1 : Integer.parseInt(match.group(4));
            int to = match.group(3) != null ? Integer.parseInt(match.group(3)) : all || match.group(4) != null ? most : from;
            if (from < least || to > most || from > to || step == 0) throw wrong(line);
            for (int value = from; value <= to; value += step) values.set(value);
        }
        return values;
    }

    private static IllegalStateException wrong(String line) {
        return new IllegalStateException("at = \"" + line + "\" is not a cron line. Write minute, hour, day, month and weekday "
                + "as numbers, in UTC, as in \"0 9 * * 1-5\" or \"*/10 * * * *\".");
    }

    /** The next such minute after this time. */
    public Instant after(Instant time) {
        var start = time.truncatedTo(ChronoUnit.MINUTES).plus(1, ChronoUnit.MINUTES).atOffset(ZoneOffset.UTC);
        var day = start.toLocalDate();
        for (int i = 0; i <= LONGEST_GAP; i++, day = day.plusDays(1)) {
            if (!has(day)) continue;
            int first = i == 0 ? start.getHour() * 60 + start.getMinute() : 0;
            for (int minute = first; minute < 24 * 60; minute++) {
                if (hours.get(minute / 60) && minutes.get(minute % 60)) {
                    return day.atStartOfDay().plusMinutes(minute).toInstant(ZoneOffset.UTC);
                }
            }
        }
        throw new IllegalStateException("The day of this cron line never comes");
    }

    /** As cron has it: when both the day and the weekday are given, either will do. */
    private boolean has(LocalDate date) {
        boolean day = days.get(date.getDayOfMonth());
        boolean weekday = weekdays.get(date.getDayOfWeek().getValue() % 7);
        return months.get(date.getMonthValue()) && (eitherDay ? day || weekday : day && weekday);
    }
}
