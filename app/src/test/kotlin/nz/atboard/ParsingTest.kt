package nz.atboard

import nz.atboard.core.Departure
import kotlin.test.*

/** What the server sends (BACKEND.md), and the disk cache that uses the same format. */
class ParsingTest {

    @Test fun serverDeparturesFromTheContract() {
        val d = ServerApi.parseDepartures("""{"stop":"7001","departures":[
            {"trip_id":"b","route":"NX1","headsign":"Albany","scheduled":200,"expected":null},
            {"trip_id":"a","route":"25B","headsign":"City","scheduled":100,"expected":160,"cancelled":false,"future_field":1},
            {"trip_id":"c","route":"70","headsign":"Botany","scheduled":300,"expected":310,"cancelled":true}]}""")
        assertEquals(listOf(
            Departure("a", "25B", "City", 160, true),
            Departure("b", "NX1", "Albany", 200, false),
            Departure("c", "70", "Botany", 300, false, cancelled = true),
        ), d)
    }

    @Test fun departuresSurviveTheDiskCache() {
        val d = listOf(Departure("a", "1", "X", 5, true), Departure("b", "2", "Y", 6, false), Departure("c", "3", "Z", 7, false, true))
        assertEquals(d, ServerApi.parseDepartures(ServerApi.encodeDepartures(d).toString()))
    }

    @Test fun stopsSurviveTheDiskCache() {
        val s = ServerApi.parseStops("""{"stops":[{"code":"7001","name":"Ōtāhuhu","lat":-36.9,"lon":174.8}]}""")
        assertEquals("7001", s.single().id) // id is optional
        assertEquals(s, ServerApi.parseStops(ServerApi.encodeStops(s).toString()))
    }
}
