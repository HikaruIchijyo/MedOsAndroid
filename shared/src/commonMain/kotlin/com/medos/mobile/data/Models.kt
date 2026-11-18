package com.medos.mobile.data

enum class Source(val label: String) { UpToDate("UpToDate"), Drugs("Drugs"), Calculators("Calculators"), QBank("QBank"), Glossary("Glossary") }
data class ContentItem(val title: String, val source: Source, val kind: String, val summary: String = "", val facts: List<String> = emptyList())

enum class CalcCategory(val label: String) { BodyMetrics("Body metrics"), Renal("Renal"), AcidBase("Acid-base") }
data class Calculator(val title: String, val subtitle: String, val category: CalcCategory)

enum class LogLevel(val label: String) { Info("Info"), Warn("Warn"), Error("Error") }
data class LogEntry(val time: String, val level: LogLevel, val tag: String, val message: String)

/** One open topic in the tab switcher (phone sheet and desktop top tabs). */
data class OpenTopic(val id: String, val title: String, val source: String, val route: String)

data class NoteEntry(val source: String, val text: String)
data class CalcHistory(val value: Int, val stage: String, val meta: String, val whenText: String)


