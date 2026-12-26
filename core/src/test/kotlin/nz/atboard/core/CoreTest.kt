package nz.atboard.core

import kotlin.test.*

class CoreTest {
    private val now = 1_000_000L
    private val clock: (Long) -> String = { "12:00" }

    @Test fun upcomingFiltersRoutesAndDeparted() {
        fun dep(id: String, route: String, off: Long) = Departure(id, route, "CITY", now + off, false)
        val all = listOf(dep("a", "25b", 60), dep("b", "NX1", 120), dep("old", "25B", -31), dep("due", "25B", -30))
        assertEquals(listOf("due", "a"), upcoming(all, setOf(" 25B "), now).map { it.tripId })
        assertEquals(3, upcoming(all, emptySet(), now).size)
    }

    @Test fun atRestFetchesOnlyWhenScreenOnAndStale() {
        assertFalse(RefreshPolicy.shouldFetchAtRest(now, null, 900, interactive = false))
        assertTrue(RefreshPolicy.shouldFetchAtRest(now, null, 900, interactive = true))
        assertFalse(RefreshPolicy.shouldFetchAtRest(now, now - 899, 900, interactive = true))
        assertTrue(RefreshPolicy.shouldFetchAtRest(now, now - 900, 900, interactive = true))
        assertTrue(RefreshPolicy.shouldFetchAtRest(now, now + 5000, 900, interactive = true)) // clock moved back
    }

    @Test fun nextTickIsDepartureOrStalenessWhicheverFirst() {
        assertEquals(now + 331, RefreshPolicy.nextTick(now, now + 300, now, 900, true))
        assertEquals(now + 900, RefreshPolicy.nextTick(now, now + 5000, now, 900, true))
        assertEquals(now + 900, RefreshPolicy.nextTick(now, null, now - 2000, 900, true)) // failed fetch must not spin
        assertEquals(now + 15, RefreshPolicy.nextTick(now, now - 40, now, 900, true))
        assertEquals(now + 120, RefreshPolicy.nextTick(now, now + 10, now, 900, false))
    }

    @Test fun liveDelayBacksOffAndHonoursRetryAfter() {
        assertEquals(30L, RefreshPolicy.liveDelay(30, 0, null))
        assertEquals(60L, RefreshPolicy.liveDelay(30, 1, null))
        assertEquals(300L, RefreshPolicy.liveDelay(30, 9, null))
        assertEquals(600L, RefreshPolicy.liveDelay(600, 3, null))
        assertEquals(90L, RefreshPolicy.liveDelay(30, 1, 90))
    }

    @Test fun formatDueBuckets() {
        assertEquals("Now", formatDue(now + 30, now, clock))
        assertEquals("5", formatDue(now + 330, now, clock))
        assertEquals("12:00", formatDue(now + 3700, now, clock))
    }

    @Test fun nearestPicksClosestAndDefaultsToZero() {
        fun st(id: String, lat: Double, lon: Double) = StopConfig(id, id, id, lat, lon)
        val stops = listOf(st("far", -36.9, 174.9), st("near", -36.848, 174.763))
        assertEquals(1, nearestIndex(stops, -36.8485, 174.7633))
        assertEquals(0, nearestIndex(stops, null, null))
        assertEquals(0, nearestIndex(emptyList(), 1.0, 1.0))
    }

    @Test fun displayStopsPutsTempFirstAndDedupes() {
        fun st(id: String) = StopConfig(id, id, id, 0.0, 0.0)
        val cfg = listOf(st("1"), st("2"))
        assertEquals(listOf("2", "1"), displayStops(cfg, st("2")).map { it.stopId })
        assertEquals(listOf("9", "1", "2"), displayStops(cfg, st("9")).map { it.stopId })
        assertEquals(listOf("1", "2"), displayStops(cfg, null).map { it.stopId })
    }

    @Test fun stepWraps() {
        assertEquals(2, step(0, 3, -1)); assertEquals(0, step(2, 3, 1)); assertEquals(0, step(0, 0, 1))
    }

    private val stop = StopConfig("1", "7001", "Britomart Station", 0.0, 0.0)
    private val deps = listOf(
        Departure("n", "27H", "BRITOMART", now + 20, true),
        Departure("t", "NX1", "HIBISCUS COAST STATION", now + 200, true),
        Departure("u", "253", "City", now + 400, false),
        Departure("c", "70", "Botany", now + 500, false, cancelled = true),
    )

    @Test fun liveBoardCountsDown() {
        val b = layoutBoard(stop, deps, now, clock, state = BoardState.Live(now + 900))
        assertEquals(listOf("Now", "3", "12:00", "12:00"), b.rows.map { it.due })
        assertEquals(listOf(BoardRow.Kind.REALTIME, BoardRow.Kind.REALTIME, BoardRow.Kind.SCHEDULED, BoardRow.Kind.CANCELLED), b.rows.map { it.kind })
        assertEquals("Hibiscus Coast Station", b.rows[1].destination)
        assertEquals("Live until 12:00", b.footers.first())
    }

