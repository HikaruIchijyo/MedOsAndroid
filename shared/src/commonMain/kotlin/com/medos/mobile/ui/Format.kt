package com.medos.mobile.ui

import com.medos.mobile.data.fmt

/** Bytes the way a person reads them: "4.51 GB", "812 MB", "340 KB". */
fun sizeLabel(bytes: Long): String = when {
    bytes <= 0 -> "0 KB"
    bytes >= 1024L * 1024 * 1024 -> "${(bytes / (1024.0 * 1024 * 1024)).fmt(2)} GB"
    bytes >= 1024L * 1024 -> "${(bytes / (1024.0 * 1024)).fmt(1)} MB"
    else -> "${bytes / 1024} KB"
}
