package com.opennote.app

import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.net.URL

data class StudyWebSource(val title: String, val url: String, val text: String)

fun studyWebsiteUrl(value: String): String {
    require(value.length <= 4000) { "Website URL is too long." }
    val uri = runCatching { URI(value.trim()) }.getOrNull()
    require(uri != null && uri.scheme.equals("https",true) && !uri.host.isNullOrBlank() &&
        uri.userInfo == null && uri.port in listOf(-1,443)) { "Enter a public HTTPS web page URL." }
    val host = uri.host.lowercase()
    require(host != "localhost" && !host.endsWith(".localhost") && !host.endsWith(".local")) { "Use a public website." }
    val port = if (uri.port == 443) ":443" else ""
    val query = uri.rawQuery?.let { "?$it" }.orEmpty()
    return URI("https://$host$port${uri.rawPath.orEmpty().ifBlank { "/" }}$query").normalize().toASCIIString()
}

private fun htmlEntities(value: String): String = Regex("&(#x[0-9a-fA-F]+|#[0-9]+|[a-zA-Z]+);").replace(value) { match ->
    val entity = match.groupValues[1]
    val code = when {
        entity.startsWith("#x",true) -> entity.drop(2).toIntOrNull(16)
        entity.startsWith('#') -> entity.drop(1).toIntOrNull()
        else -> null
    }
    if (code != null && Character.isValidCodePoint(code) && code !in 0xD800..0xDFFF)
        String(Character.toChars(code))
    else when (entity.lowercase()) {
        "amp" -> "&"; "lt" -> "<"; "gt" -> ">"; "quot" -> "\""; "apos" -> "'"; "nbsp" -> " "
        "ndash" -> "–"; "mdash" -> "—"; "lsquo" -> "‘"; "rsquo" -> "’"; "ldquo" -> "“"; "rdquo" -> "”"
        else -> match.value
    }
}

fun studyWebsiteText(html: String, url: String, plainText: Boolean = false): StudyWebSource {
    val normalized = studyWebsiteUrl(url)
    require(html.length <= 2_000_000) { "The web page is too large. Paste a selected excerpt instead." }
    val title = if (plainText) URI(normalized).host else Regex("(?is)<title\\b[^>]*>(.*?)</title\\s*>")
        .find(html)?.groupValues?.get(1)?.replace(Regex("<[^>]*>")," ")?.let(::htmlEntities)?.trim()
        ?.replace(Regex("\\s+")," ")?.takeIf { it.isNotBlank() } ?: URI(normalized).host
    val raw = if (plainText) html else {
        val cleaned = html.replace(Regex("(?is)<(script|style|noscript|template|svg)\\b[^>]*>.*?</\\1\\s*>")," ")
        val main = Regex("(?is)<(article|main)\\b[^>]*>(.*?)</\\1\\s*>").find(cleaned)?.groupValues?.get(2) ?: cleaned
        htmlEntities(main.replace(Regex("(?is)<head\\b[^>]*>.*?</head\\s*>")," ")
            .replace(Regex("(?is)<title\\b[^>]*>.*?</title\\s*>")," ")
            .replace(Regex("(?is)<!--.*?-->")," ")
            .replace(Regex("(?is)</?(p|div|h[1-6]|li|br|tr|section)\\b[^>]*>"),"\n")
            .replace(Regex("<[^>]*>")," "))
    }
    val text = raw.lines().map { it.replace(Regex("[\\t\\x0B\\f\\r ]+")," ").trim() }.filter { it.isNotBlank() }.joinToString("\n")
    require(text.isNotBlank()) { "No readable page text was found. Paste the text for pages that require login or JavaScript." }
    require(text.length <= 40000) { "The page exceeds 40,000 characters. Paste a selected excerpt instead." }
    return StudyWebSource(title.take(120),normalized,text)
}

/** A bounded, anonymous GET; no browser cookies, AI credentials or scripts are used. */
fun readStudyWebsite(value: String,
    connect: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
    resolve: (String) -> Array<InetAddress> = { InetAddress.getAllByName(it) }): StudyWebSource {
    var url = studyWebsiteUrl(value)
    repeat(4) { hop ->
        val addresses = resolve(URI(url).host)
        require(addresses.isNotEmpty() && addresses.none {
            it.isAnyLocalAddress || it.isLoopbackAddress || it.isLinkLocalAddress || it.isSiteLocalAddress || it.isMulticastAddress ||
                (it.address.size == 16 && (it.address[0].toInt() and 0xfe) == 0xfc)
        }) { "Use a publicly accessible website." }
        val connection = connect(URL(url))
        try {
            connection.connectTimeout = 10000; connection.readTimeout = 10000
            connection.instanceFollowRedirects = false; connection.useCaches = false
            connection.setRequestProperty("Accept","text/html, application/xhtml+xml, text/plain")
            connection.setRequestProperty("User-Agent","OpenNote study-source reader")
            val status = connection.responseCode
            if (status in listOf(301,302,303,307,308)) {
                require(hop < 3) { "Too many website redirects." }
                url = studyWebsiteUrl(URI(url).resolve(connection.getHeaderField("Location") ?: error("Missing redirect URL")).toString())
            } else {
                require(status in 200..299) { "Website returned HTTP $status. Open it in a browser or paste its text." }
                val contentType = connection.contentType.orEmpty()
                require(contentType.substringBefore(';').trim().lowercase() in setOf("text/html","application/xhtml+xml","text/plain")) {
                    "This URL is not a text web page. Import PDF or document files separately."
                }
                require(connection.contentLengthLong <= 2_000_000) { "The web page is too large." }
                val bytes = connection.inputStream.use { input ->
                    val out = java.io.ByteArrayOutputStream(); val buffer = ByteArray(8192)
                    while (true) { val count = input.read(buffer); if (count < 0) break
                        require(out.size()+count <= 2_000_000) { "The web page is too large." }; out.write(buffer,0,count) }
                    out.toByteArray()
                }
                val charset = Regex("(?i)charset\\s*=\\s*[\"']?([^;\\s\"']+)").find(contentType)?.groupValues?.get(1)
                    ?.let { runCatching { charset(it) }.getOrNull() } ?: Charsets.UTF_8
                return studyWebsiteText(String(bytes,charset),url,contentType.startsWith("text/plain",true))
            }
        } finally { connection.disconnect() }
    }
    error("Could not read the website")
}
