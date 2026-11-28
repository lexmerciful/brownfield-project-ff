package com.lexmer.fluxflow.ui.board

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.lexmer.fluxflow.R

internal data class BoardRow(
    val id: String,
    val title: String,
    val subtitle: String,
    val summary: String,
    val status: String,
    val highlighted: Boolean,
    val detailTitle: String,
    val notes: String,
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <F, T> DispatchBoard(
    title: String,
    state: BoardUiState<F, T>,
    filters: List<F>,
    label: @Composable (F) -> String,
    onIntent: (BoardIntent<F>) -> Unit,
    row: @Composable (T) -> BoardRow,
) {
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    val rows = state.rows.map { row(it) }

    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(title, style = MaterialTheme.typography.headlineLarge)
                if (rows.isNotEmpty()) {
                    Text(
                        text = pluralStringResource(R.plurals.records_shown, rows.size, rows.size),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            FilledTonalIconButton(
                enabled = state.isOnline,
                onClick = { onIntent(BoardIntent.Refresh) },
            ) {
                Icon(painterResource(R.drawable.ic_refresh), stringResource(R.string.refresh))
            }
        }

        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            filters.forEach { filter ->
                FilterChip(
                    selected = state.filter == filter,
                    onClick = { onIntent(BoardIntent.SelectFilter(filter)) },
                    label = { Text(label(filter)) },
                )
            }
        }

        Box(Modifier.fillMaxWidth().height(10.dp), contentAlignment = Alignment.Center) {
            if (state.isLoading && rows.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
        }

        if (!state.isOnline) {
            BoardNotice(stringResource(R.string.offline_board_message))
        }
        if (state.error != null) {
            BoardNotice(
                message = stringResource(R.string.refresh_failed),
                retry = { onIntent(BoardIntent.Refresh) },
            )
        }

        PullToRefreshBox(
            isRefreshing = state.isLoading && rows.isNotEmpty(),
            onRefresh = { if (state.isOnline) onIntent(BoardIntent.Refresh) },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        ) {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (rows.isEmpty() && !state.isLoading && state.isOnline && state.error == null) {
                    item {
                        Text(
                            stringResource(R.string.no_matching_records),
                            modifier = Modifier.padding(vertical = 24.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                items(rows, key = BoardRow::id) { record ->
                    RecordCard(record, onClick = { selectedId = record.id })
                }
            }
        }
    }

    rows.firstOrNull { it.id == selectedId }?.let { record ->
        ModalBottomSheet(onDismissRequest = { selectedId = null }) {
            Column(
                Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 28.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(record.id, style = MaterialTheme.typography.labelLarge)
                Text(record.title, style = MaterialTheme.typography.headlineSmall)
                Text(record.subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(record.summary, style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(4.dp))
                Text(record.detailTitle, style = MaterialTheme.typography.titleMedium)
                Text(record.notes, style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

@Composable
private fun BoardNotice(message: String, retry: (() -> Unit)? = null) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
        shape = MaterialTheme.shapes.medium,
        color = if (retry == null) colors.secondaryContainer else colors.errorContainer,
        contentColor = if (retry == null) colors.onSecondaryContainer else colors.onErrorContainer,
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(message, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            if (retry != null) TextButton(onClick = retry) { Text(stringResource(R.string.retry)) }
        }
    }
}

@Composable
private fun RecordCard(record: BoardRow, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    OutlinedCard(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.outlinedCardColors(containerColor = colors.surfaceContainerLowest),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(record.id, style = MaterialTheme.typography.labelMedium, color = colors.onSurfaceVariant)
                Surface(
                    shape = MaterialTheme.shapes.small,
                    color = if (record.highlighted) colors.primaryContainer else colors.surfaceVariant,
                    contentColor = if (record.highlighted) colors.onPrimaryContainer else colors.onSurfaceVariant,
                ) {
                    Text(
                        record.status,
                        Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
            }
            Text(record.title, style = MaterialTheme.typography.titleMedium)
            Text(record.subtitle, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant)
            Text(record.summary, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
        }
    }
}
