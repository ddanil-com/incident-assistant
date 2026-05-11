# Incident Assistant

An AI-powered agent that analyzes production incidents and returns structured triage output: category, severity, summary, and ranked hypotheses with next steps.

---

## Run

### Bash (Linux / macOS)

```bash
docker build -t incident-assistant .

# Option 1 — pass the key directly
docker run -p 8080:8080 -e ANTHROPIC_API_KEY=your_key incident-assistant

# Option 2 — use .env file (recommended)
cp .env.example .env
# fill in ANTHROPIC_API_KEY in .env
docker run -p 8080:8080 --env-file .env incident-assistant
```

Health check:
```bash
curl http://localhost:8080/health
```

### PowerShell (Windows)

```powershell
docker build -t incident-assistant .

# Option 1 — pass the key directly
docker run -p 8080:8080 -e ANTHROPIC_API_KEY=your_key incident-assistant

# Option 2 — use .env file (recommended)
Copy-Item .env.example .env
# open .env and fill in ANTHROPIC_API_KEY
docker run -p 8080:8080 --env-file .env incident-assistant
```

Health check:
```powershell
Invoke-RestMethod http://localhost:8080/health
```

---

## Test

**Endpoint:** `POST http://localhost:8080/analyze`

**Request body:**
```json
{ "incident": "describe the incident here" }
```

**Response:**
```json
{
  "category": "short label",
  "summary": "what is happening, who is affected, how critical",
  "severity": "low | medium | high",
  "hypotheses": [
    {
      "title": "hypothesis title",
      "reasoning": "why this could be the root cause",
      "next_steps": ["step 1", "step 2", "step 3"]
    }
  ]
}
```

---

## Agent Architecture

The agent processes each incident through 4 explicit stages:

```
POST /analyze
      │
      ▼
┌─────────────────┐
│  Stage 1        │  parseInput()
│  Parse Input    │  Trim and validate raw incident text
└────────┬────────┘
         │
         ▼
┌─────────────────┐
│  Stage 2        │  loadContext()
│  Load Context   │  Read system_description.txt + past_incidents.txt
│                 │  from classpath resources (bundled in JAR)
└────────┬────────┘
         │
         ▼
┌─────────────────┐
│  Stage 3        │  callLlm()
│  Call LLM       │  POST to Anthropic API (claude-sonnet-4-6)
│                 │  Full prompt = architecture + past incidents + current incident
└────────┬────────┘
         │
         ▼
┌─────────────────┐
│  Stage 4        │  validateOutput() + retryIfFailed()
│  Validate &     │  Parse JSON → deserialize to IncidentAnalysis
│  Retry          │  On failure: retry up to 3× with stricter prompt
└────────┬────────┘
         │
         ▼
    IncidentAnalysis JSON
```

**Key behaviors:**
- JSON wrapped in markdown code fences → stripped automatically before parsing
- Invalid severity value → normalized to `"medium"`
- Parse failure on attempt 2+ → prompt adds `CRITICAL: Return ONLY raw JSON`
- Invalid API key → fails immediately (no retry)
- Context files are loaded fresh per request from classpath

---

## Test Cases

### INC-101 — External payment provider issue

**Input:**
```json
{
  "incident": "INC-101: Customers report that they cannot pay by card. In payment-service logs we see massive timeouts when calling the PayGate provider. The issue started around 12:05 UTC. No other metric anomalies were noticed."
}
```

**Expected output shape:**
```json
{
  "category": "External Payment Provider Issue",
  "severity": "high",
  "summary": "...",
  "hypotheses": [
    { "title": "PayGate provider outage", "reasoning": "...", "next_steps": ["..."] },
    { "title": "Network connectivity to PayGate", "reasoning": "...", "next_steps": ["..."] }
  ]
}
```

---

### INC-102 — DB degradation caused by reporting

**Input:**
```json
{
  "incident": "INC-102: Sharp increase in response time for /payments/create (up to 5-7 seconds). DB dashboards show high CPU and many long-running queries from reporting-service. Some customers receive 504 Gateway Timeout from api-gateway."
}
```

**Expected output shape:**
```json
{
  "category": "Database Degradation",
  "severity": "high",
  "summary": "...",
  "hypotheses": [
    { "title": "reporting-service overloading the DB", "reasoning": "...", "next_steps": ["..."] },
    { "title": "Missing index on payments table", "reasoning": "...", "next_steps": ["..."] }
  ]
}
```

---

### INC-103 — Notification delivery issue

**Input:**
```json
{
  "incident": "INC-103: Users do not receive top-up confirmation e-mails. Money is credited successfully, balances are correct. In notification-service logs there are intermittent connection errors to the SMTP provider."
}
```

**Expected output shape:**
```json
{
  "category": "Notification Delivery Issue",
  "severity": "medium",
  "summary": "...",
  "hypotheses": [
    { "title": "SMTP provider outage", "reasoning": "...", "next_steps": ["..."] },
    { "title": "Rate limiting or credential issue", "reasoning": "...", "next_steps": ["..."] }
  ]
}
```

---

### INC-104 — Authentication errors

**Input:**
```json
{
  "incident": "INC-104: Some customers cannot log in via the mobile app. auth-service responds with 401 errors. Logs show messages about invalid token signatures. No large-scale failures in other services."
}
```

**Expected output shape:**
```json
{
  "category": "User Authentication Errors",
  "severity": "high",
  "summary": "...",
  "hypotheses": [
    { "title": "JWT signing key rotation", "reasoning": "...", "next_steps": ["..."] },
    { "title": "Clock skew between services", "reasoning": "...", "next_steps": ["..."] }
  ]
}
```

---

## Trade-offs

| Decision | What was chosen | Alternative |
|---|---|---|
| **HTTP client** | OkHttp (simple, battle-tested) | Ktor client (more idiomatic but heavier) |
| **Context loading** | Files bundled in JAR at build time | Read from disk at runtime (easier to update without rebuild) |
| **Retry strategy** | Up to 3 attempts, stricter prompt on retry | Exponential backoff (overkill for a single-call pipeline) |
| **Severity fallback** | Default to `"medium"` if LLM returns unexpected value | Reject and surface error to caller |
| **Structured output** | Prompt engineering + JSON parse | Anthropic tool use / structured output API (more reliable but ties to vendor feature) |
| **No streaming** | Wait for full response before returning | Streaming would reduce time-to-first-byte but complicates JSON validation |
