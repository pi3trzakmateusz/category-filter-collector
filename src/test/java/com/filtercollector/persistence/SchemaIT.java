package com.filtercollector.persistence;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;

import javax.sql.DataSource;

import com.filtercollector.api.ApiQueries;
import com.filtercollector.api.CategoryFiltersDto;
import com.filtercollector.collection.SnapshotWriter;
import com.filtercollector.scraping.ExtractedAttribute;
import com.filtercollector.scraping.ExtractedFilter;
import com.filtercollector.support.PersistenceIntegrationTest;
import com.filtercollector.support.TestData;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.env.Environment;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

@PersistenceIntegrationTest
class SchemaIT {

    @Autowired
    private DataSource dataSource;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private Environment environment;
    @Autowired
    private HostRepository hosts;
    @Autowired
    private CategoryRepository categories;
    @Autowired
    private SnapshotWriter writer;
    @Autowired
    private ApiQueries queries;

    private long categoryId;

    @BeforeEach
    void createCategory() {
        TestData data = new TestData(hosts, categories);
        categoryId = data.category(data.host(TestData.uniqueHost("schema"), "mediamarkt"), "/pl/category/x.html").getId();
    }

    @Nested
    @DisplayName("Flyway owns the schema and Hibernate only validates it")
    class Migrations {

        @Test
        void migrationsBuildTheWholeSchemaOnAnEmptyDatabase() {
            jdbc.execute("drop schema if exists empty_check cascade");
            Flyway flyway = Flyway.configure().dataSource(dataSource).schemas("empty_check")
                    .locations("classpath:db/migration").load();
            try {
                MigrateResult result = flyway.migrate();

                assertThat(result.migrationsExecuted).isEqualTo(1);
                assertThat(flyway.validateWithResult().validationSuccessful).isTrue();
                assertThat(jdbc.queryForList("select table_name from information_schema.tables "
                        + "where table_schema = 'empty_check' order by table_name", String.class))
                        .containsExactly("category", "filter_attribute", "flyway_schema_history", "host", "scrape",
                                "scrape_filter");
                assertThat(flyway.migrate().migrationsExecuted).isZero();
            } finally {
                jdbc.execute("drop schema if exists empty_check cascade");
            }
        }

        @Test
        void hibernateOnlyValidatesTheSchema() {
            assertThat(environment.getProperty("spring.jpa.hibernate.ddl-auto")).isEqualTo("validate");
        }
    }

    @Nested
    @DisplayName("Constraints")
    class Constraints {

        private long insertScrape(String outcome, Integer filterCount) {
            return jdbc.queryForObject("""
                    insert into scrape (category_id, trigger_type, outcome, started_at, finished_at, filter_count)
                    values (?, 'MANUAL', ?, now(), now(), ?) returning id""", Long.class, categoryId, outcome, filterCount);
        }

        private long insertFilter(long scrapeId, int position) {
            return jdbc.queryForObject("insert into scrape_filter (scrape_id, position, name, type) "
                    + "values (?, ?, 'Marka', 'LIST') returning id", Long.class, scrapeId, position);
        }

        private void insertAttribute(long filterId, int position, String value, Integer count) {
            jdbc.update("insert into filter_attribute (filter_id, position, value, product_count) values (?, ?, ?, ?)",
                    filterId, position, value, count);
        }

        @Test
        void successMustHaveAFilterCount() {
            assertThatThrownBy(() -> insertScrape("SUCCESS", null))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("scrape_success_has_count");
        }

        @Test
        void failureMustNotHaveAFilterCount() {
            assertThatThrownBy(() -> insertScrape("BLOCKED", 0))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("scrape_success_has_count");
        }

        @Test
        void successWithZeroFiltersAndFailureWithoutCountAreAllowed() {
            assertThat(insertScrape("SUCCESS", 0)).isPositive();
            assertThat(insertScrape("UNRECOGNISED_STRUCTURE", null)).isPositive();
        }

