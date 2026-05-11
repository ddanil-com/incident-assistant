package com.incident

import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory

class Agent(private val llm: LlmClient) {

    private val logger = LoggerFactory.getLogger(Agent::class.java)
    private val json = Json { ignoreUnknownKeys = true }

    fun analyze(incidentText: String): IncidentAnalysis {
        // Stage 1: parse input
        val input = parseInput(incidentText)

        // Stage 2: load auxiliary context
        val systemDesc = loadResource("system_description.txt")
        val pastIncidents = loadResource("past_incidents.txt")

        // Stage 3 + 4: call LLM and validate output (with retry)
        return callWithRetry(input, systemDesc, pastIncidents)
    }

    // Stage 1 — normalize raw incident text
    private fun parseInput(text: String): String {
        if (text.isBlank()) throw IllegalArgumentException("Incident description cannot be empty")
        return text.trim()
    }

    // Stage 2 — load context files from classpath resources
    private fun loadResource(name: String): String =
        Thread.currentThread().contextClassLoader
            .getResourceAsStream(name)
            ?.bufferedReader()
            ?.readText()
            ?: throw RuntimeException("Context file not found: $name")

    // Stage 3 — build prompt with full context
    private fun buildPrompt(incident: String, systemDesc: String, pastIncidents: String, strict: Boolean): String {
        val strictLine = if (strict)
            "\nCRITICAL: Your previous response was not valid JSON. Return ONLY the raw JSON object. No markdown. No code blocks. No text before or after."
        else ""

        return """
You are an AI assistant helping on-call engineers triage production incidents.

## Payment Platform Architecture
$systemDesc

## Past Incidents (reference examples)
$pastIncidents

## Current Incident
$incident

## Instructions
Analyze the incident and return a JSON object with this exact structure:
{
  "category": "short category label",
  "summary": "what is happening, who is affected, how critical",
  "severity": "low|medium|high",
  "hypotheses": [
    {
      "title": "hypothesis title",
      "reasoning": "why this could be the root cause",
      "next_steps": ["check step 1", "check step 2", "check step 3"]
    }
  ]
}

Rules:
- severity must be exactly one of: low, medium, high
- provide 2-3 hypotheses
- each hypothesis must have 2-3 next_steps
- Return ONLY valid JSON. No markdown. No code blocks. No explanation.$strictLine
        """.trimIndent()
    }

    // Stage 4 — validate + retry loop on bad JSON or wrong format
    private fun callWithRetry(
        incident: String,
        systemDesc: String,
        pastIncidents: String,
        maxRetries: Int = 3
    ): IncidentAnalysis {
        var lastError: Exception? = null

        repeat(maxRetries) { attempt ->
            try {
                val prompt = buildPrompt(incident, systemDesc, pastIncidents, strict = attempt > 0)
                val raw = llm.complete(prompt)
                logger.debug("LLM raw response (attempt $attempt): $raw")
                val cleaned = extractJson(raw)
                val analysis = json.decodeFromString<IncidentAnalysis>(cleaned)
                validateStructure(analysis)
                return normalizeAnalysis(analysis)
            } catch (e: AuthException) {
                throw e  // wrong API key — no point retrying
            } catch (e: Exception) {
                logger.warn("Attempt $attempt failed: ${e.message}")
                lastError = e
            }
        }

        throw RuntimeException("Failed after $maxRetries attempts. Last error: ${lastError?.message}")
    }

    // Strip markdown code fences if model wraps JSON in them
    private fun extractJson(raw: String): String {
        val stripped = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()

        val start = stripped.indexOf('{')
        val end = stripped.lastIndexOf('}')
        if (start == -1 || end == -1 || end < start) {
            throw ValidationException("No JSON object found in LLM response")
        }
        return stripped.substring(start, end + 1)
    }

    // Validate the parsed structure has required content
    private fun validateStructure(analysis: IncidentAnalysis) {
        if (analysis.category.isBlank()) throw ValidationException("Missing field: category")
        if (analysis.summary.isBlank()) throw ValidationException("Missing field: summary")
        if (analysis.hypotheses.isEmpty()) throw ValidationException("hypotheses list is empty")
        analysis.hypotheses.forEach { h ->
            if (h.title.isBlank()) throw ValidationException("Hypothesis has blank title")
            if (h.next_steps.isEmpty()) throw ValidationException("Hypothesis '${h.title}' has no next_steps")
        }
    }

    // Normalize severity to a valid value; default to "medium" if unexpected
    private fun normalizeAnalysis(analysis: IncidentAnalysis): IncidentAnalysis {
        val validSeverities = setOf("low", "medium", "high")
        val severity = analysis.severity.lowercase().let {
            if (it in validSeverities) it else "medium"
        }
        return analysis.copy(severity = severity)
    }
}
