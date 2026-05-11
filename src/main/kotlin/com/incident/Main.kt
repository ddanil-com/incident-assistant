package com.incident

import io.github.cdimascio.dotenv.dotenv
import io.ktor.http.*
import io.ktor.serialization.kotlinx.json.*
import io.ktor.server.application.*
import io.ktor.server.engine.*
import io.ktor.server.netty.*
import io.ktor.server.plugins.contentnegotiation.*
import io.ktor.server.request.*
import io.ktor.server.response.*
import io.ktor.server.routing.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.slf4j.LoggerFactory

@Serializable
data class ErrorResponse(val error: String)

fun main() {
    val logger = LoggerFactory.getLogger("Main")

    val dotenv = dotenv { ignoreIfMissing = true }
    val apiKey = dotenv["ANTHROPIC_API_KEY"].takeIf { it.isNotBlank() }
        ?: error("ANTHROPIC_API_KEY is not set. Set it in .env file or as environment variable.")

    val agent = Agent(LlmClient(apiKey))

    logger.info("Starting Incident Assistant on port 8080")

    embeddedServer(Netty, port = 8080) {
        install(ContentNegotiation) {
            json(Json { prettyPrint = true })
        }

        routing {
            post("/analyze") {
                val request = runCatching { call.receive<IncidentRequest>() }.getOrElse {
                    call.respond(HttpStatusCode.BadRequest, ErrorResponse("Invalid request body. Expected: {\"incident\": \"...\"}"))
                    return@post
                }

                if (request.incident.isBlank()) {
                    call.respond(HttpStatusCode.BadRequest, ErrorResponse("Field 'incident' cannot be empty"))
                    return@post
                }

                val result = try {
                    agent.analyze(request.incident)
                } catch (e: AuthException) {
                    logger.error("Auth error: ${e.message}")
                    call.respond(HttpStatusCode.Unauthorized, ErrorResponse(e.message ?: "Authentication failed"))
                    return@post
                } catch (e: ValidationException) {
                    logger.error("Validation error: ${e.message}")
                    call.respond(HttpStatusCode.UnprocessableEntity, ErrorResponse(e.message ?: "Response validation failed"))
                    return@post
                } catch (e: Exception) {
                    logger.error("Analysis failed: ${e.message}")
                    call.respond(HttpStatusCode.InternalServerError, ErrorResponse(e.message ?: "Analysis failed"))
                    return@post
                }

                call.respond(HttpStatusCode.OK, result)
            }

            get("/health") {
                call.respond(mapOf("status" to "ok"))
            }
        }
    }.start(wait = true)
}