        @Test
        void unknownOutcomeOrTriggerIsRejected() {
            assertThatThrownBy(() -> insertScrape("RUNNING", null)).isInstanceOf(DataIntegrityViolationException.class);
            assertThatThrownBy(() -> jdbc.update("""
                    insert into scrape (category_id, trigger_type, outcome, started_at, finished_at)
                    values (?, 'WEBHOOK', 'BLOCKED', now(), now())""", categoryId))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }

        @Test
        void attemptCannotFinishBeforeItStarted() {
            assertThatThrownBy(() -> jdbc.update("""
                    insert into scrape (category_id, trigger_type, outcome, started_at, finished_at)
                    values (?, 'MANUAL', 'BLOCKED', now(), now() - interval '1 second')""", categoryId))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("scrape_time_order");
        }

        @Test
        void scrapeOfAnUnknownCategoryIsRejected() {
            assertThatThrownBy(() -> jdbc.update("""
                    insert into scrape (category_id, trigger_type, outcome, started_at, finished_at)
                    values (-1, 'MANUAL', 'BLOCKED', now(), now())"""))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }

        @Test
        void filterPositionsAreUniquePerSnapshotAndStartAtOne() {
            long scrapeId = insertScrape("SUCCESS", 2);
            insertFilter(scrapeId, 1);

            assertThatThrownBy(() -> insertFilter(scrapeId, 1))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("scrape_filter_position_uq");
            assertThatThrownBy(() -> insertFilter(scrapeId, 0)).isInstanceOf(DataIntegrityViolationException.class);
            assertThat(insertFilter(insertScrape("SUCCESS", 1), 1)).isPositive();
        }

        @Test
        void filterTypeIsListOrRange() {
            long scrapeId = insertScrape("SUCCESS", 1);

            assertThatThrownBy(() -> jdbc.update("insert into scrape_filter (scrape_id, position, name, type) "
                    + "values (?, 1, 'Cena', 'SLIDER')", scrapeId)).isInstanceOf(DataIntegrityViolationException.class);
        }

        @Test
        void attributePositionsAreUniquePerFilterAndStartAtOne() {
            long filterId = insertFilter(insertScrape("SUCCESS", 1), 1);
            insertAttribute(filterId, 1, "PHILIPS", 40);

            assertThatThrownBy(() -> insertAttribute(filterId, 1, "JURA", 17))
                    .isInstanceOf(DataIntegrityViolationException.class)
                    .hasMessageContaining("filter_attribute_position_uq");
            assertThatThrownBy(() -> insertAttribute(filterId, 0, "JURA", 17))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }

        @Test
        @DisplayName("a count is null or non-negative")
        void countIsNullOrNonNegative() {
            long filterId = insertFilter(insertScrape("SUCCESS", 1), 1);
            insertAttribute(filterId, 1, "Wysyłka w 24h", null);
            insertAttribute(filterId, 2, "Electrolux", 0);

            assertThatThrownBy(() -> insertAttribute(filterId, 3, "Bosch", -1))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThat(jdbc.queryForList("select product_count from filter_attribute where filter_id = ? order by position",
                    Integer.class, filterId)).containsExactly(null, 0);
        }

        @Test
        @DisplayName("duplicate names are allowed; identity is the position")
        void duplicateNamesAreAllowed() {
            long scrapeId = insertScrape("SUCCESS", 2);
            long first = insertFilter(scrapeId, 1);
            insertFilter(scrapeId, 2);
            insertAttribute(first, 1, "Tak", 1);
            insertAttribute(first, 2, "Tak", 2);

            assertThat(jdbc.queryForObject("select count(*) from scrape_filter where scrape_id = ? and name = 'Marka'",
                    Integer.class, scrapeId)).isEqualTo(2);
        }

        @Test
        @DisplayName("names up to 1000 characters fit, longer ones are rejected")
        void namesUpToOneThousandCharactersFit() {
            long filterId = insertFilter(insertScrape("SUCCESS", 1), 1);
            insertAttribute(filterId, 1, "Ż".repeat(1_000), 1);

            assertThatThrownBy(() -> insertAttribute(filterId, 2, "Ż".repeat(1_001), 1))
                    .isInstanceOf(DataIntegrityViolationException.class);
        }

