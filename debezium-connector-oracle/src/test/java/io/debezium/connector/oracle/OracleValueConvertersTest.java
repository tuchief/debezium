/*
 * Copyright Debezium Authors.
 *
 * Licensed under the Apache Software License version 2.0, available at http://www.apache.org/licenses/LICENSE-2.0
 */
package io.debezium.connector.oracle;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.sql.SQLException;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.util.TimeZone;

import org.apache.kafka.connect.data.Field;
import org.apache.kafka.connect.data.Schema;
import org.apache.kafka.connect.data.SchemaBuilder;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import io.debezium.config.Configuration;
import io.debezium.connector.oracle.util.TestHelper;
import io.debezium.jdbc.TemporalPrecisionMode;
import io.debezium.relational.Column;

import oracle.jdbc.OracleTypes;
import oracle.sql.CharacterSet;
import oracle.sql.TIMESTAMP;

/**
 * Unit tests for {@link OracleValueConverters}, specifically verifying that
 * HEXTORAW string decoding respects the database character set.
 *
 * @author Bjorn Aangbaeck
 */
public class OracleValueConvertersTest {

    private OracleValueConverters convertersUtf8;
    private OracleValueConverters convertersLatin1;

    @BeforeEach
    void setUp() {
        final Configuration configuration = TestHelper.defaultConfig().build();
        final OracleConnectorConfig connectorConfig = new OracleConnectorConfig(configuration);

        // Converter with AL32UTF8 database charset (common case)
        final OracleConnection utf8Connection = Mockito.mock(OracleConnection.class);
        Mockito.when(utf8Connection.getNationalCharacterSet()).thenReturn(CharacterSet.make(CharacterSet.AL16UTF16_CHARSET));
        Mockito.when(utf8Connection.getDatabaseCharacterSet()).thenReturn(CharacterSet.make(CharacterSet.AL32UTF8_CHARSET));
        convertersUtf8 = connectorConfig.getAdapter().getValueConverter(connectorConfig, utf8Connection);

        // Converter with WE8ISO8859P1 (Latin-1) database charset
        final OracleConnection latin1Connection = Mockito.mock(OracleConnection.class);
        Mockito.when(latin1Connection.getNationalCharacterSet()).thenReturn(CharacterSet.make(CharacterSet.AL16UTF16_CHARSET));
        Mockito.when(latin1Connection.getDatabaseCharacterSet()).thenReturn(CharacterSet.make(CharacterSet.WE8ISO8859P1_CHARSET));
        convertersLatin1 = connectorConfig.getAdapter().getValueConverter(connectorConfig, latin1Connection);
    }

    @Test
    public void shouldDecodeHexToRawWithLatin1CharacterSet() {
        // "KESKUKSEN LISÄTARVIKE" in Latin-1 bytes
        // K=4b E=45 S=53 K=4b U=55 K=4b S=53 E=45 N=4e ' '=20 L=4c I=49 S=53 Ä=c4 T=54 A=41 R=52 V=56 I=49 K=4b E=45
        final String hexToRaw = "HEXTORAW('4b45534b554b53454e204c4953c454415256494b45')";

        final Column column = Column.editor()
                .name("VENDPARTDESCR1")
                .type("VARCHAR2")
                .jdbcType(OracleTypes.VARCHAR)
                .create();

        final Field field = new Field("VENDPARTDESCR1", 0, SchemaBuilder.string().optional().build());

        final Object result = convertersLatin1.convertString(column, field, hexToRaw);
        assertThat(result).isEqualTo("KESKUKSEN LIS\u00C4TARVIKE");
    }

    @Test
    public void shouldDecodeHexToRawWithLatin1NordicCharacters() {
        // Test all Nordic characters: Å=c5 Ä=c4 Ö=d6 å=e5 ä=e4 ö=f6
        final String hexToRaw = "HEXTORAW('c5c4d6e5e4f6')";

        final Column column = Column.editor()
                .name("DATA")
                .type("VARCHAR2")
                .jdbcType(OracleTypes.VARCHAR)
                .create();

        final Field field = new Field("DATA", 0, SchemaBuilder.string().optional().build());

        final Object result = convertersLatin1.convertString(column, field, hexToRaw);
        assertThat(result).isEqualTo("\u00C5\u00C4\u00D6\u00E5\u00E4\u00F6");
    }

    @Test
    public void shouldDecodeHexToRawWithUtf8CharacterSet() {
        // "ÅÄÖ" in UTF-8 bytes: Å=c385 Ä=c384 Ö=c396
        final String hexToRaw = "HEXTORAW('c385c384c396')";

        final Column column = Column.editor()
                .name("DATA")
                .type("VARCHAR2")
                .jdbcType(OracleTypes.VARCHAR)
                .create();

        final Field field = new Field("DATA", 0, SchemaBuilder.string().optional().build());

        final Object result = convertersUtf8.convertString(column, field, hexToRaw);
        assertThat(result).isEqualTo("\u00C5\u00C4\u00D6");
    }

