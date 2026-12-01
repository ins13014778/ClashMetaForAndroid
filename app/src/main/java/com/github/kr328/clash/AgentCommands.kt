package com.github.kr328.clash

import android.content.Context
import com.github.kr328.clash.core.Clash
import com.github.kr328.clash.core.model.ConfigurationOverride
import com.github.kr328.clash.core.model.CustomRouting
import com.github.kr328.clash.core.model.PortForward
import com.github.kr328.clash.core.model.ProxySort
import com.github.kr328.clash.design.model.NetworkSettings
import com.github.kr328.clash.design.store.UiStore
import com.github.kr328.clash.remote.StatusClient
import com.github.kr328.clash.service.model.AccessControlMode
import com.github.kr328.clash.service.store.ServiceStore
import com.github.kr328.clash.util.startClashService
import com.github.kr328.clash.util.stopClashService
import com.github.kr328.clash.util.withClash
import com.github.kr328.clash.util.withProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import java.util.UUID

internal class AgentCommands(private val context: Context) {
    private val json = ProxyConfiguration.json
    private val service = ServiceStore(context)
    private val ui = UiStore(context)
    private val status = StatusClient(context)

    private val restrictedOverride = setOf(
        "secret", "authentication", "external-controller", "external-controller-tls", "external-controller-cors",
        "cmfa-custom-routing", "cmfa-port-forwards", "geox-url",
    )

    suspend fun run(operation: String, args: JsonObject): JsonElement = when (operation) {
        "status" -> buildJsonObject {
            val runtime = status.runtimeState()
            put("running", runtime.running)
            put("ready", runtime.ready)
            put("rootRouting", runtime.rootRouting)
            put("hotspotSharing", runtime.sharing)
            put("hotspotRecording", runtime.sharing && service.rootHotspotLog)
            put("rootFailure", runtime.rootFailure)
            put("activeProfile", service.activeProfile?.toString())
            if (runtime.ready) put("mode", withClash { queryTunnelState().mode.name.lowercase() })
        }
        "network_get" -> networkSettings(NetworkSettings.read(ui, service))
        "network_patch" -> result(NetworkChanges.change(context) { editNetwork(it, args) }.await())
        "apps_list" -> JsonArray(ProxyConfiguration.applications(context).map { (pkg, label) ->
            buildJsonObject {
                put("package", pkg)
                put("label", label)
            }
        })
        "clash_start" -> {
            if (!status.runtimeState().running) {
                withContext(Dispatchers.Main) {
                    check(context.startClashService() == null) { "Grant VPN permission on the phone first" }
                }
            }
            withTimeout(15_000) { while (!status.runtimeState().ready) delay(150) }
            result("running")
        }
        "clash_stop" -> {
            context.stopClashService()
            withTimeout(15_000) { while (status.runtimeState().running) delay(150) }
            result("stopped")
        }
        "profiles_list" -> JsonArray(withProfile { queryAll() }.map { profile ->
            buildJsonObject {
                put("id", profile.uuid.toString())
                put("name", profile.name)
                put("type", profile.type.name)
                put("active", profile.active)
                put("updateInterval", profile.interval)
                put("updatedAt", profile.updatedAt)
            }
        })
        "profile_activate" -> {
            withProfile {
                val profile = requireNotNull(queryByUUID(UUID.fromString(args.string("id")))) { "Profile not found" }
                setActive(profile)
            }
            result("activation_requested")
        }
        "targets_list" -> JsonArray(ProxyConfiguration.targets().map(::JsonPrimitive))
        "group_get" -> json.encodeToJsonElement(withClash { queryProxyGroup(args.string("group"), ProxySort.Default) })
        "group_select" -> {
            val group = args.string("group")
            val target = args.string("target")
            withClash {
                require(queryProxyGroup(group, ProxySort.Default).proxies.any { it.name == target }) {
                    "Target is not in the proxy group"
                }
                check(patchSelector(group, target)) { "Group is not selectable" }
            }
            result("selected")
        }
        "group_healthcheck" -> {
            withClash { healthCheck(args.string("group")) }
            result("checked")
        }
        "core_get" -> buildJsonObject {
            put("override", JsonObject(overrideJson(getOverride()).filterKeys { it !in restrictedOverride }))
            if (status.runtimeState().ready) put("effectiveListeners", json.encodeToJsonElement(withClash { queryConfiguration() }))
        }
        "core_patch" -> {
            require(args.keys.none { it in restrictedOverride }) { "Use dedicated tools for routing and forwarding. Controller settings stay in the app." }
            result(ProxyConfiguration.change(context) { previous ->
                val merged = try {
                    json.decodeFromJsonElement<ConfigurationOverride>(merge(overrideJson(previous), args))
                } catch (_: kotlinx.serialization.SerializationException) {
                    throw IllegalArgumentException("Invalid or unsupported Mihomo override field")
                }
                require(!args.containsKey("allow-lan") || merged.allowLan != true ||
                    merged.authentication.orEmpty().any { it.substringBefore(':').isNotBlank() && it.substringAfter(':', "").isNotBlank() }) {
                    "Set proxy authentication in the app before enabling LAN proxy access"
                }
                merged
            }.await())
        }
        "routing_get" -> json.encodeToJsonElement(getOverride().customRouting.orEmpty())
        "routing_set" -> {
            val values = json.decodeFromJsonElement<List<CustomRouting>>(args.getValue("rules"))
            require(values.size <= 128) { "At most 128 custom rules are supported" }
            val targets = ProxyConfiguration.targets().toSet()
            val rules = values.map { rule ->
                require(rule.target in targets) { "Unknown routing target" }
                ProxyConfiguration.normalize(context, rule)
            }
            result(ProxyConfiguration.change(context) { it.copy(customRouting = rules) }.await())
        }
        "forwards_get" -> json.encodeToJsonElement(getOverride().portForwards.orEmpty())
        "forwards_set" -> {
            val tunnels = json.decodeFromJsonElement<List<PortForward>>(args.getValue("forwards"))
            ProxyConfiguration.checkTunnels(tunnels)
            if (tunnels.any { it.proxy.isNotEmpty() }) {
                val targets = ProxyConfiguration.targets().toSet()
                require(tunnels.all { it.proxy.isEmpty() || it.proxy in targets }) { "Unknown forward proxy" }
            }
            result(ProxyConfiguration.change(context) { it.copy(portForwards = tunnels) }.await())
        }
        "sharing_status" -> json.parseToJsonElement(withClash { querySharingStatus() })
        "sharing_set_device" -> {
            val mac = args.string("mac").lowercase()
            val target = args.getValue("target").let {
                if (it == JsonNull) null else args.string("target")
            }
            withClash { setSharedDevicePolicy(mac, target) }
            result("saved")
        }
        "sharing_test_start" -> {
            val mac = args.string("mac").lowercase()
            val internet = args["internet"]?.jsonPrimitive?.let {
                require(!it.isString) { "internet must be a boolean" }
                it.boolean
            } ?: false
            json.parseToJsonElement(withClash { startSharedDeviceTest(mac, internet) })
        }
        "sharing_test_status" -> json.parseToJsonElement(withClash { querySharedDeviceTest() })
        "sharing_test_stop" -> {
            withClash { stopSharedDeviceTest() }
            result("stopped")
        }
        "hotspot_log" -> buildJsonObject { put("entries", withClash { queryHotspotLog() }) }
        else -> throw IllegalArgumentException("Unknown operation")
    }

