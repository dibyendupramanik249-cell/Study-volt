package com.example.data.library

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class ScrapedBookCandidate(
  val externalId: String,
  val title: String,
  val author: String,
  val subject: String,
  val sourceRepo: String,
  val summary: String,
  val fullTextUrl: String? = null,
  val webUrl: String? = null,
)

class BookScraperRepository(
  private val httpClient: OkHttpClient = OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(25, TimeUnit.SECONDS)
    .build(),
) {

  suspend fun searchOpenRepositories(
    query: String,
    subjectFilter: String = "General",
  ): Result<List<ScrapedBookCandidate>> = withContext(Dispatchers.IO) {
    try {
      val cleanQuery = query.trim().ifBlank { "computer science" }
      val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
      val results = mutableListOf<ScrapedBookCandidate>()

      // 1. Gutendex (Project Gutenberg open textbooks & classics with direct plain text)
      runCatching {
        val req = Request.Builder()
          .url("https://gutendex.com/books/?search=$encoded")
          .header("User-Agent", "StudyVault/1.0")
          .build()
        httpClient.newCall(req).execute().use { resp ->
          if (resp.isSuccessful) {
            val body = resp.body?.string().orEmpty()
            val root = JSONObject(body)
            val arr = root.optJSONArray("results")
            if (arr != null) {
              for (i in 0 until minOf(6, arr.length())) {
                val item = arr.optJSONObject(i) ?: continue
                val id = item.optInt("id").toString()
                val title = item.optString("title").take(180)
                val authorsArr = item.optJSONArray("authors")
                val author = if (authorsArr != null && authorsArr.length() > 0) {
                  authorsArr.optJSONObject(0)?.optString("name").orEmpty().ifBlank { "Public Domain" }
                } else {
                  "Public Domain"
                }
                val subjectsArr = item.optJSONArray("subjects")
                val subj = if (subjectsArr != null && subjectsArr.length() > 0) {
                  subjectsArr.optString(0).substringBefore(" -- ").take(50)
                } else {
                  subjectFilter
                }
                val formats = item.optJSONObject("formats")
                val textUrl = formats?.optString("text/plain; charset=utf-8")?.takeIf { it.isNotBlank() }
                  ?: formats?.optString("text/plain; charset=us-ascii")?.takeIf { it.isNotBlank() }
                  ?: formats?.optString("text/plain")?.takeIf { it.isNotBlank() }
                if (title.isNotBlank()) {
                  results.add(
                    ScrapedBookCandidate(
                      externalId = "gutendex_$id",
                      title = title,
                      author = author.take(100),
                      subject = subj.ifBlank { subjectFilter },
                      sourceRepo = "Gutendex",
                      summary = "Full open-access text ready for offline AES-256-GCM encrypted indexing.",
                      fullTextUrl = textUrl,
                      webUrl = "https://www.gutenberg.org/ebooks/$id",
                    ),
                  )
                }
              }
            }
          }
        }
      }

      // 2. Open Library Search API
      runCatching {
        val req = Request.Builder()
          .url("https://openlibrary.org/search.json?q=$encoded&limit=6")
          .header("User-Agent", "StudyVault/1.0")
          .build()
        httpClient.newCall(req).execute().use { resp ->
          if (resp.isSuccessful) {
            val body = resp.body?.string().orEmpty()
            val root = JSONObject(body)
            val docs = root.optJSONArray("docs")
            if (docs != null) {
              for (i in 0 until minOf(6, docs.length())) {
                val doc = docs.optJSONObject(i) ?: continue
                val key = doc.optString("key").trim()
                val title = doc.optString("title").trim().take(180)
                val authors = doc.optJSONArray("author_name")
                val author = authors?.optString(0).orEmpty().ifBlank { "Open Library" }
                val firstYear = doc.optInt("first_publish_year", 0)
                val subjects = doc.optJSONArray("subject")
                val subj = subjects?.optString(0)?.take(50)?.ifBlank { subjectFilter } ?: subjectFilter
                if (title.isNotBlank() && key.isNotBlank()) {
                  results.add(
                    ScrapedBookCandidate(
                      externalId = "ol_${key.removePrefix("/works/")}",
                      title = title,
                      author = author.take(100),
                      subject = subj,
                      sourceRepo = "OpenLibrary",
                      summary = buildString {
                        append("Indexed from Open Library")
                        if (firstYear > 0) append(" ($firstYear)")
                        append(". Fetches work synopsis, subjects, and curriculum metadata for offline encrypted storage.")
                      },
                      fullTextUrl = "https://openlibrary.org$key.json",
                      webUrl = "https://openlibrary.org$key",
                    ),
                  )
                }
              }
            }
          }
        }
      }

      // 3. arXiv Open STEM Repository
      runCatching {
        val req = Request.Builder()
          .url("https://export.arxiv.org/api/query?search_query=all:$encoded&max_results=5")
          .header("User-Agent", "StudyVault/1.0")
          .build()
        httpClient.newCall(req).execute().use { resp ->
          if (resp.isSuccessful) {
            val xml = resp.body?.string().orEmpty()
            results.addAll(parseArxivAtom(xml, subjectFilter))
          }
        }
      }

      Result.success(results)
    } catch (e: CancellationException) {
      throw e
    } catch (e: Exception) {
      Log.e(TAG, "Repository indexing search failed", e)
      Result.failure(e)
    }
  }

  suspend fun fetchAndExtractBookContent(candidate: ScrapedBookCandidate): Result<String> =
    withContext(Dispatchers.IO) {
      try {
        val builder = StringBuilder()
        builder.appendLine("# ${candidate.title}")
        builder.appendLine("Author: ${candidate.author}")
        builder.appendLine("Subject: ${candidate.subject}")
        builder.appendLine("Source Repository: ${candidate.sourceRepo}")
        candidate.webUrl?.let { builder.appendLine("Reference URL: $it") }
        builder.appendLine()

        when (candidate.sourceRepo) {
          "Gutendex" -> {
            val url = candidate.fullTextUrl
            if (!url.isNullOrBlank()) {
              val req = Request.Builder().url(url).header("User-Agent", "StudyVault/1.0").build()
              httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                  val text = resp.body?.string().orEmpty()
                  val trimmed = text.take(MAX_OFFLINE_CHARS)
                  builder.appendLine("## Indexed Offline Text")
                  builder.appendLine(trimmed)
                }
              }
            } else {
              builder.appendLine(candidate.summary)
            }
          }

          "OpenLibrary" -> {
            val url = candidate.fullTextUrl
            if (!url.isNullOrBlank()) {
              val req = Request.Builder().url(url).header("User-Agent", "StudyVault/1.0").build()
              httpClient.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) {
                  val json = JSONObject(resp.body?.string().orEmpty())
                  val descObj = json.opt("description")
                  val description = when (descObj) {
                    is String -> descObj
                    is JSONObject -> descObj.optString("value")
                    else -> candidate.summary
                  }
                  builder.appendLine("## Work Overview & Curriculum Synopsis")
                  builder.appendLine(description.ifBlank { candidate.summary })
                  val subjects = json.optJSONArray("subjects")
                  if (subjects != null && subjects.length() > 0) {
                    builder.appendLine("\n## Key Curriculum Topics")
                    for (i in 0 until minOf(20, subjects.length())) {
                      builder.appendLine("- ${subjects.optString(i)}")
                    }
                  }
                  val excerpts = json.optJSONArray("excerpts")
                  if (excerpts != null && excerpts.length() > 0) {
                    builder.appendLine("\n## Excerpts")
                    for (i in 0 until excerpts.length()) {
                      val ex = excerpts.optJSONObject(i)?.optString("excerpt").orEmpty()
                      if (ex.isNotBlank()) builder.appendLine(ex)
                    }
                  }
                }
              }
            }
          }

          else -> {
            builder.appendLine("## Indexed Abstract & Study Reference")
            builder.appendLine(candidate.summary)
          }
        }

        val finalContent = builder.toString().trim().take(MAX_OFFLINE_CHARS)
        Result.success(finalContent)
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Log.e(TAG, "Failed to scrape book content", e)
        Result.failure(e)
      }
    }

  suspend fun extractTextFromDocumentUri(context: Context, uri: Uri): Result<Pair<String, String>> =
    withContext(Dispatchers.IO) {
      try {
        var displayName = "Imported Material"
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
          val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
          if (cursor.moveToFirst() && nameIdx >= 0) {
            displayName = cursor.getString(nameIdx) ?: displayName
          }
        }
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
          ?: return@withContext Result.failure(IllegalStateException("Unable to open selected file"))

        val mime = context.contentResolver.getType(uri).orEmpty()
        val extracted = if (mime.contains("pdf") || displayName.endsWith(".pdf", ignoreCase = true)) {
          // Extract readable ASCII/UTF-8 text spans from PDF stream cleanly without external native bloat
          val raw = String(bytes, Charsets.ISO_8859_1)
          val printable = raw.replace(Regex("[^\\x20-\\x7E\\n]"), " ")
            .replace(Regex("\\s{3,}"), "\n")
            .lines()
            .filter { line -> line.length > 18 && line.any { it.isLetter() } }
            .take(400)
            .joinToString("\n")
          if (printable.isBlank()) {
            "Imported PDF: $displayName (${bytes.size / 1024} KB). Ready for StudyVault encrypted storage."
          } else {
            printable.take(MAX_OFFLINE_CHARS)
          }
        } else {
          String(bytes, Charsets.UTF_8).take(MAX_OFFLINE_CHARS)
        }
        Result.success(displayName to extracted.ifBlank { "Imported file: $displayName" })
      } catch (e: CancellationException) {
        throw e
      } catch (e: Exception) {
        Result.failure(e)
      }
    }

  private fun parseArxivAtom(xml: String, fallbackSubject: String): List<ScrapedBookCandidate> {
    val list = mutableListOf<ScrapedBookCandidate>()
    if (xml.isBlank()) return list
    val factory = XmlPullParserFactory.newInstance()
    val parser = factory.newPullParser()
    parser.setInput(StringReader(xml))

    var inEntry = false
    var currentTag = ""
    var title = ""
    var summary = ""
    var author = ""
    var idUrl = ""

    var event = parser.eventType
    while (event != XmlPullParser.END_DOCUMENT) {
      when (event) {
        XmlPullParser.START_TAG -> {
          currentTag = parser.name
          if (currentTag == "entry") {
            inEntry = true
            title = ""
            summary = ""
            author = ""
            idUrl = ""
          }
        }
        XmlPullParser.TEXT -> {
          if (inEntry) {
            val text = parser.text.orEmpty().trim()
            if (text.isNotEmpty()) {
              when (currentTag) {
                "title" -> title += text.replace("\n", " ")
                "summary" -> summary += text.replace("\n", " ")
                "name" -> if (author.isEmpty()) author = text
                "id" -> idUrl = text
              }
            }
          }
        }
        XmlPullParser.END_TAG -> {
          if (parser.name == "entry" && inEntry) {
            inEntry = false
            val cleanId = idUrl.substringAfterLast("/").replace(Regex("[^a-zA-Z0-9_-]"), "_")
            if (title.isNotBlank() && cleanId.isNotBlank()) {
              list.add(
                ScrapedBookCandidate(
                  externalId = "arxiv_$cleanId",
                  title = title.trim().take(180),
                  author = author.ifBlank { "arXiv Author" }.take(100),
                  subject = fallbackSubject,
                  sourceRepo = "arXiv",
                  summary = summary.trim().take(2500),
                  fullTextUrl = idUrl,
                  webUrl = idUrl,
                ),
              )
            }
          }
          currentTag = ""
        }
      }
      event = parser.next()
    }
    return list
  }

  private companion object {
    const val TAG = "BookScraperRepo"
    const val MAX_OFFLINE_CHARS = 120_000
  }
}
