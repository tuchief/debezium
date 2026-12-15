/*
 * Copyright Debezium Authors.
 *
 * Licensed under the Apache Software License version 2.0, available at http://www.apache.org/licenses/LICENSE-2.0
 */
package io.debezium.connector.oracle.util;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoField;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * @author Chris Cranford
 */
public final class TimestampUtils {

    private static final ZoneId GMT_ZONE_ID = ZoneId.of("GMT");

    private static final DateTimeFormatter TIMESTAMP_FORMATTER = new DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .appendPattern("uuuu-MM-dd HH:mm:ss")
            .optionalStart()
            .appendPattern(".")
            .appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, false)
            .optionalEnd()
            .toFormatter(Locale.ENGLISH);

    private static final DateTimeFormatter TIMESTAMP_ISO_FORMATTER = new DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .appendPattern("uuuu-MM-dd'T'HH:mm:ss")
            .optionalStart()
            .appendPattern(".")
            .appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, false)
            .optionalEnd()
            .toFormatter(Locale.ENGLISH);

    private static final DateTimeFormatter TIMESTAMP_WITH_ERA_FORMATTER = new DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .appendPattern("yyyy-MM-dd HH:mm:ss")
            .optionalStart()
            .appendPattern(".")
            .appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, false)
            .optionalEnd()
            .appendPattern(" G")
            .toFormatter(Locale.ENGLISH);

    private static final DateTimeFormatter TIMESTAMP_AM_PM_SHORT_FORMATTER = new DateTimeFormatterBuilder()
            .parseCaseInsensitive()
            .appendPattern("dd-MMM-yy hh.mm.ss")
            .optionalStart()
            .appendPattern(".")
            .appendFraction(ChronoField.NANO_OF_SECOND, 0, 9, false)
            .optionalEnd()
            .appendPattern(" a")
            .toFormatter(Locale.ENGLISH);

    private static final Pattern TO_TIMESTAMP = Pattern.compile(
            "TO_TIMESTAMP\\(\\s*'(.*?)'\\s*(?:,\\s*'(.*?)'\\s*)?\\)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern TO_DATE = Pattern.compile("TO_DATE\\('(.*)',[ ]*'(.*)'\\)", Pattern.CASE_INSENSITIVE);
    private static final Pattern ISO_TIMESTAMP = Pattern.compile(
            "[+-]?\\d{4,}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}(?:\\.\\d{0,9})?");

    /**
     * Convert the supplied timestamp without a timezone.
     *
     * @param value the string-value to be converted
     * @return the returned converted value or {@code null} if the value could not be converted
     */
    public static Instant convertTimestampNoZoneToInstant(String value) {
        final LocalDateTime dateTime = convertTimestampStringNoZoneToLocalDateTime(value);
        if (dateTime != null) {
            return dateTime.atZone(GMT_ZONE_ID).toInstant();
        }

        final Matcher toDateMatcher = TO_DATE.matcher(value);
        if (toDateMatcher.matches()) {
            final DateTimeFormatter formatter = resolveToDateFormatter(value);
            return LocalDateTime.from(formatter.parse(toDateMatcher.group(1))).atZone(GMT_ZONE_ID).toInstant();
        }

        // Unable to resolve value
        return null;
    }

    /**
     * Convert an Oracle LogMiner timestamp string without a time zone to a local date-time.
     *
     * @param value the timestamp text or {@code TO_TIMESTAMP} function call
     * @return the parsed local date-time, or {@code null} when the input is not a supported timestamp form
     * @throws DateTimeParseException if a recognized timestamp cannot be parsed
     */
    public static LocalDateTime convertTimestampStringNoZoneToLocalDateTime(String value) {
        final Matcher toTimestampMatcher = TO_TIMESTAMP.matcher(value);
        final boolean isTimestampFunction = toTimestampMatcher.matches();
        final String timestampText;
        if (isTimestampFunction) {
            timestampText = toTimestampMatcher.group(1).trim();
        }
        else {
            timestampText = value.trim();
        }

        if (timestampText.indexOf(" AM") > 0 || timestampText.indexOf(" PM") > 0) {
            return LocalDateTime.from(TIMESTAMP_AM_PM_SHORT_FORMATTER.parse(timestampText));
        }
        if (hasEra(timestampText)) {
            return LocalDateTime.from(TIMESTAMP_WITH_ERA_FORMATTER.parse(timestampText));
        }
        if (ISO_TIMESTAMP.matcher(timestampText).matches()) {
            return LocalDateTime.from(TIMESTAMP_ISO_FORMATTER.parse(timestampText));
        }
        if (isTimestampFunction || timestampText.matches("\\d{4,}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2}(?:\\.\\d{1,9})?")) {
            final DateTimeFormatter formatter = resolveToTimestampFormatter(value, timestampText);
            return LocalDateTime.from(formatter.parse(timestampText));
        }
        return null;
    }

    /**
     * Converts the supplied string-value into a SQL compliant {@code TO_TIMESTAMP} string.
     *
     * @param value the string-value to be converted
     * @return the {@code TO_TIMESTAMP} function call
     */
    public static String toSqlCompliantFunctionCall(String value) {
        final Matcher timestampMatcher = TO_TIMESTAMP.matcher(value);
        if (timestampMatcher.matches()) {
            String text = timestampMatcher.group(1);
            if (timestampMatcher.group(2) != null) {
                return value;
            }
            if (text.indexOf(" AM") > 0 || text.indexOf(" PM") > 0) {
                return "TO_TIMESTAMP('" + text + "', 'YYYY-MM-DD HH24:MI:SS.FF A')";
            }
            if (hasEra(text)) {
                return "TO_TIMESTAMP('" + text + "', 'YYYY-MM-DD HH24:MI:SS.FF9 AD')";
            }
            return "TO_TIMESTAMP('" + text + "', 'YYYY-MM-DD HH24:MI:SS.FF')";
        }

        final Matcher dateMatcher = TO_DATE.matcher(value);
        if (dateMatcher.matches()) {
            // TO_DATE is already properly formatted.
            return value;
        }
        return null;
    }

    private static boolean hasEra(String value) {
        final String upperCaseValue = value.toUpperCase(Locale.ENGLISH);
        return upperCaseValue.endsWith(" AD") || upperCaseValue.endsWith(" BC");
    }

    private static DateTimeFormatter resolveToTimestampFormatter(String value, String matchedText) {
        Objects.requireNonNull(value);

        final DateTimeFormatter baseFormatter;
        if (matchedText.indexOf(" AM") > 0 || matchedText.indexOf(" PM") > 0) {
            baseFormatter = TIMESTAMP_AM_PM_SHORT_FORMATTER;
        }
        else {
            baseFormatter = TIMESTAMP_FORMATTER;
        }

        if (value.startsWith("TO_TIMESTAMP('0000-")) {
            // Lenient resolution allows for 0 year
            return baseFormatter.withResolverStyle(ResolverStyle.LENIENT);
        }
        return baseFormatter;
    }

    private static DateTimeFormatter resolveToDateFormatter(String value) {
        Objects.requireNonNull(value);

        if (value.startsWith("TO_DATE('0000-")) {
            // Lenient resolution allows for 0 year
            return TIMESTAMP_FORMATTER.withResolverStyle(ResolverStyle.LENIENT);
        }
        return TIMESTAMP_FORMATTER;
    }

    private TimestampUtils() {
    }
}
