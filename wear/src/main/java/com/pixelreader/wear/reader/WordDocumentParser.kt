package com.pixelreader.wear.reader

import com.pixelreader.shared.model.DocumentType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.File
import java.io.FileInputStream
import java.util.zip.ZipInputStream

data class WordTextRun(
    val text: String,
    val bold: Boolean = false,
    val italic: Boolean = false,
    val underline: Boolean = false
)

sealed interface WordBlock {
    data class Heading(val text: String, val level: Int) : WordBlock
    data class Paragraph(val runs: List<WordTextRun>, val isBullet: Boolean = false) : WordBlock
    data class TableBlock(val rows: List<List<String>>) : WordBlock
}

object WordDocumentParser {

    suspend fun parse(file: File, type: DocumentType): List<WordBlock> = withContext(Dispatchers.IO) {
        try {
            when (type) {
                DocumentType.DOCX -> parseDocx(file)
                DocumentType.DOC -> parseLegacyDoc(file)
                else -> emptyList()
            }
        } catch (e: Exception) {
            listOf(
                WordBlock.Heading("Could not open document", 1),
                WordBlock.Paragraph(listOf(WordTextRun(e.message ?: "Unsupported or corrupted Word file.")))
            )
        }
    }

    private fun parseDocx(file: File): List<WordBlock> {
        val blocks = mutableListOf<WordBlock>()
        ZipInputStream(FileInputStream(file)).use { zis ->
            var entry = zis.nextEntry
            while (entry != null) {
                if (entry.name == "word/document.xml") {
                    parseDocumentXml(zis, blocks)
                    break
                }
                zis.closeEntry()
                entry = zis.nextEntry
            }
        }
        if (blocks.isEmpty()) {
            blocks.add(WordBlock.Paragraph(listOf(WordTextRun("(Empty document)"))))
        }
        return blocks
    }

