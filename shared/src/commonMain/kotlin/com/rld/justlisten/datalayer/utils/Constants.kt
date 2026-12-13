package com.rld.justlisten.datalayer.utils

object Constants {
    const val BASEURL = "https://api.audius.co"
    val FALLBACK_API_HOSTS = listOf(
        BASEURL,
        "https://discoveryprovider.audius.co",
        "https://discoveryprovider2.audius.co",
        "https://discoveryprovider3.audius.co",
    )
    val FALLBACK_CONTENT_HOSTS = listOf(
        "https://creatornode.audius.co",
        "https://creatornode2.audius.co",
        "https://creatornode3.audius.co",
    )
    val list = listOf("Electronic", "Rock", "Trending", "Pop", "Classical")
    const val appName = "Just Listen"
}