    @Test fun restingBoardShowsClockTimesNotCountdowns() {
        val b = layoutBoard(stop, deps, now, clock, maxRows = 2, state = BoardState.AtRest(now - 60))
        assertEquals(listOf("12:00", "12:00"), b.rows.map { it.due })
        assertEquals("Updated 12:00 · tap for live", b.footers.first())
    }

    @Test fun boardExplainsItselfWhenEmpty() {
        assertEquals("Tap to add a stop", layoutBoard(null, emptyList(), now, clock).message)
        assertEquals("No departures soon", layoutBoard(stop, emptyList(), now, clock).message)
        assertEquals("Offline · from 12:00", layoutBoard(stop, emptyList(), now, clock, status = "Offline").footers.first())
    }

    @Test fun onlyClaimsNoDeparturesWhenItKnows() {
        fun msg(age: Long?, d: List<Departure>, status: String = "") = emptyMessage(age?.let { DepartureSnapshot(d, now - it) }, now, 900, status)
        assertEquals("Loading…", msg(null, emptyList()))
        assertEquals("Loading…", msg(7200, deps.map { it.copy(epochSec = now - 3600) })) // all gone since we looked
        assertEquals("", msg(null, emptyList(), "Offline")) // the footer says it
        assertEquals("No departures soon", msg(30, emptyList()))
        assertEquals("None of your routes soon", msg(30, deps)) // there are some, but filtered out
    }

    @Test fun describeReadsNaturally() {
        assertEquals(listOf("27H Britomart: now", "NX1 Hibiscus Coast Station: 3 min", "253 City: 12:00", "70 Botany: cancelled (12:00)"),
            deps.map { describe(it, now, true, clock) })
    }

    @Test fun signCaseOnlyTouchesCapitals() {
        assertEquals("City Centre", signCase("CITY CENTRE"))
        assertEquals("Wynyard Q", signCase("WYNYARD Q"))
        assertEquals("St Mary's/Ōtāhuhu", signCase("ST MARY'S/ŌTĀHUHU"))
        assertEquals("MIT and City", signCase("MIT and City"))
    }

    @Test fun routeStyles() {
        for (r in listOf("27H", "27W", "70", "25b", "NX1", "WX1", "50A", "64")) assertTrue(isFrequent(r), r)
        for (r in listOf("125", "126", "253", "105", "923", "72XY", "N10", "7")) assertFalse(isFrequent(r), r)
        assertTrue(routeStyle("253").fill == null)
        assertEquals(FREQUENT_FILL, routeStyle("27H").fill!!)
        assertEquals(0xFFE30613.toInt(), routeStyle("CTY").fill!!)
        assertTrue(routeStyle("INN").fill != routeStyle("OUT").fill)
    }

    @Test fun pickedStopExpiresAndSeveralStopsAreRechecked() {
        assertTrue(RefreshPolicy.stillPicked(now, now - 299))
        assertFalse(RefreshPolicy.stillPicked(now, now - 300))
        assertFalse(RefreshPolicy.stillPicked(now, now + 50)) // clock moved back
        assertEquals(now + 300, RefreshPolicy.nextTick(now, now + 5000, now, 900, true, follow = true))
    }

    @Test fun stopsCanBeReordered() {
        val l = listOf("a", "b", "c")
        assertEquals(listOf("b", "a", "c"), moved(l, 0, 1)); assertEquals(listOf("a", "c", "b"), moved(l, 2, -1))
        assertEquals(l, moved(l, 0, -1)); assertEquals(l, moved(l, 2, 1)); assertEquals(l, moved(l, -1, 1))
    }

    @Test fun searchFindsEveryNamedStop() {
        fun s(code: String, name: String) = Stop(code, code, name, 0.0, 0.0)
        val all = listOf(s("8510", "Stop B Mount Eden Village"), s("8512", "Mount Eden Village"), s("8513", "Stop A Mount Eden Village"),
            s("11416", "Mt Eden Village"), s("8506", "Mount Eden Domain"), s("8036", "Stop A Mount Eden/Balmoral Interchange"),
            s("124", "Glen Eden Train Station"), s("1", "Ōtāhuhu Rd"), s("2", "St Lukes"), s("85", "Queen Street"))
        fun find(q: String) = searchStops(all, q).map { it.code }.toSet()
        val village = setOf("8510", "8512", "8513", "11416")
        for (q in listOf("mt eden village", "Mount Eden Village", "eden village", "village mt eden", "mt eden vill")) assertEquals(village, find(q), q)
        assertEquals(setOf("8036"), find("eden balmoral"))
        assertEquals(setOf("1"), find("otahuhu road"))
        assertEquals(setOf("2"), find("saint lukes")); assertEquals(setOf("85"), find("queen st"))
        assertEquals("85", searchStops(all, "85").first().code, "exact number first")
        assertEquals(emptySet(), find("  ")); assertEquals(emptySet(), find("-"))
    }

    @Test fun searchIgnoresMacrons() = assertEquals("OTAHUHU", searchText("Ōtāhuhu"))
}
