package com.getpcpanel.template;

import java.time.Clock;
import java.time.DateTimeException;
import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import javax.annotation.Nullable;

import org.apache.commons.lang3.StringUtils;

import io.quarkus.qute.TemplateData;
import io.quarkus.runtime.annotations.RegisterForReflection;
import jakarta.enterprise.context.ApplicationScoped;

/** {@code {{ time.… }}}: the time and date of this computer. */
@ApplicationScoped
public class TimeTemplateNamespace implements TemplateNamespace {
    private static final DateTimeFormatter CLOCK = DateTimeFormatter.ofPattern("HH:mm");
    private static final DateTimeFormatter CLOCK_WITH_SECONDS = DateTimeFormatter.ofPattern("HH:mm:ss");
    private static final DateTimeFormatter HOUR = DateTimeFormatter.ofPattern("HH");
    private static final DateTimeFormatter MINUTE = DateTimeFormatter.ofPattern("mm");
    private static final DateTimeFormatter SECOND = DateTimeFormatter.ofPattern("ss");
    private static final DateTimeFormatter DIGITS = DateTimeFormatter.ofPattern(" HHmmss   ");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("d MMM", Locale.ENGLISH);
    private static final DateTimeFormatter TYPED = DateTimeFormatter.ofPattern("H:mm");

    @Override
    public String name() {
        return "time";
    }

    @Override
    public Class<?> rootType() {
        return Root.class;
    }

    @Override
    public Object root(TemplateScope scope) {
        return new Root(Clock.systemDefaultZone());
    }

    /** The time as the digits of a time display such as a Mackie timecode, whose last three digits are for frames. */
    public static String digits(LocalDateTime now) {
        return DIGITS.format(now);
    }

    static String day(DayOfWeek day) {
        return day.getDisplayName(TextStyle.SHORT, Locale.ENGLISH).toLowerCase(Locale.ROOT);
    }

    @TemplateData
    @RegisterForReflection
    @TemplateDoc("The time and date")
    public static final class Root {
        private final LocalDateTime now;

        Root(Clock clock) {
            now = LocalDateTime.now(clock);
        }

        @TemplateDoc("The time, such as 22:15")
        public String getClock() {
            return CLOCK.format(now);
        }

        @TemplateDoc("The time with seconds, such as 22:15:30")
        public String getClockWithSeconds() {
            return CLOCK_WITH_SECONDS.format(now);
        }

        @TemplateDoc("The hour in two digits, such as 07")
        public String getHour() {
            return HOUR.format(now);
        }

        @TemplateDoc("The minute in two digits, such as 05")
        public String getMinute() {
            return MINUTE.format(now);
        }

        @TemplateDoc("The second in two digits, such as 09")
        public String getSecond() {
            return SECOND.format(now);
        }

        @TemplateDoc("Hours, minutes and seconds at their places on a time display of digits, which shows this by itself")
        public String getDigits() {
            return digits(now);
        }

        @TemplateDoc("The time or date your way, such as get('HH:mm:ss') or get('EEE d MMM yyyy')")
        public LazyMap<String> getPattern() {
            return LazyMap.open(List::of, this::pattern);
        }

        @TemplateDoc("The date, such as 27 Dec")
        public String getDate() {
            return DATE.format(now);
        }

        @TemplateDoc("The day of the week, such as Sunday")
        public String getWeekday() {
            return now.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.ENGLISH);
        }

        @TemplateDoc("Minutes since midnight")
        public long getMinutes() {
            return now.toLocalTime().toSecondOfDay() / 60;
        }

        @TemplateDoc("Whether it is between two times, such as get('22:00-06:00')")
        public LazyMap<Boolean> getBetween() {
            return LazyMap.open(List::of, this::between);
        }

        @TemplateDoc("Whether it is one of these days, such as get('mon,tue')")
        public LazyMap<Boolean> getOn() {
            return LazyMap.open(() -> Arrays.stream(DayOfWeek.values()).map(TimeTemplateNamespace::day).toList(), this::on);
        }

        @Nullable
        private String pattern(String pattern) {
            try {
                return DateTimeFormatter.ofPattern(pattern, Locale.ENGLISH).format(now);
            } catch (IllegalArgumentException | DateTimeException e) {
                return null; // not a pattern (yet), or one for a time zone
            }
        }

        private boolean between(String range) {
            try {
                var from = LocalTime.parse(StringUtils.substringBefore(range, "-").strip(), TYPED);
                var to = LocalTime.parse(StringUtils.substringAfter(range, "-").strip(), TYPED);
                var time = now.toLocalTime();
                return from.isBefore(to) ? !time.isBefore(from) && time.isBefore(to) : !time.isBefore(from) || time.isBefore(to);
            } catch (DateTimeException e) {
                return false;
            }
        }

        private boolean on(String days) {
            var today = day(now.getDayOfWeek());
            return Arrays.stream(days.toLowerCase(Locale.ROOT).split("[,\\s]+")).anyMatch(d -> StringUtils.left(d, 3).equals(today));
        }
    }
}
