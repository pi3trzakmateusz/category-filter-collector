package com.filtercollector.collection;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;

import com.filtercollector.persistence.CategoryRepository;
import com.filtercollector.persistence.HostRepository;
import com.filtercollector.persistence.ScrapeEntity;
import com.filtercollector.persistence.ScrapeFilterEntity;
import com.filtercollector.persistence.ScrapeFilterRepository;
import com.filtercollector.persistence.TriggerType;
import com.filtercollector.scraping.ExtractedAttribute;
import com.filtercollector.scraping.ExtractedFilter;
import com.filtercollector.scraping.FilterType;
import com.filtercollector.scraping.ScrapeOutcome;
import com.filtercollector.support.PersistenceIntegrationTest;
import com.filtercollector.support.TestData;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.support.TransactionTemplate;

@PersistenceIntegrationTest
class SnapshotWriterIT {

    private static final Instant STARTED = Instant.parse("2026-12-02T03:00:00Z");
    private static final Instant FINISHED = Instant.parse("2026-12-02T03:00:02.5Z");

    private static final List<ExtractedFilter> COFFEE = List.of(
            ExtractedFilter.list("Promocje i oferty MediaMarkt", null, List.of(
                    new ExtractedAttribute("Cyber Week", 82), new ExtractedAttribute("MediaMarkt poleca", 14),
                    new ExtractedAttribute("Nowości", 7))),
            ExtractedFilter.range("Cena", "zł", new BigDecimal("284"), new BigDecimal("10899")),
            ExtractedFilter.list("Marka", null, List.of(
                    new ExtractedAttribute("PHILIPS", 40), new ExtractedAttribute("DE LONGHI", 14),
                    new ExtractedAttribute("JURA", 17), new ExtractedAttribute("DELONGHI", 39))),
            ExtractedFilter.list("Dostępność", null, List.of(new ExtractedAttribute("Wysyłka natychmiastowa", 154))));

    @Autowired
    private SnapshotWriter writer;
    @Autowired
    private HostRepository hosts;
    @Autowired
    private CategoryRepository categories;
    @Autowired
    private ScrapeFilterRepository scrapeFilters;
    @Autowired
    private JdbcTemplate jdbc;
    @Autowired
    private TransactionTemplate transactions;

    private long categoryId;

    @BeforeEach
    void createCategory() {
        TestData data = new TestData(hosts, categories);
        categoryId = data.category(data.host(TestData.uniqueHost("writer"), "mediamarkt"), "/pl/category/x.html").getId();
    }

    private int rows(String sql) {
        return jdbc.queryForObject(sql, Integer.class, categoryId);
    }

    private int scrapeRows() {
        return rows("select count(*) from scrape where category_id = ?");
    }

    private int filterRows() {
        return rows("select count(*) from scrape_filter f join scrape s on s.id = f.scrape_id where s.category_id = ?");
    }

    private int attributeRows() {
        return rows("select count(*) from filter_attribute a join scrape_filter f on f.id = a.filter_id "
                + "join scrape s on s.id = f.scrape_id where s.category_id = ?");
    }

    @Nested
    @DisplayName("Snapshots")
    class Snapshots {

        @Test
        void snapshotRowHoldsOutcomeTimesTriggerAndFilterCount() {
            ScrapeEntity saved = writer.saveSuccess(categoryId, TriggerType.SCHEDULED, STARTED, FINISHED, COFFEE);

            Map<String, Object> row = jdbc.queryForMap("select * from scrape where id = ?", saved.getId());
            assertThat(row.get("outcome")).isEqualTo("SUCCESS");
            assertThat(row.get("trigger_type")).isEqualTo("SCHEDULED");
            assertThat(row.get("filter_count")).isEqualTo(4);
            assertThat(row.get("http_status")).isNull();
            assertThat(row.get("message")).isNull();
            assertThat(((Timestamp) row.get("finished_at")).toInstant()).isEqualTo(FINISHED);
        }

