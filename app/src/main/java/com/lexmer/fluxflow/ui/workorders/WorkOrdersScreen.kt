package com.lexmer.fluxflow.ui.workorders

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import com.lexmer.fluxflow.R
import com.lexmer.fluxflow.domain.WorkOrder
import com.lexmer.fluxflow.domain.WorkOrderFilter
import com.lexmer.fluxflow.domain.WorkOrderStatus
import com.lexmer.fluxflow.ui.board.BoardIntent
import com.lexmer.fluxflow.ui.board.BoardRow
import com.lexmer.fluxflow.ui.board.BoardUiState
import com.lexmer.fluxflow.ui.board.DispatchBoard

@Composable
internal fun WorkOrdersScreen(
    state: BoardUiState<WorkOrderFilter, WorkOrder>,
    onIntent: (BoardIntent<WorkOrderFilter>) -> Unit,
) {
    DispatchBoard(
        title = stringResource(R.string.work_orders),
        state = state,
        filters = WorkOrderFilter.entries,
        label = { filter ->
            stringResource(when (filter) {
                WorkOrderFilter.ALL -> R.string.filter_all
                WorkOrderFilter.OPEN -> R.string.status_open
                WorkOrderFilter.COMPLETED -> R.string.status_completed
            })
        },
        onIntent = onIntent,
        row = { order ->
            val open = order.status == WorkOrderStatus.OPEN
            BoardRow(
                id = order.id,
                title = order.title,
                subtitle = order.siteName,
                summary = stringResource(R.string.order_assignment, order.scheduledFor, order.assignedTo),
                status = stringResource(if (open) R.string.status_open else R.string.status_completed),
                highlighted = open,
                detailTitle = stringResource(R.string.work_notes),
                notes = order.notes,
            )
        },
    )
}
