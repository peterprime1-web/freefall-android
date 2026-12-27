package run.freefall.android.files

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Bounded on-device document extraction and basic PDF/Office document generation. */
object AndroidDocumentProcessor {
    private const val MAX_BYTES = 12 * 1024 * 1024
    private const val MAX_TEXT = 48_000

    fun canRead(name: String, mime: String): Boolean {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        return ext in setOf("pdf", "docx", "xlsx", "pptx", "png", "jpg", "jpeg", "webp", "bmp") ||
            mime == "application/pdf" || mime.startsWith("image/")
    }

    fun read(resolver: ContentResolver, uri: Uri, name: String, mime: String): String {
        val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val result = when (ext) {
            "docx" -> xmlText(zipText(resolver, uri, "word/document.xml"))
            "xlsx" -> workbook(resolver, uri)
            "pptx" -> presentation(resolver, uri)
            "pdf" -> pdf(resolver, uri)
            "png", "jpg", "jpeg", "webp", "bmp" -> image(resolver, uri)
            else -> if (mime == "application/pdf") pdf(resolver, uri) else if (mime.startsWith("image/")) image(resolver, uri) else error("Unsupported document format.")
        }
        return result.take(MAX_TEXT)
    }

    private fun zipText(resolver: ContentResolver, uri: Uri, target: String): String {
        val input = resolver.openInputStream(uri) ?: error("Document could not be opened.")
        input.use { raw ->
            ZipInputStream(raw).use { zip ->
                while (true) {
                    val e = zip.nextEntry ?: break
                    if (e.name == target) {
                        val out = ByteArrayOutputStream()
                        val buf = ByteArray(8192)
                        var total = 0
                        while (true) {
                            val n = zip.read(buf)
                            if (n < 0) break
                            total += n
                            require(total <= MAX_BYTES) { "Document extraction limit exceeded." }
                            out.write(buf, 0, n)
                        }
                        return out.toString(Charsets.UTF_8.name())
                    }
                }
            }
        }
        error("Document is missing " + target + ".")
    }

