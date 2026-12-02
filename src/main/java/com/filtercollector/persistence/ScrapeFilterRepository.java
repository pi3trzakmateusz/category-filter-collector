package com.filtercollector.persistence;

import java.util.List;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface ScrapeFilterRepository extends JpaRepository<ScrapeFilterEntity, Long> {

    @Query("""
            select f from ScrapeFilterEntity f left join fetch f.attributes a
            where f.scrape.id = :scrapeId
            order by f.position, a.position""")
    List<ScrapeFilterEntity> findWithAttributesByScrapeId(long scrapeId);
}