    @Test
    public void shouldDecodeHexToRawAsciiIdenticallyForBothCharsets() {
        // Pure ASCII is identical in both UTF-8 and Latin-1
        final String hexToRaw = "HEXTORAW('48454c4c4f')"; // "HELLO"

        final Column column = Column.editor()
                .name("DATA")
                .type("VARCHAR2")
                .jdbcType(OracleTypes.VARCHAR)
                .create();

        final Field field = new Field("DATA", 0, SchemaBuilder.string().optional().build());

        assertThat(convertersUtf8.convertString(column, field, hexToRaw)).isEqualTo("HELLO");
        assertThat(convertersLatin1.convertString(column, field, hexToRaw)).isEqualTo("HELLO");
    }

    @Test
    public void shouldNotCorruptLatin1BytesWhenDecodedAsLatin1() {
        // This is the exact bug scenario: byte 0xC4 (Ä in Latin-1) is NOT a valid
        // single-byte UTF-8 sequence. When decoded as UTF-8, it produces U+FFFD
        // (replacement character). When decoded as Latin-1, it correctly produces Ä.
        final String hexToRaw = "HEXTORAW('c4')";

        final Column column = Column.editor()
                .name("DATA")
                .type("VARCHAR2")
                .jdbcType(OracleTypes.VARCHAR)
                .create();

        final Field field = new Field("DATA", 0, SchemaBuilder.string().optional().build());

        final Object result = convertersLatin1.convertString(column, field, hexToRaw);

        // Must be Ä (U+00C4), NOT U+FFFD (replacement character)
        assertThat(result).isEqualTo("\u00C4");
        assertThat(result).isNotEqualTo("\uFFFD");
    }

    private static final byte[] TIMESTAMP_UPPER_BOUND = {
            (byte) 0xC7, (byte) 0xC7, 0x0C, 0x1F, 0x18,
            0x3C, 0x3C, 0x3B, (byte) 0x9A, (byte) 0xC6, 0x18
    };

    @Test
    public void shouldUseJdbcTimeZoneConversionWhenAvailable() throws SQLException {
        final OffsetDateTime timestamp = OffsetDateTime.parse("2018-03-27T01:34:56.007891-11:00");

        final ZonedDateTime result = OracleValueConverters.convertTimestampWithLocalTimeZone(timestamp, null, null);

        assertThat(result).isEqualTo(timestamp.withOffsetSameInstant(ZoneOffset.UTC).toZonedDateTime());
    }

    @Test
    public void shouldApplyDatabaseTimeZoneWhenRawTimestampWithLocalTimeZoneFallsBackToDriver() throws SQLException {
        final oracle.jdbc.OracleConnection connection = mock(oracle.jdbc.OracleConnection.class);
        final oracle.jdbc.internal.OracleConnection internalConnection = mock(oracle.jdbc.internal.OracleConnection.class);
        when(connection.unwrap(oracle.jdbc.internal.OracleConnection.class)).thenReturn(internalConnection);
        when(internalConnection.getDatabaseZoneId()).thenReturn(ZoneId.of("+08:00"));
        when(internalConnection.getSessionZoneId()).thenReturn(ZoneId.of("+08:00"));

        final ZonedDateTime result = OracleValueConverters.convertTimestampWithLocalTimeZone(
                null, connection, TIMESTAMP_UPPER_BOUND);

        assertThat(result.toLocalDateTime()).isEqualTo(LocalDateTime.of(9999, 12, 31, 15, 59, 59, 999999000));
        assertThat(result.getOffset()).isEqualTo(ZoneOffset.UTC);
    }

    @Test
    public void shouldNotSwallowSqlExceptionFromRawTimestampWithLocalTimeZoneFallback() throws SQLException {
        final oracle.jdbc.OracleConnection connection = mock(oracle.jdbc.OracleConnection.class);
        final oracle.jdbc.internal.OracleConnection internalConnection = mock(oracle.jdbc.internal.OracleConnection.class);
        when(connection.unwrap(oracle.jdbc.internal.OracleConnection.class)).thenReturn(internalConnection);
        when(internalConnection.getDatabaseZoneId()).thenThrow(new SQLException("connection failed"));

        assertThatThrownBy(() -> OracleValueConverters.convertTimestampWithLocalTimeZone(
                null, connection, TIMESTAMP_UPPER_BOUND))
                .isInstanceOf(SQLException.class)
                .hasMessage("connection failed");
    }