    private fun workbook(resolver: ContentResolver, uri: Uri): String {
        val sharedXml = runCatching { zipText(resolver, uri, "xl/sharedStrings.xml") }.getOrNull().orEmpty()
        val shared = Regex("<si[ >].*?</si>", RegexOption.DOT_MATCHES_ALL).findAll(sharedXml).map { xmlText(it.value) }.toList()
        val sheet = zipText(resolver, uri, "xl/worksheets/sheet1.xml")
        return Regex("<row[ >].*?</row>", RegexOption.DOT_MATCHES_ALL).findAll(sheet).map { row ->
            Regex("<c([^>]*)>(.*?)</c>", RegexOption.DOT_MATCHES_ALL).findAll(row.value).map { cell ->
                val type = Regex("""\bt="([^"]+)"""").find(cell.groupValues[1])?.groupValues?.get(1)
                val raw = Regex("<v>(.*?)</v>", RegexOption.DOT_MATCHES_ALL).find(cell.groupValues[2])?.groupValues?.get(1)
                    ?: Regex("<t[^>]*>(.*?)</t>", RegexOption.DOT_MATCHES_ALL).find(cell.groupValues[2])?.groupValues?.get(1).orEmpty()
                if (type == "s") shared.getOrNull(raw.toIntOrNull() ?: -1).orEmpty() else decode(raw)
            }.joinToString("\t")
        }.joinToString("\n").ifBlank { "No readable values found in the first worksheet." }
    }

    private fun presentation(resolver: ContentResolver, uri: Uri): String =
        (1..10).mapNotNull { n ->
            runCatching { xmlText(zipText(resolver, uri, "ppt/slides/slide" + n + ".xml")) }
                .getOrNull()?.takeIf { it.isNotBlank() }?.let { "Slide " + n + "\n" + it }
        }.joinToString("\n\n").ifBlank { "No readable slide text found." }

    private fun xmlText(xml: String): String = decode(
        xml.replace(Regex("</(w:p|a:p|row)>|<br\\s*/?>", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("</(w:tc|a:r|w:r|w:t|a:t)>"), " ")
            .replace(Regex("<[^>]+>"), "")
    ).replace(Regex("[ \t]+"), " ").replace(Regex("\n{3,}"), "\n\n").trim()

    private fun decode(s: String): String = s.replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
        .replace(Regex("&#([0-9]+);")) { it.groupValues[1].toIntOrNull()?.toChar()?.toString().orEmpty() }
        .replace(Regex("&#x([0-9a-fA-F]+);")) { it.groupValues[1].toIntOrNull(16)?.toChar()?.toString().orEmpty() }

    private fun pdf(resolver: ContentResolver, uri: Uri): String {
        val pfd = resolver.openFileDescriptor(uri, "r") ?: error("PDF could not be opened.")
        pfd.use { descriptor ->
            PdfRenderer(descriptor).use { renderer ->
                require(renderer.pageCount <= 1000) { "PDF page count is too large." }
                val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                try {
                    val out = StringBuilder()
                    val count = minOf(renderer.pageCount, 8)
                    for (i in 0 until count) {
                        val page = renderer.openPage(i)
                        try {
                            val scale = minOf(1.0, 1600.0 / maxOf(page.width, page.height).toDouble())
                            val bitmap = Bitmap.createBitmap(maxOf(1, (page.width * scale).toInt()), maxOf(1, (page.height * scale).toInt()), Bitmap.Config.ARGB_8888)
                            try {
                                page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                                val text = Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap, 0)), 45, TimeUnit.SECONDS).text
                                if (text.isNotBlank()) out.append("Page ").append(i + 1).append("\n").append(text).append("\n\n")
                            } finally { bitmap.recycle() }
                        } finally { page.close() }
                    }
                    if (renderer.pageCount > count) out.append("[Only the first ").append(count).append(" pages were OCR-processed.]")
                    return out.toString().ifBlank { "No text detected in the first " + count + " PDF pages." }
                } finally { recognizer.close() }
            }
        }
    }

    private fun image(resolver: ContentResolver, uri: Uri): String {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) } ?: error("Image could not be opened.")
        require(bounds.outWidth > 0 && bounds.outHeight > 0) { "Unsupported image." }
        val sample = maxOf(1, maxOf(bounds.outWidth, bounds.outHeight) / 2200)
        val bitmap = resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample }) }
            ?: error("Image could not be decoded.")
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            return Tasks.await(recognizer.process(InputImage.fromBitmap(bitmap, 0)), 45, TimeUnit.SECONDS).text
                .ifBlank { "No text detected in this image." }
        } finally { recognizer.close(); bitmap.recycle() }
    }

    fun write(context: Context, uri: Uri, name: String, content: String) {
        require(content.toByteArray(Charsets.UTF_8).size <= 128 * 1024) { "Document source text is limited to 128 KB." }
        when (name.substringAfterLast('.', "").lowercase(Locale.ROOT)) {
            "docx" -> zipWrite(context, uri) { docx(it, content) }
            "xlsx" -> zipWrite(context, uri) { xlsx(it, content) }
            "pptx" -> zipWrite(context, uri) { pptx(it, content) }
            "pdf" -> writeBytes(context, uri, makePdf(content))
            else -> writeBytes(context, uri, content.toByteArray(Charsets.UTF_8))
        }
    }

    private fun writeBytes(context: Context, uri: Uri, bytes: ByteArray) {
        context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } ?: error("Could not write document.")
    }
    private fun zipWrite(context: Context, uri: Uri, build: (ZipOutputStream) -> Unit) {
        context.contentResolver.openOutputStream(uri, "wt")?.use { raw -> ZipOutputStream(raw).use(build) } ?: error("Could not write document.")
    }
    private fun entry(z: ZipOutputStream, name: String, text: String) {
        z.putNextEntry(ZipEntry(name)); z.write(text.toByteArray(Charsets.UTF_8)); z.closeEntry()
    }
    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;").replace("'", "&apos;")

    private fun docx(z: ZipOutputStream, content: String) {
        entry(z, "[Content_Types].xml", """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/></Types>""")
        entry(z, "_rels/.rels", """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/></Relationships>""")
        val ps = content.lines().joinToString("") { "<w:p><w:r><w:t xml:space=\"preserve\">" + esc(it) + "</w:t></w:r></w:p>" }
        entry(z, "word/document.xml", """<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main"><w:body>$ps<w:sectPr><w:pgSz w:w="12240" w:h="15840"/></w:sectPr></w:body></w:document>""")
    }

    private fun xlsx(z: ZipOutputStream, content: String) {
        entry(z, "[Content_Types].xml", """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/xl/workbook.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"/><Override PartName="/xl/worksheets/sheet1.xml" ContentType="application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"/></Types>""")
        entry(z, "_rels/.rels", """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="xl/workbook.xml"/></Relationships>""")
        entry(z, "xl/_rels/workbook.xml.rels", """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet" Target="worksheets/sheet1.xml"/></Relationships>""")
        entry(z, "xl/workbook.xml", """<workbook xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships"><sheets><sheet name="Sheet1" sheetId="1" r:id="rId1"/></sheets></workbook>""")
        val rows = content.lines().take(1000).mapIndexed { ri, line ->
            val cells = line.split(',').take(50).mapIndexed { ci, cell ->
                val col = colName(ci + 1)
                "<c r=\"" + col + (ri + 1) + "\" t=\"inlineStr\"><is><t xml:space=\"preserve\">" + esc(cell.trim().trim('"')) + "</t></is></c>"
            }.joinToString("")
            "<row r=\"" + (ri + 1) + "\">" + cells + "</row>"
        }.joinToString("")
        entry(z, "xl/worksheets/sheet1.xml", """<worksheet xmlns="http://schemas.openxmlformats.org/spreadsheetml/2006/main"><sheetData>$rows</sheetData></worksheet>""")
    }
    private fun colName(n0: Int): String {
        var n = n0; var out = ""
        while (n > 0) { val r = (n - 1) % 26; out = ('A' + r) + out; n = (n - 1) / 26 }
        return out
    }

    private fun pptx(z: ZipOutputStream, content: String) {
        entry(z, "[Content_Types].xml", """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="xml" ContentType="application/xml"/><Override PartName="/ppt/presentation.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml"/><Override PartName="/ppt/slides/slide1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slide+xml"/><Override PartName="/ppt/slideLayouts/slideLayout1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideLayout+xml"/><Override PartName="/ppt/slideMasters/slideMaster1.xml" ContentType="application/vnd.openxmlformats-officedocument.presentationml.slideMaster+xml"/><Override PartName="/ppt/theme/theme1.xml" ContentType="application/vnd.openxmlformats-officedocument.theme+xml"/></Types>""")
        entry(z, "_rels/.rels", """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="ppt/presentation.xml"/></Relationships>""")
        entry(z, "ppt/presentation.xml", """<p:presentation xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"><p:sldMasterIdLst><p:sldMasterId id="2147483648" r:id="rId2"/></p:sldMasterIdLst><p:sldIdLst><p:sldId id="256" r:id="rId1"/></p:sldIdLst><p:sldSz cx="9144000" cy="5143500"/><p:notesSz cx="6858000" cy="9144000"/></p:presentation>""")
        entry(z, "ppt/_rels/presentation.xml.rels", """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slide" Target="slides/slide1.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="slideMasters/slideMaster1.xml"/></Relationships>""")
        val ps = content.lines().take(70).joinToString("") { "<a:p><a:r><a:rPr lang=\"en-US\"/><a:t>" + esc(it) + "</a:t></a:r><a:endParaRPr lang=\"en-US\"/></a:p>" }
        val slide = """<p:sld xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"><p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/><p:sp><p:nvSpPr><p:cNvPr id="2" name="Content"/><p:cNvSpPr txBox="1"/><p:nvPr/></p:nvSpPr><p:spPr><a:xfrm><a:off x="400000" y="300000"/><a:ext cx="8200000" cy="4500000"/></a:xfrm><a:prstGeom prst="rect"><a:avLst/></a:prstGeom><a:noFill/></p:spPr><p:txBody><a:bodyPr wrap="square"/><a:lstStyle/>""" + ps + """</p:txBody></p:sp></p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sld>"""
        entry(z, "ppt/slides/slide1.xml", slide)
        entry(z, "ppt/slides/_rels/slide1.xml.rels", """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/></Relationships>""")
        entry(z, "ppt/slideLayouts/slideLayout1.xml", """<p:sldLayout xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main" type="blank" preserve="1"><p:cSld name="Blank"><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld><p:clrMapOvr><a:masterClrMapping/></p:clrMapOvr></p:sldLayout>""")
        entry(z, "ppt/slideLayouts/_rels/slideLayout1.xml.rels", """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideMaster" Target="../slideMasters/slideMaster1.xml"/></Relationships>""")
        entry(z, "ppt/slideMasters/slideMaster1.xml", """<p:sldMaster xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" xmlns:r="http://schemas.openxmlformats.org/officeDocument/2006/relationships" xmlns:p="http://schemas.openxmlformats.org/presentationml/2006/main"><p:cSld><p:spTree><p:nvGrpSpPr><p:cNvPr id="1" name=""/><p:cNvGrpSpPr/><p:nvPr/></p:nvGrpSpPr><p:grpSpPr/></p:spTree></p:cSld><p:clrMap accent1="accent1" accent2="accent2" accent3="accent3" accent4="accent4" accent5="accent5" accent6="accent6" bg1="lt1" bg2="lt2" tx1="dk1" tx2="dk2" hlink="hlink" folHlink="folHlink"/><p:sldLayoutIdLst><p:sldLayoutId id="1" r:id="rId1"/></p:sldLayoutIdLst><p:txStyles/></p:sldMaster>""")
        entry(z, "ppt/slideMasters/_rels/slideMaster1.xml.rels", """<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/slideLayout" Target="../slideLayouts/slideLayout1.xml"/><Relationship Id="rId2" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/theme" Target="../theme/theme1.xml"/></Relationships>""")
        entry(z, "ppt/theme/theme1.xml", """<a:theme xmlns:a="http://schemas.openxmlformats.org/drawingml/2006/main" name="Primus"><a:themeElements><a:clrScheme name="Primus"><a:dk1><a:srgbClr val="222222"/></a:dk1><a:lt1><a:srgbClr val="FFFFFF"/></a:lt1><a:dk2><a:srgbClr val="444444"/></a:dk2><a:lt2><a:srgbClr val="F5F5F5"/></a:lt2><a:accent1><a:srgbClr val="C56B4D"/></a:accent1><a:accent2><a:srgbClr val="777777"/></a:accent2><a:accent3><a:srgbClr val="4472C4"/></a:accent3><a:accent4><a:srgbClr val="70AD47"/></a:accent4><a:accent5><a:srgbClr val="ED7D31"/></a:accent5><a:accent6><a:srgbClr val="A5A5A5"/></a:accent6><a:hlink><a:srgbClr val="0563C1"/></a:hlink><a:folHlink><a:srgbClr val="954F72"/></a:folHlink></a:clrScheme><a:fontScheme name="Primus"><a:majorFont><a:latin typeface="Arial"/></a:majorFont><a:minorFont><a:latin typeface="Arial"/></a:minorFont></a:fontScheme><a:fmtScheme name="Primus"><a:fillStyleLst/><a:lnStyleLst/><a:effectStyleLst/><a:bgFillStyleLst/></a:fmtScheme></a:themeElements></a:theme>""")
    }

    private fun makePdf(content: String): ByteArray {
        val document = PdfDocument()
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 12f
        }
        val pageWidth = 595
        val pageHeight = 842
        val margin = 42f
        val lineHeight = 17f
        var pageNumber = 0
        var page = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, ++pageNumber).create())
        var y = margin + lineHeight
        fun newPage() {
            document.finishPage(page)
            page = document.startPage(PdfDocument.PageInfo.Builder(pageWidth, pageHeight, ++pageNumber).create())
            y = margin + lineHeight
        }
        for (rawLine in content.lines()) {
            var remaining = rawLine
            if (remaining.isEmpty()) {
                y += lineHeight
            } else {
                while (remaining.isNotEmpty()) {
                    var count = remaining.length
                    while (count > 1 && paint.measureText(remaining, 0, count) > pageWidth - margin * 2) count--
                    if (y > pageHeight - margin) newPage()
                    page.canvas.drawText(remaining.substring(0, count), margin, y, paint)
                    remaining = remaining.substring(count)
                    y += lineHeight
                }
            }
            if (y > pageHeight - margin) newPage()
        }
        document.finishPage(page)
        val out = ByteArrayOutputStream()
        document.writeTo(out)
        document.close()
        return out.toByteArray()
    }
}