    private suspend fun getOverride() = withClash { queryOverride(Clash.OverrideSlot.Persist) }

    private fun overrideJson(value: ConfigurationOverride) = json.encodeToJsonElement(value).jsonObject

    private fun merge(old: JsonObject, patch: JsonObject): JsonObject = JsonObject(old + patch.mapValues { (name, value) ->
        val previous = old[name]
        if (previous is JsonObject && value is JsonObject) merge(previous, value) else value
    })

    private fun result(value: String) = buildJsonObject { put("result", value) }

    private fun JsonObject.string(field: String): String {
        val value = getValue(field).jsonPrimitive
        require(value.isString && value.content.isNotBlank()) { "$field must be a nonempty string" }
        return value.content
    }

    private fun editNetwork(settings: NetworkSettings, args: JsonObject): NetworkSettings {
        for ((key, value) in args) {
            fun boolean() = value.jsonPrimitive.takeUnless { it.isString }?.booleanOrNull
                ?: throw IllegalArgumentException("$key must be a boolean")
            when (key) {
                "enableVpn" -> settings.enableVpn = boolean()
                "bypassPrivateNetwork" -> settings.bypassPrivateNetwork = boolean()
                "dnsHijacking" -> settings.dnsHijacking = boolean()
                "allowBypass" -> settings.allowBypass = boolean()
                "allowIpv6" -> settings.allowIpv6 = boolean()
                "systemProxy" -> settings.systemProxy = boolean()
                "rootMode" -> settings.rootMode = boolean()
                "rootTethering" -> settings.rootTethering = boolean()
                "rootHotspotLog" -> settings.rootHotspotLog = boolean()
                "dynamicNotification" -> settings.dynamicNotification = boolean()
                "tunStackMode" -> settings.tunStackMode = args.string(key)
                "accessControlMode" -> settings.accessControlMode = AccessControlMode.valueOf(args.string(key))
                "accessControlPackages" -> {
                    val packages = value.jsonArray
                    require(packages.size <= 2048)
                    settings.accessControlPackages = packages.map {
                        val pkg = it.jsonPrimitive
                        require(pkg.isString && pkg.content.matches(Regex("[A-Za-z0-9_.]{1,255}"))) { "Invalid package name" }
                        pkg.content
                    }.toSet()
                }
                else -> throw IllegalArgumentException("Unknown network setting: $key")
            }
        }
        return settings
    }

    private fun networkSettings(value: NetworkSettings) = buildJsonObject {
        put("enableVpn", value.enableVpn)
        put("bypassPrivateNetwork", value.bypassPrivateNetwork)
        put("dnsHijacking", value.dnsHijacking)
        put("allowBypass", value.allowBypass)
        put("allowIpv6", value.allowIpv6)
        put("systemProxy", value.systemProxy)
        put("tunStackMode", value.tunStackMode)
        put("accessControlMode", value.accessControlMode.name)
        put("accessControlPackages", JsonArray(value.accessControlPackages.sorted().map(::JsonPrimitive)))
        put("rootMode", value.rootMode)
        put("rootTethering", value.rootTethering)
        put("rootHotspotLog", value.rootHotspotLog)
        put("dynamicNotification", value.dynamicNotification)
    }
}
