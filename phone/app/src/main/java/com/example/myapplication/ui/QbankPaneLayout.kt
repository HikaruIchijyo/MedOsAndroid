package com.example.myapplication.ui

internal data class QbankPaneLayout(
    val canPin: Boolean,
    val allowBoth: Boolean,
    val navigatorVisible: Boolean,
    val referencesVisible: Boolean,
)

/** Keep the question readable on foldables by showing one supporting pane at a time. */
internal fun qbankPaneLayout(widthDp: Int, navigatorPinned: Boolean, referencesPinned: Boolean): QbankPaneLayout {
    val canPin = widthDp >= 840
    val allowBoth = widthDp >= 1180
    return QbankPaneLayout(
        canPin = canPin,
        allowBoth = allowBoth,
        navigatorVisible = canPin && navigatorPinned && (allowBoth || !referencesPinned),
        referencesVisible = canPin && referencesPinned,
    )
}
