package com.dmussi.dslot

import android.content.Context
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import javax.xml.parsers.SAXParserFactory
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler

/** GameTDB's shared Wii and GameCube database. Read only its XML, never extract paths. */
internal object GameTdb {
    private var source = ""
    private var retryAfter = 0L
    private var records = emptyMap<String, SecondScreenArt.Info>()

    @Synchronized fun info(context: Context, id: String, online: Boolean): SecondScreenArt.Info? {
        val lang = ArtworkOptions.prefs(context).getString("language", "en").orEmpty().uppercase()
            .takeIf { it in listOf("EN","ES","PT","FR","DE","IT","JA") } ?: "EN"
        val folder = File(context.filesDir, "ArtworkCatalog").apply { mkdirs() }
        val file = File(folder, "wiitdb-$lang.zip")
        val now = System.currentTimeMillis()
        if (online && now > retryAfter && now - file.lastModified() > 30L * 86400000) {
            retryAfter = now + 3600000
            val next = File(folder, "wiitdb.next")
            runCatching {
                next.delete()
                ArtworkCatalog.download("https://www.gametdb.com/wiitdb.zip?LANG=$lang&WIIWARE=1&GAMECUBE=1", next)
                ZipFile(next).use { require(it.getEntry("wiitdb.xml") != null) }
                if (next.renameTo(file)) retryAfter = 0
            }
        }
        if (!file.isFile) return null
        val key = "$lang-${file.lastModified()}"
        if (source != key) {
            records = runCatching {
                ZipFile(file).use { zip ->
                    val entry = requireNotNull(zip.getEntry("wiitdb.xml"))
                    require(entry.size in 1..64000000L)
                    zip.getInputStream(entry).buffered().use { parse(it, lang) }
                }
            }.getOrDefault(emptyMap())
            source = key
        }
        return records[id]
    }

    fun parse(input: InputStream, language: String): Map<String, SecondScreenArt.Info> {
        val out = HashMap<String, SecondScreenArt.Info>()
        val parser = SAXParserFactory.newInstance().newSAXParser()
        parser.parse(input, object : DefaultHandler() {
            val fields = HashMap<String, String>()
            var locale = ""
            val text = StringBuilder()
            override fun resolveEntity(publicId: String?, systemId: String?): org.xml.sax.InputSource =
                throw org.xml.sax.SAXException("External entities are not supported")

            override fun startElement(uri: String, localName: String, qName: String, a: Attributes) {
                text.setLength(0)
                when (qName) {
                    "game" -> fields.clear()
                    "locale" -> locale = a.getValue("lang").orEmpty()
                    "date" -> fields["year"] = a.getValue("year").orEmpty()
                    "input" -> fields["players"] = a.getValue("players").orEmpty()
                }
            }
            override fun characters(ch: CharArray, start: Int, length: Int) {
                if (text.length < 16384) text.append(ch, start, length)
            }
            override fun endElement(uri: String, localName: String, qName: String) {
                val value = text.toString().trim()
                when (qName) {
                    "title", "synopsis" -> if (value.isNotEmpty() && (locale == language || qName !in fields))
                        fields[qName] = value
                    "id", "genre", "developer", "publisher" -> fields[qName] = value
                    "game" -> fields["id"]?.let { id ->
                        out[id] = SecondScreenArt.Info(fields["title"].orEmpty(), fields["year"].orEmpty(),
                            fields["developer"].orEmpty(), fields["publisher"].orEmpty(), fields["genre"].orEmpty(),
                            fields["players"].orEmpty(), fields["synopsis"].orEmpty())
                    }
                }
                text.setLength(0)
            }
        })
        return out
    }
}
