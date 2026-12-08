package com.ombhrum.fabushi

/**
 * Canonical MiniApp tool & plugin projection models preserved for
 * [MiniAppWebMcpSurface] and [MiniAppWebMcpSurfaceTest] (`AND-GD-01..05`).
 */
data class MiniAppToolContract(
    val name: String,
    val description: String,
    val approval: String,
    val title: String? = null,
    val inputSchemaJson: String? = null,
)

data class MarketplacePlugin(
    val pluginId: String,
    val displayName: String,
    val description: String,
    val latestVersion: String?,
    val sourceRef: String? = null,
    val tools: List<MiniAppToolContract> = emptyList(),
)
