# Test fixtures: provenance

Downloaded content is third-party data, used only as parser input. All captures were made on 2026-12-01 (UTC).

## Real captures

| File | Source | Notes |
|------|--------|-------|
| `mediamarkt/ekspresy-cisnieniowe-25687.preloaded-state-excerpt.html` | https://mediamarkt.pl/pl/category/ekspresy-cisnieniowe-25687.html (HTTP 200) | Minimal page around the original `window.__PRELOADED_STATE__` script. The `categoryV4` entry is a byte-exact slice (original `/` escapes and one bare `undefined` token kept); the outer skeleton is trimmed. |
| `mediamarkt/plyty-do-zabudowy-25767.preloaded-state-excerpt.html` | https://mediamarkt.pl/pl/category/plyty-do-zabudowy-25767.html (HTTP 200) | As above. |
| `mediamarkt/not-found-404.preloaded-state-excerpt.html` | https://mediamarkt.pl/pl/category/nieistniejaca-kategoria-99999999.html (HTTP 404) | The 404 page still embeds `facets: []` with `meta: null`. |
| `mediamarkt/*.categoryV4.json` (4 files) | the two category pages above plus `smartfony-25983` and `tablety-multimedialne-26131` | The `categoryV4` subtree of the embedded state, unchanged apart from whitespace (minified); `_evidence` holds URL, time and JSON path. Tests wrap them in the page form. |
| `mediaexpert/plyty-do-zabudowy.filter-state.json` | state document `/spark-state/<id>` of https://www.mediaexpert.pl/agd-do-zabudowy/plyty-do-zabudowy | Complete `Product:NewFilterServiceState.state` entry (20 filters, all values and nested group children). Value keys `image`, `color`, `delta_url`, `filter_children_ids` were not captured. |
| `mediaexpert/plyty-do-zabudowy.ssr-filters-fragment.html` | server HTML of the same page | `#filtersBox` as served before hydration; groups other than DOSTĘPNOŚĆ and MARKA are replaced by comments. |
| `mediaexpert/curl-403-challenge-trimmed.html` | https://www.mediaexpert.pl/agd-do-zabudowy/plyty-grzewcze answered to a plain HTTP client (HTTP 403, `cf-mitigated: challenge`) | Cloudflare challenge page; inline base64 fonts and images replaced by `<TRIMMED>`. |

## Hand-made (synthetic) fixtures

| File | Purpose |
|------|---------|
| `mediaexpert/plyty-grzewcze-state-v1.synthetic.json` | The assignment example (Status, Producent) in the real state document shape, with a hidden filter between the two. Same file as the demo fixture site. |
| `mediaexpert/plyty-grzewcze-state-v2.synthetic.json` | Changed counts, a `null` count and an explicit `0` count. Same file as the demo fixture site. |

Edge-case variants (hidden/optional flags, null and zero counts, malformed counts, padded names, broken structure,
hub pages, page skeletons around the real `#filtersBox`) are built inside the tests from the real captures above,
each changing one thing; the test names say what changed.
