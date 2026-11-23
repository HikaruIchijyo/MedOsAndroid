package com.medos.mobile.data

/**
 * The three non-arrest ACLS algorithms the desktop exposes as `?algo=` leaves. These are navigation
 * labels only: no algorithm step, drug dose or clinical advice is authored here. The PDFs a user
 * already installed stay the source of the content; this file only chooses which of those files a
 * tab offers, by tokens that really occur in the AHA provider-manual filenames.
 */
enum class AclsAlgorithm(
    val algoKey: String,
    val label: String,
    val subtitle: String,
    val filenameTokens: Set<String>,
) {
    Bradycardia(
        "bradycardia", "Bradycardia", "AHA bradycardia manual",
        setOf("brady", "bradycardia"),
    ),
    Tachycardia(
        "tachycardia", "Tachycardia", "AHA tachycardia manual",
        setOf("tachy", "tachycardia", "wide-complex", "wide complex"),
    ),
    PostArrest(
        "post-arrest", "Post-arrest care", "AHA post–cardiac arrest manual",
        setOf("post", "postarrest", "post-arrest", "rosc"),
    ),
}

/**
 * Pure filter over the provider manuals already discovered on this device. Only real PDFs whose
 * own filename carries one of the algorithm's tokens are returned: an empty tab says so rather than
 * pointing at a manual that may be about something else.
 */
fun aclsAlgorithmPdfs(manuals: List<LibraryFile>, algorithm: AclsAlgorithm): List<LibraryFile> =
    manuals.filter { file ->
        file.kind == PackEntryKind.Pdf && algorithm.filenameTokens.any { token ->
            file.name.contains(token, ignoreCase = true)
        }
    }.distinctBy { it.path }.sortedBy { it.name.lowercase() }