    @Test
    public void shouldParseOracleTimestampWithZoneWithoutOffset() {
        assertThat(OracleValueConverters.parseTimestampWithZone(
                "9999-12-31 15:59:59.999999000 AD", ZoneOffset.UTC))
                .isEqualTo(ZonedDateTime.of(9999, 12, 31, 15, 59, 59, 999999000, ZoneOffset.UTC));
        assertThat(OracleValueConverters.parseTimestampWithZone(
                "0000-12-31 15:55:00.000000000 AD", ZoneOffset.UTC))
                .isEqualTo(ZonedDateTime.of(0, 12, 31, 15, 55, 0, 0, ZoneOffset.UTC));
    }

    @Test
    public void shouldParseOracleTimestampWithZoneWithOffsetAndEra() {
        assertThat(OracleValueConverters.parseTimestampWithZone(
                "2018-03-27 01:34:56.007891234 -11:00", ZoneOffset.UTC))
                .isEqualTo(ZonedDateTime.of(2018, 3, 27, 1, 34, 56, 7891234, ZoneOffset.ofHours(-11)));
        assertThat(OracleValueConverters.parseTimestampWithZone(
                "0001-01-01 00:00:00.000000000 BC", ZoneOffset.UTC))
                .isEqualTo(ZonedDateTime.of(0, 1, 1, 0, 0, 0, 0, ZoneOffset.UTC));
    }

    @Test
    public void shouldParseOracleTimestampWithZoneWithCompactOffset() {
        assertThat(OracleValueConverters.parseTimestampWithZone(
                "2018-03-27 01:34:56.007891+08:00", ZoneOffset.UTC))
                .isEqualTo(ZonedDateTime.of(2018, 3, 27, 1, 34, 56, 7891000, ZoneOffset.ofHours(8)));
    }

    @Test
    public void shouldParseOracleTimestampWithZoneWithNamedZone() {
        assertThat(OracleValueConverters.parseTimestampWithZone(
                "2018-03-27 01:34:56.007891 Asia/Shanghai", ZoneOffset.UTC))
                .isEqualTo(ZonedDateTime.of(2018, 3, 27, 1, 34, 56, 7891000, ZoneId.of("Asia/Shanghai")));
    }

    @Test
    public void shouldPreserveBcLeapDayWithAndWithoutOffset() {
        assertThat(OracleValueConverters.parseTimestampWithZone(
                "0005-02-29 00:00:00 BC", ZoneOffset.UTC))
                .isEqualTo(ZonedDateTime.of(-4, 2, 29, 0, 0, 0, 0, ZoneOffset.UTC));
        assertThat(OracleValueConverters.parseTimestampWithZone(
                "0005-02-29 00:00:00 +08:00 BC", ZoneOffset.UTC))
                .isEqualTo(ZonedDateTime.of(-4, 2, 29, 0, 0, 0, 0, ZoneOffset.ofHours(8)));
    }

    @Test
    public void shouldRejectBcTimestampWithZeroYearOfEra() {
        assertThatThrownBy(() -> OracleValueConverters.parseTimestampWithZone(
                "0000-12-31 15:55:00 BC", ZoneOffset.UTC))
                .isInstanceOf(DateTimeParseException.class);
    }

    @Test
    public void shouldParseSignedYearWithoutEraAsProlepticYear() {
        assertThat(OracleValueConverters.parseTimestampWithZone(
                "-0004-02-29 00:00:00 +08:00", ZoneOffset.UTC))
                .isEqualTo(ZonedDateTime.of(-4, 2, 29, 0, 0, 0, 0, ZoneOffset.ofHours(8)));
    }

    @Test
    public void shouldRejectSignedYearWithEra() {
        assertThatThrownBy(() -> OracleValueConverters.parseTimestampWithZone(
                "-0005-02-29 00:00:00 BC", ZoneOffset.UTC))
                .isInstanceOf(DateTimeParseException.class);
        assertThatThrownBy(() -> OracleValueConverters.parseTimestampWithZone(
                "-0005-02-29 00:00:00 AD", ZoneOffset.UTC))
                .isInstanceOf(DateTimeParseException.class);
    }

    @Test
    public void shouldUseTimestampStringForAdaptiveMicrosecondsPrecisionMode() {
        final OracleValueConverters converters = createConverters(TemporalPrecisionMode.ADAPTIVE_TIME_MICROSECONDS);
        final Column column = timestampColumn(true);
        final Schema schema = converters.schemaBuilder(column).optional().build();
        final Field field = new Field("PREC_COL", 0, schema);

        assertThat(schema.name()).isEqualTo(TimestampString.SCHEMA_NAME);
        assertThat(converters.converter(column, field)
                .convert(LocalDateTime.of(2018, 3, 27, 12, 34, 56, 123456789)))
                .isEqualTo("2018-03-27T12:34:56.123456789");
    }

