package com.excelviewer.service;

import com.excelviewer.model.QualificationRow;
import org.apache.poi.xwpf.usermodel.IBodyElement;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFTable;
import org.apache.poi.xwpf.usermodel.XWPFTableCell;
import org.apache.poi.xwpf.usermodel.XWPFTableRow;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Reads DQ / OQ / FS / IQ Word masters (.docx).
 * Supports vertical Tag No. tables, tag-column tables, rows that start with a P&amp;ID tag,
 * and IQ headings such as "Hot Water Tank (TA 05_07_02A)" followed by a Test Criteria table.
 */
public final class MasterWordReader {

    public Map<String, QualificationRow> read(File file) throws IOException {
        try (FileInputStream input = new FileInputStream(file);
             XWPFDocument document = new XWPFDocument(input)) {
            Map<String, QualificationRow> master = new LinkedHashMap<>();
            List<IBodyElement> elements = document.getBodyElements();
            for (int i = 0; i < elements.size(); i++) {
                IBodyElement element = elements.get(i);
                if (element instanceof XWPFParagraph paragraph) {
                    String heading = TextNormalizer.cellText(paragraph.getText());
                    String tag = TextNormalizer.extractTag(heading);
                    if (!tag.isEmpty() && i + 1 < elements.size() && elements.get(i + 1) instanceof XWPFTable table) {
                        List<List<String>> grid = tableToGrid(table);
                        if (isCriteriaTable(grid)) {
                            parseHeadingTable(heading, tag, grid, master);
                            i++;
                        }
                    }
                    continue;
                }
                if (element instanceof XWPFTable table) {
                    List<List<String>> grid = tableToGrid(table);
                    if (isComponentList(grid)) {
                        continue;
                    }
                    parseTable(grid, master);
                }
            }
            if (master.isEmpty()) {
                throw new IOException("No tag records were found in " + file.getName() + ".");
            }
            return master;
        }
    }

    static boolean isComponentList(List<List<String>> grid) {
        if (grid == null || grid.isEmpty() || grid.get(0).isEmpty()) {
            return false;
        }
        String first = TextNormalizer.normalizeKey(grid.get(0).get(0));
        return first.equals("COMPONENT NAME");
    }

    static boolean isCriteriaTable(List<List<String>> grid) {
        if (grid == null || grid.isEmpty()) {
            return false;
        }
        boolean criteria = false;
        boolean specification = false;
        for (String cell : grid.get(0)) {
            String key = TextNormalizer.normalizeKey(cell);
            if (key.equals("TEST CRITERIA") || key.equals("TEST CRITERION")) {
                criteria = true;
            }
            if (key.startsWith("SPECIFICATION")) {
                specification = true;
            }
        }
        return criteria && specification;
    }

    private static void parseHeadingTable(String heading, String tag, List<List<String>> grid,
                                          Map<String, QualificationRow> master) {
        List<String> headers = new ArrayList<>();
        List<String> values = new ArrayList<>();
        headers.add("Nomenclature");
        values.add(nomenclatureFromHeading(heading, tag));
        for (int row = 1; row < grid.size(); row++) {
            List<String> cells = grid.get(row);
            String header = cells.isEmpty() ? "" : TextNormalizer.cellText(cells.get(0));
            if (header.isBlank() || TextNormalizer.normalizeKey(header).equals("TEST CRITERIA")) {
                continue;
            }
            headers.add(header);
            values.add(cells.size() > 1 ? TextNormalizer.cellText(cells.get(1)) : "");
        }
        putOrMerge(master, tag, headers, values);
    }

    static String nomenclatureFromHeading(String heading, String tag) {
        String text = TextNormalizer.cellText(heading);
        int open = text.lastIndexOf('(');
        if (open > 0) {
            return text.substring(0, open).trim();
        }
        if (tag != null && !tag.isBlank()) {
            return text.replace(tag, "").trim();
        }
        return text;
    }

    static List<List<String>> tableToGrid(XWPFTable table) {
        List<List<String>> grid = new ArrayList<>();
        if (table == null) {
            return grid;
        }
        for (XWPFTableRow row : table.getRows()) {
            List<String> cells = new ArrayList<>();
            for (XWPFTableCell cell : row.getTableCells()) {
                cells.add(TextNormalizer.cellText(cell.getText()));
            }
            grid.add(cells);
        }
        return grid;
    }

    static void parseTable(List<List<String>> grid, Map<String, QualificationRow> master) {
        if (grid.isEmpty() || grid.get(0).isEmpty()) {
            return;
        }
        String first = grid.get(0).get(0);
        String second = grid.get(0).size() > 1 ? grid.get(0).get(1) : "";
        if (TextNormalizer.looksLikeTagLabel(first) && !TextNormalizer.extractTag(second).isEmpty()) {
            parseAttributeTable(grid, master);
            return;
        }
        int tagColumn = findTagColumn(grid.get(0));
        if (tagColumn >= 0) {
            parseColumnTable(grid, tagColumn, master);
            return;
        }
        parseEmbeddedTagRows(grid, master);
    }

