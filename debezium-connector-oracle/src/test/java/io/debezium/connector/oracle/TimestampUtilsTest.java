/*
 * Copyright Debezium Authors.
 *
 * Licensed under the Apache Software License version 2.0, available at http://www.apache.org/licenses/LICENSE-2.0
 */
package io.debezium.connector.oracle;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import org.junit.jupiter.api.Test;

import io.debezium.connector.oracle.util.TimestampUtils;
import io.debezium.doc.FixFor;

/**
 * Unit tests for the {@link TimestampUtils} class.
 *
 * @author Chris Cranford
 */
public class TimestampUtilsTest {

    @Test
    @FixFor("dbz#1508")
    public void testNormalDate() {
        final String value = "TO_DATE('2025-01-02 01:02:03', 'YYYY-MM-DD HH24:MI:SS')";
        final Instant expected = LocalDateTime.of(2025, 1, 2, 1, 2, 3, 0).toInstant(ZoneOffset.UTC);
        assertThat(TimestampUtils.convertTimestampNoZoneToInstant(value)).isEqualTo(expected);
    }

    @Test
    @FixFor("dbz#1508")
    public void testZeroYearDate() {
        final String value = "TO_DATE('0000-01-02 00:00:00', 'YYYY-MM-DD HH24:MI:SS')";
        final Instant expected = LocalDateTime.of(0, 1, 2, 0, 0, 0, 0).toInstant(ZoneOffset.UTC);
        assertThat(TimestampUtils.convertTimestampNoZoneToInstant(value)).isEqualTo(expected);
    }

    @Test
    @FixFor("dbz#1508")
    public void testNormalTimestamp() {
        final String value = "TO_TIMESTAMP('2025-01-02 01:02:03.123456789')";
        final Instant expected = LocalDateTime.of(2025, 1, 2, 1, 2, 3, 123456789).toInstant(ZoneOffset.UTC);
        assertThat(TimestampUtils.convertTimestampNoZoneToInstant(value)).isEqualTo(expected);
    }

    @Test
    @FixFor("dbz#1508")
    public void testZeroYearTimestamp() {
        final String value = "TO_TIMESTAMP('0000-01-02 00:00:00.123456789')";
        final Instant expected = LocalDateTime.of(0, 1, 2, 0, 0, 0, 123456789).toInstant(ZoneOffset.UTC);
        assertThat(TimestampUtils.convertTimestampNoZoneToInstant(value)).isEqualTo(expected);
    }

    @Test
    public void shouldParseLogMinerTimestampWithEra() {
        assertThat(TimestampUtils.convertTimestampStringNoZoneToLocalDateTime(
                "TO_TIMESTAMP('0001-01-01 00:00:00.000000000 AD')"))
                .isEqualTo(LocalDateTime.of(1, 1, 1, 0, 0));
        assertThat(TimestampUtils.convertTimestampStringNoZoneToLocalDateTime(
                "TO_TIMESTAMP('9999-12-31 23:59:59.999999000 AD')"))
                .isEqualTo(LocalDateTime.of(9999, 12, 31, 23, 59, 59, 999999000));
    }

    @Test
    public void shouldParseTimestampWithoutEra() {
        assertThat(TimestampUtils.convertTimestampStringNoZoneToLocalDateTime(
                "TO_TIMESTAMP('0001-01-01 00:00:00.000000000')"))
                .isEqualTo(LocalDateTime.of(1, 1, 1, 0, 0));
        assertThat(TimestampUtils.convertTimestampStringNoZoneToLocalDateTime(
                "TO_TIMESTAMP('2020-02-01 00:00:00.')"))
                .isEqualTo(LocalDateTime.of(2020, 2, 1, 0, 0));
    }

    @Test
    public void shouldMapBcEraToProlepticYearZero() {
        assertThat(TimestampUtils.convertTimestampStringNoZoneToLocalDateTime(
                "TO_TIMESTAMP('0001-01-01 00:00:00.000000000 BC')"))
                .isEqualTo(LocalDateTime.of(0, 1, 1, 0, 0));
    }

    @Test
    public void shouldParseEraSuffixCaseInsensitively() {
        assertThat(TimestampUtils.convertTimestampStringNoZoneToLocalDateTime(
                "TO_TIMESTAMP('2024-01-01 00:00:00.000000000 ad')"))
                .isEqualTo(LocalDateTime.of(2024, 1, 1, 0, 0));
        assertThat(TimestampUtils.convertTimestampStringNoZoneToLocalDateTime(
                "TO_TIMESTAMP('0001-01-01 00:00:00.000000000 bc')"))
                .isEqualTo(LocalDateTime.of(0, 1, 1, 0, 0));
    }

    @Test
    public void shouldReturnNullForNonIsoTextContainingT() {
        assertThat(TimestampUtils.convertTimestampStringNoZoneToLocalDateTime("OCT")).isNull();
        assertThat(TimestampUtils.convertTimestampStringNoZoneToLocalDateTime("SYSTIMESTAMP")).isNull();
        assertThat(TimestampUtils.convertTimestampStringNoZoneToLocalDateTime("CURRENT_TIMESTAMP")).isNull();
    }

    @Test
    public void shouldParseTimestampStringWithNegativeProlepticYear() {
        assertThat(TimestampUtils.convertTimestampStringNoZoneToLocalDateTime(
                "-0004-02-29T00:00:00.000000000"))
                .isEqualTo(LocalDateTime.of(-4, 2, 29, 0, 0, 0, 0));
    }

    @Test
    public void shouldKeepExistingTimestampFunctionWithExplicitFormat() {
        String value = "TO_TIMESTAMP('2018-03-27 12:34:56.125456789', 'YYYY-MM-DD HH24:MI:SS.FF9')";
        assertThat(TimestampUtils.toSqlCompliantFunctionCall(value)).isEqualTo(value);
    }
}
