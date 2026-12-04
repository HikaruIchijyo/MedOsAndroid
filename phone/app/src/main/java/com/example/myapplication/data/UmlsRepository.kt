package com.example.myapplication.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import com.example.myapplication.data.AppLog as Log
import java.text.Normalizer

/**
 * On-device UMLS concept lookups against the trimmed `umls_lite.sqlite`.
 * Ports the runtime subset of `app/backend/umls_reader.py`: resolve a term to a
 * CUI, then surface preferred name, definition, ICD/SNOMED codes and synonyms.
 */
object UmlsRepository {
    private const val TAG = "UmlsRepository"

    data class UmlsCode(val sab: String, val code: String, val label: String) {
        val vocab: String
            get() = when (sab) {
                "ICD10CM", "ICD10" -> "ICD-10"
                "ICD9CM" -> "ICD-9"
                "SNOMEDCT_US" -> "SNOMED"
                else -> sab
            }
    }

    data class UmlsConcept(
        val cui: String,
        val name: String,
        val semanticGroup: String,
        val definition: String?,
        val codes: List<UmlsCode>,
        val synonyms: List<String>
    )

    /** NFKD-fold, ascii-lower, non-alphanumeric -> space — mirrors umls_reader.norm. */
    private fun norm(value: String): String =
        Normalizer.normalize(value, Normalizer.Form.NFKD)
            .replace(Regex("\\p{M}+"), "")
            .lowercase()
            .replace(Regex("[^a-z0-9]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    fun concept(context: Context, term: String): UmlsConcept? {
        val db = DatabaseManager.getUmlsDb(context) ?: return null
        val cui = resolveCui(db, norm(term)) ?: return null
        return conceptByCui(db, cui)
    }

    fun conceptByCui(context: Context, cui: String): UmlsConcept? {
        val db = DatabaseManager.getUmlsDb(context) ?: return null
        return conceptByCui(db, cui)
    }

    // Prefer clinical concepts so abbreviations (COPD, CHF, UTI…) resolve to the
    // disease, not a same-spelled gene/substance synonym.
    private const val SG_RANK =
        "CASE c.semantic_group WHEN 'disease' THEN 0 WHEN 'finding' THEN 1 WHEN 'pathology' THEN 1 " +
            "WHEN 'drug' THEN 2 WHEN 'procedure' THEN 3 WHEN 'lab' THEN 4 WHEN 'anatomy' THEN 5 ELSE 8 END"

    private fun resolveCui(db: SQLiteDatabase, n: String): String? {
        if (n.isBlank()) return null
        try {
            db.rawQuery(
                "SELECT s.cui FROM umls_scan_terms s JOIN umls_concepts c ON c.cui=s.cui " +
                    "WHERE s.term_norm=? ORDER BY $SG_RANK, s.priority DESC LIMIT 1",
                arrayOf(n)
            ).use { c -> if (c.moveToFirst()) return c.getString(0) }
            db.rawQuery(
                "SELECT t.cui FROM umls_terms t JOIN umls_concepts c ON c.cui=t.cui " +
                    "WHERE t.term_norm=? ORDER BY $SG_RANK, t.is_pref DESC, t.source_rank LIMIT 1",
                arrayOf(n)
            ).use { c -> if (c.moveToFirst()) return c.getString(0) }
        } catch (e: Exception) {
            Log.w(TAG, "resolveCui failed", e)
        }
        return null
    }

    private fun conceptByCui(db: SQLiteDatabase, cui: String): UmlsConcept? {
        return try {
            var name = ""
            var sg = ""
            var def: String? = null
            db.rawQuery(
                "SELECT preferred_name, semantic_group, definition FROM umls_concepts WHERE cui=?",
                arrayOf(cui)
            ).use { c ->
                if (!c.moveToFirst()) return null
                name = c.getString(0) ?: ""
                sg = c.getString(1) ?: ""
                def = c.getString(2)?.takeIf { it.isNotBlank() }
            }
            if (def == null) {
                db.rawQuery(
                    "SELECT definition FROM umls_definitions WHERE cui=? ORDER BY source_rank LIMIT 1",
                    arrayOf(cui)
                ).use { c -> if (c.moveToFirst()) def = c.getString(0)?.takeIf { it.isNotBlank() } }
            }
            UmlsConcept(cui, name, sg, def, codes(db, cui), synonyms(db, cui, name))
        } catch (e: Exception) {
            Log.e(TAG, "conceptByCui failed for $cui", e)
            null
        }
    }

    private fun codes(db: SQLiteDatabase, cui: String): List<UmlsCode> {
        val out = ArrayList<UmlsCode>()
        val seen = HashSet<String>()
        db.rawQuery(
            "SELECT sab, code, term FROM umls_codes WHERE cui=? AND sab IN ('ICD10CM','ICD9CM','SNOMEDCT_US') " +
                "ORDER BY CASE sab WHEN 'ICD10CM' THEN 0 WHEN 'ICD9CM' THEN 1 ELSE 2 END",
            arrayOf(cui)
        ).use { c ->
            while (c.moveToNext() && out.size < 12) {
                val sab = c.getString(0) ?: continue
                val code = c.getString(1) ?: continue
                if (!seen.add("$sab|$code")) continue
                out.add(UmlsCode(sab, code, c.getString(2) ?: ""))
            }
        }
        return out
    }

    private fun synonyms(db: SQLiteDatabase, cui: String, name: String): List<String> {
        val out = ArrayList<String>()
        val seen = HashSet<String>()
        seen.add(name.lowercase())
        db.rawQuery("SELECT DISTINCT term FROM umls_terms WHERE cui=? LIMIT 60", arrayOf(cui)).use { c ->
            while (c.moveToNext() && out.size < 12) {
                val t = c.getString(0)?.trim() ?: continue
                if (t.isBlank() || !seen.add(t.lowercase())) continue
                out.add(t)
            }
        }
        return out
    }
}
