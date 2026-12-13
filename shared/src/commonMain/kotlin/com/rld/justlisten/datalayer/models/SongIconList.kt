package com.rld.justlisten.datalayer.models

import com.rld.justlisten.datalayer.webservices.AudiusHostProvider
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class SongIconList (
    @SerialName("150x150") var songImageURL150px : String = "",
    @SerialName("480x480") var songImageURL480px : String = "",
    @SerialName("1000x1000") var songImageURL1000px : String = "",
) {
    init {
        songImageURL150px = songImageURL150px.toReliableAudiusUrl()
        songImageURL480px = songImageURL480px.toReliableAudiusUrl()
        songImageURL1000px = songImageURL1000px.toReliableAudiusUrl()
    }
}

fun String.toReliableAudiusUrl(): String =
    toReliableAudiusUrl(AudiusHostProvider.shared)

fun String.toReliableAudiusUrl(hostProvider: AudiusHostProvider): String =
    hostProvider.resolveContentUrl(this)

fun String.toAudiusFallbackUrls(): List<String> =
    toAudiusFallbackUrls(AudiusHostProvider.shared)

fun String.toAudiusFallbackUrls(hostProvider: AudiusHostProvider): List<String> =
    hostProvider.contentFallbackUrls(this)

