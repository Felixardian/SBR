package io.nekohasekai.sfa.flutter

import io.nekohasekai.sfa.backend.tools.STUNTestViewModel
import io.nekohasekai.libbox.CoreIpcClient
import io.nekohasekai.sfa.constant.Status
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import org.json.JSONObject

/** STUN/NAT and dashboard diagnostics owned by the Flutter tools domain. */
internal class FlutterDiagnosticsBridge(
    private val host: BoxHost,
    private val stunTestViewModel: STUNTestViewModel,
    private val scope: CoroutineScope,
) {
    private var stunJob: Job? = null

    fun snapshot(): Map<String, Any?> =
        FlutterWireFormat.stunToWire(stunTestViewModel.uiState.value)

    fun update(server: String?, outbound: String?): Map<String, Any?> {
        server?.let(stunTestViewModel::updateServer)
        outbound?.let(stunTestViewModel::selectOutbound)
        return snapshot()
    }

    fun start(onSnapshot: (Map<String, Any?>) -> Unit): Map<String, Any?> {
        stunJob?.cancel()
        stunJob = scope.launch {
            stunTestViewModel.uiState.collect { state ->
                onSnapshot(FlutterWireFormat.stunToWire(state))
            }
        }
        stunTestViewModel.startTest(host.serviceStatus.value == Status.Started)
        return snapshot()
    }

    fun cancel(): Map<String, Any?> {
        stunTestViewModel.cancelTest()
        stunJob?.cancel()
        stunJob = null
        return snapshot()
    }

    fun execute(operation: String, target: String, domain: String): String =
        when (operation) {
            // Diagnostics execute in the :core process via IPC;
            // a stopped service surfaces the core-side error.
            "routeMatch" -> {
                require(target.isNotEmpty()) { "Enter a domain or IP address" }
                diag("diagRoute", JSONObject().put("target", target).toString())
            }
            "endpointProbe" -> {
                require(target.isNotEmpty()) { "Enter a domain or IP address" }
                diag("diagProbe", JSONObject().put("target", target).toString())
            }
            "dnsQuery" -> {
                require(domain.isNotEmpty()) { "Enter a domain name" }
                diag("diagDns", JSONObject().put("domain", domain).toString())
            }
            "dnsClear" -> {
                if (!CoreIpcClient.isBound) error("Start the service first")
                CoreIpcClient.execute("diagClearDns")
                "DNS cache cleared"
            }
            else -> error("Unsupported diagnostic operation")
        }

    private fun diag(op: String, request: String): String {
        if (!CoreIpcClient.isBound) error("Start the service first")
        return CoreIpcClient.executeObject(op, JSONObject().put("request", request)).toString()
    }

    fun close() {
        stunJob?.cancel()
        stunJob = null
        stunTestViewModel.cancelTest()
    }
}
