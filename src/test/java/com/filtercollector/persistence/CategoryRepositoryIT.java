package com.filtercollector.persistence;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import com.filtercollector.support.PersistenceIntegrationTest;
import com.filtercollector.support.TestData;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@PersistenceIntegrationTest
@Transactional
class CategoryRepositoryIT {

    private static final long BASE_ID = 9_000_000_000L;

    @Autowired
    private HostRepository hosts;
    @Autowired
    private CategoryRepository categories;
    @Autowired
    private JdbcTemplate jdbc;

    private void insertCategory(long id, HostEntity host, boolean active) {
        jdbc.update("insert into category (id, host_id, url, active, created_at) values (?, ?, ?, ?, now())",
                id, host.getId(), "https://" + host.getName() + "/category/" + id, active);
    }

    @Test
    @DisplayName("active category ids come in id order, also when stored in another order; inactive ones are left out")
    void activeIdsAreInIdOrderAndExcludeInactiveCategories() {
        HostEntity host = new TestData(hosts, categories).host(TestData.uniqueHost("order"), "mediamarkt");
        insertCategory(BASE_ID + 3, host, true);
        insertCategory(BASE_ID + 2, host, false);
        insertCategory(BASE_ID + 1, host, true);

        List<Long> active = categories.findActiveIds();

        assertThat(active).isSorted().contains(BASE_ID + 1, BASE_ID + 3).doesNotContain(BASE_ID + 2);
    }
}
