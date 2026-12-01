package com.github.kr328.clash.service.model

import kotlinx.serialization.Serializable

@Serializable
data class SharedDevice(
    val mac: String,
    val interfaces: List<String>,
    val addresses: List<String>,
    val policy: String?,
    val canTest: Boolean,
)

@Serializable
data class SharingStatus(
    val active: Boolean,
    val frameworkEvents: Boolean,
    val interfaces: List<String>,
    val devices: List<SharedDevice>,
    val mode: String,
    val targets: List<String>,
)

@Serializable
data class SharingTest(
    val url: String,
    val client: String,
    val remainingSeconds: Long,
    val internet: Boolean,
    val result: SharingMeasurement? = null,
)

@Serializable
data class SharingMeasurement(
    val lan: SpeedMeasurement,
    val internet: SpeedMeasurement? = null,
)

@Serializable
data class SpeedMeasurement(
    val latencyMs: Double,
    val downloadMbps: Double,
    val uploadMbps: Double,
    val egressIp: String? = null,
)
