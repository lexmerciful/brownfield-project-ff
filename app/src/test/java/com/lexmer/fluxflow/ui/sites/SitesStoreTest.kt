package com.lexmer.fluxflow.ui.sites

import com.lexmer.fluxflow.data.SiteRepository
import com.lexmer.fluxflow.domain.Site
import com.lexmer.fluxflow.domain.SiteFilter
import com.lexmer.fluxflow.domain.SiteStatus
import com.lexmer.fluxflow.sync.SyncConnection
import com.lexmer.fluxflow.ui.board.BoardStoreContract
import com.lexmer.fluxflow.ui.board.StoreHandle
import kotlinx.coroutines.CoroutineScope

internal class SitesStoreTest : BoardStoreContract<SiteFilter, Site>() {
    override val all = SiteFilter.ALL
    override val first = SiteFilter.ACTIVE
    override val second = SiteFilter.INACTIVE

    override val original = site("NS-14", SiteStatus.ACTIVE)
    override val older = site("RW-07", SiteStatus.ACTIVE)
    override val newer = site("WL-03", SiteStatus.INACTIVE)
    override val reconnectRow = site("HN-05", SiteStatus.INACTIVE)
    override val refreshedFirst = site("GH-22", SiteStatus.ACTIVE)

    override fun start(
        load: suspend (SiteFilter) -> List<Site>,
        connection: SyncConnection,
        scope: CoroutineScope,
    ): StoreHandle<SiteFilter, Site> {
        val store = SitesStore(SiteRepository(load), connection, scope)
        return StoreHandle(store.state, store::accept)
    }

    private fun site(id: String, status: SiteStatus) = Site(
        id = id,
        name = "Regional service yard",
        address = "42 Carver Road",
        contact = "Amelia Brooks",
        status = status,
        accessNotes = "Use the west service entrance.",
    )
}
