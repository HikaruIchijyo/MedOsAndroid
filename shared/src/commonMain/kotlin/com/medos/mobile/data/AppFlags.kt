package com.medos.mobile.data

/**
 * Switches for features that are built but not exposed yet.
 *
 * The standalone dose calculator is hidden: its numbers need a clinician's confirmation, while the
 * drug list, monographs and their verbatim dosing rules stay visible. Nothing else is affected.
 */
object AppFlags {
    const val doseCalculatorVisible: Boolean = false
}
