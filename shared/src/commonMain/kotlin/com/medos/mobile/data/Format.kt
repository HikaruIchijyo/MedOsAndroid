package com.medos.mobile.data

import kotlin.math.pow
import kotlin.math.roundToLong

/** Common-code replacement for String.format("%.Nf"). */
fun Double.fmt(decimals: Int): String {
    if (decimals <= 0) return roundToLong().toString()
    val f = 10.0.pow(decimals)
    val v = (kotlin.math.abs(this) * f).roundToLong()
    val whole = v / f.toLong()
    val frac = (v % f.toLong()).toString().padStart(decimals, '0')
    return (if (this < 0 && v != 0L) "-" else "") + "$whole.$frac"
}
fun Float.fmt(decimals: Int) = toDouble().fmt(decimals)
fun pad2(n: Int) = n.toString().padStart(2, '0')
