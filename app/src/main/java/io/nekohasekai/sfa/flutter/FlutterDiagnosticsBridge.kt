package io.nekohasekai.sfa.flutter

import io.nekohasekai.sfa.backend.tools.STUNTestViewModel
import io.nekohasekai.sfa.bg.BoxService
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
            "routeMatch" -> {
                require(target.isNotEmpty()) { "Enter a domain or IP address" }
                val server = BoxService.dashboardServer ?: error("Start the service first")
                server.testUIRouteMatch(JSONObject().put("target", target).toString())
            }
            "endpointProbe" -> {
                require(target.isNotEmpty()) { "Enter a domain or IP address" }
                val server = BoxService.dashboardServer ?: error("Start the service first")
                server.probeUIEndpoint(JSONObject().put("target", target).toString())
            }
            "dnsQuery" -> {
                require(domain.isNotEmpty()) { "Enter a domain name" }
                val server = BoxService.dashboardServer ?: error("Start the service first")
                server.queryUIDNS(JSONObject().put("domain", domain).toString())
            }
            "dnsClear" -> {
                val server = BoxService.dashboardServer ?: error("Start the service first")
                server.clearUIDNSCache()
                "DNS cache cleared"
            }
            else -> error("Unsupported diagnostic operation")
        }

    fun close() {
        stunJob?.cancel()
        stunJob = null
        stunTestViewModel.cancelTest()
    }
}