    @Test
    public void shouldDecodeTimestampUpperBoundWithoutJdbcLocalDateTimeConversion() {
        assertThat(OracleValueConverters.decodeTimestamp(TIMESTAMP_UPPER_BOUND))
                .isEqualTo(LocalDateTime.of(9999, 12, 31, 23, 59, 59, 999999000));
    }

    @Test
    public void shouldConvertRawTimestampToTimestampString() {
        final OracleValueConverters converters = createConverters();
        final Column column = timestampColumn(true);
        final Field field = timestampField(true, null);

        assertThat(converters.convertTimestampToString(column, field, new TIMESTAMP(TIMESTAMP_UPPER_BOUND)))
                .isEqualTo("9999-12-31T23:59:59.999999000");
    }

    @Test
    public void shouldConvertHexToRawTimestampToTimestampString() {
        final OracleValueConverters converters = createConverters();
        final Column column = timestampColumn(true);
        final Field field = timestampField(true, null);

        assertThat(converters.convertTimestampToString(
                column, field, "HEXTORAW('C7C70C1F183C3C3B9AC618')"))
                .isEqualTo("9999-12-31T23:59:59.999999000");
    }

    @Test
    public void shouldReturnNullForOptionalTimestampString() {
        final OracleValueConverters converters = createConverters();
        final Column column = timestampColumn(true);
        final Field field = timestampField(true, null);

        assertThat(converters.convertTimestampToString(column, field, null)).isNull();
    }

    @Test
    public void shouldUseFallbackForRequiredTimestampStringWithoutSchemaDefault() {
        final OracleValueConverters converters = createConverters();
        final Column column = timestampColumn(false);
        final Field field = timestampField(false, null);

        assertThat(converters.convertTimestampToString(column, field, null))
                .isEqualTo("1970-01-01T00:00:00.000000000");
    }

    @Test
    public void shouldUseSchemaDefaultForRequiredTimestampString() {
        final OracleValueConverters converters = createConverters();
        final Column column = timestampColumn(false);
        final Field field = timestampField(false, "2001-02-03T04:05:06.123456789");

        assertThat(converters.convertTimestampToString(column, field, null))
                .isEqualTo("2001-02-03T04:05:06.123456789");
    }

    @Test
    public void shouldMapZeroTimestampStringToFallback() {
        final OracleValueConverters converters = createConverters();
        final Column column = timestampColumn(true);
        final Field field = timestampField(true, null);

        assertThat(converters.convertTimestampToString(column, field, "0"))
                .isEqualTo("1970-01-01T00:00:00.000000000");
    }

    @Test
    public void shouldPreserveWallClockTimeForJavaSqlTimestamp() {
        final TimeZone originalTimeZone = TimeZone.getDefault();
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Shanghai"));

            final OracleValueConverters converters = createConverters();
            final Column column = timestampColumn(true);
            final Field field = timestampField(true, null);

            assertThat(converters.convertTimestampToString(
                    column, field, java.sql.Timestamp.valueOf(LocalDateTime.of(2018, 3, 27, 12, 34, 56, 125456789))))
                    .isEqualTo("2018-03-27T12:34:56.125456789");
        }
        finally {
            TimeZone.setDefault(originalTimeZone);
        }
    }

    private static OracleValueConverters createConverters() {
        return createConverters(TemporalPrecisionMode.ADAPTIVE);
    }

    private static OracleValueConverters createConverters(TemporalPrecisionMode temporalPrecisionMode) {
        final OracleConnectorConfig config = mock(OracleConnectorConfig.class);
        final OracleConnection connection = mock(OracleConnection.class);
        when(config.getTemporalPrecisionMode()).thenReturn(temporalPrecisionMode);
        when(config.getUnavailableValuePlaceholder()).thenReturn(new byte[0]);
        return new OracleValueConverters(config, connection);
    }

    private static Column timestampColumn(boolean optional) {
        return Column.editor()
                .name("PREC_COL")
                .type("TIMESTAMP(9)")
                .jdbcType(java.sql.Types.TIMESTAMP)
                .length(9)
                .scale(9)
                .optional(optional)
                .create();
    }

    private static Field timestampField(boolean optional, String defaultValue) {
        SchemaBuilder builder = TimestampString.builder();
        if (optional) {
            builder = builder.optional();
        }
        if (defaultValue != null) {
            builder = builder.defaultValue(defaultValue);
        }
        final Schema schema = builder.build();
        return new Field("PREC_COL", 0, schema);
    }
}
