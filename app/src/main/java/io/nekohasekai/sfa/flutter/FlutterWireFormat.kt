package io.nekohasekai.sfa.flutter

import io.nekohasekai.libbox.Libbox
import io.nekohasekai.sfa.backend.model.Connection
import io.nekohasekai.sfa.backend.log.ProcessedLogEntry
import io.nekohasekai.sfa.backend.model.Group
import io.nekohasekai.sfa.backend.tools.STUNTestState
import io.nekohasekai.sfa.backend.tools.TailscaleStatusState
import io.nekohasekai.sfa.bg.TrafficPeriod

/**
 * Pure conversion and validation rules for the Flutter Host Bridge wire schema.
 *
 * Keep field names and bounds here stable: Dart models and host capabilities
 * depend on this versioned representation.
 */
internal object FlutterWireFormat {
    const val SCHEMA_VERSION = 1

    internal fun stunToWire(state: STUNTestState): Map<String, Any?> = mapOf(
        "schemaVersion" to SCHEMA_VERSION, "phase" to state.phase, "externalAddr" to state.externalAddr,
        "latencyMs" to state.latencyMs, "natMapping" to state.natMapping, "natFiltering" to state.natFiltering,
        "natTypeSupported" to state.natTypeSupported, "isRunning" to state.isRunning, "server" to state.server,
        "selectedOutbound" to state.selectedOutbound, "error" to state.error,
        "natMappingText" to runCatching { Libbox.formatNATMapping(state.natMapping) }.getOrDefault("-"),
        "natFilteringText" to runCatching { Libbox.formatNATFiltering(state.natFiltering) }.getOrDefault("-"),
    )
    
    internal fun tailscalePeerToWire(peer: io.nekohasekai.sfa.backend.tools.TailscalePeerData): Map<String, Any?> = mapOf(
        "id" to peer.id, "hostName" to peer.hostName, "dnsName" to peer.dnsName, "os" to peer.os,
        "tailscaleIPs" to peer.tailscaleIPs, "online" to peer.online, "exitNode" to peer.exitNode,
        "exitNodeOption" to peer.exitNodeOption, "stableID" to peer.stableID,
    )
    
    internal fun tailscaleToWire(state: TailscaleStatusState): Map<String, Any?> = mapOf(
        "schemaVersion" to SCHEMA_VERSION, "isSubscribed" to state.isSubscribed, "hasUpdate" to state.hasUpdate,
        "supportsReauthenticate" to state.supportsReauthenticate,
        "endpoints" to state.endpoints.map { endpoint ->
            mapOf("endpointTag" to endpoint.endpointTag, "backendState" to endpoint.backendState,
                "stateText" to endpoint.stateText, "authURL" to endpoint.authURL, "networkName" to endpoint.networkName,
                "magicDNSSuffix" to endpoint.magicDNSSuffix,
                "selfPeer" to endpoint.selfPeer?.let(::tailscalePeerToWire),
                "exitNode" to endpoint.exitNode?.let(::tailscalePeerToWire),
                "peers" to endpoint.userGroups.flatMap { it.peers }.map(::tailscalePeerToWire),
                "keyAuth" to endpoint.keyAuth, "canShareFiles" to endpoint.canShareFiles)
        },
    )

        internal fun connectionsToWire(connections: Map<String, Connection>, isLoading: Boolean): Map<String, Any?> =
            mapOf(
                "isLoading" to isLoading,
                "connections" to connections.values.filter { it.closedAt == null }
                    .sortedByDescending { it.createdAt }.take(200).map { connection ->
                        mapOf(
                            "id" to connection.id,
                            "displayDestination" to connection.displayDestination,
                            "destination" to connection.destination,
                            "network" to connection.network,
                            "outbound" to connection.outbound,
                            "rule" to connection.rule,
                            "chain" to connection.chain,
                            "createdAt" to connection.createdAt,
                            "uploadTotal" to connection.uploadTotal,
                            "downloadTotal" to connection.downloadTotal,
                            "packageName" to connection.processInfo?.packageNames?.firstOrNull().orEmpty(),
                        )
                    },
            )
    
        internal fun logsToWire(logs: List<ProcessedLogEntry>, defaultLevel: String?): Map<String, Any?> =
            mapOf(
                "defaultLevel" to defaultLevel,
                "logs" to logs.takeLast(500).map { log ->
                    mapOf(
                        "id" to log.id,
                        "level" to log.entry.level.label,
                        "message" to log.entry.message,
                        "receivedAt" to log.receivedAt,
                    )
                },
            )
    
        internal fun trafficPeriodFromWire(value: String?): TrafficPeriod = when (value) {
            "today" -> TrafficPeriod.TODAY
            "week" -> TrafficPeriod.WEEK
            "month" -> TrafficPeriod.MONTH
            else -> error("Unsupported traffic period: $value")
        }
    
        internal fun validateGroupSelection(groups: List<Group>, groupTag: String, outboundTag: String) {
            require(groupTag.isNotBlank()) { "Proxy group is required" }
            require(outboundTag.isNotBlank()) { "Outbound is required" }
            val group = groups.firstOrNull { it.tag == groupTag }
                ?: error("Proxy group no longer exists; refresh and retry")
            require(group.selectable) { "This proxy group does not support selection" }
            require(group.items.any { it.tag == outboundTag }) {
                "Outbound is not a member of the selected proxy group"
            }
        }
        internal fun groupsToWire(groups: List<Group>, isLoading: Boolean): Map<String, Any> =
            mapOf(
                "isLoading" to isLoading,
                "groups" to groups.map { group ->
                    mapOf(
                        "tag" to group.tag,
                        "type" to group.type,
                        "displayType" to group.displayType,
                        "selectable" to group.selectable,
                        "selected" to group.selected,
                        "isExpand" to group.isExpand,
                        "items" to group.items.map { item ->
                            mapOf(
                                "tag" to item.tag,
                                "type" to item.type,
                                "displayType" to item.displayType,
                                "urlTestTime" to item.urlTestTime,
                                "urlTestDelay" to item.urlTestDelay,
                            )
                        },
                    )
                },
            )
}
