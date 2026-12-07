package com.lexmer.fluxflow

import android.app.Application
import com.lexmer.fluxflow.data.DispatchDiagnostics
import com.lexmer.fluxflow.data.DispatchSnapshot
import com.lexmer.fluxflow.sync.SyncConnection

class FluxFlowApplication : Application() {
    internal val connection = SyncConnection()
    internal val snapshot by lazy { DispatchSnapshot(assets) }
    internal val diagnostics by lazy { DispatchDiagnostics(assets, BuildConfig.DISPATCH_DIAGNOSTICS_ASSET) }
}
