package com.lexmer.fluxflow.domain

data class Site(
    val id: String,
    val name: String,
    val address: String,
    val contact: String,
    val status: SiteStatus,
    val accessNotes: String,
)

enum class SiteStatus { ACTIVE, INACTIVE }

enum class SiteFilter {
    ALL,
    ACTIVE,
    INACTIVE;

    fun matches(site: Site): Boolean = when (this) {
        ALL -> true
        ACTIVE -> site.status == SiteStatus.ACTIVE
        INACTIVE -> site.status == SiteStatus.INACTIVE
    }
}
