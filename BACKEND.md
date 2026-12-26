# Server contract (v1)

What the app expects from the caching server. The app side is `ServerApi.kt`;
`tools/mock-server.py` is a runnable example with fake data.

The server holds the AT key, polls AT's whole-network feed about every 30 s (20,160 calls a
week against the 35,000 limit, however many users there are) and answers from memory.

Base URL: set per build with `atboard.serverUrl=https://...` in `gradle.properties`.
HTTPS only, except debug builds.

## `GET /v1/stops/{code}/departures`

`{code}` is the **stop code**, the number on the sign. Not the GTFS `stop_id`: AT's ids change
between feed versions, which would silently break everyone's saved stops.

```json
{
  "stop": "7001",
  "generated_at": 1798059727,
  "departures": [
    { "trip_id": "t1", "route": "NX1", "headsign": "Albany", "scheduled": 1798059900, "expected": 1798059940, "cancelled": false },
    { "trip_id": "t2", "route": "25B", "headsign": "City",   "scheduled": 1798060200, "expected": null,       "cancelled": false }
  ]
}
```

| Field | Required | Meaning |
|---|---|---|
| `route` | yes | Short name as shown on the bus |
| `scheduled` | yes | Departure from **this stop**, Unix seconds |
| `expected` | no | Realtime departure, Unix seconds. `null`/absent = timetable only |
| `cancelled` | no | Default false. Send these: the board shows it as cancelled |
| `headsign`, `trip_id` | no | |
| `stop`, `generated_at` | no | For debugging; the app ignores them |

- Return **all routes** for about the next 2-3 hours (cap around 60). The app filters by route
  itself, so everyone at a stop shares one cached response. Don't add a `?routes=` parameter.
- **Drop `expected` when the feed is stale** (header timestamp older than ~2 min). The app shows
  `expected` as a live countdown and has no other way to know the feed has stalled.
- Unknown stop: 404. No departures: 200 with an empty list.
- Suggested: `Cache-Control: public, max-age=15, s-maxage=15`, gzip.

## `GET /v1/stops`

```json
{ "stops": [ { "code": "7001", "name": "Britomart Station", "lat": -36.8442, "lon": 174.7677 } ] }
```

- `id` is optional and defaults to `code`. UTF-8 names with macrons are fine.
- Send an `ETag` and honour `If-None-Match` with **304**. The app checks at most once a day, so
  an unchanged list costs almost nothing.

## Errors

| Status | Board shows | App does |
|---|---|---|
| 429 | `Server busy` | waits for `Retry-After` (seconds, max 900), else backs off |
| 5xx | `Server error 503` | same |
| 401/403 | `Access denied` | same |
| 404 | `Stop not found` | same |

While tracking, backoff doubles from the poll interval up to 5 minutes. The last good board stays
up with its time. The app gives up after 4 s to connect or 6 s without data.

## Traffic to expect

- Tracking: one request per 30 s (plus up to 10% jitter) per user, only with the screen on, for 15 min.
- Otherwise: at most one request per stop shown per 15 min, only with the screen on. Arrow taps
  refetch the stop shown if older than 60 s, and up to 5 other stops older than 15 min.
- A rate limit of ~10/min per IP is comfortable for one phone, but mobile carriers and workplaces
  share IPs, so leave headroom.
- The server also caps all clients together, and full `/v1/stops` downloads separately (its README
  has the numbers). Both answer 429 with `Retry-After`.

## Notes for the ingest side

- **AT trip updates describe where the vehicle is now**, not every future stop. An entry for an
  earlier stop gives you its `delay` to apply to later stops; its `time` is for that earlier stop.
  If `stop_sequence` is already past the requested stop, the bus has gone: drop it.
- Accept `stop_time_update` as either an array or a single object.
- Late buses: keep trips scheduled up to ~30 min ago if realtime says they are still coming.
- Service days run past midnight (`24:10:00` belongs to the previous date), and GTFS times count
  from noon minus 12 h, which matters on daylight-saving days.
- Static GTFS zip: conditional GET once a day. Swap in the new timetable only once it has parsed.
- Play Integrity can be added later as a request header without changing this contract.
