package com.filtercollector.persistence;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

import com.filtercollector.scraping.ScrapeOutcome;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ScrapeRepository extends JpaRepository<ScrapeEntity, Long> {

    Optional<ScrapeEntity> findFirstByCategoryIdAndOutcomeOrderByFinishedAtDescIdDesc(Long categoryId, ScrapeOutcome outcome);

    Optional<ScrapeEntity> findByIdAndCategoryIdAndOutcome(Long id, Long categoryId, ScrapeOutcome outcome);

    Page<ScrapeEntity> findByCategoryIdAndOutcome(Long categoryId, ScrapeOutcome outcome, Pageable pageable);

    boolean existsByCategoryIdAndOutcomeAndFinishedAtGreaterThanEqual(Long categoryId, ScrapeOutcome outcome, Instant since);

    @Query(nativeQuery = true, value = """
            SELECT DISTINCT ON (s.category_id) s.*
            FROM scrape s JOIN category c ON c.id = s.category_id
            WHERE c.host_id = :hostId
            ORDER BY s.category_id, s.finished_at DESC, s.id DESC""")
    List<ScrapeEntity> findLatestPerCategoryOfHost(long hostId);

    @Query(nativeQuery = true, value = """
            SELECT DISTINCT ON (s.category_id) s.*
            FROM scrape s JOIN category c ON c.id = s.category_id
            WHERE c.host_id = :hostId AND s.outcome = 'SUCCESS'
            ORDER BY s.category_id, s.finished_at DESC, s.id DESC""")
    List<ScrapeEntity> findLatestSuccessPerCategoryOfHost(long hostId);
}