        @Test
        void hostNamesAndCategoryUrlsAreUnique() {
            String name = TestData.uniqueHost("dup");
            jdbc.update("insert into host (name, retailer, created_at) values (?, 'mediamarkt', now())", name);

            assertThatThrownBy(() -> jdbc.update("insert into host (name, retailer, created_at) values (?, 'x', now())", name))
                    .isInstanceOf(DataIntegrityViolationException.class);
            String url = jdbc.queryForObject("select url from category where id = ?", String.class, categoryId);
            assertThatThrownBy(() -> jdbc.update("insert into category (host_id, url, active, created_at) "
                    + "select host_id, url, true, now() from category where id = ?", categoryId))
                    .isInstanceOf(DataIntegrityViolationException.class);
            assertThat(url).startsWith("https://schema-");
        }
    }

    @Nested
    @DisplayName("Round trips through JPA")
    class RoundTrips {

        @Test
        @DisplayName("Polish diacritics are stored byte-exact")
        void diacriticsRoundTripByteExact() {
            List<String> names = List.of("ŁĄCZENIE PÓL GRZEJNYCH", "Żeliwny", "Gazowo-indukcyjna ćśźńó");
            long snapshotId = writer.saveSuccess(categoryId, TriggerType.MANUAL, Instant.parse("2026-12-02T03:00:00Z"),
                    Instant.parse("2026-12-02T03:00:01Z"), List.of(
                            ExtractedFilter.list(names.get(0), null, List.of(new ExtractedAttribute("Tak", 257))),
                            ExtractedFilter.list("RUSZT PŁYTY GRZEWCZEJ", null, List.of(
                                    new ExtractedAttribute(names.get(1), 185), new ExtractedAttribute(names.get(2), 8)))))
                    .getId();

            CategoryFiltersDto read = queries.snapshotFilters(categoryId, snapshotId);

            assertThat(read.filters().get(0).name()).isEqualTo(names.get(0));
            assertThat(read.filters().get(1).attributes().get(0).value()).isEqualTo(names.get(1));
            assertThat(read.filters().get(1).attributes().get(1).value()).isEqualTo(names.get(2));
            String storedHex = jdbc.queryForObject("select encode(convert_to(name, 'UTF8'), 'hex') from scrape_filter "
                    + "where scrape_id = ? and position = 1", String.class, snapshotId);
            assertThat(storedHex).isEqualTo(HexFormat.of().formatHex(names.get(0).getBytes(StandardCharsets.UTF_8)));
        }

        @Test
        @DisplayName("float range bounds keep every digit")
        void rangeBoundsAreExact() {
            long snapshotId = writer.saveSuccess(categoryId, TriggerType.SCHEDULED, Instant.parse("2026-12-02T03:00:00Z"),
                    Instant.parse("2026-12-02T03:00:01Z"), List.of(ExtractedFilter.range("Cena", "zł",
                            new BigDecimal("255.16000366210938"), new BigDecimal("15999")))).getId();

            CategoryFiltersDto read = queries.snapshotFilters(categoryId, snapshotId);

            assertThat(read.filters().getFirst().minValue().toPlainString()).isEqualTo("255.16000366210938");
            assertThat(read.filters().getFirst().maxValue()).isEqualByComparingTo("15999");
            assertThat(jdbc.queryForObject("select min_value::text from scrape_filter where scrape_id = ?", String.class,
                    snapshotId)).isEqualTo("255.16000366210938");
        }

        @Test
        void timestampsAreStoredInUtcWithMicrosecondPrecision() {
            Instant startedAt = Instant.parse("2026-12-02T03:00:41.120123Z");
            Instant finishedAt = Instant.parse("2026-12-02T03:00:41.402456Z");
            long snapshotId = writer.saveSuccess(categoryId, TriggerType.SCHEDULED, startedAt, finishedAt, List.of()).getId();

            assertThat(queries.snapshotFilters(categoryId, snapshotId).scrapedAt()).isEqualTo(finishedAt);
            assertThat(jdbc.queryForObject("select to_char(started_at at time zone 'UTC', 'YYYY-MM-DD\"T\"HH24:MI:SS.US') "
                    + "from scrape where id = ?", String.class, snapshotId)).isEqualTo("2026-12-02T03:00:41.120123");
        }
    }
}
