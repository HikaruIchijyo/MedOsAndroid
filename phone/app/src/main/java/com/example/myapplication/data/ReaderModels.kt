package com.example.myapplication.data

/** Installed local reader that owns a document request. */
enum class ReaderSource {
    UTD,
    AMBOSS,
    UWORLD_LIBRARY,
    DRUGS,
    LIBRARY_PDF,
    FIRST_AID,
}

/** Identity used to correlate an asynchronous load with its result. */
data class ReaderRequest(
    val source: ReaderSource,
    val id: String,
)

/** Opaque generation issued for one reader request. */
class ReaderLoadToken internal constructor(
    val request: ReaderRequest,
    val generation: Long,
)

/**
 * All fields required to render a reader article. A screen only exposes this
 * object after the complete document has been loaded.
 */
data class ReaderDocument(
    val id: String,
    val title: String,
    val html: String,
    val outline: List<ArticleOutlineItem>,
    val baseUrl: String,
    val source: ReaderSource,
    val relatedId: String = id,
    val drugMetadata: DrugReaderMetadata? = null,
    /** Original inline evaluator from a local UTD payload whose topic type is calc. */
    val localCalculator: Boolean = false,
)

sealed interface ReaderLoadState {
    data object Idle : ReaderLoadState

    data class Loading(
        val request: ReaderRequest,
        val generation: Long,
    ) : ReaderLoadState

    data class Content(
        val request: ReaderRequest,
        val document: ReaderDocument,
    ) : ReaderLoadState

    data class Error(
        val request: ReaderRequest,
        val message: String,
        val contentSettings: Boolean = false,
    ) : ReaderLoadState
}

/** One locally stored monograph section. Exactly one of [html] or [text] is expected. */
data class DrugSectionContent(
    val title: String,
    val html: String?,
    val text: String?,
)

/** Complete raw payload retrieved from the installed drugs database. */
data class DrugDocumentPayload(
    val title: String,
    val sections: List<DrugSectionContent>,
    val baseUrl: String,
    val metadata: DrugReaderMetadata = DrugReaderMetadata(title),
)

/** Header fields obtained in the same database read as a drug document. */
data class DrugReaderMetadata(
    val genericName: String,
    val brandNames: String? = null,
    val drugClass: String? = null,
    val blackBoxWarning: String? = null,
)

/** The storage boundary for a drug monograph. Implementations must not retain prior results. */
fun interface DrugDocumentRepository {
    fun load(id: String): DrugDocumentPayload?
}

/**
 * Converts one repository response into the same typed reader state used by
 * other local sources. Each call creates its own request so an invalid ID can
 * never accidentally expose a previous drug's content.
 */
class DrugDocumentLoader(
    private val repository: DrugDocumentRepository,
    private val assembler: DrugDocumentAssembler = DrugDocumentAssembler(),
) {
    fun load(id: String): ReaderLoadState {
        val request = ReaderRequest(ReaderSource.DRUGS, id)
        val payload = id.trim().takeIf { it.isNotEmpty() }?.let(repository::load)
            ?: return ReaderLoadState.Error(request, "Drug monograph unavailable")
        if (payload.title.isBlank() || payload.sections.none { !it.html.isNullOrBlank() || !it.text.isNullOrBlank() }) {
            return ReaderLoadState.Error(request, "Drug monograph unavailable")
        }

        val prepared = assembler.combine(payload.title, payload.sections, payload.baseUrl)
        return ReaderLoadState.Content(
            request = request,
            document = ReaderDocument(
                id = id,
                title = payload.title,
                html = prepared.html,
                outline = prepared.outline,
                baseUrl = prepared.baseUrl,
                source = ReaderSource.DRUGS,
                drugMetadata = payload.metadata,
            ),
        )
    }
}
