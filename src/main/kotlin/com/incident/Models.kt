package com.incident

import kotlinx.serialization.Serializable

@Serializable
data class IncidentRequest(val incident: String)

@Serializable
data class Hypothesis(
    val title: String,
    val reasoning: String,
    val next_steps: List<String>
)

@Serializable
data class IncidentAnalysis(
    val category: String,
    val summary: String,
    val severity: String,
    val hypotheses: List<Hypothesis>
)