        @Test
        @DisplayName("positions are 1-based and contiguous for filters and for attributes within each filter")
        void positionsAreOneBasedAndContiguous() {
            long snapshotId = writer.saveSuccess(categoryId, TriggerType.MANUAL, STARTED, FINISHED, COFFEE).getId();

            assertThat(jdbc.queryForList("select position from scrape_filter where scrape_id = ? order by position",
                    Integer.class, snapshotId)).containsExactly(1, 2, 3, 4);
            assertThat(jdbc.queryForList("""
                    select f.position || ':' || a.position from filter_attribute a join scrape_filter f on f.id = a.filter_id
                    where f.scrape_id = ? order by f.position, a.position""", String.class, snapshotId))
                    .containsExactly("1:1", "1:2", "1:3", "3:1", "3:2", "3:3", "3:4", "4:1");
        }

        @Test
        @DisplayName("stored and read back in display order, never alphabetically")
        void readBackInDisplayOrder() {
            long snapshotId = writer.saveSuccess(categoryId, TriggerType.MANUAL, STARTED, FINISHED, COFFEE).getId();

            List<ScrapeFilterEntity> filters = transactions.execute(status -> {
                List<ScrapeFilterEntity> read = scrapeFilters.findWithAttributesByScrapeId(snapshotId);
                read.forEach(filter -> filter.getAttributes().size());
                return read;
            });

            assertThat(filters).extracting(ScrapeFilterEntity::getName)
                    .containsExactly("Promocje i oferty MediaMarkt", "Cena", "Marka", "Dostępność");
            assertThat(filters.get(2).getAttributes()).extracting(a -> a.getValue())
                    .containsExactly("PHILIPS", "DE LONGHI", "JURA", "DELONGHI");
            assertThat(filters.get(1).getType()).isEqualTo(FilterType.RANGE);
            assertThat(filters.get(1).getAttributes()).isEmpty();
            assertThat(filters.get(1).getUnit()).isEqualTo("zł");
            assertThat(filters.get(1).getMinValue()).isEqualByComparingTo("284");
        }

        @Test
        void readOrderFollowsPositionNotInsertionOrder() {
            long snapshotId = jdbc.queryForObject("""
                    insert into scrape (category_id, trigger_type, outcome, started_at, finished_at, filter_count)
                    values (?, 'MANUAL', 'SUCCESS', now(), now(), 3) returning id""", Long.class, categoryId);
            for (int position : new int[] {3, 1, 2}) {
                long filterId = jdbc.queryForObject("insert into scrape_filter (scrape_id, position, name, type) "
                        + "values (?, ?, ?, 'LIST') returning id", Long.class, snapshotId, position, "F" + position);
                jdbc.update("insert into filter_attribute (filter_id, position, value, product_count) values (?, 2, 'b', 1)",
                        filterId);
                jdbc.update("insert into filter_attribute (filter_id, position, value, product_count) values (?, 1, 'z', 1)",
                        filterId);
            }

            List<ScrapeFilterEntity> filters = transactions.execute(status -> {
                List<ScrapeFilterEntity> read = scrapeFilters.findWithAttributesByScrapeId(snapshotId);
                read.forEach(filter -> filter.getAttributes().size());
                return read;
            });

            assertThat(filters).extracting(ScrapeFilterEntity::getPosition).containsExactly(1, 2, 3);
            assertThat(filters).allSatisfy(filter ->
                    assertThat(filter.getAttributes()).extracting(a -> a.getValue()).containsExactly("z", "b"));
        }

        @Test
        @DisplayName("a missing count is SQL NULL and an explicit zero is 0")
        void nullAndZeroCountsAreStoredDistinctly() {
            long snapshotId = writer.saveSuccess(categoryId, TriggerType.MANUAL, STARTED, FINISHED, List.of(
                    ExtractedFilter.list("Status", null, List.of(new ExtractedAttribute("Wysyłka w 24h", null),
                            new ExtractedAttribute("Electrolux", 0))))).getId();

            assertThat(jdbc.queryForList("""
                    select coalesce(a.product_count::text, 'NULL') from filter_attribute a
                    join scrape_filter f on f.id = a.filter_id where f.scrape_id = ? order by a.position""",
                    String.class, snapshotId)).containsExactly("NULL", "0");
        }

        @Test
        @DisplayName("an empty snapshot stores filter_count 0 and no filter rows")
        void emptySnapshotHasNoFilterRows() {
            ScrapeEntity saved = writer.saveSuccess(categoryId, TriggerType.MANUAL, STARTED, FINISHED, List.of());

            assertThat(saved.getFilterCount()).isZero();
            assertThat(filterRows()).isZero();
            assertThat(scrapeRows()).isEqualTo(1);
        }