    private static void parseAttributeTable(List<List<String>> grid, Map<String, QualificationRow> master) {
        String tag = TextNormalizer.cleanTag(grid.get(0).get(1));
        List<String> headers = new ArrayList<>();
        List<String> values = new ArrayList<>();
        for (int row = 1; row < grid.size(); row++) {
            List<String> cells = grid.get(row);
            String header = cells.isEmpty() ? "" : TextNormalizer.cellText(cells.get(0));
            if (header.isBlank()) {
                continue;
            }
            headers.add(header);
            values.add(cells.size() > 1 ? TextNormalizer.cellText(cells.get(1)) : "");
        }
        putOrMerge(master, tag, headers, values);
    }

    private static void parseColumnTable(List<List<String>> grid, int tagColumn, Map<String, QualificationRow> master) {
        List<String> headerRow = grid.get(0);
        List<String> headers = new ArrayList<>();
        List<Integer> valueColumns = new ArrayList<>();
        for (int col = 0; col < headerRow.size(); col++) {
            if (col == tagColumn) {
                continue;
            }
            String header = TextNormalizer.cellText(headerRow.get(col));
            headers.add(header.isBlank() ? "Column " + (col + 1) : header);
            valueColumns.add(col);
        }
        for (int row = 1; row < grid.size(); row++) {
            List<String> cells = grid.get(row);
            String tag = tagColumn < cells.size()
                    ? TextNormalizer.cleanTag(cells.get(tagColumn))
                    : "";
            if (TextNormalizer.normalizeKey(tag).isEmpty()) {
                continue;
            }
            List<String> values = new ArrayList<>();
            for (int col : valueColumns) {
                values.add(col < cells.size() ? TextNormalizer.cellText(cells.get(col)) : "");
            }
            putOrMerge(master, tag, headers, values);
        }
    }

    private static void parseEmbeddedTagRows(List<List<String>> grid, Map<String, QualificationRow> master) {
        int taggedRows = 0;
        for (int row = 1; row < grid.size(); row++) {
            if (!leadingTag(grid.get(row)).isEmpty()) {
                taggedRows++;
            }
        }
        if (taggedRows < 2) {
            return;
        }
        List<String> headerRow = grid.get(0);
        for (int row = 1; row < grid.size(); row++) {
            List<String> cells = grid.get(row);
            String tag = leadingTag(cells);
            if (tag.isEmpty()) {
                continue;
            }
            List<String> headers = new ArrayList<>();
            List<String> values = new ArrayList<>();
            for (int col = 0; col < Math.max(headerRow.size(), cells.size()); col++) {
                String header = col < headerRow.size() ? TextNormalizer.cellText(headerRow.get(col)) : "";
                if (header.isBlank()) {
                    header = col == 0 ? "Text" : "Column " + (col + 1);
                }
                headers.add(header);
                values.add(col < cells.size() ? TextNormalizer.cellText(cells.get(col)) : "");
            }
            putOrMerge(master, tag, headers, values);
        }
    }

    private static String leadingTag(List<String> cells) {
        for (String cell : cells) {
            String tag = TextNormalizer.extractTag(cell);
            if (!tag.isEmpty()) {
                return tag;
            }
        }
        return "";
    }

    private static int findTagColumn(List<String> headerRow) {
        for (int col = 0; col < headerRow.size(); col++) {
            if (TextNormalizer.looksLikeTagLabel(headerRow.get(col))) {
                return col;
            }
        }
        return -1;
    }

    private static void putOrMerge(Map<String, QualificationRow> master, String tag,
                                  List<String> headers, List<String> values) {
        String key = TextNormalizer.normalizeKey(tag);
        if (key.isEmpty()) {
            return;
        }
        QualificationRow existing = master.get(key);
        if (existing == null) {
            master.put(key, new QualificationRow(TextNormalizer.cleanTag(tag), "MATCHED", headers, values));
            return;
        }
        List<String> mergedHeaders = new ArrayList<>(existing.headers());
        List<String> mergedValues = new ArrayList<>(existing.values());
        for (int i = 0; i < headers.size(); i++) {
            String header = headers.get(i);
            String value = i < values.size() ? values.get(i) : "";
            int index = indexOfHeader(mergedHeaders, header);
            if (index < 0) {
                mergedHeaders.add(header);
                mergedValues.add(value);
            } else if ((mergedValues.get(index) == null || mergedValues.get(index).isBlank())
                    && value != null && !value.isBlank()) {
                mergedValues.set(index, value);
            } else if (value != null && !value.isBlank() && !mergedValues.get(index).contains(value)) {
                mergedValues.set(index, mergedValues.get(index) + " | " + value);
            }
        }
        master.put(key, new QualificationRow(existing.tag(), "MATCHED", mergedHeaders, mergedValues));
    }

    private static int indexOfHeader(List<String> headers, String header) {
        String key = TextNormalizer.normalizeKey(header);
        for (int i = 0; i < headers.size(); i++) {
            if (TextNormalizer.normalizeKey(headers.get(i)).equals(key)) {
                return i;
            }
        }
        return -1;
    }
}