    private fun parseDocumentXml(stream: java.io.InputStream, blocks: MutableList<WordBlock>) {
        val factory = XmlPullParserFactory.newInstance().apply {
            isNamespaceAware = true
        }
        val parser = factory.newPullParser()
        parser.setInput(stream, "UTF-8")

        var inTable = false
        val currentTableRows = mutableListOf<List<String>>()
        val currentRowCells = mutableListOf<String>()
        val currentCellText = StringBuilder()

        var inParagraph = false
        var headingLevel = 0
        var isBullet = false
        val currentRuns = mutableListOf<WordTextRun>()

        var inRun = false
        var bold = false
        var italic = false
        var underline = false
        val runText = StringBuilder()

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            val name = parser.name
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    when (name) {
                        "tbl" -> {
                            inTable = true
                            currentTableRows.clear()
                        }
                        "tr" -> if (inTable) currentRowCells.clear()
                        "tc" -> if (inTable) currentCellText.clear()
                        "p" -> {
                            inParagraph = true
                            headingLevel = 0
                            isBullet = false
                            currentRuns.clear()
                        }
                        "pStyle" -> {
                            if (inParagraph) {
                                val styleVal = parser.getAttributeValue(null, "val")
                                    ?: parser.getAttributeValue("http://schemas.openxmlformats.org/wordprocessingml/2006/main", "val")
                                    ?: ""
                                headingLevel = when {
                                    styleVal.contains("Title", ignoreCase = true) -> 1
                                    styleVal.contains("Heading1", ignoreCase = true) || styleVal == "1" -> 1
                                    styleVal.contains("Heading2", ignoreCase = true) || styleVal == "2" -> 2
                                    styleVal.contains("Heading3", ignoreCase = true) || styleVal == "3" -> 3
                                    styleVal.contains("Subtitle", ignoreCase = true) -> 2
                                    else -> 0
                                }
                            }
                        }
                        "numPr" -> if (inParagraph) isBullet = true
                        "r" -> {
                            inRun = true
                            bold = false
                            italic = false
                            underline = false
                            runText.clear()
                        }
                        "b" -> if (inRun) {
                            val v = parser.getAttributeValue(null, "val")
                            bold = v != "0" && v != "false"
                        }
                        "i" -> if (inRun) {
                            val v = parser.getAttributeValue(null, "val")
                            italic = v != "0" && v != "false"
                        }
                        "u" -> if (inRun) {
                            val v = parser.getAttributeValue(null, "val")
                            underline = v != "none"
                        }
                        "br" -> if (inRun) runText.append('\n')
                        "tab" -> if (inRun) runText.append("    ")
                        "t" -> if (inRun) {
                            runText.append(parser.nextText())
                        }
                    }
                }
                XmlPullParser.END_TAG -> {
                    when (name) {
                        "r" -> {
                            if (inRun && runText.isNotEmpty()) {
                                val text = runText.toString()
                                if (inTable) {
                                    currentCellText.append(text)
                                } else if (inParagraph) {
                                    currentRuns.add(WordTextRun(text, bold, italic, underline))
                                }
                            }
                            inRun = false
                        }
                        "p" -> {
                            if (inTable) {
                                if (currentCellText.isNotEmpty() && !currentCellText.endsWith("\n")) {
                                    currentCellText.append(" ")
                                }
                            } else if (inParagraph) {
                                val combined = currentRuns.joinToString("") { it.text }.trim()
                                if (combined.isNotEmpty()) {
                                    if (headingLevel > 0) {
                                        blocks.add(WordBlock.Heading(combined, headingLevel))
                                    } else {
                                        blocks.add(WordBlock.Paragraph(currentRuns.toList(), isBullet))
                                    }
                                }
                            }
                            inParagraph = false
                        }
                        "tc" -> if (inTable) {
                            currentRowCells.add(currentCellText.toString().trim())
                        }
                        "tr" -> if (inTable && currentRowCells.isNotEmpty()) {
                            currentTableRows.add(currentRowCells.toList())
                        }
                        "tbl" -> {
                            if (inTable && currentTableRows.isNotEmpty()) {
                                blocks.add(WordBlock.TableBlock(currentTableRows.toList()))
                            }
                            inTable = false
                        }
                    }
                }
            }
            eventType = parser.next()
        }
    }

    /**
     * Best-effort readable text extraction for legacy binary .doc files.
     * Scans for coherent UTF-16LE and ASCII text runs while filtering OLE binary headers.
     */
    private fun parseLegacyDoc(file: File): List<WordBlock> {
        val bytes = file.readBytes()
        val blocks = mutableListOf<WordBlock>()
        val extracted = StringBuilder()

        // Extract coherent printable ASCII / UTF-16LE runs
        var i = 0
        val currentRun = StringBuilder()
        while (i + 1 < bytes.size) {
            val lo = bytes[i].toInt() and 0xFF
            val hi = bytes[i + 1].toInt() and 0xFF
            if (hi == 0 && (lo in 32..126 || lo == 10 || lo == 13 || lo == 9)) {
                val ch = if (lo == 13) '\n' else lo.toChar()
                currentRun.append(ch)
                i += 2
            } else {
                if (currentRun.length >= 24) {
                    extracted.append(currentRun).append('\n')
                }
                currentRun.clear()
                i += 1
            }
        }
        if (currentRun.length >= 24) {
            extracted.append(currentRun)
        }

        val lines = extracted.toString()
            .split('\n')
            .map { it.trim() }
            .filter { line ->
                line.length >= 3 &&
                    !line.startsWith("Root Entry") &&
                    !line.startsWith("WordDocument") &&
                    !line.startsWith("Microsoft") &&
                    line.count { it.isLetterOrDigit() || it == ' ' } > line.length * 0.6
            }

        if (lines.isEmpty()) {
            blocks.add(
                WordBlock.Paragraph(
                    listOf(WordTextRun("Legacy .doc binary format has limited support. Save as .docx or .pdf for full formatting."))
                )
            )
        } else {
            for (line in lines.distinct()) {
                blocks.add(WordBlock.Paragraph(listOf(WordTextRun(line))))
            }
        }
        return blocks
    }
}