        @Test
        @DisplayName("duplicate names in one snapshot are stored at their own positions")
        void duplicateNamesAreStored() {
            long snapshotId = writer.saveSuccess(categoryId, TriggerType.MANUAL, STARTED, FINISHED, List.of(
                    ExtractedFilter.list("Marka", null, List.of(new ExtractedAttribute("Tak", 1), new ExtractedAttribute("Tak", 2))),
                    ExtractedFilter.list("Marka", null, List.of(new ExtractedAttribute("Tak", 3))))).getId();

            assertThat(jdbc.queryForList("select name from scrape_filter where scrape_id = ? order by position",
                    String.class, snapshotId)).containsExactly("Marka", "Marka");
            assertThat(attributeRows()).isEqualTo(3);
        }
    }

    @Nested
    @DisplayName("Failed attempts")
    class Failures {

        @Test
        void failureIsStoredWithReasonStatusAndMessageButWithoutFilters() {
            ScrapeEntity saved = writer.saveFailure(categoryId, TriggerType.SCHEDULED, STARTED, FINISHED,
                    ScrapeOutcome.BLOCKED, 403, "Anti-bot challenge detected (cf-mitigated: challenge)");

            Map<String, Object> row = jdbc.queryForMap("select * from scrape where id = ?", saved.getId());
            assertThat(row.get("outcome")).isEqualTo("BLOCKED");
            assertThat(row.get("http_status")).isEqualTo(403);
            assertThat(row.get("message")).isEqualTo("Anti-bot challenge detected (cf-mitigated: challenge)");
            assertThat(row.get("filter_count")).isNull();
            assertThat(filterRows()).isZero();
        }

        @Test
        void everyFailureOutcomeCanBeStored() {
            for (ScrapeOutcome outcome : ScrapeOutcome.values()) {
                if (outcome != ScrapeOutcome.SUCCESS) {
                    writer.saveFailure(categoryId, TriggerType.MANUAL, STARTED, FINISHED, outcome, null, outcome.name());
                }
            }

            assertThat(scrapeRows()).isEqualTo(ScrapeOutcome.values().length - 1);
        }
    }

    @Nested
    @DisplayName("A snapshot is written completely or not at all")
    class Atomicity {

        @Test
        void failingLastAttributeLeavesNoScrapeFilterOrAttributeRows() {
            List<ExtractedFilter> filters = List.of(COFFEE.get(0), COFFEE.get(1), COFFEE.get(2),
                    ExtractedFilter.list("Kolor", null, List.of(new ExtractedAttribute("Czarny", 3),
                            new ExtractedAttribute("x".repeat(1_001), 1))));

            assertThatThrownBy(() -> writer.saveSuccess(categoryId, TriggerType.MANUAL, STARTED, FINISHED, filters))
                    .isInstanceOf(RuntimeException.class);

            assertThat(scrapeRows()).isZero();
            assertThat(filterRows()).isZero();
            assertThat(attributeRows()).isZero();
        }

        @Test
        void exceptionAfterTheRowsWereWrittenButBeforeCommitRollsEverythingBack() {
            assertThatThrownBy(() -> transactions.executeWithoutResult(status -> {
                writer.saveSuccess(categoryId, TriggerType.MANUAL, STARTED, FINISHED, COFFEE);
                assertThat(attributeRows()).as("rows exist inside the transaction").isEqualTo(8);
                throw new IllegalStateException("injected before commit");
            })).hasMessage("injected before commit");

            assertThat(scrapeRows()).isZero();
            assertThat(filterRows()).isZero();
            assertThat(attributeRows()).isZero();
        }

        @Test
        void failedSnapshotDoesNotAffectAnEarlierOne() {
            long first = writer.saveSuccess(categoryId, TriggerType.MANUAL, STARTED, FINISHED, COFFEE).getId();

            assertThatThrownBy(() -> writer.saveSuccess(categoryId, TriggerType.MANUAL, STARTED.plusSeconds(60),
                    FINISHED.plusSeconds(60), List.of(ExtractedFilter.list("x".repeat(1_001), null, List.of()))))
                    .isInstanceOf(RuntimeException.class);

            assertThat(jdbc.queryForList("select id from scrape where category_id = ?", Long.class, categoryId))
                    .containsExactly(first);
            assertThat(attributeRows()).isEqualTo(8);
        }
    }
}
