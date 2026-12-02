# Category filter collector

A Spring Boot service that once a day reads the product filters from configured category pages of online shops, saves
every result in PostgreSQL and serves it through a REST API.

For each category it stores the host, the category URL, every filter with its position, and every filter value with its
position and product count. Positions start at 1 and follow the order shown on the shop's page. Names are saved as the
shop shows them, with only surrounding spaces trimmed. `productCount: null` means the shop shows no count, which is not
the same as `0`. Range filters such as price are saved as `type: RANGE` with a unit, a minimum and a maximum.

## Supported shops

- **MediaMarkt** reads the filter data that the category page embeds as JSON and skips the category tree. It works
  live (checked on 2026-12-01).
- **Media Expert** reads the state id from the page and downloads the filter state from `/spark-state/{id}`. Hidden
  filters are skipped and optional ones are listed last. The site answers non-browser clients with a Cloudflare
  challenge, so live runs end as `BLOCKED`. Bypassing it is out of scope. The adapter is tested only on data captured
  from the real site.

## Running

You need Docker with Compose. The tests also need JDK 21, and the smoke test needs curl and jq.

```
docker compose up -d --build --wait                                        # real shops
docker compose -f compose.yaml -f compose.demo.yaml up -d --build --wait   # offline demo
```

The app listens on `127.0.0.1:8080` (health: `/actuator/health`), PostgreSQL on `5432` and the demo site on `8089`.
Change the ports with `APP_PORT`, `POSTGRES_PORT` and `FIXTURE_PORT`. Nothing is scraped at startup: wait for the daily
run or start a scrape with `POST`. `docker compose down` keeps the data and `down -v` deletes it.

### Demo

`demo/wiremock` is a small fake shop site (WireMock) with pages and filter data, mostly captured from the real shops.
The demo points the service at it instead of the real shops, so you can try everything offline, with known data and
without the Cloudflare block, and simulate changes and failures. `ScrapePipelineIT` and the smoke test use the same
files, so the tests need this folder too. On a fresh database the categories are:

| id | Page | Data |
|----|------|------|
| 1 | MediaMarkt, `ekspresy-cisnieniowe` | real capture |
| 2 | Media Expert, `plyty-grzewcze` | the example from the assignment (hand-made) |
| 3 | Media Expert, `plyty-do-zabudowy` | real filter data in a hand-made page |

On the real site the assignment's example URL now redirects to a hub page, so the real configuration uses
`plyty-do-zabudowy`. Category 2 can be switched at runtime: `v2` changes the counts, `broken` breaks the page and
`blocked` returns the Cloudflare 403. Reset restores version 1:

```
curl -X POST -H 'Content-Type: application/json' \
  --data-binary @demo/wiremock/overrides/me-plyty-grzewcze-v2.json http://localhost:8089/__admin/mappings
curl -X POST http://localhost:8089/__admin/mappings/reset
```

## Configuration

Shops and category URLs live in `src/main/resources/application.yml` (the demo uses `application-demo.yml`):

```yaml
scraper:
  schedule: { cron: "0 0 4 * * *", zone: Europe/Warsaw }   # "-" turns the daily run off
  hosts:
    - host: mediamarkt.pl
      retailer: mediamarkt
      categories: [ "https://mediamarkt.pl/pl/category/ekspresy-cisnieniowe-25687.html" ]
```

Rebuild the image after changing it. The configuration is checked at startup: hosts and URLs must be unique, and URLs
must use `https` on their own host. Categories removed from the file become inactive and keep their history.
`allow-insecure: true` allows `http` and private addresses and is meant only for local test sites. Request limits
(`scraper.http`): 20 s per request, 3 attempts with backoff, at most 2 redirects, 10 MB per response and at least 2 s
between requests to the same host.

The daily run scrapes the categories one by one. It skips categories that already have a successful result from today,
and one failing category does not stop the others. A manual scrape always runs, but if the same category is already
being scraped it gets `409`. The service assumes a single running instance.

## REST API

| Request | Response |
|---------|----------|
| `GET /api/v1/hosts` | hosts with retailer id, `active` and `categoryCount` |
| `GET /api/v1/hosts/{host}/categories` | categories with `latestSnapshot` and `lastScrape` (latest attempt) |
| `GET /api/v1/categories/{id}/filters` | filters from the latest successful scrape |
| `GET /api/v1/categories/{id}/snapshots?page=0&size=20` | successful scrapes, newest first (`size` 1-100) |
| `GET /api/v1/categories/{id}/snapshots/{snapshotId}/filters` | filters from one snapshot |
| `POST /api/v1/categories/{id}/scrapes` | scrapes now; `201`, with `Location` only on success |

