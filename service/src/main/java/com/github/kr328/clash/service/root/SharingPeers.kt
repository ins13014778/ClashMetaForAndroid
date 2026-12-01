package com.github.kr328.clash.service.root

import android.system.Os
import android.system.OsConstants
import java.net.Inet4Address
import java.net.InetAddress

internal data class SharingLink(val device: String, val gateway: InetAddress, val prefix: Int) {
    fun contains(address: InetAddress): Boolean {
        val bytes = address.address
        val local = gateway.address
        if (bytes.size != local.size || address == gateway) return false
        var remaining = prefix
        for (index in bytes.indices) {
            if (remaining <= 0) return true
            val mask = (0xff shl (8 - minOf(8, remaining))) and 0xff
            if (((bytes[index].toInt() xor local[index].toInt()) and mask) != 0) return false
            remaining -= 8
        }
        return true
    }
}

internal data class SharingPeer(val device: String, val address: InetAddress, val mac: String)

internal data class SharingPeers(
    val interfaces: List<String> = emptyList(),
    val links: List<SharingLink> = emptyList(),
    val peers: List<SharingPeer> = emptyList(),
) {
    fun testAddress(mac: String): Pair<InetAddress, InetAddress>? {
        for (peer in peers) {
            if (peer.mac != mac || peer.address !is Inet4Address) continue
            if (peers.count { it.address == peer.address } != 1) continue
            val link = links.firstOrNull { it.device == peer.device && it.contains(peer.address) } ?: continue
            return link.gateway to peer.address
        }
        return null
    }

    fun routes(policies: Map<String, String>): Map<String, String> {
        if (policies.isEmpty()) return emptyMap()
        return peers.groupBy { it.address }.entries.mapNotNull { (address, matches) ->
            val peer = matches.singleOrNull() ?: return@mapNotNull null
            policies[peer.mac]?.let { address.hostAddress.orEmpty() to it }
        }.toMap()
    }

    companion object {
        val macAddress = Regex("[0-9a-f]{2}(:[0-9a-f]{2}){5}")
        private val interfaceName = Regex("[a-zA-Z0-9_.:-]{1,15}")

        fun numericAddress(input: String): InetAddress? {
            val family = if (':' in input) OsConstants.AF_INET6 else OsConstants.AF_INET
            return runCatching { Os.inet_pton(family, input) }.getOrNull()
        }

        fun parse(input: String): SharingPeers? {
            val lines = input.trimEnd().split('\n')
            if (lines.firstOrNull() != "V1" || lines.lastOrNull() != "END") return null
            val links = mutableListOf<SharingLink>()
            val peers = mutableListOf<SharingPeer>()
            val devices = linkedSetOf<String>()
            for (line in lines.subList(1, lines.lastIndex)) {
                val fields = line.split(' ')
                val device = fields.getOrNull(1)?.takeIf { interfaceName.matches(it) } ?: continue
                when (fields.first()) {
                    "IFACE" -> devices.add(device)
                    "LINK" -> {
                        val cidr = fields.getOrNull(2) ?: continue
                        val gateway = numericAddress(cidr.substringBefore('/')) ?: continue
                        val prefix = cidr.substringAfter('/', "").toIntOrNull() ?: continue
                        if (prefix in 1..gateway.address.size * 8) links.add(SharingLink(device, gateway, prefix))
                    }
                    "PEER" -> {
                        val address = numericAddress(fields.getOrNull(2) ?: continue) ?: continue
                        val mac = fields.getOrNull(3)?.takeIf { macAddress.matches(it) } ?: continue
                        if (address.isAnyLocalAddress || address.isMulticastAddress ||
                            address.isLoopbackAddress || address.isLinkLocalAddress) continue
                        peers.add(SharingPeer(device, address, mac))
                    }
                }
            }
            val own = links.mapTo(hashSetOf()) { it.gateway }
            return SharingPeers(devices.toList(), links, peers.distinct().filter { peer ->
                peer.device in devices && peer.address !in own &&
                    links.any { it.device == peer.device && it.contains(peer.address) }
            })
        }
    }
}
