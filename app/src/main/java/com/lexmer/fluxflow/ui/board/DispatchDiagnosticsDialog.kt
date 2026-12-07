package com.lexmer.fluxflow.ui.board

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.res.stringResource
import com.lexmer.fluxflow.R
import com.lexmer.fluxflow.data.DispatchDiagnostics
import com.lexmer.fluxflow.data.DispatchDiagnosticsSummary
import java.io.IOException

@Composable
internal fun DispatchDiagnosticsDialog(diagnostics: DispatchDiagnostics, onDismiss: () -> Unit) {
    val result by produceState<Result<DispatchDiagnosticsSummary>?>(null, diagnostics) {
        value = try {
            Result.success(diagnostics.load())
        } catch (error: IOException) {
            Result.failure(error)
        }
    }
    val summary = result?.getOrNull()
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dispatch_diagnostics_title)) },
        text = {
            Text(
                when {
                    result == null -> stringResource(R.string.dispatch_diagnostics_loading)
                    summary == null -> stringResource(R.string.dispatch_diagnostics_failed)
                    else -> stringResource(
                        R.string.dispatch_diagnostics_summary,
                        summary.eventCount,
                        summary.serverErrorCount,
                        summary.lastEventAt,
                    )
                },
            )
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.ok)) }
        },
    )
}
