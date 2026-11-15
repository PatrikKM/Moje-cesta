package com.mojecesta.app.route

enum class TravelMode(val label: String, val dirFlg: String, val mapsMode: String) {
    TRANSIT("Hromadná doprava", "r", "r"),
    WALKING("Pěšky", "w", "w")
}

data class RouteStepItem(
    val title: String,
    val detail: String,
    val badge: String? = null
)

data class RouteResult(
    val mode: TravelMode,
    val totalDuration: String,
    val totalDistance: String,
    val steps: List<RouteStepItem>,
    val isFallback: Boolean = false
)
