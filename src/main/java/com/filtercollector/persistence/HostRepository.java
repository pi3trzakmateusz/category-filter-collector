package com.filtercollector.persistence;

import java.util.List;
import java.util.Optional;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

public interface HostRepository extends JpaRepository<HostEntity, Long> {

    Optional<HostEntity> findByName(String name);

    @Query("""
            select new com.filtercollector.persistence.HostSummary(h.name, h.retailer, count(c.id))
            from HostEntity h left join CategoryEntity c on c.host = h and c.active = true
            group by h.id, h.name, h.retailer
            order by h.name""")
    List<HostSummary> findAllSummaries();
}
