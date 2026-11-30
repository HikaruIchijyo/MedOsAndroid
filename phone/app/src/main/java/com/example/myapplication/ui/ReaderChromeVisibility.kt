package com.example.myapplication.ui

/** Small immutable state machine used to keep reader chrome stable while a document scrolls. */
internal data class ReaderChromeScrollState(
    val lastScrollY: Int = 0,
    val directionalTravel: Int = 0,
    val visible: Boolean = true,
    val observed: Boolean = false,
)

internal fun reduceReaderChromeVisibility(
    state: ReaderChromeScrollState,
    rawScrollY: Int,
): ReaderChromeScrollState {
    val scrollY = rawScrollY.coerceAtLeast(0)
    if (!state.observed) return state.copy(lastScrollY = scrollY, observed = true)
    if (scrollY <= READER_CHROME_TOP_ZONE_PX) {
        return state.copy(lastScrollY = scrollY, directionalTravel = 0, visible = true)
    }

    val delta = scrollY - state.lastScrollY
    if (delta == 0) return state
    val travel = when {
        state.directionalTravel == 0 -> delta
        state.directionalTravel.sign == delta.sign -> state.directionalTravel + delta
        else -> delta
    }
    val visible = when {
        state.visible && scrollY >= READER_CHROME_COLLAPSE_START_PX &&
            travel >= READER_CHROME_COLLAPSE_TRAVEL_PX -> false
        !state.visible && travel <= -READER_CHROME_EXPAND_TRAVEL_PX -> true
        else -> state.visible
    }
    return state.copy(
        lastScrollY = scrollY,
        directionalTravel = if (visible != state.visible) 0 else travel,
        visible = visible,
    )
}

private val Int.sign: Int get() = compareTo(0)

private const val READER_CHROME_TOP_ZONE_PX = 24
private const val READER_CHROME_COLLAPSE_START_PX = 64
private const val READER_CHROME_COLLAPSE_TRAVEL_PX = 48
private const val READER_CHROME_EXPAND_TRAVEL_PX = 24
