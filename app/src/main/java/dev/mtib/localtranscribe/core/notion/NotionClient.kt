package dev.mtib.localtranscribe.core.notion

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Minimal Notion API client: create a page under a parent and append blocks to it. */
object NotionClient {
    private const val BASE = "https://api.notion.com/v1"
    private const val NOTION_VERSION = "2022-06-28"
    private const val MAX_BLOCKS = 100

    private val json = kotlinx.serialization.json.Json { ignoreUnknownKeys = true; isLenient = true }

    class Failure(message: String, val retryable: Boolean) : Exception(message)

    data class Created(val pageId: String, val blockIds: List<String>)

    fun createPage(token: String, parentPageId: String, title: String, blocks: List<JsonObject>): Created {
        val body = buildJsonObject {
            putJsonObject("parent") { put("page_id", parentPageId) }
            putJsonObject("properties") {
                putJsonObject("title") {
                    putJsonArray("title") { add(textElement(title)) }
                }
            }
            putJsonArray("children") { blocks.take(MAX_BLOCKS).forEach { add(it) } }
        }
        val response = request(token, "POST", "$BASE/pages", body.toString())
        val id = runCatching {
            json.parseToJsonElement(response).jsonObject["id"]!!.jsonPrimitive.content
        }.getOrNull() ?: throw Failure("Notion не вернул id страницы", retryable = true)
        val first = childrenIds(token, id)
        val rest = if (blocks.size > MAX_BLOCKS) appendBlocks(token, id, blocks.drop(MAX_BLOCKS)) else emptyList()
        return Created(pageId = id, blockIds = first + rest)
    }

    /** Appends blocks and returns their ids in the same order as [blocks]. */
    fun appendBlocks(token: String, pageId: String, blocks: List<JsonObject>): List<String> {
        val ids = mutableListOf<String>()
        blocks.chunked(MAX_BLOCKS).forEach { part ->
            val body = buildJsonObject { putJsonArray("children") { part.forEach { add(it) } } }
            val response = request(token, "PATCH", "$BASE/blocks/$pageId/children", body.toString())
            ids += parseIds(response)
        }
        return ids
    }

    fun setTodoChecked(token: String, blockId: String, checked: Boolean) {
        val body = buildJsonObject { putJsonObject("to_do") { put("checked", checked) } }
        request(token, "PATCH", "$BASE/blocks/$blockId", body.toString())
    }

    private fun childrenIds(token: String, pageId: String): List<String> {
        val response = request(token, "GET", "$BASE/blocks/$pageId/children?page_size=100", null)
        return parseIds(response)
    }

    private fun parseIds(response: String): List<String> = runCatching {
        val root = json.parseToJsonElement(response).jsonObject
        val results = root["results"] as? JsonArray ?: return@runCatching emptyList()
        results.mapNotNull { element ->
            (element as? JsonObject)?.get("id")?.jsonPrimitive?.content
        }
    }.getOrDefault(emptyList())

    private fun request(token: String, method: String, url: String, body: String?): String {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = 60_000
            doOutput = body != null
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Authorization", "Bearer ${token.trim()}")
            setRequestProperty("Notion-Version", NOTION_VERSION)
        }
        try {
            if (body != null) connection.outputStream.use { it.write(body.toByteArray()) }
            val code = connection.responseCode
            val stream = if (code in 200..299) connection.inputStream else connection.errorStream
            val response = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw Failure(messageFor(code, response), retryable = code == 429 || code >= 500)
            }
            return response
        } catch (e: IOException) {
            throw Failure("Нет связи с Notion: ${e.message ?: "сеть недоступна"}", retryable = true)
        } finally {
            connection.disconnect()
        }
    }

    private fun messageFor(code: Int, body: String): String = when (code) {
        401 -> "Notion не принял токен (401) — проверьте интеграцию"
        403 -> "У интеграции нет доступа к этой странице (403) — поделитесь страницей с интеграцией"
        404 -> "Notion не нашёл страницу (404) — проверьте id"
        429 -> "Notion просит подождать: слишком много запросов (429)"
        else -> "Notion ответил $code: " + body.take(200)
    }

    private fun textElement(content: String): JsonObject = buildJsonObject {
        put("type", "text")
        putJsonObject("text") { put("content", content.take(2000)) }
    }

    private fun richText(content: String) = buildJsonArray { add(textElement(content)) }

    fun heading2(text: String): JsonObject = buildJsonObject {
        put("object", "block")
        put("type", "heading_2")
        putJsonObject("heading_2") { put("rich_text", richText(text)) }
    }

    fun paragraph(text: String): JsonObject = buildJsonObject {
        put("object", "block")
        put("type", "paragraph")
        putJsonObject("paragraph") { put("rich_text", richText(text)) }
    }

    fun bullet(text: String): JsonObject = buildJsonObject {
        put("object", "block")
        put("type", "bulleted_list_item")
        putJsonObject("bulleted_list_item") { put("rich_text", richText(text)) }
    }

    fun todo(text: String, checked: Boolean): JsonObject = buildJsonObject {
        put("object", "block")
        put("type", "to_do")
        putJsonObject("to_do") {
            put("rich_text", richText(text))
            put("checked", checked)
        }
    }
}
