package com.filtercollector.support;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;

@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.NONE, properties = {
        "scraper.schedule.cron=-",
        "scraper.hosts[0].host=shop.invalid",
        "scraper.hosts[0].retailer=mediamarkt",
        "scraper.hosts[0].categories[0]=https://shop.invalid/pl/category/configured.html"
})
@Import(PostgresTestConfiguration.class)
public @interface PersistenceIntegrationTest {
}
