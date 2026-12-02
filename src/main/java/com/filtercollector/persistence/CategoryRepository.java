package com.filtercollector.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface CategoryRepository extends JpaRepository<CategoryEntity, Long> {

    Optional<CategoryEntity> findByUrl(String url);

    List<CategoryEntity> findByHostIdOrderByIdAsc(Long hostId);

    @Query("select c from CategoryEntity c join fetch c.host where c.id = :id")
    Optional<CategoryEntity> findWithHostById(long id);

    @Query("""
            select new com.filtercollector.persistence.ScrapeTarget(c.id, c.url, h.name, h.retailer, c.active)
            from CategoryEntity c join c.host h
            where c.id = :id""")
    Optional<ScrapeTarget> findScrapeTarget(long id);

    @Query("select c.id from CategoryEntity c where c.active = true order by c.id")
    List<Long> findActiveIds();
}
