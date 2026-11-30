package com.example.myapplication.crypto

object UtdCrypto {
    fun decryptText(id: String, payload: String?, access: ContentAccess): String? =
        payload?.takeIf(String::isNotBlank)?.let { AmbossCrypto.readText(id, it, ContentNeed.UTD, access) }
}
