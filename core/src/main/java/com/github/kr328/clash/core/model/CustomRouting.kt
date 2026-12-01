package com.github.kr328.clash.core.model

import kotlinx.serialization.Serializable

@Serializable
data class CustomRouting(val type: Type, val value: String, val target: String) {
    @Serializable
    enum class Type { App, Domain, DomainSuffix }
}

@Serializable
data class PortForward(val network: List<String>, val address: String, val target: String, val proxy: String = "")
