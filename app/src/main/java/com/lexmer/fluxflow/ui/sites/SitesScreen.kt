package com.lexmer.fluxflow.ui.sites

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.lexmer.fluxflow.R
import com.lexmer.fluxflow.domain.Site
import com.lexmer.fluxflow.domain.SiteFilter
import com.lexmer.fluxflow.domain.SiteStatus
import com.lexmer.fluxflow.ui.board.BoardIntent
import com.lexmer.fluxflow.ui.board.BoardRow
import com.lexmer.fluxflow.ui.board.BoardUiState
import com.lexmer.fluxflow.ui.board.DispatchBoard

@Composable
internal fun SitesScreen(
    state: BoardUiState<SiteFilter, Site>,
    onIntent: (BoardIntent<SiteFilter>) -> Unit,
) {
    DispatchBoard(
        title = stringResource(R.string.sites),
        state = state,
        filters = SiteFilter.entries,
        label = { filter ->
            stringResource(when (filter) {
                SiteFilter.ALL -> R.string.filter_all
                SiteFilter.ACTIVE -> R.string.status_active
                SiteFilter.INACTIVE -> R.string.status_inactive
            })
        },
        onIntent = onIntent,
        row = { site ->
            val active = site.status == SiteStatus.ACTIVE
            BoardRow(
                id = site.id,
                title = site.name,
                subtitle = site.address,
                summary = stringResource(R.string.site_contact, site.contact),
                status = stringResource(if (active) R.string.status_active else R.string.status_inactive),
                highlighted = active,
                detailTitle = stringResource(R.string.access_notes),
                notes = site.accessNotes,
            )
        },
    )
}
