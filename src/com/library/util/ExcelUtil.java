package com.library.util;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * 纯 JDK 零依赖 Excel (.xlsx OOXML) 与 UTF-8 BOM CSV 读写工具。
 * - 导出：支持直接生成 Excel 原生 .xlsx 工作簿以及 .csv 文件；
 * - 导入：自动识别 .xlsx（Zip+XML）或 .csv 文本，返回二维字符串表格。
 */
public final class ExcelUtil {
    private ExcelUtil() {
    }

    /**
     * 导出为带 UTF-8 BOM 的 CSV（Excel 双击打开中文不乱码）。
     */
    public static byte[] toCsvBytes(List<String> headers, List<List<String>> rows) {
        StringBuilder sb = new StringBuilder();
        sb.append('\uFEFF');
        appendCsvRow(sb, headers);
        for (List<String> row : rows) {
            appendCsvRow(sb, row);
        }
        return sb.toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void appendCsvRow(StringBuilder sb, List<String> cols) {
        for (int i = 0; i < cols.size(); i++) {
            if (i > 0) sb.append(',');
            String cell = cols.get(i) == null ? "" : cols.get(i);
            boolean needQuote = cell.contains(",") || cell.contains("\"") || cell.contains("\n") || cell.contains("\r");
            if (needQuote) {
                sb.append('"').append(cell.replace("\"", "\"\"")).append('"');
            } else {
                sb.append(cell);
            }
        }
        sb.append("\r\n");
    }

    /**
     * 使用纯 JDK ZipOutputStream 生成标准 OOXML (.xlsx) 文件（使用 inlineStr 保证零 sharedStrings 依赖）。
     */
    public static byte[] toXlsxBytes(String sheetName, List<String> headers, List<List<String>> rows) throws IOException {
        String safeSheet = escapeXml(sheetName == null || sheetName.isBlank() ? "Sheet1" : sheetName);
        ByteArrayOutputStream baos = new ByteArrayOutputStream(4096);
        try (ZipOutputStream zos = new ZipOutputStream(baos, StandardCharsets.UTF_8)) {
            putEntry(zos, "[Content_Types].xml",
                    "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                    + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                    + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                    + "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
                    + "<Override PartName=\"/xl/workbook.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>"
                    + "<Override PartName=\"/xl/worksheets/sheet1.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>"
                    + "<Override PartName=\"/xl/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.styles+xml\"/>"
                    + "</Types>");

            putEntry(zos, "_rels/.rels",
                    "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                    + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                    + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"xl/workbook.xml\"/>"
                    + "</Relationships>");

            putEntry(zos, "xl/workbook.xml",
                    "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                    + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" "
                    + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
                    + "<sheets><sheet name=\"" + safeSheet + "\" sheetId=\"1\" r:id=\"rId1\"/></sheets>"
                    + "</workbook>");

            putEntry(zos, "xl/_rels/workbook.xml.rels",
                    "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                    + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                    + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/>"
                    + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>"
                    + "</Relationships>");

            putEntry(zos, "xl/styles.xml",
                    "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                    + "<styleSheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">"
                    + "<fonts count=\"2\">"
                    + "<font><sz val=\"11\"/><name val=\"Microsoft YaHei\"/></font>"
                    + "<font><b/><sz val=\"11\"/><color rgb=\"FFFFFFFF\"/><name val=\"Microsoft YaHei\"/></font>"
                    + "</fonts>"
                    + "<fills count=\"3\">"
                    + "<fill><patternFill patternType=\"none\"/></fill>"
                    + "<fill><patternFill patternType=\"gray125\"/></fill>"
                    + "<fill><patternFill patternType=\"solid\"><fgColor rgb=\"FF1D4ED8\"/></patternFill></fill>"
                    + "</fills>"
                    + "<borders count=\"1\"><border><left/><right/><top/><bottom/><diagonal/></border></borders>"
                    + "<cellStyleXfs count=\"1\"><xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\"/></cellStyleXfs>"
                    + "<cellXfs count=\"2\">"
                    + "<xf numFmtId=\"0\" fontId=\"0\" fillId=\"0\" borderId=\"0\" xfId=\"0\"/>"
                    + "<xf numFmtId=\"0\" fontId=\"1\" fillId=\"2\" borderId=\"0\" xfId=\"0\" applyFont=\"1\" applyFill=\"1\"/>"
                    + "</cellXfs>"
                    + "</styleSheet>");

            StringBuilder sheet = new StringBuilder(2048);
            sheet.append("<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>");
            sheet.append("<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>");
            int rowIdx = 1;
            appendXlsxRow(sheet, rowIdx++, headers, true);
            for (List<String> row : rows) {
                appendXlsxRow(sheet, rowIdx++, row, false);
            }
            sheet.append("</sheetData></worksheet>");
            putEntry(zos, "xl/worksheets/sheet1.xml", sheet.toString());
        }
        return baos.toByteArray();
    }

    private static final int MAX_ZIP_ENTRIES = 100;
    private static final int MAX_XML_ENTRY_BYTES = 10 * 1024 * 1024; // 单 XML 条目上限 10MB（防 ZIP 炸弹）
    private static final String NUMERIC_PATTERN = "^-?(0|[1-9]\\d{0,9})(\\.\\d{1,4})?$";

    private static void appendXlsxRow(StringBuilder sb, int rowNum, List<String> cols, boolean isHeader) {
        sb.append("<row r=\"").append(rowNum).append("\">");
        for (int c = 0; c < cols.size(); c++) {
            String colRef = toColLetter(c) + rowNum;
            String val = cols.get(c) == null ? "" : cols.get(c);
            if (!isHeader && val.matches(NUMERIC_PATTERN)) {
                sb.append("<c r=\"").append(colRef).append("\" t=\"n\"><v>").append(val).append("</v></c>");
            } else {
                sb.append("<c r=\"").append(colRef).append("\" t=\"inlineStr\"");
                if (isHeader) sb.append(" s=\"1\"");
                sb.append("><is><t>").append(escapeXml(val)).append("</t></is></c>");
            }
        }
        sb.append("</row>");
    }

    /**
     * 解析上传的 .xlsx 或 .csv 字节数组，自动识别格式。
     */
    public static List<List<String>> parseTable(byte[] data) throws Exception {
        if (data == null || data.length == 0) {
            return List.of();
        }
        // ZIP 魔数 PK\x03\x04 表示 .xlsx 文件
        if (data.length >= 4 && data[0] == 0x50 && data[1] == 0x4B && data[2] == 0x03 && data[3] == 0x04) {
            return parseXlsx(data);
        }
        String text = new String(data, StandardCharsets.UTF_8);
        if (!text.isEmpty() && text.charAt(0) == '\uFEFF') {
            text = text.substring(1);
        }
        return parseCsv(text);
    }

    public static List<List<String>> parseCsv(String text) {
        List<List<String>> rows = new ArrayList<>();
        List<String> currentRow = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean inQuotes = false;

        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        inQuotes = false;
                    }
                } else {
                    cell.append(c);
                }
            } else {
                if (c == '"') {
                    inQuotes = true;
                } else if (c == ',') {
                    currentRow.add(cell.toString().trim());
                    cell.setLength(0);
                } else if (c == '\r' || c == '\n') {
                    if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                        i++;
                    }
                    currentRow.add(cell.toString().trim());
                    cell.setLength(0);
                    if (currentRow.stream().anyMatch(s -> !s.isEmpty())) {
                        rows.add(currentRow);
                    }
                    currentRow = new ArrayList<>();
                } else {
                    cell.append(c);
                }
            }
        }
        if (cell.length() > 0 || !currentRow.isEmpty()) {
            currentRow.add(cell.toString().trim());
            if (currentRow.stream().anyMatch(s -> !s.isEmpty())) {
                rows.add(currentRow);
            }
        }
        return rows;
    }

    private static List<List<String>> parseXlsx(byte[] data) throws Exception {
        byte[] sharedStringsXml = null;
        byte[] sheetXml = null;
        try (ZipInputStream zis = new ZipInputStream(new ByteArrayInputStream(data))) {
            ZipEntry entry;
            int entryCount = 0;
            while ((entry = zis.getNextEntry()) != null) {
                if (++entryCount > MAX_ZIP_ENTRIES) {
                    throw new IllegalArgumentException("压缩包条目过多，拒绝解析");
                }
                String name = entry.getName();
                if ("xl/sharedStrings.xml".equals(name)) {
                    sharedStringsXml = readEntryLimited(zis, MAX_XML_ENTRY_BYTES);
                } else if ("xl/worksheets/sheet1.xml".equals(name)) {
                    sheetXml = readEntryLimited(zis, MAX_XML_ENTRY_BYTES);
                }
            }
        }
        if (sheetXml == null) {
            throw new IllegalArgumentException("无效的 .xlsx 文件：未找到 xl/worksheets/sheet1.xml");
        }

        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        DocumentBuilder builder = dbf.newDocumentBuilder();

        List<String> sharedStrings = new ArrayList<>();
        if (sharedStringsXml != null) {
            Document ssDoc = builder.parse(new ByteArrayInputStream(sharedStringsXml));
            NodeList siList = ssDoc.getElementsByTagName("si");
            for (int i = 0; i < siList.getLength(); i++) {
                sharedStrings.add(siList.item(i).getTextContent());
            }
        }

        Document sheetDoc = builder.parse(new ByteArrayInputStream(sheetXml));
        NodeList rowNodes = sheetDoc.getElementsByTagName("row");
        List<List<String>> rows = new ArrayList<>();
        for (int r = 0; r < rowNodes.getLength(); r++) {
            Element rowEl = (Element) rowNodes.item(r);
            NodeList cellNodes = rowEl.getElementsByTagName("c");
            List<String> row = new ArrayList<>();
            for (int c = 0; c < cellNodes.getLength(); c++) {
                Element cellEl = (Element) cellNodes.item(c);
                String ref = cellEl.getAttribute("r");
                int targetCol = ref.isEmpty() ? row.size() : colIndexFromRef(ref);
                while (row.size() < targetCol) row.add("");
                String type = cellEl.getAttribute("t");
                String val = "";
                if ("s".equals(type)) {
                    NodeList vList = cellEl.getElementsByTagName("v");
                    if (vList.getLength() > 0) {
                        int idx = Integer.parseInt(vList.item(0).getTextContent().trim());
                        val = idx >= 0 && idx < sharedStrings.size() ? sharedStrings.get(idx) : "";
                    }
                } else if ("inlineStr".equals(type)) {
                    val = cellEl.getTextContent();
                } else {
                    NodeList vList = cellEl.getElementsByTagName("v");
                    if (vList.getLength() > 0) {
                        val = vList.item(0).getTextContent();
                    }
                }
                row.add(val.trim());
            }
            if (row.stream().anyMatch(s -> !s.isEmpty())) {
                rows.add(row);
            }
        }
        return rows;
    }

    private static byte[] readEntryLimited(ZipInputStream zis, int maxBytes) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(4096);
        byte[] buf = new byte[8192];
        int total = 0;
        int n;
        while ((n = zis.read(buf)) != -1) {
            total += n;
            if (total > maxBytes) {
                throw new IllegalArgumentException("Excel 解压内容超过上限 (" + (maxBytes / (1024 * 1024)) + "MB)");
            }
            out.write(buf, 0, n);
        }
        return out.toByteArray();
    }

    private static void putEntry(ZipOutputStream zos, String name, String content) throws IOException {
        zos.putNextEntry(new ZipEntry(name));
        zos.write(content.getBytes(StandardCharsets.UTF_8));
        zos.closeEntry();
    }

    private static String toColLetter(int colIndex) {
        StringBuilder sb = new StringBuilder();
        int n = colIndex;
        while (n >= 0) {
            sb.insert(0, (char) ('A' + (n % 26)));
            n = n / 26 - 1;
        }
        return sb.toString();
    }

    private static int colIndexFromRef(String ref) {
        int idx = 0;
        for (int i = 0; i < ref.length(); i++) {
            char c = ref.charAt(i);
            if (c >= 'A' && c <= 'Z') {
                idx = idx * 26 + (c - 'A' + 1);
            } else {
                break;
            }
        }
        return Math.max(0, idx - 1);
    }

    private static String escapeXml(String s) {
        return s.replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;")
                .replace("\"", "&quot;")
                .replace("'", "&apos;");
    }
}
