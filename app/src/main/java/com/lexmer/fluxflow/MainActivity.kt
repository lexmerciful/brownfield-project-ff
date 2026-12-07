package com.lexmer.fluxflow

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.lexmer.fluxflow.ui.board.DispatchDiagnosticsDialog
import com.lexmer.fluxflow.ui.sites.SitesScreen
import com.lexmer.fluxflow.ui.sites.SitesViewModel
import com.lexmer.fluxflow.ui.theme.FluxFlowTheme
import com.lexmer.fluxflow.ui.workorders.WorkOrdersScreen
import com.lexmer.fluxflow.ui.workorders.WorkOrdersViewModel

class MainActivity : ComponentActivity() {
    private val fluxFlow get() = application as FluxFlowApplication
    private val workOrders by viewModels<WorkOrdersViewModel> {
        viewModelFactory {
            initializer { WorkOrdersViewModel(fluxFlow.snapshot.workOrders, fluxFlow.connection) }
        }
    }
    private val sites by viewModels<SitesViewModel> {
        viewModelFactory {
            initializer { SitesViewModel(fluxFlow.snapshot.sites, fluxFlow.connection) }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { FluxFlowContent() }
    }

    @OptIn(ExperimentalMaterial3Api::class)
    @Composable
    private fun FluxFlowContent() {
        FluxFlowTheme {
            var destination by rememberSaveable { mutableStateOf(Destination.WORK_ORDERS) }
            var showDiagnostics by rememberSaveable { mutableStateOf(false) }
            val connection by fluxFlow.connection.state.collectAsStateWithLifecycle()
            val online = connection.isOnline

            Scaffold(
                topBar = {
                    TopAppBar(
                        title = { Text(stringResource(R.string.app_name)) },
                        actions = {
                            TextButton(onClick = { showDiagnostics = true }) {
                                Text(stringResource(R.string.dispatch_diagnostics_action))
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                val indicator = if (online) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.outline
                                }
                                Box(Modifier.size(8.dp).background(indicator, CircleShape))
                                Text(
                                    text = stringResource(
                                        if (online) R.string.online else R.string.offline,
                                    ),
                                    style = MaterialTheme.typography.labelMedium,
                                )
                            }
                            TextButton(onClick = {
                                fluxFlow.connection.setOnline(!fluxFlow.connection.state.value.isOnline)
                            }) {
                                Text(stringResource(if (online) R.string.go_offline else R.string.reconnect))
                            }
                        },
                    )
                },
                bottomBar = {
                    NavigationBar {
                        Destination.entries.forEach { item ->
                            NavigationBarItem(
                                selected = item == destination,
                                onClick = { destination = item },
                                icon = { Icon(painterResource(item.icon), contentDescription = null) },
                                label = { Text(stringResource(item.label)) },
                            )
                        }
                    }
                },
            ) { padding ->
                Box(Modifier.padding(padding)) {
                    when (destination) {
                        Destination.WORK_ORDERS -> {
                            val state by workOrders.state.collectAsStateWithLifecycle()
                            WorkOrdersScreen(state, workOrders::accept)
                        }
                        Destination.SITES -> {
                            val state by sites.state.collectAsStateWithLifecycle()
                            SitesScreen(state, sites::accept)
                        }
                    }
                }
            }
            if (showDiagnostics) {
                DispatchDiagnosticsDialog(fluxFlow.diagnostics) { showDiagnostics = false }
            }
        }
    }
}

private enum class Destination(@get:StringRes val label: Int, @get:DrawableRes val icon: Int) {
    WORK_ORDERS(R.string.work_orders, R.drawable.ic_work_orders),
    SITES(R.string.sites, R.drawable.ic_sites),
}
