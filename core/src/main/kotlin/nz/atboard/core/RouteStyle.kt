package nz.atboard.core

/** How a route number is drawn. No [fill] means a thin outline. Colours are 0xAARRGGBB. */
data class RouteStyle(val fill: Int?, val text: Int)

const val FREQUENT_FILL = 0xFF4FC3E3.toInt()
private const val DARK = 0xFF152239.toInt()
private const val WHITE = 0xFFFFFFFF.toInt()

private fun c(rgb: Int) = rgb or 0xFF000000.toInt()

/** `route_color` / `route_text_color` from AT's timetable feed (Dec 2026), the only routes that have them. */
private val branded: Map<String, RouteStyle> = mapOf(
    "CTY" to RouteStyle(c(0xE30613), WHITE),  // CityLink
    "INN" to RouteStyle(c(0x56AF31), DARK),   // InnerLink
    "OUT" to RouteStyle(c(0xF39200), DARK),   // OuterLink
    "TMK" to RouteStyle(c(0x007AB8), WHITE),  // TāmakiLink
    "E-W" to RouteStyle(c(0x97C93D), DARK),   // trains
    "S-C" to RouteStyle(c(0xD52923), WHITE),
    "O-W" to RouteStyle(c(0x00AEEF), DARK),
    "RBE" to RouteStyle(c(0xFDB913), DARK),   // rail replacement buses
    "RBO" to RouteStyle(c(0x00AEEF), WHITE),
    "RBS" to RouteStyle(c(0xEE2E27), WHITE),
    "RBW" to RouteStyle(c(0x97C93D), DARK),
) + listOf("MTIA", "MTID", "PINE", "GULF", "HCRU", "HMB", "HOBS", "DEV", "KPHM", "KPHS", "BIRK", "MTAR", "BAYS", "WSTH")
    .associateWith { RouteStyle(c(0x00B1BF), DARK) } // ferries

private val frequentPattern = Regex("\\d{2}[A-Z]?|NX\\d|WX\\d|AIR")

/** The feed doesn't say, but AT does: "Frequent routes only have two digits or a name" (27H, NX1). */
fun isFrequent(route: String): Boolean = frequentPattern.matches(route.trim().uppercase())

fun routeStyle(route: String): RouteStyle = branded[route.trim().uppercase()]
    ?: if (isFrequent(route)) RouteStyle(FREQUENT_FILL, DARK) else RouteStyle(null, WHITE)