Example from the demo (shortened with `...`):

```
$ curl -si -X POST localhost:8080/api/v1/categories/2/scrapes
HTTP/1.1 201
Location: /api/v1/categories/2/snapshots/1/filters
{"id":1,"trigger":"MANUAL","outcome":"SUCCESS",...,"filterCount":2}
$ curl -s localhost:8080/api/v1/categories/2/filters
{"categoryId":2,"host":"mediaexpert-fixture",...,"filters":[
  {"position":1,"name":"Status","type":"LIST",...,"attributes":[
    {"position":1,"value":"Nowość","productCount":22},{"position":2,"value":"Dostępny","productCount":269},...]},
  {"position":2,"name":"Producent",...,"attributes":[{"position":1,"value":"Amica","productCount":43},...]}]}
$ curl -s localhost:8080/api/v1/categories/1/filters | jq -c '.filters[1]'
{"position":2,"name":"Cena","type":"RANGE","unit":"zł","minValue":284,"maxValue":10899,"attributes":[]}
```

Errors are RFC 9457 problem details with a `code`: `HOST_NOT_FOUND`, `CATEGORY_NOT_FOUND`, `NO_SUCCESSFUL_SNAPSHOT`,
`SNAPSHOT_NOT_FOUND` (404), `SCRAPE_IN_PROGRESS` and `CATEGORY_INACTIVE` (409). Other errors get a code named after the
HTTP status, such as `BAD_REQUEST`, and unexpected failures get `INTERNAL_ERROR`. The API has no authentication.

## History

Every scrape attempt is saved as a new row and is never changed or deleted. A successful attempt is a snapshot, written
in one transaction, so it is either complete or missing. A failed attempt keeps its reason, and `/filters` keeps serving
the last good snapshot. An unknown page is a failure, never empty data. Failure reasons: `BLOCKED`, `NOT_FOUND`,
`NOT_A_LISTING_PAGE`, `UNRECOGNISED_STRUCTURE`, `HTTP_ERROR`, `NETWORK_ERROR`, `REDIRECT_REJECTED`,
`RESPONSE_TOO_LARGE`, `INTERNAL_ERROR`.

## Tests

```
./mvnw clean verify       # unit and integration tests (Testcontainers, needs Docker)
./mvnw verify -Plive      # optional: unit tests plus tests against the real shops
./scripts/smoke-test.sh   # end-to-end test of the demo in Docker
```

On Colima, export `TESTCONTAINERS_DOCKER_SOCKET_OVERRIDE=/var/run/docker.sock` and set `DOCKER_HOST` (or `docker.host`
in `~/.testcontainers.properties`). The live MediaMarkt test must find filters; the Media Expert one also accepts
`BLOCKED`. The smoke test runs the demo as a separate Compose project, checks history, failures, errors, the `409` and
data after restarts, then removes its containers and volume. Optional variables: `SMOKE_PROJECT`, `SMOKE_BUILD=0`
(reuse images), `SMOKE_KEEP=1` (keep the stack), `SMOKE_TIMEOUT` and the port variables.

## Adding a shop

Write a Spring bean that implements `com.filtercollector.scraping.RetailerAdapter`. `retailerId()` returns its id, and
`scrape(URI)` returns the filters in page order or throws `ScrapeException` with an outcome. Download pages with the
shared `HttpFetcher`, so the same safety rules, throttling and retries apply. Then add the host with that id to
`scraper.hosts`. `RetailerExtensionIT` does this with a test adapter.

## Design decisions

- Spring Boot 4.2 on Java 21. Boot 4 comes with JUnit Jupiter 6, which is very close to JUnit 5.
- The adapters read the JSON data behind the page, not the HTML. Media Expert's HTML shows only part of the filter list,
  and MediaMarkt's CSS class names change with every build. No browser is needed.
- Only configured hosts are fetched, and no endpoint accepts a URL. Every request, including each redirect, must stay
  on its host, use `https` and go to a public address.
- No database transaction is open while the service waits for the network.

## Limitations

- Media Expert cannot be scraped live without a browser, so its live compatibility is not proven.
- Not saved: a Media Expert price filter (its filter state has none), Media Expert values nested in groups, and product
  counts of MediaMarkt range filters. MediaMarkt may cut long value lists at 200 values.
- Both shops use internal, undocumented JSON. If it changes, scrapes fail with `UNRECOGNISED_STRUCTURE`.
- A manual scrape of a slow site can take minutes. Also: one instance only, no robots.txt handling, no data retention.
